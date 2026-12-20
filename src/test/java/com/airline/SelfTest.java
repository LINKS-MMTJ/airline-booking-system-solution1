package com.airline;

import com.airline.airline.AirlineConfig;
import com.airline.airline.AirlineServer;
import com.airline.common.ApiException;
import com.airline.common.json.Json;
import com.airline.common.json.JsonArray;
import com.airline.common.json.JsonObject;
import com.airline.coordinator.AirlineCallException;
import com.airline.coordinator.AirlineCluster;
import com.airline.coordinator.AirlineGateway;
import com.airline.coordinator.BookingService;
import com.airline.coordinator.CoordinatorServer;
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
import java.math.RoundingMode;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.stream.Stream;

/**
 * Dependency-free integration test suite. It starts three real airline servers (each with its
 * own H2 database in a temporary folder), the real coordinator and exercises the complete
 * thin-client protocol over HTTP. Run with:  ./test.sh   or   test.bat
 */
public final class SelfTest {
    private static final HttpClient CLIENT = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(3))
            .version(HttpClient.Version.HTTP_1_1)
            .build();

    private static int passed = 0;
    private static int failed = 0;
    private static String coordinatorBase;
    private static final Map<String, String> airlineBases = new LinkedHashMap<>();
    private static final LocalDate TODAY = LocalDate.now();

    private record HttpResult(int status, JsonObject json, String text) {
        JsonObject error() {
            return json == null ? null : json.getObject("error");
        }

        String errorCode() {
            JsonObject e = error();
            return e == null ? null : e.getString("code");
        }
    }

    public static void main(String[] args) throws Exception {
        Path tempDir = Files.createTempDirectory("airline-selftest-");
        CoordinatorServer coordinator = null;
        List<AirlineServer> airlines = new ArrayList<>();
        try {
            System.out.println("== 启动测试环境: " + tempDir + " ==");
            List<CoordinatorServer.AirlineEndpoint> endpoints = new ArrayList<>();
            for (String key : List.of("A", "B", "C")) {
                AirlineConfig config = AirlineConfig.defaultFor(key, tempDir, 0);
                AirlineServer server = new AirlineServer(config, tempDir);
                server.start();
                airlines.add(server);
                airlineBases.put(config.code(), server.baseUrl());
                endpoints.add(new CoordinatorServer.AirlineEndpoint(config.code(), server.baseUrl()));
            }
            coordinator = new CoordinatorServer(0, endpoints);
            coordinator.start();
            coordinatorBase = coordinator.baseUrl();

            testHealthMetaAndStatic();
            testPricingCalculator();
            testSearchCore();
            testSearchConnectionTimeAndFilters();
            testAvailabilityFilter();
            testSameAirlineBookingLookupCancel();
            testMixedAirlineBookingAndLookup();
            testValidation();
            testCompensationWithStub();
            testConcurrencyAndCompensation();
        } finally {
            if (coordinator != null) {
                coordinator.close();
            }
            for (AirlineServer server : airlines) {
                try {
                    server.close();
                } catch (RuntimeException ignored) {
                    // best effort
                }
            }
            deleteRecursively(tempDir);
        }

        System.out.println();
        System.out.println("==================================================");
        System.out.println("  测试完成: " + passed + " 通过, " + failed + " 失败");
        System.out.println("==================================================");
        System.exit(failed == 0 ? 0 : 1);
    }

    // ------------------------------------------------------------------ tests

    private static void testHealthMetaAndStatic() throws Exception {
        section("1. 健康检查、元数据与静态资源");
        HttpResult health = get("/api/health", Map.of());
        check("健康检查返回 200", health.status() == 200);
        check("整体状态为 UP", "UP".equals(health.json().getString("status")));
        JsonArray healthAirlines = health.json().getArray("airlines");
        check("健康检查包含 3 家航空公司且全部在线",
                healthAirlines.size() == 3 && healthAirlines.asList().stream()
                        .allMatch(a -> "UP".equals(((JsonObject) a).getString("status"))));

        HttpResult meta = get("/api/meta", Map.of());
        check("元数据返回 200", meta.status() == 200);
        JsonArray airlines = meta.json().getArray("airlines");
        check("元数据包含 3 家航空公司", airlines.size() == 3);
        Map<String, BigDecimal> discounts = new LinkedHashMap<>();
        for (int i = 0; i < airlines.size(); i++) {
            JsonObject a = airlines.getObject(i);
            discounts.put(a.getString("code"), a.getDecimal("ownDiscount"));
            check("航空公司 " + a.getString("code") + " 在线", a.getBoolean("online", false));
        }
        check("OwnDiscount 配置正确 (SB=10, EC=8, SR=12)",
                discounts.get("SB").compareTo(new BigDecimal("10")) == 0
                        && discounts.get("EC").compareTo(new BigDecimal("8")) == 0
                        && discounts.get("SR").compareTo(new BigDecimal("12")) == 0);
        JsonArray cities = meta.json().getArray("cities");
        check("元数据包含 10 个城市", cities.size() == 10);
        Map<String, Integer> connection = new LinkedHashMap<>();
        for (int i = 0; i < cities.size(); i++) {
            JsonObject c = cities.getObject(i);
            connection.put(c.getString("code"), c.getInt("connectionMinutes"));
        }
        check("机场最短中转时间已配置 (XIY=45, CTU=50, PEK/PVG/CAN=60, URC=50)",
                connection.get("XIY") == 45 && connection.get("CTU") == 50
                        && connection.get("PEK") == 60 && connection.get("PVG") == 60
                        && connection.get("CAN") == 60 && connection.get("URC") == 50);

        HttpResponse<String> index = rawGet(coordinatorBase + "/");
        check("首页 HTML 可访问且包含 Vue 挂载点", index.statusCode() == 200
                && index.body().contains("id=\"app\"") && index.body().contains("vue.global.prod.js"));
        HttpResponse<String> vue = rawGet(coordinatorBase + "/vendor/vue.global.prod.js");
        check("本地 Vue 3 运行时文件可访问", vue.statusCode() == 200 && vue.body().contains("vue v3."));
        HttpResponse<String> appJs = rawGet(coordinatorBase + "/app.js");
        check("前端 app.js 可访问", appJs.statusCode() == 200 && appJs.body().contains("createApp"));
        HttpResponse<String> css = rawGet(coordinatorBase + "/styles.css");
        check("前端 styles.css 可访问", css.statusCode() == 200 && css.body().contains("--primary"));
        HttpResponse<String> traversal = rawGet(coordinatorBase + "/..%2f..%2fapplication.properties");
        check("静态资源路径穿越被拒绝", traversal.statusCode() == 404);
        HttpResult unknownApi = get("/api/not-exists", Map.of());
        check("未知 API 返回 404 JSON", unknownApi.status() == 404 && "NOT_FOUND".equals(unknownApi.errorCode()));
        HttpResponse<String> optionsLike = rawPost(coordinatorBase + "/api/trips", "{}");
        check("不支持的方法返回 405", optionsLike.statusCode() == 405);
    }

    private static void testPricingCalculator() throws Exception {
        section("2. 计价规则");
        LocalDate date = TODAY.plusDays(2);
        List<FlightView> sr = getFlights("SR", date);
        FlightView sr102 = find(sr, "SR102");
        FlightView sr106 = find(sr, "SR106");
        FlightView sb106 = find(getFlights("SB", date), "SB106");
        FlightView ec105 = find(getFlights("EC", date), "EC105");

        // Same airline (SR 12%): (1080 + 820) * 0.88 = 1672.00 per person
        BigDecimal srBase = sr102.fare().add(sr106.fare());
        BigDecimal expected = srBase.multiply(new BigDecimal("0.88")).setScale(2, RoundingMode.HALF_UP);
        check("同航司基础票价计算 1080+820=1900", srBase.compareTo(new BigDecimal("1900")) == 0);
        check("同航司 12% 折扣后单人价 = 1672.00", expected.compareTo(new BigDecimal("1672.00")) == 0);

        // Mixed airlines get no discount.
        BigDecimal mixed = sr106.fare().add(sb106.fare());
        check("跨航司组合无折扣 (820+800=1620)", mixed.compareTo(new BigDecimal("1620")) == 0);
        check("不同航司折扣率不同 (EC=8%, SR=12%)",
                ec105.ownDiscount().compareTo(new BigDecimal("8")) == 0
                        && sr106.ownDiscount().compareTo(new BigDecimal("12")) == 0);
    }

    private static void testSearchCore() throws Exception {
        section("3. 行程搜索：排序、最低价/最快标记、折扣与中转组合");
        String date = TODAY.plusDays(2).toString();
        HttpResult priceRes = search("乌鲁木齐", "昆明", date, 1, 2, "price", "SB,EC,SR");
        check("搜索请求成功", priceRes.status() == 200);
        JsonArray trips = priceRes.json().getArray("trips");
        int total = priceRes.json().getInt("totalFound");
        check("乌鲁木齐→昆明 2 人共 6 个合法行程", total == 6 && trips.size() == 6);
        check("按价格升序排列", isNonDecreasing(trips, "pricePerPerson"));

        for (int i = 0; i < trips.size(); i++) {
            JsonObject trip = trips.getObject(i);
            JsonArray legs = trip.getArray("legs");
            BigDecimal base = BigDecimal.ZERO;
            boolean sameAirline = true;
            String firstCode = legs.getObject(0).getString("airlineCode");
            BigDecimal discount = legs.getObject(0).getDecimal("ownDiscount");
            int legSumDuration = 0;
            for (int j = 0; j < legs.size(); j++) {
                JsonObject leg = legs.getObject(j);
                base = base.add(leg.getDecimal("fare"));
                legSumDuration += leg.getInt("durationMinutes");
                if (!firstCode.equals(leg.getString("airlineCode"))) {
                    sameAirline = false;
                }
                if (j > 0) {
                    JsonObject prev = legs.getObject(j - 1);
                    JsonObject conn = trip.getArray("connections").getObject(j - 1);
                    long gap = Duration.between(
                            LocalDateTime.parse(prev.getString("arrivalAt")),
                            LocalDateTime.parse(leg.getString("departureAt"))).toMinutes();
                    check("行程 " + (i + 1) + " 中转停留 " + conn.getInt("layoverMinutes")
                                    + " ≥ 机场最短中转 " + conn.getInt("requiredMinutes"),
                            conn.getInt("layoverMinutes") >= conn.getInt("requiredMinutes") && gap == conn.getInt("layoverMinutes"));
                    check("行程 " + (i + 1) + " 中转机场一致", conn.getString("airportCode")
                            .equals(prev.getObject("destination").getString("code"))
                            && conn.getString("airportCode").equals(leg.getObject("origin").getString("code")));
                }
            }
            BigDecimal expectedPerPerson = sameAirline
                    ? base.multiply(BigDecimal.ONE.subtract(discount.divide(new BigDecimal("100"))))
                    .setScale(2, RoundingMode.HALF_UP)
                    : base.setScale(2, RoundingMode.HALF_UP);
            boolean discountOk = trip.getBoolean("sameAirline", false) == sameAirline
                    && (sameAirline ? trip.getDecimal("discountPercent").compareTo(discount) == 0
                    : trip.getDecimal("discountPercent").compareTo(BigDecimal.ZERO) == 0);
            check("行程 " + (i + 1) + " 折扣规则正确 (" + firstCode + (sameAirline ? " 同航司 " + discount + "%" : " 跨航司 无折扣") + ")",
                    discountOk && trip.getDecimal("pricePerPerson").compareTo(expectedPerPerson) == 0);
            check("行程 " + (i + 1) + " 总价 = 单人价 × 2",
                    trip.getDecimal("totalPrice").compareTo(expectedPerPerson.multiply(new BigDecimal("2"))) == 0);
            // Total duration includes connection waiting time.
            long totalDuration = Duration.between(
                    LocalDateTime.parse(legs.getObject(0).getString("departureAt")),
                    LocalDateTime.parse(legs.getObject(legs.size() - 1).getString("arrivalAt"))).toMinutes();
            check("行程 " + (i + 1) + " 总时长包含中转等待", trip.getInt("durationMinutes") == totalDuration
                    && totalDuration >= legSumDuration);
        }

        String bestPriceId = priceRes.json().getString("bestPriceTripId");
        String bestTimeId = priceRes.json().getString("bestTimeTripId");
        check("最低价行程为 SR104+SR106 (¥1654.40/人)", bestPriceId.endsWith("SR:SR104+SR:SR106"));
        check("最快行程为直飞 SR121 (3小时20分)", bestTimeId.endsWith("SR:SR121"));
        JsonObject bestPrice = findTrip(trips, bestPriceId);
        JsonObject bestTime = findTrip(trips, bestTimeId);
        check("最低价标记与价格正确", bestPrice != null && bestPrice.getBoolean("isBestPrice", false)
                && bestPrice.getDecimal("pricePerPerson").compareTo(new BigDecimal("1654.40")) == 0);
        check("最快标记与时长正确", bestTime != null && bestTime.getBoolean("isBestTime", false)
                && bestTime.getInt("durationMinutes") == 200 && bestTime.getInt("stops") == 0);
        check("跨航司组合 SR102+SB106 价格为 1880 且无折扣", bestPriceId != null
                && hasTrip(trips, "SR102", "SB106", "1880.00", "0.00"));
        check("同航司跨段 SR102+SR106 应用 12% 折扣 = 1672.00",
                hasTrip(trips, "SR102", "SR106", "1672.00", "12.00"));

        HttpResult timeRes = search("乌鲁木齐", "昆明", date, 1, 2, "time", "SB,EC,SR");
        JsonArray timeTrips = timeRes.json().getArray("trips");
        check("按总时长升序排列", isNonDecreasingInt(timeTrips, "durationMinutes"));
        check("时间排序下第一项是直飞 SR121 且标记为最快",
                timeTrips.getObject(0).getArray("legs").getObject(0).getString("flightNumber").equals("SR121")
                        && timeTrips.getObject(0).getBoolean("isBestTime", false));
        check("时间排序下仍标记最低价行程", timeRes.json().getString("bestPriceTripId").endsWith("SR:SR104+SR:SR106"));
    }

    private static void testSearchConnectionTimeAndFilters() throws Exception {
        section("4. 中转时间规则与航空公司筛选");
        String date = TODAY.plusDays(2).toString();

        // URC -> PEK: SR102 arrives XIY 15:15, SB108 departs 16:00 = exactly 45 min (XIY minimum).
        HttpResult urcPek = search("乌鲁木齐", "北京", date, 1, 1, "price", "SB,EC,SR");
        JsonArray urcPekTrips = urcPek.json().getArray("trips");
        JsonObject boundary = findTripByFlights(urcPekTrips, "SR102", "SB108");
        check("边界条件：XIY 中转恰好 45 分钟 (=ConnectionTime) 被接受", boundary != null
                && boundary.getArray("connections").getObject(0).getInt("layoverMinutes") == 45
                && boundary.getArray("connections").getObject(0).getInt("requiredMinutes") == 45
                && !boundary.getBoolean("sameAirline", true));
        check("URC→PEK 包含直飞 SB113", hasFootprint(urcPekTrips, "SB113"));
        check("URC→PEK 包含同航司 SR102+SR112", hasFootprint(urcPekTrips, "SR102", "SR112"));

        // Xi'an connection rules: 15 min is too short, 25 min is too short, 50/60 min valid.
        HttpResult urcHgh = search("乌鲁木齐", "杭州", date, 1, 1, "price", "SB,EC,SR");
        JsonArray urcHghTrips = urcHgh.json().getArray("trips");
        check("URC→HGH 不包含中转仅 15 分钟的 SR104+SR117", !hasFootprint(urcHghTrips, "SR104", "SR117"));
        check("URC→HGH 不包含中转仅 15 分钟的 SR102+SR117", !hasFootprint(urcHghTrips, "SR102", "SR117"));
        check("URC→HGH 包含满足中转时间的 SR104+SR125 与 SR102+SR125",
                hasFootprint(urcHghTrips, "SR104", "SR125") && hasFootprint(urcHghTrips, "SR102", "SR125"));

        // CAN -> KMG: SR116 arrives XIY 17:50; SB106 leaves 18:15 = 25 min (<45) must be rejected;
        // SR106 leaves 19:00 = 70 min must be accepted.
        HttpResult canKmg = search("广州", "昆明", date, 1, 1, "price", "SB,EC,SR");
        JsonArray canKmgTrips = canKmg.json().getArray("trips");
        check("CAN→KMG 不包含中转仅 25 分钟的 SR116+SB106", !hasFootprint(canKmgTrips, "SR116", "SB106"));
        check("CAN→KMG 包含中转 70 分钟的 SR116+SR106", hasFootprint(canKmgTrips, "SR116", "SR106"));
        check("CAN→KMG 包含直飞 EC122", hasFootprint(canKmgTrips, "EC122"));

        // CTU is a connecting airport too: EC103 arrives 11:40, EC107 leaves 12:30 = 50 min (= minimum).
        HttpResult pvgKmg = search("上海", "昆明", date, 1, 1, "price", "EC");
        JsonArray pvgKmgTrips = pvgKmg.json().getArray("trips");
        check("PVG→KMG (仅东云) 包含 CTU 中转恰好 50 分钟的 EC103+EC107",
                hasFootprint(pvgKmgTrips, "EC103", "EC107") && hasFootprint(pvgKmgTrips, "EC105"));
        for (int i = 0; i < pvgKmgTrips.size(); i++) {
            JsonArray legs = pvgKmgTrips.getObject(i).getArray("legs");
            boolean allEc = true;
            for (int j = 0; j < legs.size(); j++) {
                allEc &= "EC".equals(legs.getObject(j).getString("airlineCode"));
            }
            check("仅选择 EC 时第 " + (i + 1) + " 个行程全部为 EC 航班", allEc);
        }
        check("仅选择 EC 时同航司折扣为 8%",
                pvgKmgTrips.getObject(0).getDecimal("discountPercent").compareTo(new BigDecimal("8")) == 0);

        // No EC/SB flight departs from URC, so filtering to SB only must yield zero results.
        HttpResult sbOnly = search("乌鲁木齐", "昆明", date, 1, 1, "price", "SB");
        check("airlines=SB 时 URC→KMG 无结果（验证筛选生效）",
                sbOnly.status() == 200 && sbOnly.json().getInt("totalFound") == 0);
        HttpResult pekKmg = search("北京", "昆明", date, 1, 2, "price", "SB,EC");
        for (int i = 0; i < pekKmg.json().getArray("trips").size(); i++) {
            JsonArray legs = pekKmg.json().getArray("trips").getObject(i).getArray("legs");
            boolean noSr = true;
            for (int j = 0; j < legs.size(); j++) {
                noSr &= !"SR".equals(legs.getObject(j).getString("airlineCode"));
            }
            check("PEK→KMG (SB,EC) 第 " + (i + 1) + " 个行程不含 SR", noSr);
        }
        // Mixed-airline combination exists: SB101 PEK-PVG 08:00-10:15 + EC105 PVG-KMG 12:00-15:10 (105 >= 60).
        check("PEK→KMG 包含跨航司组合 SB101+EC105 且无折扣",
                hasTrip(pekKmg.json().getArray("trips"), "SB101", "EC105", "2280.00", "0.00"));

        // Time sort best for PEK -> KMG is direct SB105 (3.5h) while cheapest is a connecting SR itin.
        HttpResult pekTime = search("北京", "昆明", date, 1, 2, "time", "SB,EC,SR");
        check("PEK→KMG 最快为直飞 SB105 (210 分钟)",
                pekTime.json().getString("bestTimeTripId").endsWith("SB:SB105"));
        JsonObject pekBestPrice = findTrip(pekTime.json().getArray("trips"), pekTime.json().getString("bestPriceTripId"));
        check("PEK→KMG 最低价 (¥1337.60) 为 SR111+SR106 同航司组合",
                pekBestPrice != null && pekBestPrice.getArray("legs").getObject(0).getString("flightNumber").equals("SR111")
                        && pekBestPrice.getArray("legs").getObject(1).getString("flightNumber").equals("SR106")
                        && pekBestPrice.getDecimal("pricePerPerson").compareTo(new BigDecimal("1337.60")) == 0);
    }

    private static void testAvailabilityFilter() throws Exception {
        section("5. 余票过滤与座位人数约束");
        LocalDate date = TODAY.plusDays(4);
        String dateStr = date.toString();

        // Exhaust SR121 (B738, 84 seats = 28/28/28) down to 5 seats using the airline's internal API:
        // 3x9 WINDOW + 3x9 AISLE + (9+9+7) MIDDLE = 79 seats.
        String[][] plan121 = {
                {"WINDOW", "9"}, {"WINDOW", "9"}, {"WINDOW", "9"},
                {"AISLE", "9"}, {"AISLE", "9"}, {"AISLE", "9"},
                {"MIDDLE", "9"}, {"MIDDLE", "9"}, {"MIDDLE", "7"}
        };
        boolean plan121Ok = true;
        for (int i = 0; i < plan121.length; i++) {
            plan121Ok &= directReserve("SR", "EXH121-" + i, date, "SR121",
                    plan121[i][0], Integer.parseInt(plan121[i][1])).status() == 201;
        }
        check("直接向丝路航空预留 SR121 共 79 座成功", plan121Ok);
        FlightView sr121AfterExhaust = find(getFlightsFrom("SR", date), "SR121");
        check("SR121 剩余恰好 5 张余票", sr121AfterExhaust.seats().total() == 5);

        // Exhaust SR106 (A320, 72 seats = 24/24/24) down to 4 seats:
        // (9+9+6) WINDOW + (9+9+6) AISLE + (9+9+2) MIDDLE = 68 seats.
        String[][] plan106 = {
                {"WINDOW", "9"}, {"WINDOW", "9"}, {"WINDOW", "6"},
                {"AISLE", "9"}, {"AISLE", "9"}, {"AISLE", "6"},
                {"MIDDLE", "9"}, {"MIDDLE", "9"}, {"MIDDLE", "2"}
        };
        boolean plan106Ok = true;
        for (int i = 0; i < plan106.length; i++) {
            plan106Ok &= directReserve("SR", "EXH106-" + i, date, "SR106",
                    plan106[i][0], Integer.parseInt(plan106[i][1])).status() == 201;
        }
        check("直接向丝路航空预留 SR106 共 68 座成功", plan106Ok);
        FlightView sr106AfterExhaust = find(getFlightsFrom("SR", date), "SR106");
        check("SR106 剩余恰好 4 张余票", sr106AfterExhaust.seats().total() == 4);

        // 6 passengers: SR121 (5 left) and any itinerary using SR106 (4 left) must disappear.
        HttpResult res6 = search("乌鲁木齐", "昆明", dateStr, 1, 6, "price", "SB,EC,SR");
        JsonArray trips6 = res6.json().getArray("trips");
        check("6 人搜索时不再包含余票 5 的 SR121", res6.status() == 200 && !hasFootprint(trips6, "SR121"));
        check("6 人搜索时不包含任何使用 SR106（余票 4）的行程", !hasFootprint(trips6, "SR106"));
        boolean allEnough = true;
        for (int i = 0; i < trips6.size(); i++) {
            JsonArray legs = trips6.getObject(i).getArray("legs");
            for (int j = 0; j < legs.size(); j++) {
                allEnough &= legs.getObject(j).getObject("seats").getInt("total") >= 6;
            }
        }
        check("6 人搜索结果中所有航段余票均 ≥ 6", allEnough);
        check("6 人搜索仍可找到其他可选行程（如 SR122+EC107 或 SR102+SB106）", trips6.size() > 0);

        // Boundary: 5 passengers can still use SR121 (exactly 5 seats left), but not SR106.
        HttpResult res5 = search("乌鲁木齐", "昆明", dateStr, 1, 5, "price", "SB,EC,SR");
        JsonArray trips5 = res5.json().getArray("trips");
        check("5 人搜索时仍包含余票恰好 5 的 SR121", hasFootprint(trips5, "SR121"));
        check("5 人搜索时不包含余票 4 的 SR106", !hasFootprint(trips5, "SR106"));

        // Boundary: 4 passengers can still use SR106 (exactly 4 seats left).
        HttpResult res4 = search("乌鲁木齐", "昆明", dateStr, 1, 4, "price", "SB,EC,SR");
        JsonArray trips4 = res4.json().getArray("trips");
        check("4 人搜索时重新包含余票恰好 4 的 SR106 组合", hasFootprint(trips4, "SR102", "SR106"));

        // Booking API re-validates availability on the server even if called directly.
        HttpResult sixOn121 = post("/api/bookings", bookingBody(date, legs("SR", "SR121"),
                passengers(6, "BKF"), "WINDOW"));
        check("绕过搜索直接预订 SR121 6 人 → 409 SEAT_UNAVAILABLE", sixOn121.status() == 409
                && "SEAT_UNAVAILABLE".equals(sixOn121.errorCode()));
        HttpResult fiveOn106 = post("/api/bookings", bookingBody(date, legs("SR", "SR102", "SR", "SR106"),
                passengers(5, "BKG"), "WINDOW"));
        check("预订 SR102+SR106 5 人 → 409 SEAT_UNAVAILABLE", fiveOn106.status() == 409
                && "SEAT_UNAVAILABLE".equals(fiveOn106.errorCode()));
        check("余票不足被拒绝后未占用 SR102 座位 (仍为 84)", find(getFlightsFrom("SR", date), "SR102").seats().total() == 84);
    }

    private static HttpResult directReserve(String airlineCode, String bookingRef, LocalDate date,
                                            String flightNumber, String preference, int count) throws Exception {
        JsonObject body = new JsonObject()
                .put("bookingRef", bookingRef)
                .put("date", date.toString())
                .put("flightNumber", flightNumber)
                .put("seatPreference", preference)
                .put("passengers", passengers(count, "DR"));
        return postTo(airlineCode, "/api/airline/reservations", body);
    }

    private static void testSameAirlineBookingLookupCancel() throws Exception {
        section("6. 同航司预订、回执、查询与取消");
        LocalDate date = TODAY.plusDays(5);
        String dateStr = date.toString();
        JsonObject body = new JsonObject()
                .put("date", dateStr)
                .put("legs", legs("SR", "SR104", "SR", "SR106"))
                .put("passengers", new JsonArray()
                        .add(passenger("ZHANG SAN", "E12345678"))
                        .add(passenger("LI SI", "E87654321")))
                .put("seatPreference", "WINDOW");
        HttpResult res = post("/api/bookings", body);
        check("预订同航司行程返回 201", res.status() == 201);
        JsonObject receipt = res.json();
        String ref = receipt.getString("bookingRef");
        check("预订编号格式为 BK+日期-6位随机码", ref.matches("BK" + dateStr.substring(2, 4)
                + dateStr.substring(5, 7) + dateStr.substring(8, 10) + "-[A-Z2-9]{6}"));
        check("回执状态 CONFIRMED 且可取消", "CONFIRMED".equals(receipt.getString("status"))
                && receipt.getBoolean("canCancel", false));
        JsonObject pricing = receipt.getObject("pricing");
        check("计费：原价 3760.00，同航司优惠 451.20，实付 3308.80",
                pricing.getDecimal("baseTotal").compareTo(new BigDecimal("3760.00")) == 0
                        && pricing.getDecimal("discountTotal").compareTo(new BigDecimal("451.20")) == 0
                        && pricing.getDecimal("totalPrice").compareTo(new BigDecimal("3308.80")) == 0
                        && pricing.getDecimal("discountPercent").compareTo(new BigDecimal("12.00")) == 0);
        check("回执含 2 位乘机人与 2 个航段",
                receipt.getArray("passengers").size() == 2 && receipt.getArray("segments").size() == 2);
        JsonArray segments = receipt.getArray("segments");
        for (int i = 0; i < segments.size(); i++) {
            JsonObject seg = segments.getObject(i);
            JsonArray seats = seg.getArray("seats");
            check("航段 " + (i + 1) + " 为两位乘客分配了不同的靠窗座位",
                    "WINDOW".equals(seg.getString("seatPreference")) && seats.size() == 2
                            && "WINDOW".equals(seats.getObject(0).getString("type"))
                            && "WINDOW".equals(seats.getObject(1).getString("type"))
                            && !seats.getObject(0).getString("label")
                            .equals(seats.getObject(1).getString("label")));
        }

        // Airline databases directly reflect the reservation (each airline has its own DB).
        FlightView sr104After = find(getFlightsFrom("SR", date), "SR104");
        FlightView sr106After = find(getFlightsFrom("SR", date), "SR106");
        check("丝路航空数据库中 SR104 余票 72→70，靠窗 24→22",
                sr104After.seats().total() == 70 && sr104After.seats().window() == 22);
        check("丝路航空数据库中 SR106 余票 72→70，靠窗 24→22",
                sr106After.seats().total() == 70 && sr106After.seats().window() == 22);
        HttpResult srReservations = getFrom("SR", "/api/airline/reservations",
                Map.of("bookingRef", ref));
        check("丝路航空数据库保存了同一预订编号的 2 条航段记录",
                srReservations.status() == 200 && srReservations.json().getArray("reservations").size() == 2);
        HttpResult sbReservations = getFrom("SB", "/api/airline/reservations",
                Map.of("bookingRef", ref));
        check("天桥航空数据库中没有该预订记录（数据隔离）",
                sbReservations.status() == 200 && sbReservations.json().getArray("reservations").size() == 0);

        // Lookup with second passenger's lowercase passport.
        HttpResult lookup = get("/api/bookings/" + ref, Map.of("passport", " e87654321 "));
        check("凭预订编号 + 任一乘机人证件号可查询回执", lookup.status() == 200
                && "CONFIRMED".equals(lookup.json().getString("status"))
                && lookup.json().getObject("pricing").getDecimal("totalPrice").compareTo(new BigDecimal("3308.80")) == 0);
        check("错误证件号查询返回 404 且不泄露信息",
                get("/api/bookings/" + ref, Map.of("passport", "X99999999")).status() == 404);
        check("不存在的预订编号返回 404",
                get("/api/bookings/BK000000-AAAAAA", Map.of("passport", "E12345678")).status() == 404);

        HttpResult wrongCancel = post("/api/bookings/" + ref + "/cancel",
                new JsonObject().put("passportNumber", "X99999999"));
        check("错误证件号取消被拒绝 (404)", wrongCancel.status() == 404);

        HttpResult cancel = post("/api/bookings/" + ref + "/cancel",
                new JsonObject().put("passportNumber", "E12345678"));
        check("正确证件号取消成功且状态为 CANCELLED", cancel.status() == 200
                && "CANCELLED".equals(cancel.json().getString("status"))
                && cancel.json().getString("cancelledAt") != null
                && !cancel.json().getBoolean("canCancel", true));
        check("取消后各航段标记为 CANCELLED",
                "CANCELLED".equals(cancel.json().getArray("segments").getObject(0).getString("status"))
                        && "CANCELLED".equals(cancel.json().getArray("segments").getObject(1).getString("status")));
        HttpResult again = post("/api/bookings/" + ref + "/cancel",
                new JsonObject().put("passportNumber", "E12345678"));
        check("重复取消幂等（仍返回 200 CANCELLED）", again.status() == 200
                && "CANCELLED".equals(again.json().getString("status")));
        HttpResult cancelledLookup = get("/api/bookings/" + ref, Map.of("passport", "E12345678"));
        check("取消后仍可查询回执并显示 CANCELLED", cancelledLookup.status() == 200
                && "CANCELLED".equals(cancelledLookup.json().getString("status")));

        FlightView sr104Restored = find(getFlightsFrom("SR", date), "SR104");
        FlightView sr106Restored = find(getFlightsFrom("SR", date), "SR106");
        check("取消后座位释放：SR104/SR106 恢复 72 张、靠窗 24 个",
                sr104Restored.seats().total() == 72 && sr104Restored.seats().window() == 24
                        && sr106Restored.seats().total() == 72 && sr106Restored.seats().window() == 24);
        check("取消后搜索结果恢复显示该行程",
                hasFootprint(search("乌鲁木齐", "昆明", dateStr, 1, 2, "price", "SB,EC,SR")
                        .json().getArray("trips"), "SR104", "SR106"));
    }

    private static void testMixedAirlineBookingAndLookup() throws Exception {
        section("7. 跨航司组合预订、分布式订单与取消");
        LocalDate date = TODAY.plusDays(6);
        JsonObject body = new JsonObject()
                .put("date", date.toString())
                .put("legs", legs("SR", "SR102", "SB", "SB106"))
                .put("passengers", new JsonArray().add(passenger("买买提江·吾布力喀斯木", "P12345678")))
                .put("seatPreference", "AISLE");
        HttpResult res = post("/api/bookings", body);
        check("跨航司预订返回 201", res.status() == 201);
        JsonObject receipt = res.json();
        String ref = receipt.getString("bookingRef");
        check("跨航司组合不享受同航司折扣，实付 1880.00",
                receipt.getObject("pricing").getDecimal("discountPercent").compareTo(BigDecimal.ZERO) == 0
                        && receipt.getObject("pricing").getDecimal("totalPrice").compareTo(new BigDecimal("1880.00")) == 0);
        JsonArray segments = receipt.getArray("segments");
        check("回执包含 SR 与 SB 两个航段且均分配过道座位",
                segments.size() == 2
                        && "SR".equals(segments.getObject(0).getString("airlineCode"))
                        && "SB".equals(segments.getObject(1).getString("airlineCode"))
                        && "AISLE".equals(segments.getObject(0).getArray("seats").getObject(0).getString("type"))
                        && "AISLE".equals(segments.getObject(1).getArray("seats").getObject(0).getString("type")));

        HttpResult srRecords = getFrom("SR", "/api/airline/reservations", Map.of("bookingRef", ref));
        HttpResult sbRecords = getFrom("SB", "/api/airline/reservations", Map.of("bookingRef", ref));
        HttpResult ecRecords = getFrom("EC", "/api/airline/reservations", Map.of("bookingRef", ref));
        check("订单分布存储：SR 与 SB 各保存 1 条记录，EC 无记录",
                srRecords.json().getArray("reservations").size() == 1
                        && sbRecords.json().getArray("reservations").size() == 1
                        && ecRecords.json().getArray("reservations").size() == 0);
        HttpResult lookup = get("/api/bookings/" + ref, Map.of("passport", "P12345678"));
        check("跨航司订单可按订单号聚合查询", lookup.status() == 200
                && lookup.json().getArray("segments").size() == 2
                && lookup.json().getObject("pricing").getDecimal("totalPrice").compareTo(new BigDecimal("1880.00")) == 0);

        HttpResult cancel = post("/api/bookings/" + ref + "/cancel",
                new JsonObject().put("passportNumber", "P12345678"));
        check("跨航司订单取消成功，两航段均变为 CANCELLED", cancel.status() == 200
                && "CANCELLED".equals(cancel.json().getString("status"))
                && "CANCELLED".equals(cancel.json().getArray("segments").getObject(0).getString("status"))
                && "CANCELLED".equals(cancel.json().getArray("segments").getObject(1).getString("status")));
        check("丝路航空与天桥航空库存均已恢复",
                find(getFlightsFrom("SR", date), "SR102").seats().total() == 84
                        && find(getFlightsFrom("SB", date), "SB106").seats().total() == 72);
    }

    private static void testValidation() throws Exception {
        section("8. 输入校验与错误响应");
        String date = TODAY.plusDays(7).toString();
        Map<String, String> baseTrip = Map.of("from", "乌鲁木齐", "to", "昆明",
                "date", date, "passengers", "1", "sort", "price", "airlines", "SB,EC,SR");
        check("出发与到达城市相同 → 400 SAME_CITY",
                "SAME_CITY".equals(errorCode(searchRaw(with(baseTrip, "to", "乌鲁木齐")))));
        check("过去日期搜索 → 400 DATE_OUT_OF_RANGE",
                "DATE_OUT_OF_RANGE".equals(errorCode(searchRaw(with(baseTrip, "date", TODAY.minusDays(1).toString())))));
        check("超过 365 天搜索 → 400 DATE_OUT_OF_RANGE",
                "DATE_OUT_OF_RANGE".equals(errorCode(searchRaw(with(baseTrip, "date", TODAY.plusDays(366).toString())))));
        check("乘客人数 0 → 400 INVALID_PASSENGERS",
                "INVALID_PASSENGERS".equals(errorCode(searchRaw(with(baseTrip, "passengers", "0")))));
        check("乘客人数 10 → 400 INVALID_PASSENGERS",
                "INVALID_PASSENGERS".equals(errorCode(searchRaw(with(baseTrip, "passengers", "10")))));
        check("非法排序字段 → 400 INVALID_SORT",
                "INVALID_SORT".equals(errorCode(searchRaw(with(baseTrip, "sort", "cheapest")))));
        check("未知航司代码 → 400 UNKNOWN_AIRLINE",
                "UNKNOWN_AIRLINE".equals(errorCode(searchRaw(with(baseTrip, "airlines", "SB,XX")))));
        check("缺少出发城市 → 400 MISSING_ROUTE",
                "MISSING_ROUTE".equals(errorCode(get("/api/trips", Map.of("to", "昆明", "date", date)))));
        check("日期格式错误 → 400 INVALID_DATE",
                "INVALID_DATE".equals(errorCode(searchRaw(with(baseTrip, "date", "2026/12/30")))));

        // Booking validation
        check("过去日期预订 → 400 DATE_OUT_OF_RANGE", "DATE_OUT_OF_RANGE".equals(errorCode(post(
                "/api/bookings", bookingBody(TODAY.minusDays(1), legs("SR", "SR104"), onePassenger(), "WINDOW")).errorCode())));
        check("中转时间不足 (15 分钟) → 400 INVALID_ITINERARY", "INVALID_ITINERARY".equals(errorCode(post(
                "/api/bookings", bookingBody(TODAY.plusDays(7), legs("SR", "SR104", "SR", "SR117"),
                        onePassenger(), "WINDOW")).errorCode())));
        check("航段不连续 → 400 INVALID_ITINERARY", "INVALID_ITINERARY".equals(errorCode(post(
                "/api/bookings", bookingBody(TODAY.plusDays(7), legs("SR", "SR104", "EC", "EC105"),
                        onePassenger(), "WINDOW")).errorCode())));
        check("行程返回出发地 → 400 INVALID_ITINERARY", "INVALID_ITINERARY".equals(errorCode(post(
                "/api/bookings", bookingBody(TODAY.plusDays(7), legs("SR", "SR102", "SR", "SR101"),
                        onePassenger(), "WINDOW")).errorCode())));
        check("重复航段 → 400 INVALID_ITINERARY", "INVALID_ITINERARY".equals(errorCode(post(
                "/api/bookings", bookingBody(TODAY.plusDays(7), legs("SR", "SR104", "SR", "SR104"),
                        onePassenger(), "WINDOW")).errorCode())));
        check("三段航班 → 400 INVALID_ITINERARY", "INVALID_ITINERARY".equals(errorCode(post(
                "/api/bookings", bookingBody(TODAY.plusDays(7), legs("SR", "SR104", "SR", "SR106", "SR", "SR125"),
                        onePassenger(), "WINDOW")).errorCode())));
        check("不存在的航班号 → 400 FLIGHT_NOT_FOUND", "FLIGHT_NOT_FOUND".equals(errorCode(post(
                "/api/bookings", bookingBody(TODAY.plusDays(7), legs("SR", "SR999"),
                        onePassenger(), "WINDOW")).errorCode())));
        check("空乘客列表 → 400 INVALID_PASSENGERS", "INVALID_PASSENGERS".equals(errorCode(post(
                "/api/bookings", new JsonObject().put("date", date).put("legs", legs("SR", "SR104"))
                        .put("passengers", new JsonArray()).put("seatPreference", "WINDOW")).errorCode())));
        check("证件号格式错误 → 400 INVALID_PASSPORT", "INVALID_PASSPORT".equals(errorCode(post(
                "/api/bookings", bookingBody(TODAY.plusDays(7), legs("SR", "SR104"),
                        new JsonArray().add(passenger("WANG WU", "bad")), "WINDOW")).errorCode())));
        check("证件号重复 → 400 DUPLICATE_PASSPORT", "DUPLICATE_PASSPORT".equals(errorCode(post(
                "/api/bookings", bookingBody(TODAY.plusDays(7), legs("SR", "SR104"),
                        new JsonArray().add(passenger("WANG WU", "E11111111"))
                                .add(passenger("LI LIU", "e11111111")), "WINDOW")).errorCode())));
        check("姓名含数字 → 400 INVALID_PASSENGER_NAME", "INVALID_PASSENGER_NAME".equals(errorCode(post(
                "/api/bookings", bookingBody(TODAY.plusDays(7), legs("SR", "SR104"),
                        new JsonArray().add(passenger("WANG 123", "E11111111")), "WINDOW")).errorCode())));
        check("非法座位偏好 → 400 INVALID_SEAT_PREFERENCE", "INVALID_SEAT_PREFERENCE".equals(errorCode(post(
                "/api/bookings", bookingBody(TODAY.plusDays(7), legs("SR", "SR104"), onePassenger(), "BALCONY")).errorCode())));
        check("超过 9 名乘客 → 400 INVALID_PASSENGERS", "INVALID_PASSENGERS".equals(errorCode(post(
                "/api/bookings", bookingBody(TODAY.plusDays(7), legs("SR", "SR104"),
                        passengers(10, "TOO"), "WINDOW")).errorCode())));
        check("非法 JSON 请求体 → 400 INVALID_JSON",
                "INVALID_JSON".equals(errorCode(postRaw("/api/bookings", "{not json").errorCode())));
        check("缺少预订编号查询 → 404/400 参数校验",
                post("/api/bookings/INVALID!/cancel", new JsonObject().put("passportNumber", "E12345678")).status() == 400);
        check("查询缺少证件号 → 400 MISSING_PASSPORT",
                "MISSING_PASSPORT".equals(errorCode(get("/api/bookings/BK261222-ABCDEF", Map.of()).errorCode())));
    }

    private static void testCompensationWithStub() throws Exception {
        section("9. 跨航司预订失败补偿（确定性单元测试）");
        LocalDate date = TODAY.plusDays(10);
        StubGateway first = new StubGateway("SA", "SA101", false,
                new BigDecimal("1000.00"), new BigDecimal("10.00"));
        StubGateway second = new StubGateway("FB", "FB201", true,
                new BigDecimal("800.00"), new BigDecimal("12.00"));
        BookingService service = new BookingService(new AirlineCluster(List.of(first, second)));
        JsonObject body = new JsonObject()
                .put("date", date.toString())
                .put("legs", legs("SA", "SA101", "FB", "FB201"))
                .put("passengers", new JsonArray().add(passenger("WANG WU", "E55555555")))
                .put("seatPreference", "WINDOW");
        boolean threw = false;
        String code = null;
        try {
            service.book(body);
        } catch (ApiException e) {
            threw = true;
            code = e.code();
        }
        check("第二航段预订失败时向上抛出 SEAT_UNAVAILABLE", threw && "SEAT_UNAVAILABLE".equals(code));
        check("第一航段确实已先创建预订，随后被补偿取消",
                first.reserveCalls == 1 && first.cancelCalls == 1 && first.lastReservation != null
                        && first.lastReservation.status() == ReservationStatus.CANCELLED);
        check("第一航段已无有效 (CONFIRMED) 预订，无部分占用",
                first.activeReservations() == 0);
        check("第二航段未产生任何预订", second.activeReservations() == 0);
    }

    private static void testConcurrencyAndCompensation() throws Exception {
        section("10. 并发抢票与真实分布式补偿不变量");
        LocalDate date = TODAY.plusDays(8);
        String dateStr = date.toString();
        // Leave exactly ONE window seat on SB106 (XIY→KMG on date+8): 9 + 9 + 5 = 23 of 24.
        int[][] chunks = {{9}, {9}, {5}};
        int passportSeq = 0;
        for (int c = 0; c < chunks.length; c++) {
            int n = chunks[c][0];
            JsonArray pax = new JsonArray();
            for (int i = 0; i < n; i++) {
                passportSeq++;
                pax.add(passenger("PRELOAD " + (char) ('A' + c), String.format("EX%07d", passportSeq)));
            }
            JsonObject req = new JsonObject()
                    .put("bookingRef", "PRELOAD-" + (c + 1))
                    .put("date", dateStr)
                    .put("flightNumber", "SB106")
                    .put("seatPreference", "WINDOW")
                    .put("passengers", pax);
            HttpResult direct = postTo("SB", "/api/airline/reservations", req);
            check("直接向天桥航空预留 " + n + " 个靠窗座位成功", direct.status() == 201);
        }
        FlightView sb106 = find(getFlightsFrom("SB", date), "SB106");
        check("SB106 仅剩 1 个靠窗座位、总余票 49", sb106.seats().window() == 1 && sb106.seats().total() == 49);

        // Coordinator pre-check rejects 2 window seats without touching SR102.
        HttpResult tooManyWindow = post("/api/bookings", bookingBody(date,
                legs("SR", "SR102", "SB", "SB106"),
                new JsonArray().add(passenger("WANG WU", "E70000001")).add(passenger("LI LIU", "E70000002")),
                "WINDOW"));
        check("首选座位不足时在预订前被协调服务器拒绝 (409)", tooManyWindow.status() == 409
                && "SEAT_UNAVAILABLE".equals(tooManyWindow.errorCode()));
        check("被拒绝的请求没有占用任何 SR102 座位",
                find(getFlightsFrom("SR", date), "SR102").seats().total() == 84);

        // Fire 8 concurrent bookings for the last window seat on SB106 (leg 1 SR102 has plenty).
        final String effectiveDate = dateStr;
        ExecutorService pool = Executors.newFixedThreadPool(8);
        List<Future<HttpResult>> futures = new ArrayList<>();
        for (int i = 0; i < 8; i++) {
            final int idx = i;
            futures.add(pool.submit((Callable<HttpResult>) () -> post("/api/bookings",
                    bookingBody(LocalDate.parse(effectiveDate), legs("SR", "SR102", "SB", "SB106"),
                            new JsonArray().add(passenger("RACE USER " + (char) ('A' + idx),
                                    String.format("RC%07d", idx))), "WINDOW"))));
        }
        List<HttpResult> results = new ArrayList<>();
        for (Future<HttpResult> f : futures) {
            results.add(f.get());
        }
        pool.shutdownNow();

        int success = 0;
        int conflict = 0;
        int compensatedOrRejected = 0;
        List<String[]> successBookings = new ArrayList<>();
        boolean validStatuses = true;
        for (int i = 0; i < results.size(); i++) {
            HttpResult r = results.get(i);
            if (r.status() == 201) {
                success++;
                successBookings.add(new String[]{
                        r.json().getString("bookingRef"),
                        String.format("RC%07d", i)
                });
            } else if (r.status() == 409) {
                conflict++;
                if ("SEAT_UNAVAILABLE".equals(r.errorCode())) {
                    compensatedOrRejected++;
                } else {
                    validStatuses = false;
                }
            } else {
                validStatuses = false;
            }
        }
        check("并发请求返回状态仅 201 或 409 SEAT_UNAVAILABLE", validStatuses);
        check("恰好 1 个并发请求抢到最后 1 个靠窗座位", success == 1 && conflict == 7);

        // Invariant: every failed request left NO partial reservation on SR102 or SB106.
        // Query by each failed reference is not known; instead verify inventory totals.
        FlightView sr102After = find(getFlightsFrom("SR", date), "SR102");
        FlightView sb106After = find(getFlightsFrom("SB", date), "SB106");
        check("成功 1 单后 SR102 仅减少 1 个座位 (84→83)，无座位泄漏",
                sr102After.seats().total() == 83 && sr102After.seats().window() == 27);
        check("SB106 靠窗座位归零 (剩余 0)，总余票 48",
                sb106After.seats().window() == 0 && sb106After.seats().total() == 48);
        // For failed requests, look for any reservation with the race refs via a deterministic
        // check: only the successful bookingRef should exist in SR102/SB106.
        int confirmedOnSr = 0;
        int confirmedOnSb = 0;
        for (String[] successBooking : successBookings) {
            String ref = successBooking[0];
            HttpResult sr = getFrom("SR", "/api/airline/reservations", Map.of("bookingRef", ref));
            HttpResult sb = getFrom("SB", "/api/airline/reservations", Map.of("bookingRef", ref));
            for (int i = 0; i < sr.json().getArray("reservations").size(); i++) {
                if ("CONFIRMED".equals(sr.json().getArray("reservations").getObject(i).getString("status"))) {
                    confirmedOnSr++;
                }
            }
            for (int i = 0; i < sb.json().getArray("reservations").size(); i++) {
                if ("CONFIRMED".equals(sb.json().getArray("reservations").getObject(i).getString("status"))) {
                    confirmedOnSb++;
                }
            }
        }
        check("成功订单在两个航司数据库中均为 CONFIRMED 且各只有 1 条",
                confirmedOnSr == 1 && confirmedOnSb == 1);
        // SR total seats = 84 - 1 successful booking, which proves none of the 7 failed bookings leaked.
        check("SR102 占用数 = 成功订单数 (1)，说明失败请求均已补偿释放",
                sr102After.seats().total() + success == 84);

        // Cleanup successful booking.
        for (String[] successBooking : successBookings) {
            HttpResult cancel = post("/api/bookings/" + successBooking[0] + "/cancel",
                    new JsonObject().put("passportNumber", successBooking[1]));
            check("清理并发测试预订 " + successBooking[0], cancel.status() == 200);
        }
        check("清理后 SR102 座位恢复 84", find(getFlightsFrom("SR", date), "SR102").seats().total() == 84);
    }

    // ----------------------------------------------------------- stub gateway

    private static final class StubGateway implements AirlineGateway {
        final String code;
        final String flightNumber;
        final boolean failReservation;
        final BigDecimal fare;
        final BigDecimal discount;
        final List<ReservationView> reservations = new ArrayList<>();
        int reserveCalls = 0;
        int cancelCalls = 0;
        long nextId = 1;
        ReservationView lastReservation;

        StubGateway(String code, String flightNumber, boolean failReservation,
                    BigDecimal fare, BigDecimal discount) {
            this.code = code;
            this.flightNumber = flightNumber;
            this.failReservation = failReservation;
            this.fare = fare;
            this.discount = discount;
        }

        @Override
        public String code() {
            return code;
        }

        @Override
        public AirlineInfo fetchInfo() {
            return new AirlineInfo(code, "Stub " + code, discount, List.of());
        }

        @Override
        public List<FlightView> fetchFlights(LocalDate date) {
            Airport urc = new Airport("URC", "Urumqi", "乌鲁木齐", "中国", 50);
            Airport xiy = new Airport("XIY", "Xi'an", "西安", "中国", 45);
            Airport kmg = new Airport("KMG", "Kunming", "昆明", "中国", 45);
            boolean first = !failReservation;
            Airport origin = first ? urc : xiy;
            Airport destination = first ? xiy : kmg;
            LocalDateTime departure = LocalDateTime.of(date, first ? LocalTime.of(12, 0) : LocalTime.of(18, 0));
            LocalDateTime arrival = LocalDateTime.of(date, first ? LocalTime.of(15, 15) : LocalTime.of(20, 10));
            FlightView view = new FlightView(code, "Stub " + code, discount, flightNumber,
                    code + "-" + flightNumber + "-" + date, date, origin, destination, departure, arrival,
                    (int) Duration.between(departure, arrival).toMinutes(), fare, "StubPlane", "S1",
                    new SeatAvailability(20, 10, 5, 5));
            return List.of(view);
        }

        @Override
        public ReservationView reserve(JsonObject request) {
            reserveCalls++;
            if (failReservation) {
                throw new AirlineCallException("SEAT_UNAVAILABLE", "Stub airline rejected the reservation",
                        409, false, null);
            }
            String bookingRef = request.getString("bookingRef");
            LocalDate date = LocalDate.parse(request.getString("date"));
            SeatPreference pref = SeatPreference.parse(request.getString("seatPreference"));
            JsonArray paxArray = request.getArray("passengers");
            List<PassengerSeat> passengers = new ArrayList<>();
            for (int i = 0; i < paxArray.size(); i++) {
                JsonObject p = paxArray.getObject(i);
                passengers.add(new PassengerSeat(p.getString("name"), p.getString("passportNumber"),
                        SeatAssignment.of(1, i == 0 ? "A" : "F", pref)));
            }
            long id = nextId++;
            ReservationView view = new ReservationView(id, bookingRef, ReservationStatus.CONFIRMED,
                    code, "Stub " + code, discount, flightNumber, code + "-" + flightNumber + "-" + date, date,
                    new Airport("URC", "Urumqi", "乌鲁木齐", "中国", 50),
                    new Airport("XIY", "Xi'an", "西安", "中国", 45),
                    LocalDateTime.of(date, LocalTime.of(12, 0)), LocalDateTime.of(date, LocalTime.of(15, 15)),
                    fare, pref, passengers, "2026-01-01T00:00:00Z", null);
            reservations.add(view);
            lastReservation = view;
            return view;
        }

        @Override
        public List<ReservationView> findReservations(String bookingRef) {
            List<ReservationView> out = new ArrayList<>();
            for (ReservationView r : reservations) {
                if (r.bookingRef().equals(bookingRef)) {
                    out.add(r);
                }
            }
            return out;
        }

        @Override
        public ReservationView cancel(long reservationId) {
            cancelCalls++;
            for (int i = 0; i < reservations.size(); i++) {
                ReservationView r = reservations.get(i);
                if (r.id() == reservationId) {
                    ReservationView cancelled = new ReservationView(r.id(), r.bookingRef(), ReservationStatus.CANCELLED,
                            r.airlineCode(), r.airlineName(), r.ownDiscount(), r.flightNumber(), r.instanceId(),
                            r.date(), r.origin(), r.destination(), r.departureAt(), r.arrivalAt(), r.fare(),
                            r.seatPreference(), r.passengers(), r.createdAt(), "2026-01-01T00:01:00Z");
                    reservations.set(i, cancelled);
                    lastReservation = cancelled;
                    return cancelled;
                }
            }
            throw new AirlineCallException("RESERVATION_NOT_FOUND", "Not found", 404, false, null);
        }

        long activeReservations() {
            return reservations.stream().filter(r -> r.status() == ReservationStatus.CONFIRMED).count();
        }
    }

    // ------------------------------------------------------------ HTTP helpers

    private static HttpResult get(String path, Map<String, String> params) throws Exception {
        return request(coordinatorBase, "GET", path, params, null);
    }

    private static HttpResult post(String path, JsonObject body) throws Exception {
        return request(coordinatorBase, "POST", path, Map.of(), Json.stringify(body));
    }

    private static HttpResult postTo(String airlineCode, String path, JsonObject body) throws Exception {
        return request(airlineBases.get(airlineCode), "POST", path, Map.of(), Json.stringify(body));
    }

    private static HttpResult getFrom(String airlineCode, String path, Map<String, String> params) throws Exception {
        return request(airlineBases.get(airlineCode), "GET", path, params, null);
    }

    private static HttpResult search(String from, String to, String date, int adults, int passengers,
                                     String sort, String airlines) throws Exception {
        Map<String, String> params = new LinkedHashMap<>();
        params.put("from", from);
        params.put("to", to);
        params.put("date", date);
        params.put("passengers", String.valueOf(passengers));
        params.put("sort", sort);
        params.put("airlines", airlines);
        return get("/api/trips", params);
    }

    private static HttpResult searchRaw(Map<String, String> params) throws Exception {
        return get("/api/trips", params);
    }

    private static Map<String, String> with(Map<String, String> base, String key, String value) {
        Map<String, String> copy = new LinkedHashMap<>(base);
        copy.put(key, value);
        return copy;
    }

    private static HttpResult request(String base, String method, String path,
                                      Map<String, String> params, String jsonBody) throws Exception {
        String url = base + path;
        if (params != null && !params.isEmpty()) {
            StringBuilder q = new StringBuilder();
            for (Map.Entry<String, String> e : params.entrySet()) {
                q.append(q.length() == 0 ? '?' : '&');
                q.append(URLEncoder.encode(e.getKey(), StandardCharsets.UTF_8));
                q.append('=');
                q.append(URLEncoder.encode(e.getValue(), StandardCharsets.UTF_8));
            }
            url += q;
        }
        HttpRequest.Builder builder = HttpRequest.newBuilder(URI.create(url))
                .timeout(Duration.ofSeconds(20))
                .header("Accept", "application/json");
        if (jsonBody != null) {
            builder.header("Content-Type", "application/json; charset=utf-8");
            builder.method(method, HttpRequest.BodyPublishers.ofString(jsonBody, StandardCharsets.UTF_8));
        } else {
            builder.method(method, HttpRequest.BodyPublishers.noBody());
        }
        HttpResponse<String> response = CLIENT.send(builder.build(), HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
        JsonObject parsed = null;
        if (response.body() != null && !response.body().isBlank()) {
            try {
                parsed = Json.parseObject(response.body());
            } catch (RuntimeException ignored) {
                parsed = null;
            }
        }
        return new HttpResult(response.statusCode(), parsed, response.body());
    }

    private static HttpResponse<String> rawGet(String url) throws Exception {
        HttpRequest request = HttpRequest.newBuilder(URI.create(url)).timeout(Duration.ofSeconds(10)).GET().build();
        return CLIENT.send(request, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
    }

    private static HttpResponse<String> rawPost(String url, String body) throws Exception {
        HttpRequest request = HttpRequest.newBuilder(URI.create(url)).timeout(Duration.ofSeconds(10))
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(body)).build();
        return CLIENT.send(request, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
    }

    private static HttpResult postRaw(String path, String body) throws Exception {
        return request(coordinatorBase, "POST", path, Map.of(), body);
    }

    private static List<FlightView> getFlights(String airlineCode, LocalDate date) throws Exception {
        return getFlightsFrom(airlineCode, date);
    }

    private static List<FlightView> getFlightsFrom(String airlineCode, LocalDate date) throws Exception {
        HttpResult res = getFrom(airlineCode, "/api/airline/flights", Map.of("date", date.toString()));
        if (res.status() != 200) {
            throw new IllegalStateException("Airline " + airlineCode + " flights failed: " + res.text());
        }
        JsonArray array = res.json().getArray("flights");
        List<FlightView> flights = new ArrayList<>();
        for (int i = 0; i < array.size(); i++) {
            flights.add(FlightView.fromJson(array.getObject(i)));
        }
        return flights;
    }

    private static FlightView find(List<FlightView> flights, String flightNumber) {
        return flights.stream().filter(f -> f.flightNumber().equals(flightNumber)).findFirst().orElse(null);
    }

    // ----------------------------------------------------------- body helpers

    private static JsonObject passenger(String name, String passport) {
        return new JsonObject().put("name", name).put("passportNumber", passport);
    }

    private static JsonArray onePassenger() {
        return new JsonArray().add(passenger("WANG WU", "E55555555"));
    }

    private static JsonArray passengers(int count, String prefix) {
        JsonArray array = new JsonArray();
        for (int i = 1; i <= count; i++) {
            array.add(passenger("TEST " + (char) ('A' + (i - 1) % 26), String.format("%s%07d", prefix, i)));
        }
        return array;
    }

    /** Builds legs array from pairs: (airlineCode, flightNumber, airlineCode, flightNumber, ...). */
    private static JsonArray legs(String... pairs) {
        JsonArray array = new JsonArray();
        for (int i = 0; i + 1 < pairs.length; i += 2) {
            array.add(new JsonObject().put("airlineCode", pairs[i]).put("flightNumber", pairs[i + 1]));
        }
        return array;
    }

    private static JsonObject bookingBody(LocalDate date, JsonArray legs, JsonArray passengers, String pref) {
        return new JsonObject()
                .put("date", date.toString())
                .put("legs", legs)
                .put("passengers", passengers)
                .put("seatPreference", pref);
    }

    // ---------------------------------------------------------- assertions

    private static void section(String title) {
        System.out.println();
        System.out.println("--- " + title + " ---");
    }

    private static void check(String name, boolean condition) {
        if (condition) {
            passed++;
            System.out.println("[PASS] " + name);
        } else {
            failed++;
            System.out.println("[FAIL] " + name);
        }
    }

    private static String errorCode(HttpResult result) {
        return result.errorCode();
    }

    private static String errorCode(String code) {
        return code;
    }

    private static boolean isNonDecreasing(JsonArray trips, String field) {
        BigDecimal prev = null;
        for (int i = 0; i < trips.size(); i++) {
            BigDecimal cur = trips.getObject(i).getDecimal(field);
            if (prev != null && cur.compareTo(prev) < 0) {
                return false;
            }
            prev = cur;
        }
        return true;
    }

    private static boolean isNonDecreasingInt(JsonArray trips, String field) {
        int prev = Integer.MIN_VALUE;
        for (int i = 0; i < trips.size(); i++) {
            int cur = trips.getObject(i).getInt(field);
            if (cur < prev) {
                return false;
            }
            prev = cur;
        }
        return true;
    }

    private static JsonObject findTrip(JsonArray trips, String id) {
        if (id == null) return null;
        for (int i = 0; i < trips.size(); i++) {
            if (id.equals(trips.getObject(i).getString("id"))) {
                return trips.getObject(i);
            }
        }
        return null;
    }

    private static boolean hasFootprint(JsonArray trips, String... flightNumbers) {
        for (int i = 0; i < trips.size(); i++) {
            if (footprintMatches(trips.getObject(i), flightNumbers)) {
                return true;
            }
        }
        return false;
    }

    private static JsonObject findTripByFlights(JsonArray trips, String... flightNumbers) {
        for (int i = 0; i < trips.size(); i++) {
            if (footprintMatches(trips.getObject(i), flightNumbers)) {
                return trips.getObject(i);
            }
        }
        return null;
    }

    private static boolean footprintMatches(JsonObject trip, String... flightNumbers) {
        JsonArray legs = trip.getArray("legs");
        if (legs.size() != flightNumbers.length) {
            return false;
        }
        for (int j = 0; j < flightNumbers.length; j++) {
            if (!legs.getObject(j).getString("flightNumber").equals(flightNumbers[j])) {
                return false;
            }
        }
        return true;
    }

    private static boolean hasTrip(JsonArray trips, String firstFlight, String secondFlight,
                                   String expectedPricePerPerson, String expectedDiscountPercent) {
        for (int i = 0; i < trips.size(); i++) {
            JsonObject trip = trips.getObject(i);
            if (footprintMatches(trip, firstFlight, secondFlight)) {
                return trip.getDecimal("pricePerPerson").compareTo(new BigDecimal(expectedPricePerPerson)) == 0
                        && trip.getDecimal("discountPercent").compareTo(new BigDecimal(expectedDiscountPercent)) == 0;
            }
        }
        return false;
    }

    private static void deleteRecursively(Path dir) {
        if (dir == null || !Files.exists(dir)) {
            return;
        }
        try (Stream<Path> walk = Files.walk(dir)) {
            walk.sorted(Comparator.reverseOrder()).forEach(path -> {
                try {
                    Files.deleteIfExists(path);
                } catch (Exception ignored) {
                    // best effort on Windows
                }
            });
        } catch (Exception ignored) {
            // best effort
        }
    }
}
