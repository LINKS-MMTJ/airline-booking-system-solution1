package com.airline.model;

import com.airline.common.json.JsonArray;
import com.airline.common.json.JsonObject;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;

/**
 * One airline's reservation for one flight instance. A multi-leg trip has one reservation
 * per operated flight, linked by the same bookingRef.
 */
public record ReservationView(
        long id,
        String bookingRef,
        ReservationStatus status,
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
        BigDecimal fare,
        SeatPreference seatPreference,
        List<PassengerSeat> passengers,
        String createdAt,
        String cancelledAt) {

    public ReservationView {
        passengers = List.copyOf(passengers);
    }

    public JsonObject toJson() {
        JsonArray passengerArray = new JsonArray();
        for (PassengerSeat passenger : passengers) {
            passengerArray.add(passenger.toJson());
        }
        return new JsonObject()
                .put("id", id)
                .put("bookingRef", bookingRef)
                .put("status", status.name())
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
                .put("fare", fare)
                .put("seatPreference", seatPreference.name())
                .put("passengers", passengerArray)
                .put("createdAt", createdAt)
                .put("cancelledAt", cancelledAt);
    }

    public static ReservationView fromJson(JsonObject json) {
        List<PassengerSeat> passengers = new ArrayList<>();
        JsonArray passengerArray = json.getArray("passengers");
        if (passengerArray != null) {
            for (int i = 0; i < passengerArray.size(); i++) {
                passengers.add(PassengerSeat.fromJson(passengerArray.getObject(i)));
            }
        }
        return new ReservationView(
                json.requireLong("id"),
                json.requireString("bookingRef"),
                ReservationStatus.valueOf(json.requireString("status")),
                json.requireString("airlineCode"),
                json.requireString("airlineName"),
                json.getDecimal("ownDiscount") == null ? BigDecimal.ZERO : json.getDecimal("ownDiscount"),
                json.requireString("flightNumber"),
                json.requireString("instanceId"),
                LocalDate.parse(json.requireString("date")),
                Airport.fromJson(json.requireObject("origin")),
                Airport.fromJson(json.requireObject("destination")),
                LocalDateTime.parse(json.requireString("departureAt")),
                LocalDateTime.parse(json.requireString("arrivalAt")),
                json.requireDecimal("fare"),
                SeatPreference.parse(json.requireString("seatPreference")),
                passengers,
                json.requireString("createdAt"),
                json.getString("cancelledAt"));
    }
}
