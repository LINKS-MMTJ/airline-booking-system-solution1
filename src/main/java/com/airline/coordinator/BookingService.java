package com.airline.coordinator;

import com.airline.common.ApiException;
import com.airline.common.Validation;
import com.airline.common.json.JsonArray;
import com.airline.common.json.JsonObject;
import com.airline.model.FlightView;
import com.airline.model.PassengerInput;
import com.airline.model.ReservationStatus;
import com.airline.model.ReservationView;
import com.airline.model.SeatPreference;

import java.security.SecureRandom;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.logging.Level;
import java.util.logging.Logger;

/**
 * Use cases 2 and 3: book a trip and cancel it (plus booking lookup for receipts).
 * The coordinator validates the itinerary, computes the price, creates one reservation per
 * airline leg and compensates already-reserved legs if a later airline rejects the booking.
 */
public final class BookingService {
    private static final Logger LOG = Logger.getLogger(BookingService.class.getName());
    private static final String REF_ALPHABET = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789";
    private static final DateTimeFormatter REF_DATE = DateTimeFormatter.ofPattern("yyMMdd");
    private static final int MAX_LEGS = 2;

    private final AirlineCluster cluster;
    private final Clock clock;
    private final SecureRandom random = new SecureRandom();

    public BookingService(AirlineCluster cluster) {
        this(cluster, Clock.systemDefaultZone());
    }

    public BookingService(AirlineCluster cluster, Clock clock) {
        this.cluster = cluster;
        this.clock = clock;
    }

    private record LegKey(String airlineCode, String flightNumber) {
    }

    // ---------------------------------------------------------------- booking

    public JsonObject book(JsonObject body) {
        LocalDate today = LocalDate.now(clock);
        LocalDate date = Validation.parseDate(body.getString("date"), "出发日期");
        if (date.isBefore(today)) {
            throw new ApiException(400, "DATE_OUT_OF_RANGE", "出发日期不能早于今天（" + today + "）");
        }
        if (date.isAfter(today.plusDays(CatalogService.SEARCH_WINDOW_DAYS))) {
            throw new ApiException(400, "DATE_OUT_OF_RANGE",
                    "仅支持预订未来 " + CatalogService.SEARCH_WINDOW_DAYS + " 天内的航班");
        }

        List<LegKey> legs = parseLegs(body.getArray("legs"));
        List<PassengerInput> passengers = Validation.parsePassengers(body.getArray("passengers"));
        SeatPreference preference = Validation.parseSeatPreference(body.getString("seatPreference"));
        int passengerCount = passengers.size();

        // Re-fetch the selected flights from the airline servers; never trust prices/seats from the browser.
        Set<String> involvedAirlines = new LinkedHashSet<>();
        for (LegKey leg : legs) {
            involvedAirlines.add(leg.airlineCode());
        }
        Map<String, List<FlightView>> flightsByAirline = new HashMap<>();
        for (String code : involvedAirlines) {
            try {
                flightsByAirline.put(code, cluster.find(code).fetchFlights(date));
            } catch (AirlineCallException e) {
                throw new ApiException(502, "AIRLINE_UNAVAILABLE",
                        "航空公司服务暂时不可用，无法完成预订，请稍后重试", null, e);
            }
        }

        List<FlightView> selected = new ArrayList<>(legs.size());
        for (LegKey leg : legs) {
            FlightView found = null;
            for (FlightView flight : flightsByAirline.get(leg.airlineCode())) {
                if (flight.flightNumber().equals(leg.flightNumber())) {
                    found = flight;
                    break;
                }
            }
            if (found == null) {
                throw new ApiException(400, "FLIGHT_NOT_FOUND",
                        "所选航班 " + leg.airlineCode() + " " + leg.flightNumber() + " 在 " + date + " 不存在");
            }
            selected.add(found);
        }

        validateItinerary(selected);

        LocalDateTime now = LocalDateTime.now(clock);
        for (FlightView leg : selected) {
            if (!leg.departureAt().isAfter(now)) {
                throw new ApiException(409, "FLIGHT_DEPARTED",
                        "航班 " + leg.flightNumber() + " 已起飞，无法预订");
            }
            if (leg.seats().total() < passengerCount) {
                throw new ApiException(409, "SEAT_UNAVAILABLE",
                        "航班 " + leg.flightNumber() + " 余票不足：剩余 " + leg.seats().total()
                                + " 张，需要 " + passengerCount + " 张",
                        seatDetails(leg, preference));
            }
            if (leg.seats().count(preference) < passengerCount) {
                throw new ApiException(409, "SEAT_UNAVAILABLE",
                        "航班 " + leg.flightNumber() + " 的" + preference.label() + "座位不足：剩余 "
                                + leg.seats().count(preference) + " 个，需要 " + passengerCount + " 个，请返回更改座位偏好",
                        seatDetails(leg, preference));
            }
        }

        JsonArray passengerArray = new JsonArray();
        for (PassengerInput passenger : passengers) {
            passengerArray.add(passenger.toJson());
        }

        String bookingRef = generateBookingRef(date, involvedAirlines);
        List<ReservationView> reserved = new ArrayList<>(selected.size());
        for (FlightView leg : selected) {
            JsonObject request = new JsonObject()
                    .put("bookingRef", bookingRef)
                    .put("date", date.toString())
                    .put("flightNumber", leg.flightNumber())
                    .put("seatPreference", preference.name())
                    .put("passengers", passengerArray);
            try {
                ReservationView reservation = cluster.find(leg.airlineCode()).reserve(request);
                reserved.add(reservation);
            } catch (AirlineCallException e) {
                // Saga-style compensation: release seats already taken on earlier legs.
                compensate(bookingRef, reserved);
                throw mapReserveError(e, leg);
            }
        }

        String issuedAt = Instant.now(clock).truncatedTo(ChronoUnit.MILLIS).toString();
        return ReceiptBuilder.build(bookingRef, reserved, issuedAt);
    }

