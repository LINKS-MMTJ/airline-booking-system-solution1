package com.airline.model;

import com.airline.common.json.JsonException;
import com.airline.common.json.JsonObject;

/** Number of currently empty seats on one flight instance, in total and by seat type. */
public record SeatAvailability(int total, int window, int aisle, int middle) {

    public int count(SeatPreference preference) {
        return switch (preference) {
            case WINDOW -> window;
            case AISLE -> aisle;
            case MIDDLE -> middle;
        };
    }

    public JsonObject toJson() {
        return new JsonObject()
                .put("total", total)
                .put("window", window)
                .put("aisle", aisle)
                .put("middle", middle);
    }

    public static SeatAvailability fromJson(JsonObject json) {
        if (json == null) {
            throw new JsonException("seats is required");
        }
        return new SeatAvailability(
                json.requireInt("total"),
                json.requireInt("window"),
                json.requireInt("aisle"),
                json.requireInt("middle"));
    }
}
