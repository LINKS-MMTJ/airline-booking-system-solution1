package com.airline.coordinator;

import java.net.http.HttpClient;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Lifecycle facade for the coordination server (web tier + business logic). */
public final class CoordinatorServer implements AutoCloseable {
    public record AirlineEndpoint(String code, String baseUrl) {
    }

    private final CoordinatorHttpServer httpServer;

    public CoordinatorServer(int port, List<AirlineEndpoint> endpoints) {
        HttpClient client = HttpClient.newBuilder()
                .connectTimeout(Duration.ofSeconds(2))
                .followRedirects(HttpClient.Redirect.NEVER)
                .version(HttpClient.Version.HTTP_1_1)
                .build();
        List<AirlineGateway> gateways = new ArrayList<>();
        for (AirlineEndpoint endpoint : endpoints) {
            gateways.add(new HttpAirlineGateway(endpoint.code(), endpoint.baseUrl(), client));
        }
        AirlineCluster cluster = new AirlineCluster(gateways);
        CatalogService catalogService = new CatalogService(cluster);
        TripSearchService tripSearchService = new TripSearchService(cluster);
        BookingService bookingService = new BookingService(cluster);
        this.httpServer = new CoordinatorHttpServer(port, catalogService, tripSearchService, bookingService);
    }

    /** Convenience factory for the default localhost ports 8101-8103. */
    public static CoordinatorServer localhost(int port) {
        List<AirlineEndpoint> endpoints = List.of(
                new AirlineEndpoint("SB", "http://127.0.0.1:8101"),
                new AirlineEndpoint("EC", "http://127.0.0.1:8102"),
                new AirlineEndpoint("SR", "http://127.0.0.1:8103"));
        return new CoordinatorServer(port, endpoints);
    }

    public static List<AirlineEndpoint> endpoints(Map<String, String> codeToUrl) {
        List<AirlineEndpoint> endpoints = new ArrayList<>();
        for (Map.Entry<String, String> entry : new LinkedHashMap<>(codeToUrl).entrySet()) {
            endpoints.add(new AirlineEndpoint(entry.getKey(), entry.getValue()));
        }
        return endpoints;
    }

    public void start() {
        httpServer.start();
    }

    public int port() {
        return httpServer.port();
    }

    public String baseUrl() {
        return "http://127.0.0.1:" + port();
    }

    @Override
    public void close() {
        httpServer.stop();
    }
}
