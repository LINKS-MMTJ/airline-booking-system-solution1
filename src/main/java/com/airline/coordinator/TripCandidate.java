package com.airline.coordinator;

import com.airline.common.json.JsonArray;
import com.airline.common.json.JsonObject;
import com.airline.model.FlightView;

import java.time.LocalDate;
import java.util.List;

/**
 * An itinerary assembled by the coordinator: either one direct flight or exactly one
 * connection combining flights (possibly from different airlines).
 */
public record TripCandidate(
        String id,
        LocalDate date,
        List<FlightView> legs,
        List<ConnectionInfo> connections,
        int durationMinutes,
        PricingBreakdown pricing) {

    public TripCandidate {
        legs = List.copyOf(legs);
        connections = List.copyOf(connections);
    }

    public int stops() {
        return legs.size() - 1;
    }

    public JsonObject toJson(boolean bestPrice, boolean bestTime) {
        JsonArray legArray = new JsonArray();
        for (FlightView leg : legs) {
            legArray.add(leg.toJson());
        }
        JsonArray connectionArray = new JsonArray();
        for (ConnectionInfo connection : connections) {
            connectionArray.add(connection.toJson());
        }
        return new JsonObject()
                .put("id", id)
                .put("date", date.toString())
                .put("legs", legArray)
                .put("stops", stops())
                .put("connections", connectionArray)
                .put("durationMinutes", durationMinutes)
                .put("sameAirline", pricing.sameAirline())
                .put("discountAirlineCode", pricing.discountAirlineCode())
                .put("discountAirlineName", pricing.discountAirlineName())
                .put("discountPercent", pricing.discountPercent())
                .put("basePricePerPerson", pricing.basePricePerPerson())
                .put("discountPerPerson", pricing.discountPerPerson())
                .put("pricePerPerson", pricing.pricePerPerson())
                .put("passengerCount", pricing.passengerCount())
                .put("baseTotal", pricing.baseTotal())
                .put("discountTotal", pricing.discountTotal())
                .put("totalPrice", pricing.totalPrice())
                .put("currency", "CNY")
                .put("isBestPrice", bestPrice)
                .put("isBestTime", bestTime);
    }
}
