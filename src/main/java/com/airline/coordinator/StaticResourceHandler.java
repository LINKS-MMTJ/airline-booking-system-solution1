package com.airline.coordinator;

import com.sun.net.httpserver.HttpExchange;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.Map;

/** Serves the Vue 3 thin-client assets from the classpath folder /web. */
final class StaticResourceHandler {
    private static final Map<String, String> MIME_TYPES = Map.of(
            "html", "text/html; charset=utf-8",
            "js", "application/javascript; charset=utf-8",
            "css", "text/css; charset=utf-8",
            "svg", "image/svg+xml; charset=utf-8",
            "json", "application/json; charset=utf-8",
            "png", "image/png",
            "ico", "image/x-icon",
            "woff2", "font/woff2");

    private StaticResourceHandler() {
    }

    /** Returns true when a static resource was found and written. */
    static boolean serve(HttpExchange exchange, String path) throws IOException {
        String resourcePath = path.equals("/") ? "/index.html" : path;
        if (resourcePath.contains("..") || resourcePath.contains("\\")
                || resourcePath.indexOf('\0') >= 0 || !resourcePath.matches("[A-Za-z0-9._/-]+")) {
            return false;
        }
        String resourceName = "/web" + resourcePath;
        byte[] content;
        try (InputStream in = StaticResourceHandler.class.getResourceAsStream(resourceName)) {
            if (in == null) {
                return false;
            }
            content = in.readAllBytes();
        }

        int dot = resourcePath.lastIndexOf('.');
        String extension = dot >= 0 ? resourcePath.substring(dot + 1).toLowerCase() : "";
        String contentType = MIME_TYPES.getOrDefault(extension, "application/octet-stream");

        exchange.getResponseHeaders().set("Content-Type", contentType);
        exchange.getResponseHeaders().set("Cache-Control", "no-cache");
        exchange.getResponseHeaders().set("X-Content-Type-Options", "nosniff");
        exchange.getResponseHeaders().set("X-Frame-Options", "DENY");
        exchange.getResponseHeaders().set("Referrer-Policy", "no-referrer");
        // Vue's in-browser template compiler evaluates render functions, hence 'unsafe-eval'.
        exchange.getResponseHeaders().set("Content-Security-Policy",
                "default-src 'self'; script-src 'self' 'unsafe-eval'; style-src 'self' 'unsafe-inline'; "
                        + "img-src 'self' data:; connect-src 'self'; font-src 'self'; base-uri 'none'; frame-ancestors 'none'");
        exchange.sendResponseHeaders(200, content.length);
        try (OutputStream out = exchange.getResponseBody()) {
            out.write(content);
        } finally {
            exchange.close();
        }
        return true;
    }
}
