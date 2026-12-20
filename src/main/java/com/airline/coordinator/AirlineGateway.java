package com.airline.coordinator;

import com.airline.common.json.JsonObject;
import com.airline.model.AirlineInfo;
import com.airline.model.FlightView;
import com.airline.model.ReservationView;

import java.time.LocalDate;
import java.util.List;

/**
 * Boundary between the coordination server and one airline server. In the thin-client
 * architecture all business calls to airlines go through this remote interface.
 */
public interface AirlineGateway {
    String code();

    AirlineInfo fetchInfo();

    List<FlightView> fetchFlights(LocalDate date);

    ReservationView reserve(JsonObject request);

    List<ReservationView> findReservations(String bookingRef);

    ReservationView cancel(long reservationId);
}
