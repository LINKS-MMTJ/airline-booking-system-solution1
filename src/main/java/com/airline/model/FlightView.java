package com.airline.model;

import com.airline.common.json.JsonObject;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;

/**
 * A bookable flight instance on a specific date, including current seat availability.
 * This is the shared contract between an airline server and the coordinator.
 */
public record FlightView(
        String airlineCode,
        String airlineName,
        BigDecimal ownDiscount,
        String flightNumber,
        String instanceId,
        LocalDate date,
        Airport origin,
        Airport destination,
        LocalDateTime departureAt,
        LocalDateTime arrivalAt,
        int durationMinutes,
        BigDecimal fare,
        String airplaneName,
        String airplaneType,
        SeatAvailability seats) {

    public JsonObject toJson() {
        return new JsonObject()
                .put("airlineCode", airlineCode)
                .put("airlineName", airlineName)
                .put("ownDiscount", ownDiscount)
                .put("flightNumber", flightNumber)
                .put("instanceId", instanceId)
                .put("date", date.toString())
                .put("origin", origin.toJson())
                .put("destination", destination.toJson())
                .put("departureAt", departureAt.toString())
                .put("arrivalAt", arrivalAt.toString())
                .put("durationMinutes", durationMinutes)
                .put("fare", fare)
                .put("airplane", new JsonObject().put("name", airplaneName).put("type", airplaneType))
                .put("seats", seats.toJson());
    }

    public static FlightView fromJson(JsonObject json) {
        JsonObject airplane = json.getObject("airplane");
        return new FlightView(
                json.requireString("airlineCode"),
                json.requireString("airlineName"),
                json.requireDecimal("ownDiscount"),
                json.requireString("flightNumber"),
                json.requireString("instanceId"),
                LocalDate.parse(json.requireString("date")),
                Airport.fromJson(json.requireObject("origin")),
                Airport.fromJson(json.requireObject("destination")),
                LocalDateTime.parse(json.requireString("departureAt")),
                LocalDateTime.parse(json.requireString("arrivalAt")),
                json.requireInt("durationMinutes"),
                json.requireDecimal("fare"),
                airplane == null ? "" : airplane.getString("name"),
                airplane == null ? "" : airplane.getString("type"),
                SeatAvailability.fromJson(json.requireObject("seats")));
    }
}
