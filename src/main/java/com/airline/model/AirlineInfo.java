package com.airline.model;

import com.airline.common.json.JsonArray;
import com.airline.common.json.JsonObject;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;

/** Airline information exposed by an airline server to the coordinator. */
public record AirlineInfo(String code, String name, BigDecimal ownDiscount, List<Airport> airports) {

    public AirlineInfo {
        airports = List.copyOf(airports);
    }

    public JsonObject toJson() {
        JsonArray airportArray = new JsonArray();
        for (Airport airport : airports) {
            airportArray.add(airport.toJson());
        }
        return new JsonObject()
                .put("code", code)
                .put("name", name)
                .put("ownDiscount", ownDiscount)
                .put("airports", airportArray);
    }

    public static AirlineInfo fromJson(JsonObject json) {
        List<Airport> airports = new ArrayList<>();
        JsonArray array = json.getArray("airports");
        if (array != null) {
            for (int i = 0; i < array.size(); i++) {
                airports.add(Airport.fromJson(array.getObject(i)));
            }
        }
        return new AirlineInfo(
                json.requireString("code"),
                json.requireString("name"),
                json.requireDecimal("ownDiscount"),
                airports);
    }
}
