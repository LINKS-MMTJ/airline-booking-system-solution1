package com.airline.airline;

import com.airline.common.ApiException;
import com.airline.common.DataAccessException;
import com.airline.common.json.JsonObject;
import com.airline.model.AirlineInfo;
import com.airline.model.Airport;
import com.airline.model.FlightView;
import com.airline.model.PassengerInput;
import com.airline.model.PassengerSeat;
import com.airline.model.ReservationStatus;
import com.airline.model.ReservationView;
import com.airline.model.SeatAssignment;
import com.airline.model.SeatAvailability;
import com.airline.model.SeatPreference;

import java.math.BigDecimal;
import java.sql.Connection;
import java.sql.Date;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.sql.Time;
import java.time.Duration;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;

/**
 * JDBC data-access layer for one airline database. All SQL lives here so the rest of the airline
 * server is independent of the concrete database product.
 */
public final class AirlineRepository {
    private static final String SEAT_LETTERS = "ABCDEF";
    private static final DateTimeFormatter ID_DATE = DateTimeFormatter.BASIC_ISO_DATE;

    private final AirlineDatabase database;
    private final AirlineConfig config;
    private final Object instanceLock = new Object();
    private final Object writeLock = new Object();

    public AirlineRepository(AirlineDatabase database, AirlineConfig config) {
        this.database = database;
        this.config = config;
    }

    // ------------------------------------------------------------- catalogue

