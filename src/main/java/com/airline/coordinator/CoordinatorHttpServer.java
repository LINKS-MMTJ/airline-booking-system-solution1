package com.airline.coordinator;

import com.airline.common.ApiException;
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
 * Public web/API tier of the thin-client solution. It serves the Vue 3 browser client and
 * exposes only coarse-grained operations to it:
 *   GET  /api/meta
 *   GET  /api/trips?from=&to=&date=&passengers=&sort=&airlines=
 *   POST /api/bookings
 *   GET  /api/bookings/{bookingRef}?passport=...
 *   POST /api/bookings/{bookingRef}/cancel
 *   GET  /api/health
 * No pricing, connection-time, seat-availability or booking logic exists in the browser.
 */
public final class CoordinatorHttpServer {
    private static final Logger LOG = Logger.getLogger(CoordinatorHttpServer.class.getName());

    private final CatalogService catalogService;
    private final TripSearchService tripSearchService;
    private final BookingService bookingService;
    private final HttpServer server;
    private final ExecutorService executor;

    public CoordinatorHttpServer(int port, CatalogService catalogService,
                                 TripSearchService tripSearchService, BookingService bookingService) {
        this.catalogService = catalogService;
        this.tripSearchService = tripSearchService;
        this.bookingService = bookingService;
        try {
            this.server = HttpServer.create(new InetSocketAddress(port), 128);
            this.executor = Executors.newFixedThreadPool(16, runnable -> {
                Thread thread = new Thread(runnable, "coordinator-http");
                thread.setDaemon(true);
                return thread;
            });
            this.server.setExecutor(executor);
            this.server.createContext("/", this::handle);
        } catch (IOException e) {
            throw new IllegalStateException("无法启动协调服务器 (端口 " + port + "): " + e.getMessage(), e);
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
            String path = exchange.getRequestURI().getPath();
            if (path.equals("/api") || path.startsWith("/api/")) {
                handleApi(exchange, path);
            } else {
                handleStatic(exchange, path);
            }
        } catch (ApiException e) {
            HttpUtil.sendApiError(exchange, e);
        } catch (JsonException e) {
            HttpUtil.sendError(exchange, 400, "INVALID_REQUEST", "请求字段缺失或格式不正确: " + e.getMessage(), null);
        } catch (Exception e) {
            LOG.log(Level.SEVERE, "Unhandled coordinator error", e);
            HttpUtil.sendError(exchange, 500, "INTERNAL_ERROR", "服务器内部错误，请稍后重试", null);
        }
    }

    private void handleStatic(HttpExchange exchange, String path) throws IOException {
        if (!"GET".equals(exchange.getRequestMethod())) {
            HttpUtil.methodNotAllowed(exchange, "GET");
            return;
        }
        if (!StaticResourceHandler.serve(exchange, path)) {
            HttpUtil.sendError(exchange, 404, "NOT_FOUND", "页面资源不存在");
        }
    }

    private void handleApi(HttpExchange exchange, String path) {
        String method = exchange.getRequestMethod();
        Map<String, String> query = HttpUtil.queryParams(exchange.getRequestURI());

        switch (path) {
            case "/api/meta" -> {
                if (!requireMethod(exchange, method, "GET")) return;
                HttpUtil.sendJson(exchange, 200, catalogService.meta());
            }
            case "/api/health" -> {
                if (!requireMethod(exchange, method, "GET")) return;
                HttpUtil.sendJson(exchange, 200, catalogService.health());
            }
            case "/api/trips" -> {
                if (!requireMethod(exchange, method, "GET")) return;
                HttpUtil.sendJson(exchange, 200, tripSearchService.search(query));
            }
            case "/api/bookings" -> {
                if (!requireMethod(exchange, method, "POST")) return;
                JsonObject body = HttpUtil.readJsonObject(exchange);
                HttpUtil.sendJson(exchange, 201, bookingService.book(body));
            }
            default -> {
                String prefix = "/api/bookings/";
                if (!path.startsWith(prefix)) {
                    HttpUtil.sendError(exchange, 404, "NOT_FOUND", "接口不存在");
                    return;
                }
                String rest = path.substring(prefix.length());
                if (rest.endsWith("/cancel")) {
                    if (!requireMethod(exchange, method, "POST")) return;
                    String bookingRef = rest.substring(0, rest.length() - "/cancel".length());
                    JsonObject body = HttpUtil.readJsonObject(exchange);
                    HttpUtil.sendJson(exchange, 200, bookingService.cancelBooking(bookingRef, body));
                    return;
                }
                if (!rest.isEmpty() && !rest.contains("/")) {
                    if (!requireMethod(exchange, method, "GET")) return;
                    HttpUtil.sendJson(exchange, 200, bookingService.getBooking(rest, query.get("passport")));
                    return;
                }
                HttpUtil.sendError(exchange, 404, "NOT_FOUND", "接口不存在");
            }
        }
    }

    private static boolean requireMethod(HttpExchange exchange, String actual, String allowed) {
        if (allowed.equals(actual)) {
            return true;
        }
        HttpUtil.methodNotAllowed(exchange, allowed);
        return false;
    }
}
