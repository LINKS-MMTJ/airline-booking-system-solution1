package com.airline.airline;

import com.airline.common.ApiException;

import java.math.BigDecimal;
import java.nio.file.Path;
import java.util.List;

/**
 * Configuration of one airline server. In a real deployment each airline would run on its own
 * machine with its own database account; for the lab they run as separate processes (or separate
 * HttpServer instances in one JVM) with separate H2 databases.
 */
public record AirlineConfig(
        String key,
        String code,
        String name,
        BigDecimal ownDiscount,
        int port,
        String databaseName,
        String dbUser,
        String dbPassword) {

    public static final int DEFAULT_PORT_A = 8101;
    public static final int DEFAULT_PORT_B = 8102;
    public static final int DEFAULT_PORT_C = 8103;

    /** The three test airlines (database accounts) required by the assignment. */
    public static List<AirlineConfig> defaults(int portOffset) {
        return List.of(
                new AirlineConfig("A", "SB", "天桥航空 SkyBridge", new BigDecimal("10.00"),
                        DEFAULT_PORT_A + portOffset, "airline-a", "sb_user", "sb_pass_2026"),
                new AirlineConfig("B", "EC", "东云航空 EastCloud", new BigDecimal("8.00"),
                        DEFAULT_PORT_B + portOffset, "airline-b", "ec_user", "ec_pass_2026"),
                new AirlineConfig("C", "SR", "丝路航空 SilkRoad", new BigDecimal("12.00"),
                        DEFAULT_PORT_C + portOffset, "airline-c", "sr_user", "sr_pass_2026"));
    }

    public static AirlineConfig defaultFor(String key, Path dataDir, Integer portOverride) {
        for (AirlineConfig base : defaults(0)) {
            if (base.key().equalsIgnoreCase(key) || base.code().equalsIgnoreCase(key)) {
                return new AirlineConfig(base.key(), base.code(), base.name(), base.ownDiscount(),
                        portOverride == null ? base.port() : portOverride,
                        base.databaseName(), base.dbUser(), base.dbPassword());
            }
        }
        throw new ApiException(400, "UNKNOWN_AIRLINE", "未知的航空公司标识: " + key);
    }

    public Path databaseFileBase(Path dataDir) {
        return dataDir.toAbsolutePath().normalize().resolve(databaseName);
    }
}
