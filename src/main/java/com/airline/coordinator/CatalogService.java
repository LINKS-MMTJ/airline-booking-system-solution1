package com.airline.coordinator;

import com.airline.common.Validation;
import com.airline.common.json.JsonArray;
import com.airline.common.json.JsonObject;
import com.airline.model.AirlineInfo;
import com.airline.model.Airport;
import com.airline.model.SeatPreference;

import java.text.Collator;
import java.time.Clock;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/** Aggregates airline catalogues and reports health of the airline servers to the web client. */
public final class CatalogService {
    public static final int SEARCH_WINDOW_DAYS = 365;

    private final AirlineCluster cluster;
    private final Clock clock;

    public CatalogService(AirlineCluster cluster) {
        this(cluster, Clock.systemDefaultZone());
    }

    public CatalogService(AirlineCluster cluster, Clock clock) {
        this.cluster = cluster;
        this.clock = clock;
    }

    public LocalDate today() {
        return LocalDate.now(clock);
    }

    public JsonObject meta() {
        JsonArray airlines = new JsonArray();
        JsonArray warnings = new JsonArray();
        Map<String, Airport> airportsByCode = new LinkedHashMap<>();

        for (AirlineGateway gateway : cluster.gateways()) {
            try {
                AirlineInfo info = gateway.fetchInfo();
                airlines.add(new JsonObject()
                        .put("code", info.code())
                        .put("name", info.name())
                        .put("ownDiscount", info.ownDiscount())
                        .put("online", true));
                for (Airport airport : info.airports()) {
                    airportsByCode.putIfAbsent(airport.code(), airport);
                }
            } catch (AirlineCallException e) {
                airlines.add(new JsonObject()
                        .put("code", gateway.code())
                        .put("name", gateway.code())
                        .put("ownDiscount", null)
                        .put("online", false));
                warnings.add(new JsonObject()
                        .put("airlineCode", gateway.code())
                        .put("code", e.code())
                        .put("message", e.getMessage()));
            }
        }

        List<Airport> airports = new ArrayList<>(airportsByCode.values());
        Collator collator = Collator.getInstance(Locale.SIMPLIFIED_CHINESE);
        airports.sort(Comparator.comparing(Airport::city, (a, b) -> collator.compare(a, b))
                .thenComparing(Airport::code));

        JsonArray cities = new JsonArray();
        for (Airport airport : airports) {
            cities.add(airport.toJson());
        }
        JsonArray seatPreferences = new JsonArray();
        for (SeatPreference preference : SeatPreference.values()) {
            seatPreferences.add(new JsonObject()
                    .put("code", preference.name())
                    .put("label", preference.label()));
        }

        LocalDate today = today();
        return new JsonObject()
                .put("airlines", airlines)
                .put("cities", cities)
                .put("today", today.toString())
                .put("minDate", today.toString())
                .put("maxDate", today.plusDays(SEARCH_WINDOW_DAYS).toString())
                .put("maxPassengers", Validation.MAX_PASSENGERS)
                .put("seatPreferences", seatPreferences)
                .put("currency", "CNY")
                .put("warnings", warnings);
    }

    public JsonObject health() {
        JsonArray airlines = new JsonArray();
        boolean allUp = true;
        for (AirlineGateway gateway : cluster.gateways()) {
            long start = System.nanoTime();
            try {
                AirlineInfo info = gateway.fetchInfo();
                long ms = (System.nanoTime() - start) / 1_000_000;
                airlines.add(new JsonObject()
                        .put("code", gateway.code())
                        .put("name", info.name())
                        .put("status", "UP")
                        .put("latencyMs", ms));
            } catch (AirlineCallException e) {
                allUp = false;
                airlines.add(new JsonObject()
                        .put("code", gateway.code())
                        .put("name", gateway.code())
                        .put("status", "DOWN")
                        .put("latencyMs", null)
                        .put("message", e.getMessage()));
            }
        }
        return new JsonObject()
                .put("status", allUp ? "UP" : "DEGRADED")
                .put("service", "coordinator")
                .put("airlines", airlines);
    }
}
