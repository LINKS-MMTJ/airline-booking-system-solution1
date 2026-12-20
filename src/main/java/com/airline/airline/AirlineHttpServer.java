package com.airline.airline;

import com.airline.common.ApiException;
import com.airline.common.DataAccessException;
import com.airline.common.HttpUtil;
import com.airline.common.json.JsonException;
import com.airline.common.json.JsonObject;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.logging.Level;
import java.util.logging.Logger;

/**
 * Internal HTTP API of an airline server. Only the coordinator is expected to call it.
 * Endpoints:
 *   GET  /api/airline/info
 *   GET  /api/airline/flights?date=YYYY-MM-DD
 *   POST /api/airline/reservations
 *   GET  /api/airline/reservations?bookingRef=...
 *   GET  /api/airline/reservations/{id}
 *   POST /api/airline/reservations/{id}/cancel
 *   POST /api/airline/reservations/{id}/release   (compensation used by the coordinator)
 *   GET  /api/airline/health
 */
public final class AirlineHttpServer {
    private static final Logger LOG = Logger.getLogger(AirlineHttpServer.class.getName());
    private static final String BASE = "/api/airline";

    private final AirlineService service;
    private final HttpServer server;
    private final ExecutorService executor;

    public AirlineHttpServer(AirlineService service, int port) {
        this.service = service;
        try {
            this.server = HttpServer.create(new InetSocketAddress(port), 64);
            this.executor = Executors.newFixedThreadPool(8, runnable -> {
                Thread thread = new Thread(runnable, "airline-" + service.config().code() + "-http");
                thread.setDaemon(true);
                return thread;
            });
            this.server.setExecutor(executor);
            this.server.createContext("/", this::handle);
        } catch (IOException e) {
            throw new IllegalStateException("无法启动航空公司服务器 " + service.config().code()
                    + " (端口 " + port + "): " + e.getMessage(), e);
        }
    }

    public void start() {
        server.start();
    }

    public int port() {
        return server.getAddress().getPort();
    }

    public void stop() {
        server.stop(0);
        executor.shutdownNow();
    }

    private void handle(HttpExchange exchange) {
        try {
            route(exchange);
        } catch (ApiException e) {
            HttpUtil.sendApiError(exchange, e);
        } catch (JsonException e) {
            HttpUtil.sendError(exchange, 400, "INVALID_REQUEST", "请求字段缺失或格式不正确: " + e.getMessage(), null);
        } catch (DataAccessException e) {
            LOG.log(Level.SEVERE, "Airline database error [" + service.config().code() + "]", e);
            HttpUtil.sendError(exchange, 500, "DATABASE_ERROR", "航空公司数据库操作失败，请稍后重试", null);
        } catch (Exception e) {
            LOG.log(Level.SEVERE, "Unhandled airline server error [" + service.config().code() + "]", e);
            HttpUtil.sendError(exchange, 500, "INTERNAL_ERROR", "航空公司服务器内部错误", null);
        }
    }

    private void route(HttpExchange exchange) {
        String path = exchange.getRequestURI().getPath();
        String method = exchange.getRequestMethod();
        Map<String, String> query = HttpUtil.queryParams(exchange.getRequestURI());

        if (path.equals(BASE + "/health")) {
            if (!requireMethod(exchange, method, "GET")) return;
            HttpUtil.sendJson(exchange, 200, new JsonObject()
                    .put("status", "UP")
                    .put("airline", service.config().code()));
            return;
        }
        if (path.equals(BASE + "/info")) {
            if (!requireMethod(exchange, method, "GET")) return;
            HttpUtil.sendJson(exchange, 200, service.info());
            return;
        }
        if (path.equals(BASE + "/flights")) {
            if (!requireMethod(exchange, method, "GET")) return;
            HttpUtil.sendJson(exchange, 200, service.flightsResponse(query.get("date")));
            return;
        }
        if (path.equals(BASE + "/reservations")) {
            if ("POST".equals(method)) {
                JsonObject body = HttpUtil.readJsonObject(exchange);
                HttpUtil.sendJson(exchange, 201, service.reserve(body).toJson());
                return;
            }
            if ("GET".equals(method)) {
                HttpUtil.sendJson(exchange, 200, service.findReservations(query.get("bookingRef")));
                return;
            }
            HttpUtil.methodNotAllowed(exchange, "GET, POST");
            return;
        }
        String reservationPrefix = BASE + "/reservations/";
        if (path.startsWith(reservationPrefix)) {
            String rest = path.substring(reservationPrefix.length());
            if (rest.endsWith("/cancel") || rest.endsWith("/release")) {
                if (!requireMethod(exchange, method, "POST")) return;
                String id = rest.substring(0, rest.lastIndexOf('/'));
                HttpUtil.sendJson(exchange, 200, service.cancelReservation(id).toJson());
                return;
            }
            if (!rest.isEmpty() && !rest.contains("/")) {
                if (!requireMethod(exchange, method, "GET")) return;
                HttpUtil.sendJson(exchange, 200, service.getReservation(rest).toJson());
                return;
            }
        }
        HttpUtil.sendError(exchange, 404, "NOT_FOUND", "接口不存在");
    }

    private static boolean requireMethod(HttpExchange exchange, String actual, String allowed) {
        if (allowed.equals(actual)) {
            return true;
        }
        HttpUtil.methodNotAllowed(exchange, allowed);
        return false;
    }
}
