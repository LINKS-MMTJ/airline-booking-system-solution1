package com.airline.coordinator;

import com.airline.common.json.JsonObject;

/** Summary of a connection at an intermediate airport. */
public record ConnectionInfo(String airportCode, String airportName, String city,
                             int requiredMinutes, int layoverMinutes) {

    public JsonObject toJson() {
        return new JsonObject()
                .put("airportCode", airportCode)
                .put("airportName", airportName)
                .put("city", city)
                .put("requiredMinutes", requiredMinutes)
                .put("layoverMinutes", layoverMinutes);
    }
}
