package com.airline.airline;

import java.math.BigDecimal;
import java.time.LocalTime;
import java.util.List;

/**
 * Static seed data. Every airline database uses the same schema; each airline owns its own copy
 * of the shared reference airports plus its own airplanes and daily flight schedule.
 */
public final class AirlineSeedData {
    private AirlineSeedData() {
    }

    public record AirportSeed(String code, String name, String city, String country, int connectionMinutes) {
    }

    public record AirplaneSeed(String id, String name, String type, int seatRows) {
    }

    public record FlightSeed(String flightNumber, String origin, String destination,
                             LocalTime departure, LocalTime arrival, BigDecimal fare, String airplaneId) {
    }

    /** Minimum connecting times (minutes) are stored on each airport. */
    public static final List<AirportSeed> AIRPORTS = List.of(
            new AirportSeed("CAN", "广州白云国际机场", "广州", "中国", 60),
            new AirportSeed("CTU", "成都天府国际机场", "成都", "中国", 50),
            new AirportSeed("HGH", "杭州萧山国际机场", "杭州", "中国", 45),
            new AirportSeed("KMG", "昆明长水国际机场", "昆明", "中国", 45),
            new AirportSeed("PEK", "北京首都国际机场", "北京", "中国", 60),
            new AirportSeed("PVG", "上海浦东国际机场", "上海", "中国", 60),
            new AirportSeed("SZX", "深圳宝安国际机场", "深圳", "中国", 45),
            new AirportSeed("URC", "乌鲁木齐地窝堡国际机场", "乌鲁木齐", "中国", 50),
            new AirportSeed("WUH", "武汉天河国际机场", "武汉", "中国", 45),
            new AirportSeed("XIY", "西安咸阳国际机场", "西安", "中国", 45));

    public static List<AirplaneSeed> airplanesFor(String airlineKey) {
        return switch (airlineKey) {
            case "A" -> List.of(
                    new AirplaneSeed("SB-A320", "空客 A320", "A320", 12),
                    new AirplaneSeed("SB-B738", "波音 737-800", "B737-800", 14));
            case "B" -> List.of(
                    new AirplaneSeed("EC-A320", "空客 A320", "A320", 12),
                    new AirplaneSeed("EC-A321", "空客 A321", "A321", 16));
            case "C" -> List.of(
                    new AirplaneSeed("SR-B738", "波音 737-800", "B737-800", 14),
                    new AirplaneSeed("SR-A320", "空客 A320", "A320", 12));
            default -> throw new IllegalArgumentException("Unknown airline key: " + airlineKey);
        };
    }