    private List<LegKey> parseLegs(JsonArray array) {
        if (array == null || array.isEmpty()) {
            throw new ApiException(400, "INVALID_ITINERARY", "请选择要预订的行程");
        }
        if (array.size() > MAX_LEGS) {
            throw new ApiException(400, "INVALID_ITINERARY", "一次预订最多支持 " + MAX_LEGS + " 段航班（最多一次中转）");
        }
        List<LegKey> legs = new ArrayList<>(array.size());
        Set<String> seen = new HashSet<>();
        for (int i = 0; i < array.size(); i++) {
            JsonObject item = array.getObject(i);
            if (item == null) {
                throw new ApiException(400, "INVALID_ITINERARY", "航段信息不能为空");
            }
            String airlineCode = item.getString("airlineCode") == null
                    ? "" : item.getString("airlineCode").trim().toUpperCase(Locale.ROOT);
            String flightNumber = item.getString("flightNumber") == null
                    ? "" : item.getString("flightNumber").trim().toUpperCase(Locale.ROOT);
            if (!cluster.contains(airlineCode)) {
                throw new ApiException(400, "UNKNOWN_AIRLINE", "未知的航空公司代码: " + airlineCode);
            }
            if (!flightNumber.matches("[A-Z0-9]{2,8}")) {
                throw new ApiException(400, "INVALID_FLIGHT_NUMBER", "航班号格式不正确");
            }
            LegKey key = new LegKey(airlineCode, flightNumber);
            if (!seen.add(airlineCode + ":" + flightNumber)) {
                throw new ApiException(400, "INVALID_ITINERARY", "行程中包含重复航段");
            }
            legs.add(key);
        }
        return legs;
    }

    private void validateItinerary(List<FlightView> legs) {
        Set<String> visitedAirports = new HashSet<>();
        visitedAirports.add(legs.get(0).origin().code());
        for (int i = 0; i < legs.size(); i++) {
            FlightView leg = legs.get(i);
            if (!visitedAirports.add(leg.destination().code())) {
                throw new ApiException(400, "INVALID_ITINERARY", "行程不能重复经过同一机场或返回出发地");
            }
            if (i == 0) {
                continue;
            }
            FlightView previous = legs.get(i - 1);
            if (!previous.destination().code().equals(leg.origin().code())) {
                throw new ApiException(400, "INVALID_ITINERARY",
                        "航段不连续：上一段到达 " + previous.destination().code()
                                + "，下一段从 " + leg.origin().code() + " 出发");
            }
            int required = previous.destination().connectionMinutes();
            long layover = Duration.between(previous.arrivalAt(), leg.departureAt()).toMinutes();
            if (layover < required) {
                throw new ApiException(400, "INVALID_ITINERARY",
                        "中转时间不足：在 " + previous.destination().city() + "（" + previous.destination().code()
                                + "）至少需要 " + required + " 分钟，实际为 " + Math.max(layover, 0) + " 分钟");
            }
        }
    }

    private JsonObject seatDetails(FlightView leg, SeatPreference preference) {
        return new JsonObject()
                .put("airlineCode", leg.airlineCode())
                .put("flightNumber", leg.flightNumber())
                .put("seatPreference", preference.name())
                .put("available", leg.seats().toJson());
    }

