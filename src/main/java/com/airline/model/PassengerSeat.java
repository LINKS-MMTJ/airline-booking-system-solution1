package com.airline.model;

import com.airline.common.json.JsonObject;

/** A passenger together with the seat assigned on one flight. */
public record PassengerSeat(String name, String passportNumber, SeatAssignment seat) {

    public JsonObject toJson() {
        return new JsonObject()
                .put("name", name)
                .put("passportNumber", passportNumber)
                .put("seat", seat.toJson());
    }

    public static PassengerSeat fromJson(JsonObject json) {
        return new PassengerSeat(
                json.requireString("name"),
                json.requireString("passportNumber"),
                SeatAssignment.fromJson(json.requireObject("seat")));
    }
}
