package com.airline.coordinator;

import com.airline.common.json.JsonArray;
import com.airline.common.json.JsonObject;
import com.airline.model.PassengerSeat;
import com.airline.model.ReservationStatus;
import com.airline.model.ReservationView;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;

/** Builds the receipt / booking-detail view from all airline reservations of one booking. */
public final class ReceiptBuilder {
    private ReceiptBuilder() {
    }

    public static JsonObject build(String bookingRef, List<ReservationView> reservations, String issuedAtOverride) {
        if (reservations == null || reservations.isEmpty()) {
            throw new IllegalArgumentException("At least one reservation is required");
        }
        List<ReservationView> sorted = new ArrayList<>(reservations);
        sorted.sort(Comparator.comparing(ReservationView::departureAt).thenComparingLong(ReservationView::id));

        ReservationView first = sorted.get(0);
        int passengerCount = first.passengers().size();

        JsonArray passengers = new JsonArray();
        for (PassengerSeat passenger : first.passengers()) {
            passengers.add(new JsonObject()
                    .put("name", passenger.name())
                    .put("passportNumber", passenger.passportNumber()));
        }

        JsonArray segments = new JsonArray();
        List<PriceLine> priceLines = new ArrayList<>(sorted.size());
        for (ReservationView reservation : sorted) {
            priceLines.add(new PriceLine(
                    reservation.airlineCode(), reservation.airlineName(), reservation.fare(), reservation.ownDiscount()));
            JsonArray seats = new JsonArray();
            for (PassengerSeat passenger : reservation.passengers()) {
                seats.add(new JsonObject()
                        .put("passengerName", passenger.name())
                        .put("passportNumber", passenger.passportNumber())
                        .put("row", passenger.seat().row())
                        .put("letter", passenger.seat().letter())
                        .put("type", passenger.seat().type().name())
                        .put("label", passenger.seat().label()));
            }
            segments.add(new JsonObject()
                    .put("reservationId", reservation.id())
                    .put("status", reservation.status().name())
                    .put("airlineCode", reservation.airlineCode())
                    .put("airlineName", reservation.airlineName())
                    .put("flightNumber", reservation.flightNumber())
                    .put("date", reservation.date().toString())
                    .put("origin", reservation.origin().toJson())
                    .put("destination", reservation.destination().toJson())
                    .put("departureAt", reservation.departureAt().toString())
                    .put("arrivalAt", reservation.arrivalAt().toString())
                    .put("fare", reservation.fare())
                    .put("seatPreference", reservation.seatPreference().name())
                    .put("seats", seats)
                    .put("createdAt", reservation.createdAt())
                    .put("cancelledAt", reservation.cancelledAt()));
        }

        boolean allConfirmed = sorted.stream().allMatch(r -> r.status() == ReservationStatus.CONFIRMED);
        boolean allCancelled = sorted.stream().allMatch(r -> r.status() == ReservationStatus.CANCELLED);
        String status = allConfirmed ? "CONFIRMED" : allCancelled ? "CANCELLED" : "PARTIALLY_CANCELLED";

        String issuedAt = issuedAtOverride;
        if (issuedAt == null) {
            issuedAt = sorted.stream().map(ReservationView::createdAt)
                    .filter(Objects::nonNull).min(Comparator.naturalOrder()).orElse(null);
        }
        String cancelledAt = sorted.stream().map(ReservationView::cancelledAt)
                .filter(Objects::nonNull).max(Comparator.naturalOrder()).orElse(null);

        PricingBreakdown pricing = PriceCalculator.calculate(priceLines, passengerCount);

        return new JsonObject()
                .put("bookingRef", bookingRef)
                .put("status", status)
                .put("issuedAt", issuedAt)
                .put("cancelledAt", cancelledAt)
                .put("passengerCount", passengerCount)
                .put("passengers", passengers)
                .put("segments", segments)
                .put("pricing", pricing.toJson())
                .put("currency", "CNY")
                .put("canCancel", allConfirmed);
    }
}
