package com.airline.model;

import com.airline.common.json.JsonObject;

/** A concrete seat allocated to one passenger. */
public record SeatAssignment(int row, String letter, SeatPreference type, String label) {

    public static SeatAssignment of(int row, String letter, SeatPreference type) {
        return new SeatAssignment(row, letter, type, row + letter);
    }

    public JsonObject toJson() {
        return new JsonObject()
                .put("row", row)
                .put("letter", letter)
                .put("type", type.name())
                .put("label", label);
    }

    public static SeatAssignment fromJson(JsonObject json) {
        return new SeatAssignment(
                json.requireInt("row"),
                json.requireString("letter"),
                SeatPreference.parse(json.requireString("type")),
                json.requireString("label"));
    }
}