    public AirlineInfo getAirlineInfo() {
        String sql = "SELECT code, name, own_discount FROM airline WHERE code = ?";
        try (Connection conn = database.getConnection()) {
            String code;
            String name;
            BigDecimal discount;
            try (PreparedStatement ps = conn.prepareStatement(sql)) {
                ps.setString(1, config.code());
                try (ResultSet rs = ps.executeQuery()) {
                    if (!rs.next()) {
                        throw new DataAccessException("Airline row is missing: " + config.code(), null);
                    }
                    code = rs.getString("code");
                    name = rs.getString("name");
                    discount = rs.getBigDecimal("own_discount");
                }
            }
            List<Airport> airports = new ArrayList<>();
            try (PreparedStatement ps = conn.prepareStatement(
                    "SELECT code, name, city, country, connection_time_min FROM airport ORDER BY city, code");
                 ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    airports.add(readAirport(rs, "code", "name", "city", "country", "connection_time_min"));
                }
            }
            return new AirlineInfo(code, name, discount, airports);
        } catch (SQLException e) {
            throw new DataAccessException("无法读取航空公司信息", e);
        }
    }

    // ---------------------------------------------------------------- flights

    /**
     * Returns all daily flights for the given date with live seat availability. Flight instances
     * and their seat maps are created lazily on the first request for a date.
     */
    public List<FlightView> getFlights(LocalDate date) {
        ensureInstances(date);
        String sql = """
                SELECT f.airline_code, al.name AS airline_name, al.own_discount,
                       f.flight_number, fi.id AS instance_id, fi.flight_date,
                       f.departure_time, f.arrival_time, f.fare,
                       ap.name AS airplane_name, ap.type AS airplane_type,
                       o.code AS o_code, o.name AS o_name, o.city AS o_city,
                       o.country AS o_country, o.connection_time_min AS o_conn,
                       d.code AS d_code, d.name AS d_name, d.city AS d_city,
                       d.country AS d_country, d.connection_time_min AS d_conn,
                       (SELECT COUNT(*) FROM flight_seat fs
                         WHERE fs.instance_id = fi.id AND fs.is_empty = TRUE) AS avail_total,
                       (SELECT COUNT(*) FROM flight_seat fs
                         WHERE fs.instance_id = fi.id AND fs.is_empty = TRUE AND fs.seat_type = 'WINDOW') AS avail_window,
                       (SELECT COUNT(*) FROM flight_seat fs
                         WHERE fs.instance_id = fi.id AND fs.is_empty = TRUE AND fs.seat_type = 'AISLE') AS avail_aisle,
                       (SELECT COUNT(*) FROM flight_seat fs
                         WHERE fs.instance_id = fi.id AND fs.is_empty = TRUE AND fs.seat_type = 'MIDDLE') AS avail_middle
                FROM flight_instance fi
                JOIN flight f ON f.airline_code = fi.airline_code AND f.flight_number = fi.flight_number
                JOIN airline al ON al.code = f.airline_code
                JOIN airplane ap ON ap.id = f.airplane_id
                JOIN airport o ON o.code = f.origin_code
                JOIN airport d ON d.code = f.destination_code
                WHERE fi.airline_code = ? AND fi.flight_date = ?
                ORDER BY f.departure_time, f.flight_number
                """;
        try (Connection conn = database.getConnection();
             PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setString(1, config.code());
            ps.setDate(2, Date.valueOf(date));
            List<FlightView> result = new ArrayList<>();
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    LocalDate flightDate = rs.getDate("flight_date").toLocalDate();
                    LocalTime depTime = rs.getTime("departure_time").toLocalTime();
                    LocalTime arrTime = rs.getTime("arrival_time").toLocalTime();
                    LocalDateTime departureAt = LocalDateTime.of(flightDate, depTime);
                    LocalDateTime arrivalAt = LocalDateTime.of(flightDate, arrTime);
                    if (!arrivalAt.isAfter(departureAt)) {
                        arrivalAt = arrivalAt.plusDays(1);
                    }
                    Airport origin = readAirport(rs, "o_code", "o_name", "o_city", "o_country", "o_conn");
                    Airport destination = readAirport(rs, "d_code", "d_name", "d_city", "d_country", "d_conn");
                    SeatAvailability seats = new SeatAvailability(
                            rs.getInt("avail_total"),
                            rs.getInt("avail_window"),
                            rs.getInt("avail_aisle"),
                            rs.getInt("avail_middle"));
                    result.add(new FlightView(
                            rs.getString("airline_code"),
                            rs.getString("airline_name"),
                            rs.getBigDecimal("own_discount"),
                            rs.getString("flight_number"),
                            rs.getString("instance_id"),
                            flightDate,
                            origin,
                            destination,
                            departureAt,
                            arrivalAt,
                            (int) Duration.between(departureAt, arrivalAt).toMinutes(),
                            rs.getBigDecimal("fare"),
                            rs.getString("airplane_name"),
                            rs.getString("airplane_type"),
                            seats));
                }
            }
            return result;
        } catch (SQLException e) {
            throw new DataAccessException("无法查询航班", e);
        }
    }

    private void ensureInstances(LocalDate date) {
        synchronized (instanceLock) {
            try (Connection conn = database.getConnection()) {
                int existing;
                try (PreparedStatement ps = conn.prepareStatement(
                        "SELECT COUNT(*) FROM flight_instance WHERE airline_code = ? AND flight_date = ?")) {
                    ps.setString(1, config.code());
                    ps.setDate(2, Date.valueOf(date));
                    try (ResultSet rs = ps.executeQuery()) {
                        rs.next();
                        existing = rs.getInt(1);
                    }
                }
                List<FlightRow> flights = loadFlightRows(conn);
                if (existing >= flights.size()) {
                    return;
                }

                boolean previousAutoCommit = conn.getAutoCommit();
                conn.setAutoCommit(false);
                try {
                    try (PreparedStatement findInstance = conn.prepareStatement(
                            "SELECT id FROM flight_instance WHERE airline_code = ? AND flight_number = ? AND flight_date = ?");
                         PreparedStatement insertInstance = conn.prepareStatement(
                                 "INSERT INTO flight_instance(id, airline_code, flight_number, flight_date, status) "
                                         + "VALUES (?, ?, ?, ?, 'SCHEDULED')");
                         PreparedStatement insertSeat = conn.prepareStatement(
                                 "INSERT INTO flight_seat(instance_id, row_no, seat_letter, seat_type, is_empty) "
                                         + "VALUES (?, ?, ?, ?, TRUE)")) {
                        for (FlightRow flight : flights) {
                            findInstance.setString(1, config.code());
                            findInstance.setString(2, flight.flightNumber);
                            findInstance.setDate(3, Date.valueOf(date));
                            try (ResultSet rs = findInstance.executeQuery()) {
                                if (rs.next()) {
                                    continue;
                                }
                            }
                            String instanceId = instanceId(flight.flightNumber, date);
                            insertInstance.setString(1, instanceId);
                            insertInstance.setString(2, config.code());
                            insertInstance.setString(3, flight.flightNumber);
                            insertInstance.setDate(4, Date.valueOf(date));
                            insertInstance.executeUpdate();

                            for (int row = 1; row <= flight.seatRows; row++) {
                                for (int col = 0; col < SEAT_LETTERS.length(); col++) {
                                    String letter = String.valueOf(SEAT_LETTERS.charAt(col));
                                    insertSeat.setString(1, instanceId);
                                    insertSeat.setInt(2, row);
                                    insertSeat.setString(3, letter);
                                    insertSeat.setString(4, seatTypeForColumn(col).name());
                                    insertSeat.addBatch();
                                }
                            }
                        }
                        insertSeat.executeBatch();
                    }
                    conn.commit();
                } catch (SQLException e) {
                    conn.rollback();
                    throw e;
                } finally {
                    conn.setAutoCommit(previousAutoCommit);
                }
            } catch (SQLException e) {
                throw new DataAccessException("无法初始化航班实例", e);
            }
        }
    }

    private String instanceId(String flightNumber, LocalDate date) {
        return config.code() + "-" + flightNumber + "-" + date.format(ID_DATE);
    }

    /** 3-3 cabin layout: A/F window, C/D aisle, B/E middle. */
    private static SeatPreference seatTypeForColumn(int columnIndex) {
        return switch (columnIndex) {
            case 0, 5 -> SeatPreference.WINDOW;
            case 2, 3 -> SeatPreference.AISLE;
            default -> SeatPreference.MIDDLE;
        };
    }

    private List<FlightRow> loadFlightRows(Connection conn) throws SQLException {
        String sql = """
                SELECT f.flight_number, ap.seat_rows
                FROM flight f JOIN airplane ap ON ap.id = f.airplane_id
                WHERE f.airline_code = ? ORDER BY f.flight_number
                """;
        try (PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setString(1, config.code());
            List<FlightRow> rows = new ArrayList<>();
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    rows.add(new FlightRow(rs.getString("flight_number"), rs.getInt("seat_rows")));
                }
            }
            return rows;
        }
    }

    private record FlightRow(String flightNumber, int seatRows) {
    }

    // ----------------------------------------------------------- reservations

    /**
     * Atomically allocates seats and creates a reservation for one flight instance.
     * {@link #writeLock} serialises seat mutations inside this airline server; the JDBC
     * transaction guarantees that a failure leaves no partial reservation behind.
     */
    public ReservationView createReservation(String bookingRef, LocalDate date, String flightNumber,
                                             SeatPreference preference, List<PassengerInput> passengers) {
        synchronized (writeLock) {
            ensureInstances(date);
            try (Connection conn = database.getConnection()) {
                boolean previousAutoCommit = conn.getAutoCommit();
                conn.setAutoCommit(false);
                try {
                    ReservationView view = createReservationTx(conn, bookingRef, date, flightNumber, preference, passengers);
                    conn.commit();
                    return view;
                } catch (SQLException | RuntimeException e) {
                    try {
                        conn.rollback();
                    } catch (SQLException rollbackError) {
                        e.addSuppressed(rollbackError);
                    }
                    if (e instanceof ApiException api) {
                        throw api;
                    }
                    if (e instanceof DataAccessException data) {
                        throw data;
                    }
                    throw new DataAccessException("预订写入失败: " + e.getMessage(), e);
                } finally {
                    conn.setAutoCommit(previousAutoCommit);
                }
            } catch (SQLException e) {
                throw new DataAccessException("无法创建预订", e);
            }
        }
    }

    private ReservationView createReservationTx(Connection conn, String bookingRef, LocalDate date,
                                                String flightNumber, SeatPreference preference,
                                                List<PassengerInput> passengers) throws SQLException {
        FlightInstanceRow flight = loadInstanceRow(conn, flightNumber, date);
        if (flight == null) {
            throw new ApiException(404, "FLIGHT_NOT_FOUND", "航班 " + flightNumber + " 在 " + date + " 不存在");
        }
        try (PreparedStatement ps = conn.prepareStatement(
                "SELECT 1 FROM reservation WHERE booking_ref = ? AND instance_id = ?")) {
            ps.setString(1, bookingRef);
            ps.setString(2, flight.instanceId);
            try (ResultSet rs = ps.executeQuery()) {
                if (rs.next()) {
                    throw new ApiException(409, "DUPLICATE_BOOKING", "预订 " + bookingRef + " 已包含航班 " + flightNumber);
                }
            }
        }

        SeatAvailability availability = loadAvailability(conn, flight.instanceId);
        int needed = passengers.size();
        if (availability.total() < needed) {
            throw new ApiException(409, "SEAT_UNAVAILABLE",
                    "航班 " + flightNumber + " 余票不足：剩余 " + availability.total() + " 张，需要 " + needed + " 张",
                    availabilityDetails(airlineCode(), flightNumber, preference, availability));
        }
        if (availability.count(preference) < needed) {
            throw new ApiException(409, "SEAT_UNAVAILABLE",
                    "航班 " + flightNumber + " 的" + preference.label() + "座位不足：剩余 "
                            + availability.count(preference) + " 个，需要 " + needed + " 个",
                    availabilityDetails(airlineCode(), flightNumber, preference, availability));
        }

        List<AllocatedSeat> seats = findEmptySeats(conn, flight.instanceId, preference, needed);
        if (seats.size() < needed) {
            // Defensive check; the availability count above already guarantees enough seats.
            throw new ApiException(409, "SEAT_UNAVAILABLE", "航班 " + flightNumber + " 座位分配失败",
                    availabilityDetails(airlineCode(), flightNumber, preference, availability));
        }

        OffsetDateTime now = OffsetDateTime.now(ZoneOffset.UTC).truncatedTo(ChronoUnit.MILLIS);
        long reservationId;
        try (PreparedStatement ps = conn.prepareStatement(
                "INSERT INTO reservation(booking_ref, airline_code, instance_id, seat_preference, status, created_at) "
                        + "VALUES (?, ?, ?, ?, 'CONFIRMED', ?)", Statement.RETURN_GENERATED_KEYS)) {
            ps.setString(1, bookingRef);
            ps.setString(2, airlineCode());
            ps.setString(3, flight.instanceId);
            ps.setString(4, preference.name());
            ps.setObject(5, now);
            ps.executeUpdate();
            try (ResultSet keys = ps.getGeneratedKeys()) {
                if (!keys.next()) {
                    throw new SQLException("No generated reservation id");
                }
                reservationId = keys.getLong(1);
            }
        }

        List<PassengerSeat> passengerSeats = new ArrayList<>(needed);
        try (PreparedStatement insertPassenger = conn.prepareStatement(
                "INSERT INTO booking_passenger(reservation_id, passenger_name, passport_no, row_no, seat_letter, seat_type) "
                        + "VALUES (?, ?, ?, ?, ?, ?)");
             PreparedStatement occupySeat = conn.prepareStatement(
                     "UPDATE flight_seat SET is_empty = FALSE, reservation_id = ? "
                             + "WHERE instance_id = ? AND row_no = ? AND seat_letter = ? AND is_empty = TRUE")) {
            for (int i = 0; i < needed; i++) {
                PassengerInput passenger = passengers.get(i);
                AllocatedSeat seat = seats.get(i);
                insertPassenger.setLong(1, reservationId);
                insertPassenger.setString(2, passenger.name());
                insertPassenger.setString(3, passenger.passportNumber());
                insertPassenger.setInt(4, seat.row);
                insertPassenger.setString(5, seat.letter);
                insertPassenger.setString(6, seat.type.name());
                insertPassenger.executeUpdate();

                occupySeat.setLong(1, reservationId);
                occupySeat.setString(2, flight.instanceId);
                occupySeat.setInt(3, seat.row);
                occupySeat.setString(4, seat.letter);
                int updated = occupySeat.executeUpdate();
                if (updated != 1) {
                    throw new SQLException("Seat was already occupied: " + seat.label());
                }
                passengerSeats.add(new PassengerSeat(
                        passenger.name(),
                        passenger.passportNumber(),
                        SeatAssignment.of(seat.row, seat.letter, seat.type)));
            }
        }

        return new ReservationView(
                reservationId,
                bookingRef,
                ReservationStatus.CONFIRMED,
                config.code(),
                flight.airlineName,
                flight.ownDiscount,
                flight.flightNumber,
                flight.instanceId,
                flight.date,
                flight.origin,
                flight.destination,
                flight.departureAt,
                flight.arrivalAt,
                flight.fare,
                preference,
                passengerSeats,
                now.toInstant().toString(),
                null);
    }

    public List<ReservationView> findReservations(String bookingRef) {
        String idSql = "SELECT id FROM reservation WHERE booking_ref = ? AND airline_code = ? ORDER BY id";
        try (Connection conn = database.getConnection();
             PreparedStatement ps = conn.prepareStatement(idSql)) {
            ps.setString(1, bookingRef);
            ps.setString(2, config.code());
            List<Long> ids = new ArrayList<>();
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    ids.add(rs.getLong(1));
                }
            }
            List<ReservationView> result = new ArrayList<>(ids.size());
            for (Long id : ids) {
                ReservationView view = loadReservation(conn, id);
                if (view != null) {
                    result.add(view);
                }
            }
            return result;
        } catch (SQLException e) {
            throw new DataAccessException("无法查询预订", e);
        }
    }

    public ReservationView getReservation(long id) {
        try (Connection conn = database.getConnection()) {
            ReservationView view = loadReservation(conn, id);
            if (view == null) {
                throw new ApiException(404, "RESERVATION_NOT_FOUND", "未找到预订记录");
            }
            return view;
        } catch (SQLException e) {
            throw new DataAccessException("无法查询预订", e);
        }
    }

    /**
     * Cancels a reservation and releases all of its seats. Cancelling an already cancelled
     * reservation is idempotent and returns the existing cancelled view.
     */
    public ReservationView cancelReservation(long id) {
        synchronized (writeLock) {
            try (Connection conn = database.getConnection()) {
                boolean previousAutoCommit = conn.getAutoCommit();
                conn.setAutoCommit(false);
                try {
                    ReservationView existing = loadReservation(conn, id);
                    if (existing == null) {
                        throw new ApiException(404, "RESERVATION_NOT_FOUND", "未找到预订记录");
                    }
                    if (existing.status() == ReservationStatus.CANCELLED) {
                        conn.commit();
                        return existing;
                    }
                    OffsetDateTime now = OffsetDateTime.now(ZoneOffset.UTC).truncatedTo(ChronoUnit.MILLIS);
                    try (PreparedStatement release = conn.prepareStatement(
                            "UPDATE flight_seat SET is_empty = TRUE, reservation_id = NULL WHERE reservation_id = ?");
                         PreparedStatement cancel = conn.prepareStatement(
                                 "UPDATE reservation SET status = 'CANCELLED', cancelled_at = ? WHERE id = ?")) {
                        release.setLong(1, id);
                        release.executeUpdate();
                        cancel.setObject(1, now);
                        cancel.setLong(2, id);
                        cancel.executeUpdate();
                    }
                    ReservationView updated = loadReservation(conn, id);
                    conn.commit();
                    return updated;
                } catch (SQLException | RuntimeException e) {
                    try {
                        conn.rollback();
                    } catch (SQLException rollbackError) {
                        e.addSuppressed(rollbackError);
                    }
                    if (e instanceof ApiException api) {
                        throw api;
                    }
                    if (e instanceof DataAccessException data) {
                        throw data;
                    }
                    throw new DataAccessException("取消预订失败: " + e.getMessage(), e);
                } finally {
                    conn.setAutoCommit(previousAutoCommit);
                }
            } catch (SQLException e) {
                throw new DataAccessException("无法取消预订", e);
            }
        }
    }

    // -------------------------------------------------------------- DB helpers

    private String airlineCode() {
        return config.code();
    }

    private JsonObject availabilityDetails(String airlineCode, String flightNumber,
                                           SeatPreference preference, SeatAvailability availability) {
        return new JsonObject()
                .put("airlineCode", airlineCode)
                .put("flightNumber", flightNumber)
                .put("seatPreference", preference.name())
                .put("available", availability.toJson());
    }

    private SeatAvailability loadAvailability(Connection conn, String instanceId) throws SQLException {
        String sql = """
                SELECT COUNT(*) AS total,
                       COALESCE(SUM(CASE WHEN seat_type = 'WINDOW' THEN 1 ELSE 0 END), 0) AS win,
                       COALESCE(SUM(CASE WHEN seat_type = 'AISLE' THEN 1 ELSE 0 END), 0) AS aisle,
                       COALESCE(SUM(CASE WHEN seat_type = 'MIDDLE' THEN 1 ELSE 0 END), 0) AS mid
                FROM flight_seat WHERE instance_id = ? AND is_empty = TRUE
                """;
        try (PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setString(1, instanceId);
            try (ResultSet rs = ps.executeQuery()) {
                rs.next();
                return new SeatAvailability(rs.getInt("total"), rs.getInt("win"), rs.getInt("aisle"), rs.getInt("mid"));
            }
        }
    }

    private List<AllocatedSeat> findEmptySeats(Connection conn, String instanceId,
                                               SeatPreference preference, int limit) throws SQLException {
        String sql = """
                SELECT row_no, seat_letter FROM flight_seat
                WHERE instance_id = ? AND is_empty = TRUE AND seat_type = ?
                ORDER BY row_no, seat_letter
                """;
        List<AllocatedSeat> seats = new ArrayList<>();
        try (PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setString(1, instanceId);
            ps.setString(2, preference.name());
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next() && seats.size() < limit) {
                    seats.add(new AllocatedSeat(rs.getInt("row_no"), rs.getString("seat_letter"), preference));
                }
            }
        }
        return seats;
    }

    private record AllocatedSeat(int row, String letter, SeatPreference type) {
        String label() {
            return row + letter;
        }
    }

    private ReservationView loadReservation(Connection conn, long id) throws SQLException {
        String sql = """
                SELECT r.id, r.booking_ref, r.status AS reservation_status, r.seat_preference,
                       r.created_at, r.cancelled_at,
                       r.airline_code, al.name AS airline_name, al.own_discount,
                       fi.id AS instance_id, fi.flight_date, fi.flight_number,
                       f.fare, f.departure_time, f.arrival_time,
                       o.code AS o_code, o.name AS o_name, o.city AS o_city,
                       o.country AS o_country, o.connection_time_min AS o_conn,
                       d.code AS d_code, d.name AS d_name, d.city AS d_city,
                       d.country AS d_country, d.connection_time_min AS d_conn
                FROM reservation r
                JOIN airline al ON al.code = r.airline_code
                JOIN flight_instance fi ON fi.id = r.instance_id
                JOIN flight f ON f.airline_code = fi.airline_code AND f.flight_number = fi.flight_number
                JOIN airport o ON o.code = f.origin_code
                JOIN airport d ON d.code = f.destination_code
                WHERE r.id = ?
                """;
        try (PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setLong(1, id);
            try (ResultSet rs = ps.executeQuery()) {
                if (!rs.next()) {
                    return null;
                }
                LocalDate flightDate = rs.getDate("flight_date").toLocalDate();
                LocalTime depTime = rs.getTime("departure_time").toLocalTime();
                LocalTime arrTime = rs.getTime("arrival_time").toLocalTime();
                LocalDateTime departureAt = LocalDateTime.of(flightDate, depTime);
                LocalDateTime arrivalAt = LocalDateTime.of(flightDate, arrTime);
                if (!arrivalAt.isAfter(departureAt)) {
                    arrivalAt = arrivalAt.plusDays(1);
                }
                Airport origin = readAirport(rs, "o_code", "o_name", "o_city", "o_country", "o_conn");
                Airport destination = readAirport(rs, "d_code", "d_name", "d_city", "d_country", "d_conn");
                OffsetDateTime createdAt = rs.getObject("created_at", OffsetDateTime.class);
                OffsetDateTime cancelledAt = rs.getObject("cancelled_at", OffsetDateTime.class);

                List<PassengerSeat> passengers = new ArrayList<>();
                try (PreparedStatement pps = conn.prepareStatement(
                        "SELECT passenger_name, passport_no, row_no, seat_letter, seat_type "
                                + "FROM booking_passenger WHERE reservation_id = ? ORDER BY id")) {
                    pps.setLong(1, id);
                    try (ResultSet prs = pps.executeQuery()) {
                        while (prs.next()) {
                            SeatPreference type = SeatPreference.valueOf(prs.getString("seat_type"));
                            int row = prs.getInt("row_no");
                            String letter = prs.getString("seat_letter");
                            passengers.add(new PassengerSeat(
                                    prs.getString("passenger_name"),
                                    prs.getString("passport_no"),
                                    SeatAssignment.of(row, letter, type)));
                        }
                    }
                }
                return new ReservationView(
                        rs.getLong("id"),
                        rs.getString("booking_ref"),
                        ReservationStatus.valueOf(rs.getString("reservation_status")),
                        rs.getString("airline_code"),
                        rs.getString("airline_name"),
                        rs.getBigDecimal("own_discount"),
                        rs.getString("flight_number"),
                        rs.getString("instance_id"),
                        flightDate,
                        origin,
                        destination,
                        departureAt,
                        arrivalAt,
                        rs.getBigDecimal("fare"),
                        SeatPreference.valueOf(rs.getString("seat_preference")),
                        passengers,
                        createdAt == null ? null : createdAt.toInstant().toString(),
                        cancelledAt == null ? null : cancelledAt.toInstant().toString());
            }
        }
    }

    private FlightInstanceRow loadInstanceRow(Connection conn, String flightNumber, LocalDate date) throws SQLException {
        FlightView flight = null;
        String sql = """
                SELECT f.airline_code, al.name AS airline_name, al.own_discount,
                       f.flight_number, fi.id AS instance_id, fi.flight_date,
                       f.departure_time, f.arrival_time, f.fare,
                       ap.name AS airplane_name, ap.type AS airplane_type,
                       o.code AS o_code, o.name AS o_name, o.city AS o_city,
                       o.country AS o_country, o.connection_time_min AS o_conn,
                       d.code AS d_code, d.name AS d_name, d.city AS d_city,
                       d.country AS d_country, d.connection_time_min AS d_conn
                FROM flight_instance fi
                JOIN flight f ON f.airline_code = fi.airline_code AND f.flight_number = fi.flight_number
                JOIN airline al ON al.code = f.airline_code
                JOIN airplane ap ON ap.id = f.airplane_id
                JOIN airport o ON o.code = f.origin_code
                JOIN airport d ON d.code = f.destination_code
                WHERE fi.airline_code = ? AND fi.flight_number = ? AND fi.flight_date = ?
                """;
        try (PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setString(1, config.code());
            ps.setString(2, flightNumber);
            ps.setDate(3, Date.valueOf(date));
            try (ResultSet rs = ps.executeQuery()) {
                if (!rs.next()) {
                    return null;
                }
                LocalDate flightDate = rs.getDate("flight_date").toLocalDate();
                LocalDateTime departureAt = LocalDateTime.of(flightDate, rs.getTime("departure_time").toLocalTime());
                LocalDateTime arrivalAt = LocalDateTime.of(flightDate, rs.getTime("arrival_time").toLocalTime());
                if (!arrivalAt.isAfter(departureAt)) {
                    arrivalAt = arrivalAt.plusDays(1);
                }
                flight = new FlightView(
                        rs.getString("airline_code"),
                        rs.getString("airline_name"),
                        rs.getBigDecimal("own_discount"),
                        rs.getString("flight_number"),
                        rs.getString("instance_id"),
                        flightDate,
                        readAirport(rs, "o_code", "o_name", "o_city", "o_country", "o_conn"),
                        readAirport(rs, "d_code", "d_name", "d_city", "d_country", "d_conn"),
                        departureAt,
                        arrivalAt,
                        (int) Duration.between(departureAt, arrivalAt).toMinutes(),
                        rs.getBigDecimal("fare"),
                        rs.getString("airplane_name"),
                        rs.getString("airplane_type"),
                        null);
            }
        }
        if (flight == null) {
            return null;
        }
        return new FlightInstanceRow(
                flight.airlineCode(), flight.airlineName(), flight.ownDiscount(), flight.flightNumber(),
                flight.instanceId(), flight.date(), flight.origin(), flight.destination(),
                flight.departureAt(), flight.arrivalAt(), flight.fare());
    }

    private record FlightInstanceRow(String airlineCode, String airlineName, BigDecimal ownDiscount,
                                     String flightNumber, String instanceId, LocalDate date,
                                     Airport origin, Airport destination,
                                     LocalDateTime departureAt, LocalDateTime arrivalAt, BigDecimal fare) {
    }

    private static Airport readAirport(ResultSet rs, String codeCol, String nameCol, String cityCol,
                                       String countryCol, String connCol) throws SQLException {
        return new Airport(
                rs.getString(codeCol),
                rs.getString(nameCol),
                rs.getString(cityCol),
                rs.getString(countryCol),
                rs.getInt(connCol));
    }
}
