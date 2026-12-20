package com.airline.common;

import com.airline.common.json.Json;
import com.airline.common.json.JsonException;
import com.airline.common.json.JsonObject;
import com.sun.net.httpserver.HttpExchange;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.URI;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.Map;

/** Small HTTP helpers shared by the coordinator and airline servers. */
public final class HttpUtil {
    public static final int MAX_BODY_BYTES = 64 * 1024;

    private HttpUtil() {
    }

    public static String readBody(HttpExchange exchange) {
        long declared = parseContentLength(exchange);
        if (declared > MAX_BODY_BYTES) {
            throw new ApiException(413, "PAYLOAD_TOO_LARGE", "请求内容过大");
        }
        try (InputStream in = exchange.getRequestBody();
             ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            byte[] buffer = new byte[4096];
            int total = 0;
            int read;
            while ((read = in.read(buffer)) != -1) {
                total += read;
                if (total > MAX_BODY_BYTES) {
                    throw new ApiException(413, "PAYLOAD_TOO_LARGE", "请求内容过大");
                }
                out.write(buffer, 0, read);
            }
            return out.toString(StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new ApiException(400, "BODY_READ_ERROR", "无法读取请求内容", null, e);
        }
    }

    private static long parseContentLength(HttpExchange exchange) {
        String header = exchange.getRequestHeaders().getFirst("Content-Length");
        if (header == null) {
            return -1;
        }
        try {
            return Long.parseLong(header.trim());
        } catch (NumberFormatException e) {
            return -1;
        }
    }

    public static JsonObject readJsonObject(HttpExchange exchange) {
        String body = readBody(exchange).trim();
        if (body.isEmpty()) {
            throw new ApiException(400, "EMPTY_BODY", "请求体不能为空");
        }
        try {
            return Json.parseObject(body);
        } catch (JsonException e) {
            throw new ApiException(400, "INVALID_JSON", "请求体不是合法的 JSON 对象");
        }
    }

    public static void sendJson(HttpExchange exchange, int status, Object payload) {
        byte[] bytes = Json.stringify(payload).getBytes(StandardCharsets.UTF_8);
        exchange.getResponseHeaders().set("Content-Type", "application/json; charset=utf-8");
        exchange.getResponseHeaders().set("Cache-Control", "no-store");
        exchange.getResponseHeaders().set("X-Content-Type-Options", "nosniff");
        try {
            exchange.sendResponseHeaders(status, bytes.length);
            try (OutputStream out = exchange.getResponseBody()) {
                out.write(bytes);
            }
        } catch (IOException e) {
            // The client may have disconnected; nothing useful can be sent now.
        } finally {
            exchange.close();
        }
    }

    public static void sendError(HttpExchange exchange, int status, String code, String message) {
        sendError(exchange, status, code, message, null);
    }

    public static void sendError(HttpExchange exchange, int status, String code, String message, JsonObject details) {
        JsonObject error = new JsonObject()
                .put("code", code)
                .put("message", message == null ? "请求失败" : message);
        if (details != null) {
            error.put("details", details);
        }
        sendJson(exchange, status, new JsonObject().put("error", error));
    }

    public static void sendApiError(HttpExchange exchange, ApiException e) {
        sendError(exchange, e.status(), e.code(), e.getMessage(), e.details());
    }

    public static void methodNotAllowed(HttpExchange exchange, String allowed) {
        exchange.getResponseHeaders().set("Allow", allowed);
        sendError(exchange, 405, "METHOD_NOT_ALLOWED", "不支持的请求方法");
    }

    public static Map<String, String> queryParams(URI uri) {
        Map<String, String> params = new LinkedHashMap<>();
        String query = uri.getRawQuery();
        if (query == null || query.isEmpty()) {
            return params;
        }
        for (String pair : query.split("&")) {
            if (pair.isEmpty()) {
                continue;
            }
            int idx = pair.indexOf('=');
            String key = idx >= 0 ? pair.substring(0, idx) : pair;
            String value = idx >= 0 ? pair.substring(idx + 1) : "";
            params.put(decode(key), decode(value));
        }
        return params;
    }

    private static String decode(String value) {
        try {
            return URLDecoder.decode(value, StandardCharsets.UTF_8);
        } catch (IllegalArgumentException e) {
            throw new ApiException(400, "INVALID_QUERY", "查询参数编码不合法");
        }
    }

    public static String pathAfter(HttpExchange exchange, String prefix) {
        String path = exchange.getRequestURI().getPath();
        if (!path.startsWith(prefix)) {
            return "";
        }
        return path.substring(prefix.length());
    }
}
