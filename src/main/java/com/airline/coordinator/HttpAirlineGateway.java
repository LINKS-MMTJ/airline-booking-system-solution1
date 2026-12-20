package com.airline.coordinator;

import com.airline.common.json.Json;
import com.airline.common.json.JsonArray;
import com.airline.common.json.JsonException;
import com.airline.common.json.JsonObject;
import com.airline.model.AirlineInfo;
import com.airline.model.FlightView;
import com.airline.model.ReservationView;

import java.io.IOException;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;

/** HTTP implementation of {@link AirlineGateway} using the JDK HttpClient. */
public final class HttpAirlineGateway implements AirlineGateway {
    private static final Duration REQUEST_TIMEOUT = Duration.ofSeconds(6);

    private final String code;
    private final String baseUrl;
    private final HttpClient client;

    public HttpAirlineGateway(String code, String baseUrl, HttpClient client) {
        this.code = code;
        this.baseUrl = baseUrl.endsWith("/") ? baseUrl.substring(0, baseUrl.length() - 1) : baseUrl;
        this.client = client;
    }

    @Override
    public String code() {
        return code;
    }

    public String baseUrl() {
        return baseUrl;
    }

    @Override
    public AirlineInfo fetchInfo() {
        JsonObject body = send("GET", "/api/airline/info", null);
        try {
            return AirlineInfo.fromJson(body);
        } catch (JsonException | IllegalArgumentException e) {
            throw AirlineCallException.protocolError(code, e.getMessage());
        }
    }

    @Override
    public List<FlightView> fetchFlights(LocalDate date) {
        JsonObject body = send("GET", "/api/airline/flights?date=" + date, null);
        try {
            JsonArray array = body.requireArray("flights");
            List<FlightView> flights = new ArrayList<>(array.size());
            for (int i = 0; i < array.size(); i++) {
                flights.add(FlightView.fromJson(array.getObject(i)));
            }
            return flights;
        } catch (JsonException | IllegalArgumentException e) {
            throw AirlineCallException.protocolError(code, e.getMessage());
        }
    }

    @Override
    public ReservationView reserve(JsonObject request) {
        JsonObject body = send("POST", "/api/airline/reservations", request);
        try {
            return ReservationView.fromJson(body);
        } catch (JsonException | IllegalArgumentException e) {
            throw AirlineCallException.protocolError(code, e.getMessage());
        }
    }

    @Override
    public List<ReservationView> findReservations(String bookingRef) {
        String encoded = URLEncoder.encode(bookingRef, StandardCharsets.UTF_8);
        JsonObject body = send("GET", "/api/airline/reservations?bookingRef=" + encoded, null);
        try {
            JsonArray array = body.requireArray("reservations");
            List<ReservationView> reservations = new ArrayList<>(array.size());
            for (int i = 0; i < array.size(); i++) {
                reservations.add(ReservationView.fromJson(array.getObject(i)));
            }
            return reservations;
        } catch (JsonException | IllegalArgumentException e) {
            throw AirlineCallException.protocolError(code, e.getMessage());
        }
    }

    @Override
    public ReservationView cancel(long reservationId) {
        JsonObject body = send("POST", "/api/airline/reservations/" + reservationId + "/cancel", null);
        try {
            return ReservationView.fromJson(body);
        } catch (JsonException | IllegalArgumentException e) {
            throw AirlineCallException.protocolError(code, e.getMessage());
        }
    }

    private JsonObject send(String method, String path, JsonObject payload) {
        HttpRequest.Builder builder = HttpRequest.newBuilder(URI.create(baseUrl + path))
                .timeout(REQUEST_TIMEOUT)
                .header("Accept", "application/json");
        if (payload == null) {
            builder.method(method, HttpRequest.BodyPublishers.noBody());
        } else {
            builder.header("Content-Type", "application/json; charset=utf-8");
            builder.method(method, HttpRequest.BodyPublishers.ofString(Json.stringify(payload), StandardCharsets.UTF_8));
        }

        HttpResponse<String> response;
        try {
            response = client.send(builder.build(), HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw AirlineCallException.unavailable(code, e);
        } catch (IOException e) {
            throw AirlineCallException.unavailable(code, e);
        }

        JsonObject body;
        try {
            String raw = response.body();
            body = raw == null || raw.isBlank() ? new JsonObject() : Json.parseObject(raw);
        } catch (JsonException e) {
            if (response.statusCode() >= 200 && response.statusCode() < 300) {
                throw AirlineCallException.protocolError(code, "响应不是合法的 JSON");
            }
            throw new AirlineCallException("AIRLINE_HTTP_" + response.statusCode(),
                    "航空公司 " + code + " 服务返回 HTTP " + response.statusCode(),
                    response.statusCode(), false, null);
        }

        if (response.statusCode() >= 200 && response.statusCode() < 300) {
            return body;
        }
        JsonObject error = body.getObject("error");
        if (error == null) {
            throw new AirlineCallException("AIRLINE_HTTP_" + response.statusCode(),
                    "航空公司 " + code + " 服务返回 HTTP " + response.statusCode(),
                    response.statusCode(), false, null);
        }
        String errorCode = error.getString("code");
        String message = error.getString("message");
        JsonObject details = error.getObject("details");
        throw new AirlineCallException(
                errorCode == null ? "AIRLINE_ERROR" : errorCode,
                message == null ? "航空公司 " + code + " 请求失败" : message,
                response.statusCode(),
                false,
                details);
    }
}
