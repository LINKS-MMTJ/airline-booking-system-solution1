package com.airline.airline;

import java.nio.file.Path;

/** Lifecycle facade for one airline server (database + repository + service + HTTP endpoint). */
public final class AirlineServer implements AutoCloseable {
    private final AirlineConfig config;
    private final AirlineDatabase database;
    private final AirlineHttpServer httpServer;
    private boolean started;

    public AirlineServer(AirlineConfig config, Path dataDir) {
        this.config = config;
        this.database = new AirlineDatabase(config, dataDir);
        AirlineRepository repository = new AirlineRepository(database, config);
        AirlineService service = new AirlineService(repository, config);
        this.httpServer = new AirlineHttpServer(service, config.port());
    }

    public void start() {
        if (!started) {
            httpServer.start();
            started = true;
        }
    }

    public int port() {
        return httpServer.port();
    }

    public String baseUrl() {
        return "http://127.0.0.1:" + port();
    }

    public AirlineConfig config() {
        return config;
    }

    @Override
    public void close() {
        try {
            httpServer.stop();
        } finally {
            database.close();
        }
    }
}
