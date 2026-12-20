package com.airline.airline;

import com.airline.common.ApiException;
import com.airline.common.Validation;
import com.airline.common.json.JsonArray;
import com.airline.common.json.JsonObject;
import com.airline.model.AirlineInfo;
import com.airline.model.FlightView;
import com.airline.model.PassengerInput;
import com.airline.model.ReservationView;
import com.airline.model.SeatPreference;

import java.time.LocalDate;
import java.util.List;
import java.util.Locale;

/**
 * Business logic of one airline server: exposes its catalogue and owns reservation/seat
 * inventory operations for its own database.
 */
public final class AirlineService {
    private final AirlineRepository repository;
    private final AirlineConfig config;

    public AirlineService(AirlineRepository repository, AirlineConfig config) {
        this.repository = repository;
        this.config = config;
    }

    public AirlineConfig config() {
        return config;
    }

    public JsonObject info() {
        return repository.getAirlineInfo().toJson();
    }

    public JsonObject flightsResponse(String dateRaw) {
        LocalDate date = Validation.parseDate(dateRaw, "查询日期");
        List<FlightView> flights = repository.getFlights(date);
        JsonArray array = new JsonArray();
        for (FlightView flight : flights) {
            array.add(flight.toJson());
        }
        AirlineInfo info = repository.getAirlineInfo();
        return new JsonObject()
                .put("airline", new JsonObject()
                        .put("code", info.code())
                        .put("name", info.name())
                        .put("ownDiscount", info.ownDiscount()))
                .put("date", date.toString())
                .put("flights", array);
    }

    public ReservationView reserve(JsonObject body) {
        String bookingRef = Validation.validateBookingRef(body.getString("bookingRef"));
        LocalDate date = Validation.parseDate(body.getString("date"), "航班日期");
        String flightNumber = body.requireString("flightNumber").trim().toUpperCase(Locale.ROOT);
        SeatPreference preference = Validation.parseSeatPreference(body.getString("seatPreference"));
        List<PassengerInput> passengers = Validation.parsePassengers(body.getArray("passengers"));
        return repository.createReservation(bookingRef, date, flightNumber, preference, passengers);
    }

    public JsonObject findReservations(String bookingRefRaw) {
        String bookingRef = Validation.validateBookingRef(bookingRefRaw);
        JsonArray array = new JsonArray();
        for (ReservationView reservation : repository.findReservations(bookingRef)) {
            array.add(reservation.toJson());
        }
        return new JsonObject().put("reservations", array);
    }

    public ReservationView getReservation(String idRaw) {
        return repository.getReservation(parseId(idRaw));
    }

    public ReservationView cancelReservation(String idRaw) {
        return repository.cancelReservation(parseId(idRaw));
    }

    private long parseId(String raw) {
        try {
            long id = Long.parseLong(raw);
            if (id <= 0) {
                throw new NumberFormatException("non-positive");
            }
            return id;
        } catch (NumberFormatException e) {
            throw new ApiException(400, "INVALID_RESERVATION_ID", "预订记录编号不合法");
        }
    }
}
