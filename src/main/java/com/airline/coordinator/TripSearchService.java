package com.airline.coordinator;

import com.airline.common.ApiException;
import com.airline.common.Validation;
import com.airline.common.json.JsonArray;
import com.airline.common.json.JsonObject;
import com.airline.model.FlightView;

import java.time.Clock;
import java.time.Duration;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * Use case 1: find best trip(s) between two cities by price or trip time.
 * All combination, connection-time, availability and discount logic runs on the coordinator;
 * the browser only sends the search form and renders the result.
 */
public final class TripSearchService {
    private final AirlineCluster cluster;
    private final Clock clock;

    public TripSearchService(AirlineCluster cluster) {
        this(cluster, Clock.systemDefaultZone());
    }

    public TripSearchService(AirlineCluster cluster, Clock clock) {
        this.cluster = cluster;
        this.clock = clock;
    }

    public JsonObject search(Map<String, String> params) {
        String fromCity = trimToNull(params.get("from"));
        String toCity = trimToNull(params.get("to"));
        if (fromCity == null || toCity == null) {
            throw new ApiException(400, "MISSING_ROUTE", "请选择出发城市和到达城市");
        }
        if (fromCity.equals(toCity)) {
            throw new ApiException(400, "SAME_CITY", "出发城市和到达城市不能相同");
        }

        LocalDate today = LocalDate.now(clock);
        LocalDate date = Validation.parseDate(params.get("date"), "出发日期");
        if (date.isBefore(today)) {
            throw new ApiException(400, "DATE_OUT_OF_RANGE", "出发日期不能早于今天（" + today + "）");
        }
        if (date.isAfter(today.plusDays(CatalogService.SEARCH_WINDOW_DAYS))) {
            throw new ApiException(400, "DATE_OUT_OF_RANGE",
                    "仅支持查询未来 " + CatalogService.SEARCH_WINDOW_DAYS + " 天内的航班");
        }

        int passengers = parsePassengers(params.get("passengers"));
        String sort = params.get("sort") == null || params.get("sort").isBlank()
                ? "price" : params.get("sort").trim().toLowerCase(Locale.ROOT);
        if (!sort.equals("price") && !sort.equals("time")) {
            throw new ApiException(400, "INVALID_SORT", "排序方式必须是 price（价格）或 time（总时长）");
        }
        List<String> airlineCodes = parseAirlines(params.get("airlines"));

        // Fetch flight instances for the date from every selected airline (remote calls).
        List<FlightView> fetched = new ArrayList<>();
        JsonArray warnings = new JsonArray();
        int failed = 0;
        for (String code : airlineCodes) {
            try {
                fetched.addAll(cluster.find(code).fetchFlights(date));
            } catch (AirlineCallException e) {
                failed++;
                warnings.add(new JsonObject()
                        .put("airlineCode", code)
                        .put("code", e.code())
                        .put("message", e.getMessage()));
            }
        }
        if (failed == airlineCodes.size()) {
            throw new ApiException(502, "AIRLINES_UNAVAILABLE", "所选航空公司服务均不可用，请稍后重试",
                    new JsonObject().put("warnings", warnings));
        }

        // Requirement: only flights with enough available seats for all passengers are considered,
        // and already departed flights on today's date are ignored.
        LocalDateTime now = LocalDateTime.now(clock);
        List<FlightView> eligible = new ArrayList<>();
        for (FlightView flight : fetched) {
            if (flight.seats().total() >= passengers && flight.departureAt().isAfter(now)) {
                eligible.add(flight);
            }
        }

        Map<String, TripCandidate> candidates = new LinkedHashMap<>();
        // Direct flights.
        for (FlightView flight : eligible) {
            if (flight.origin().city().equals(fromCity) && flight.destination().city().equals(toCity)) {
                addCandidate(candidates, buildTrip(date, List.of(flight), List.of(), passengers));
            }
        }

        // One-stop itineraries: first leg from A to hub, second leg from the SAME hub airport to B.
        Map<String, List<FlightView>> onwardByOriginAirport = new HashMap<>();
        for (FlightView flight : eligible) {
            if (flight.destination().city().equals(toCity)) {
                onwardByOriginAirport.computeIfAbsent(flight.origin().code(), k -> new ArrayList<>()).add(flight);
            }
        }
        for (FlightView first : eligible) {
            if (!first.origin().city().equals(fromCity)) {
                continue;
            }
            if (first.destination().city().equals(toCity) || first.destination().city().equals(fromCity)) {
                continue; // already handled as direct, or would return to the origin
            }
            List<FlightView> onward = onwardByOriginAirport.get(first.destination().code());
            if (onward == null) {
                continue;
            }
            int requiredConnection = first.destination().connectionMinutes();
            LocalDateTime earliestDeparture = first.arrivalAt().plusMinutes(requiredConnection);
            for (FlightView second : onward) {
                if (second.departureAt().isBefore(earliestDeparture)) {
                    continue; // ConnectionTime at the connecting airport is not satisfied
                }
                int layover = (int) Duration.between(first.arrivalAt(), second.departureAt()).toMinutes();
                ConnectionInfo connection = new ConnectionInfo(
                        first.destination().code(),
                        first.destination().name(),
                        first.destination().city(),
                        requiredConnection,
                        layover);
                addCandidate(candidates, buildTrip(date, List.of(first, second), List.of(connection), passengers));
            }
        }

        Comparator<TripCandidate> priceOrder = Comparator
                .comparing((TripCandidate t) -> t.pricing().pricePerPerson())
                .thenComparingInt(TripCandidate::durationMinutes)
                .thenComparing(t -> t.legs().get(0).departureAt())
                .thenComparingInt(TripCandidate::stops)
                .thenComparing(TripCandidate::id);
        Comparator<TripCandidate> timeOrder = Comparator
                .comparingInt(TripCandidate::durationMinutes)
                .thenComparing(t -> t.pricing().pricePerPerson())
                .thenComparing(t -> t.legs().get(0).departureAt())
                .thenComparingInt(TripCandidate::stops)
                .thenComparing(TripCandidate::id);

        List<TripCandidate> all = new ArrayList<>(candidates.values());
        TripCandidate bestPrice = all.stream().min(priceOrder).orElse(null);
        TripCandidate bestTime = all.stream().min(timeOrder).orElse(null);
        all.sort(sort.equals("price") ? priceOrder : timeOrder);

        JsonArray trips = new JsonArray();
        for (TripCandidate trip : all) {
            boolean isBestPrice = bestPrice != null && trip.id().equals(bestPrice.id());
            boolean isBestTime = bestTime != null && trip.id().equals(bestTime.id());
            trips.add(trip.toJson(isBestPrice, isBestTime));
        }

        JsonArray selectedAirlines = new JsonArray();
        for (String code : airlineCodes) {
            selectedAirlines.add(code);
        }
        JsonObject query = new JsonObject()
                .put("from", fromCity)
                .put("to", toCity)
                .put("date", date.toString())
                .put("passengers", passengers)
                .put("sort", sort)
                .put("airlines", selectedAirlines);

        return new JsonObject()
                .put("query", query)
                .put("trips", trips)
                .put("bestPriceTripId", bestPrice == null ? null : bestPrice.id())
                .put("bestTimeTripId", bestTime == null ? null : bestTime.id())
                .put("totalFound", all.size())
                .put("warnings", warnings)
                .put("currency", "CNY");
    }

