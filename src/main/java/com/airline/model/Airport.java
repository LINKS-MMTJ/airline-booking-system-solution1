package com.airline.model;

import com.airline.common.json.JsonException;
import com.airline.common.json.JsonObject;

/** Airport entity. connectionMinutes is the minimum time needed to transfer at this airport. */
public record Airport(String code, String name, String city, String country, int connectionMinutes) {

    public JsonObject toJson() {
        return new JsonObject()
                .put("code", code)
                .put("name", name)
                .put("city", city)
                .put("country", country)
                .put("connectionMinutes", connectionMinutes);
    }

    public static Airport fromJson(JsonObject json) {
        if (json == null) {
            throw new JsonException("airport is required");
        }
        return new Airport(
                json.requireString("code"),
                json.requireString("name"),
                json.requireString("city"),
                json.requireString("country"),
                json.requireInt("connectionMinutes"));
    }
}