    public static List<FlightSeed> flightsFor(String airlineKey) {
        return switch (airlineKey) {
            case "A" -> List.of(
                    f("SB101", "PEK", "PVG", "08:00", "10:15", "980", "SB-A320"),
                    f("SB102", "PVG", "PEK", "18:30", "20:45", "960", "SB-A320"),
                    f("SB103", "PVG", "XIY", "14:30", "17:05", "890", "SB-B738"),
                    f("SB104", "XIY", "PVG", "09:00", "11:20", "880", "SB-B738"),
                    f("SB105", "PEK", "KMG", "07:00", "10:30", "1900", "SB-B738"),
                    f("SB106", "XIY", "KMG", "18:15", "20:25", "800", "SB-A320"),
                    f("SB107", "XIY", "CAN", "16:30", "19:20", "1120", "SB-A320"),
                    f("SB108", "XIY", "PEK", "16:00", "18:20", "740", "SB-B738"),
                    f("SB109", "PEK", "XIY", "09:00", "11:20", "760", "SB-B738"),
                    f("SB110", "PEK", "CAN", "10:30", "13:50", "1250", "SB-A320"),
                    f("SB111", "CAN", "PEK", "16:00", "19:20", "1230", "SB-A320"),
                    f("SB112", "PEK", "URC", "07:30", "11:50", "1580", "SB-B738"),
                    f("SB113", "URC", "PEK", "14:00", "18:20", "1560", "SB-B738"),
                    f("SB114", "PEK", "URC", "19:00", "23:20", "1620", "SB-A320"),
                    f("SB115", "PEK", "SZX", "09:30", "12:50", "1380", "SB-A320"),
                    f("SB116", "SZX", "PEK", "14:30", "17:50", "1360", "SB-A320"),
                    f("SB117", "PEK", "HGH", "13:00", "15:20", "1050", "SB-B738"),
                    f("SB118", "HGH", "PEK", "16:30", "18:50", "1030", "SB-B738"),
                    f("SB119", "PEK", "WUH", "11:00", "13:20", "900", "SB-A320"),
                    f("SB120", "WUH", "PEK", "14:30", "16:50", "880", "SB-A320"),
                    f("SB121", "PEK", "CTU", "13:30", "16:40", "1080", "SB-B738"));
            case "B" -> List.of(
                    f("EC101", "PVG", "PEK", "09:00", "11:15", "920", "EC-A320"),
                    f("EC102", "PEK", "PVG", "17:00", "19:15", "900", "EC-A320"),
                    f("EC103", "PVG", "CTU", "08:30", "11:40", "1180", "EC-A321"),
                    f("EC104", "CTU", "PVG", "14:00", "17:10", "1150", "EC-A321"),
                    f("EC105", "PVG", "KMG", "12:00", "15:10", "1300", "EC-A320"),
                    f("EC106", "KMG", "PVG", "16:00", "19:10", "1280", "EC-A320"),
                    f("EC107", "CTU", "KMG", "12:30", "13:45", "560", "EC-A320"),
                    f("EC108", "KMG", "CTU", "16:30", "17:45", "540", "EC-A320"),
                    f("EC109", "PVG", "CAN", "10:00", "12:30", "960", "EC-A321"),
                    f("EC110", "CAN", "PVG", "16:00", "18:30", "940", "EC-A321"),
                    f("EC111", "PVG", "SZX", "13:00", "15:30", "980", "EC-A320"),
                    f("EC112", "SZX", "PVG", "16:30", "19:00", "960", "EC-A320"),
                    f("EC113", "CTU", "SZX", "15:00", "17:15", "780", "EC-A320"),
                    f("EC114", "SZX", "CTU", "09:00", "11:15", "760", "EC-A320"),
                    f("EC115", "CTU", "PEK", "16:00", "19:10", "1020", "EC-A321"),
                    f("EC116", "PEK", "CTU", "12:00", "15:10", "1040", "EC-A321"),
                    f("EC117", "PVG", "WUH", "09:30", "11:30", "720", "EC-A320"),
                    f("EC118", "WUH", "PVG", "14:00", "16:00", "700", "EC-A320"),
                    f("EC119", "PVG", "HGH", "08:00", "09:00", "520", "EC-A320"),
                    f("EC120", "HGH", "PVG", "18:00", "19:00", "500", "EC-A320"),
                    f("EC121", "SZX", "KMG", "13:00", "15:40", "980", "EC-A320"),
                    f("EC122", "CAN", "KMG", "13:30", "16:30", "890", "EC-A320"),
                    f("EC123", "KMG", "CAN", "09:30", "12:30", "870", "EC-A320"),
                    f("EC124", "KMG", "SZX", "10:00", "12:40", "900", "EC-A320"));
            case "C" -> List.of(
                    f("SR101", "XIY", "URC", "08:00", "11:15", "1100", "SR-B738"),
                    f("SR102", "URC", "XIY", "12:00", "15:15", "1080", "SR-B738"),
                    f("SR103", "XIY", "URC", "19:00", "22:15", "1150", "SR-A320"),
                    f("SR104", "URC", "XIY", "08:30", "11:45", "1060", "SR-A320"),
                    f("SR105", "XIY", "KMG", "09:30", "11:40", "780", "SR-A320"),
                    f("SR106", "XIY", "KMG", "19:00", "21:10", "820", "SR-A320"),
                    f("SR107", "KMG", "XIY", "14:30", "16:40", "760", "SR-B738"),
                    f("SR108", "XIY", "CTU", "09:00", "10:30", "620", "SR-A320"),
                    f("SR109", "CTU", "XIY", "12:00", "13:30", "600", "SR-A320"),
                    f("SR110", "XIY", "PEK", "10:00", "12:20", "720", "SR-B738"),
                    f("SR111", "PEK", "XIY", "14:00", "16:20", "700", "SR-B738"),
                    f("SR112", "XIY", "PEK", "17:00", "19:20", "720", "SR-A320"),
                    f("SR113", "XIY", "PVG", "13:00", "15:20", "860", "SR-B738"),
                    f("SR114", "PVG", "XIY", "17:00", "19:20", "840", "SR-B738"),
                    f("SR115", "XIY", "CAN", "10:30", "13:20", "1100", "SR-A320"),
                    f("SR116", "CAN", "XIY", "15:00", "17:50", "1080", "SR-A320"),
                    f("SR117", "XIY", "HGH", "12:00", "14:20", "900", "SR-B738"),
                    f("SR118", "HGH", "XIY", "15:30", "17:50", "880", "SR-B738"),
                    f("SR119", "XIY", "WUH", "13:30", "15:00", "700", "SR-A320"),
                    f("SR120", "WUH", "XIY", "16:00", "17:30", "680", "SR-A320"),
                    f("SR121", "URC", "KMG", "16:00", "19:20", "2200", "SR-B738"),
                    f("SR122", "URC", "CTU", "08:00", "11:20", "1480", "SR-B738"),
                    f("SR123", "CTU", "URC", "13:00", "16:20", "1460", "SR-B738"),
                    f("SR124", "XIY", "CAN", "16:15", "19:05", "1120", "SR-A320"),
                    f("SR125", "XIY", "HGH", "18:00", "20:20", "920", "SR-A320"));
            default -> throw new IllegalArgumentException("Unknown airline key: " + airlineKey);
        };
    }

    private static FlightSeed f(String number, String origin, String destination,
                                String departure, String arrival, String fare, String airplaneId) {
        return new FlightSeed(number, origin, destination, LocalTime.parse(departure), LocalTime.parse(arrival),
                new BigDecimal(fare), airplaneId);
    }
}