    private void addCandidate(Map<String, TripCandidate> candidates, TripCandidate candidate) {
        candidates.putIfAbsent(candidate.id(), candidate);
    }

    private TripCandidate buildTrip(LocalDate date, List<FlightView> legs,
                                    List<ConnectionInfo> connections, int passengers) {
        List<PriceLine> lines = new ArrayList<>(legs.size());
        StringBuilder id = new StringBuilder(date.toString()).append('|');
        for (int i = 0; i < legs.size(); i++) {
            FlightView leg = legs.get(i);
            lines.add(new PriceLine(leg.airlineCode(), leg.airlineName(), leg.fare(), leg.ownDiscount()));
            if (i > 0) {
                id.append('+');
            }
            id.append(leg.airlineCode()).append(':').append(leg.flightNumber());
        }
        PricingBreakdown pricing = PriceCalculator.calculate(lines, passengers);
        int duration = (int) Duration.between(
                legs.get(0).departureAt(), legs.get(legs.size() - 1).arrivalAt()).toMinutes();
        return new TripCandidate(id.toString(), date, legs, connections, duration, pricing);
    }

    private int parsePassengers(String raw) {
        if (raw == null || raw.isBlank()) {
            return 1;
        }
        int passengers;
        try {
            passengers = Integer.parseInt(raw.trim());
        } catch (NumberFormatException e) {
            throw new ApiException(400, "INVALID_PASSENGERS", "乘客人数应为 1-" + Validation.MAX_PASSENGERS + " 的整数");
        }
        if (passengers < 1 || passengers > Validation.MAX_PASSENGERS) {
            throw new ApiException(400, "INVALID_PASSENGERS", "乘客人数应为 1-" + Validation.MAX_PASSENGERS + " 人");
        }
        return passengers;
    }

    private List<String> parseAirlines(String raw) {
        if (raw == null || raw.isBlank()) {
            return new ArrayList<>(cluster.codes());
        }
        Set<String> codes = new LinkedHashSet<>();
        for (String part : raw.split(",")) {
            String code = part.trim().toUpperCase(Locale.ROOT);
            if (code.isEmpty()) {
                continue;
            }
            if (!cluster.contains(code)) {
                throw new ApiException(400, "UNKNOWN_AIRLINE", "未知的航空公司代码: " + code);
            }
            codes.add(code);
        }
        if (codes.isEmpty()) {
            throw new ApiException(400, "NO_AIRLINE", "请至少选择一家航空公司");
        }
        return new ArrayList<>(codes);
    }

    private static String trimToNull(String value) {
        if (value == null) {
            return null;
        }
        String trimmed = value.trim();
        return trimmed.isEmpty() ? null : trimmed;
    }
}
