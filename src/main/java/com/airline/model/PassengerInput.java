package com.airline.model;

import com.airline.common.json.JsonObject;

/** Passenger data entered by the customer before booking. */
public record PassengerInput(String name, String passportNumber) {

    public JsonObject toJson() {
        return new JsonObject()
                .put("name", name)
                .put("passportNumber", passportNumber);
    }

    public static PassengerInput fromJson(JsonObject json) {
        return new PassengerInput(
                json.getString("name"),
                json.getString("passportNumber"));
    }
}