    private String generateBookingRef(LocalDate date, Set<String> involvedAirlines) {
        for (int attempt = 0; attempt < 10; attempt++) {
            StringBuilder suffix = new StringBuilder(6);
            for (int i = 0; i < 6; i++) {
                suffix.append(REF_ALPHABET.charAt(random.nextInt(REF_ALPHABET.length())));
            }
            String ref = "BK" + date.format(REF_DATE) + "-" + suffix;
            boolean exists = false;
            for (String code : involvedAirlines) {
                try {
                    if (!cluster.find(code).findReservations(ref).isEmpty()) {
                        exists = true;
                        break;
                    }
                } catch (AirlineCallException e) {
                    throw new ApiException(502, "AIRLINE_UNAVAILABLE",
                            "航空公司服务暂时不可用，无法完成预订，请稍后重试", null, e);
                }
            }
            if (!exists) {
                return ref;
            }
        }
        throw new ApiException(500, "BOOKING_REF_FAILED", "无法生成唯一预订编号，请重试");
    }

    private void compensate(String bookingRef, List<ReservationView> reserved) {
        for (int i = reserved.size() - 1; i >= 0; i--) {
            ReservationView reservation = reserved.get(i);
            try {
                cluster.find(reservation.airlineCode()).cancel(reservation.id());
                LOG.info(() -> "Compensated reservation " + reservation.id() + " for failed booking " + bookingRef);
            } catch (RuntimeException e) {
                LOG.log(Level.SEVERE, "Compensation failed for booking " + bookingRef
                        + " reservation " + reservation.id() + " (" + reservation.airlineCode() + ")", e);
            }
        }
    }

    private ApiException mapReserveError(AirlineCallException e, FlightView leg) {
        if (e.unavailable()) {
            return new ApiException(502, "AIRLINE_UNAVAILABLE",
                    "航班 " + leg.flightNumber() + " 所属航空公司服务暂时不可用，预订未完成，已释放其他航段座位",
                    null, e);
        }
        int status = e.httpStatus();
        if (status == 409) {
            return new ApiException(409, e.code(),
                    e.getMessage() + "。预订未完成，已释放其他航段座位", e.details(), e);
        }
        if (status == 400 || status == 404) {
            return new ApiException(status, e.code(), e.getMessage(), e.details(), e);
        }
        return new ApiException(502, e.code(),
                "航班 " + leg.flightNumber() + " 预订失败：" + e.getMessage() + "，已释放其他航段座位",
                e.details(), e);
    }

    // ------------------------------------------------------- lookup and cancel

    public JsonObject getBooking(String refRaw, String passportRaw) {
        String bookingRef = Validation.validateBookingRef(refRaw);
        String passport = requirePassportForLookup(passportRaw);
        List<ReservationView> reservations = loadAndVerify(bookingRef, passport);
        return ReceiptBuilder.build(bookingRef, reservations, null);
    }

    public JsonObject cancelBooking(String refRaw, JsonObject body) {
        String bookingRef = Validation.validateBookingRef(refRaw);
        String passport = requirePassportForLookup(body.getString("passportNumber"));
        List<ReservationView> reservations = loadAndVerify(bookingRef, passport);

        List<ReservationView> updated = new ArrayList<>(reservations.size());
        for (ReservationView reservation : reservations) {
            if (reservation.status() == ReservationStatus.CONFIRMED) {
                try {
                    updated.add(cluster.find(reservation.airlineCode()).cancel(reservation.id()));
                } catch (AirlineCallException e) {
                    throw new ApiException(502, "CANCEL_INCOMPLETE",
                            "取消预订时航段 " + reservation.flightNumber() + " 处理失败，请重新查询订单状态",
                            null, e);
                }
            } else {
                updated.add(reservation);
            }
        }
        return ReceiptBuilder.build(bookingRef, updated, null);
    }

    private String requirePassportForLookup(String raw) {
        String passport = Validation.normalizePassport(raw);
        if (passport.isEmpty()) {
            throw new ApiException(400, "MISSING_PASSPORT", "请输入预订时使用的证件号码");
        }
        if (!passport.matches("[A-Z0-9]{5,20}")) {
            throw new ApiException(400, "INVALID_PASSPORT", "证件号码格式不正确（5-20 位字母或数字）");
        }
        return passport;
    }

    private List<ReservationView> loadAndVerify(String bookingRef, String passport) {
        List<ReservationView> all = new ArrayList<>();
        for (AirlineGateway gateway : cluster.gateways()) {
            try {
                all.addAll(gateway.findReservations(bookingRef));
            } catch (AirlineCallException e) {
                throw new ApiException(502, "AIRLINES_UNAVAILABLE",
                        "部分航空公司服务暂不可用，暂时无法查询完整预订，请稍后重试", null, e);
            }
        }
        if (all.isEmpty()) {
            throw bookingNotFound();
        }
        boolean passportMatches = all.stream()
                .flatMap(r -> r.passengers().stream())
                .anyMatch(p -> p.passportNumber().equalsIgnoreCase(passport));
        if (!passportMatches) {
            // Same response as an unknown reference to avoid leaking which booking references exist.
            throw bookingNotFound();
        }
        return all;
    }

    private ApiException bookingNotFound() {
        return new ApiException(404, "BOOKING_NOT_FOUND", "未找到该预订，或证件号码不匹配");
    }
}
