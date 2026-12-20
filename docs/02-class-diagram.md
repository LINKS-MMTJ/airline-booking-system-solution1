# 02 · 类图（Domain Model & Design Class Diagram）

> 对应作业 **Analysis：elaborate the conceptual model into a proper domain model, all associations given** 与
> **Design & implementation for the 1st Solution：Class Diagrams**。
> 本文档包含：① 细化后的领域模型类图；② 方案一设计级类图（协调服务器 + 航空公司服务器 + 公共模型）；③ 概念模型 → 实现映射；
> ④ 在 Visio 中重绘所需的关联与多重性清单。

## 1. 概念模型细化说明（Analysis）

原始概念模型包含 `Airport`、`Airline`、`Airplane`、`Seat`、`FlightSeat`、`Flight`、`FlightInstance`、`Calender/Day`、`Passenger`、`Trip`、`OtherFlights`。细化决策如下：

| 概念模型元素 | 细化后的领域/设计元素 | 说明 |
|---|---|---|
| `Airline(Code, Name, OwnDiscount)` | `airline` 表 / `AirlineInfo` | 每家航司一个实例（本系统 3 家：SB/EC/SR）；`OwnDiscount` 是本航司同航司折扣百分比（10 / 8 / 12）。 |
| `Airport(Code, Name, City, Country, ConnectionTime)` | `Airport` record / `airport` 表 | 增加 `connectionMinutes` 表示在该机场中转所需的最短时间；航班通过 `origin_code`、`destination_code` 两次关联到机场。 |
| `Airplane(Type, Name)` | `Airplane` / `airplane` 表（`seat_rows`） | 每架飞机属于一家航司；采用 3-3 单通道布局（A–F 列，`seat_rows` 行），用于生成座位库存。 |
| `Flight(Number, DepartureTime, ArrivalTime, Fare)` | `Flight` / `flight` 表；运行时 `FlightView` | 表示**每日重复的航班计划**；`Fare` 为基础票面价；主键 `(airline_code, flight_number)`。 |
| `Calender / Day(Year, Month, Day)` | `flight_date` / `LocalDate` | 不需要单独的日历表：查询日期由协调服务器校验（今天至未来 365 天），航空公司服务器按需为 `(flight, flight_date)` 生成 `FlightInstance` 与 `FlightSeat`。 |
| `FlightInstance` | `flight_instance` 表 | 某一航班在某一天的具体实例；唯一约束 `(airline_code, flight_number, flight_date)`，ID 形如 `SR-SR104-20261222`。 |
| `Seat(Row, Number, Type)` | `flight_seat` 中的 `row_no / seat_letter / seat_type` | 座位模板由机型布局（3-3）决定：`A/F=WINDOW`、`C/D=AISLE`、`B/E=MIDDLE`。为简化，不单独建 `seat` 模板表，座位类型在生成库存时写入 `flight_seat`。 |
| `FlightSeat(Empty)` | `flight_seat` 表 | 增加 `reservation_id` 外键关联占用它的预订记录；`is_empty = TRUE` 表示可售。 |
| `Passenger(Name, Passport number)` | `booking_passenger` 表 / `PassengerInput`、`PassengerSeat` | 不建立全局乘客账户；每次预订保存乘客快照，并绑定到具体航段的 `reservation` 与座位。 |
| `Trip` | `TripCandidate`（协调服务器内存 DTO，不落库）+ 回执 JSON | 一次行程由 1–2 个航段（`List<FlightView> legs`）、中转信息 `ConnectionInfo`、总时长与 `PricingBreakdown` 组成。 |
| `OtherFlights(AirlineCode, FlightNumber, DepartureTime, ArrivalTime) +Flights` | 跨航司中转的第二航段（也是 `FlightView`） | 不单独建表；`TripCandidate.legs[1]` 即来自另一家航司的衔接航班，`connections[0]` 记录中转机场、最短中转时间与实际停留时间。 |
| （新增）`Reservation` | `reservation` 表 / `ReservationView` | 因为每家航司独立数据库，一个 `Trip` 的每个航段在对应航司数据库中是一条 `Reservation`，通过全局 `booking_ref` 关联；这是实现分布式订单的关键细化。 |
| （新增）`BookingPassenger` | `booking_passenger` 表 / `PassengerSeat`、`SeatAssignment` | 记录某位乘客在某航段上分配到的具体座位（`row_no`、`seat_letter`、`seat_type`）。 |

**本系统可管理的航空公司类型**：每日定时、点对点、单舱位、3-3 座位布局、按航段统一票面价的定期航空公司。若要支持低成本航空（无免费行李/多等级票价）、多舱位宽体机或联程行李直挂，需要扩展 `Seat/Cabin/FareClass` 等模型元素 —— 这符合题目“your final model will decide the type of airlines your system can manage”的要求。

## 2. 细化后的领域模型类图

```mermaid
classDiagram
    direction LR

    class Airline {
        +String code
        +String name
        +BigDecimal ownDiscount
    }

    class Airport {
        +String code
        +String name
        +String city
        +String country
        +int connectionMinutes
    }

    class Airplane {
        +String id
        +String name
        +String type
        +int seatRows
    }

    class Flight {
        +String airlineCode
        +String flightNumber
        +LocalTime departureTime
        +LocalTime arrivalTime
        +BigDecimal fare
        +durationMinutes() int
    }

    class FlightInstance {
        +String id
        +LocalDate flightDate
        +String status
    }

    class FlightSeat {
        +int rowNo
        +String seatLetter
        +SeatPreference seatType
        +boolean isEmpty
    }

    class Reservation {
        +long id
        +String bookingRef
        +SeatPreference seatPreference
        +ReservationStatus status
        +OffsetDateTime createdAt
        +OffsetDateTime cancelledAt
    }

    class BookingPassenger {
        +String passengerName
        +String passportNo
        +int rowNo
        +String seatLetter
        +SeatPreference seatType
    }

    class Trip {
        <<DTO / coordinator>>
        +String id
        +List legs
        +List connections
        +int durationMinutes
        +PricingBreakdown pricing
    }

    class FlightView {
        <<DTO / leg>>
        +airlineCode
        +flightNumber
        +origin
        +destination
        +departureAt
        +arrivalAt
        +fare
        +seats
    }

    class ConnectionInfo {
        +String airportCode
        +String city
        +int requiredMinutes
        +int layoverMinutes
    }

    class SeatAvailability {
        +int total
        +int window
        +int aisle
        +int middle
        +count(SeatPreference) int
    }

    Airline "1" --> "0..*" Airplane : owns
    Airline "1" --> "1..*" Flight : operates
    Airline "1" --> "0..*" Reservation : holds
    Airplane "1" --> "0..*" Flight : "assigned to"
    Airport "1" --> "0..*" Flight : "departs from"
    Airport "1" --> "0..*" Flight : "arrives at"
    Flight "1" --> "0..*" FlightInstance : "instantiated on dates"
    FlightInstance "1" *-- "2..*" FlightSeat : contains
    Reservation "1" --> "1..*" FlightSeat : occupies
    FlightInstance "1" --> "0..*" Reservation : "booked for"
    Reservation "1" *-- "1..*" BookingPassenger : includes
    Trip "1" *-- "1..2" FlightView : legs
    Trip "1" *-- "0..1" ConnectionInfo : connection
    FlightView "1" *-- "1" SeatAvailability : live seats
```

### 2.1 关联与多重性说明

| 关联 | 多重性 | 说明 |
|---|---|---|
| `Airline — Airplane` | 1 : 0..* | 每家航司拥有 2 种机型（如 SB 拥有 A320、B737-800）。 |
| `Airline — Flight` | 1 : 1..* | 航班号前缀与 `airline_code` 共同构成主键；每家航司有自己的航班计划。 |
| `Airport — Flight`（出发/到达） | 1 : 0..*（两次） | 一条航班恰有一个出发机场和一个到达机场；不允许 `origin = destination`（CHECK 约束）。 |
| `Airplane — Flight` | 1 : 0..* | 每个计划航班指定机型，决定 `seat_rows`。 |
| `Flight — FlightInstance` | 1 : 0..* | 一个每日计划航班在每个被查询的日期生成一个实例。 |
| `FlightInstance — FlightSeat` | 1 : 2..*（组合） | 每个实例生成 `seat_rows × 6` 个座位（A320=72、B737-800=84、A321=96）。 |
| `Reservation — FlightSeat` | 1 : 1..* | 一个预订占用 k 个座位（k=乘客数）；取消时清零 `reservation_id` 并恢复 `is_empty`。 |
| `FlightInstance — Reservation` | 1 : 0..* | 不同 `booking_ref` 的多个预订可针对同一实例；同一 `(booking_ref, instance_id)` 唯一。 |
| `Reservation — BookingPassenger` | 1 : 1..*（组合） | 每位乘客一条记录，保存姓名、证件号与该航段座位。 |
| `Trip — FlightView` | 1 : 1..2（组合） | 方案一支持直飞（1 段）或一次中转（2 段）；`TripCandidate` 是协调服务器的组合结果。 |
| `Trip — ConnectionInfo` | 1 : 0..1 | 直飞无中转；中转时记录中转机场、`requiredMinutes`（机场 ConnectionTime）与 `layoverMinutes`（实际停留）。 |

## 3. 方案一设计级类图（Design Class Diagram）

> 说明：`com.airline.common` 为通用工具（JSON、HTTP、校验、异常）；`com.airline.model` 为共享 DTO/record；
> `com.airline.airline` 为航空公司服务器（数据访问 + 本航司库存事务）；`com.airline.coordinator` 为协调服务器（全部跨航司业务逻辑）。

### 3.1 协调服务器（业务逻辑层）

```mermaid
classDiagram
    direction LR

    class CoordinatorServer {
        -CoordinatorHttpServer httpServer
        +start() void
        +port() int
        +close() void
    }

    class CoordinatorHttpServer {
        -CatalogService catalogService
        -TripSearchService tripSearchService
        -BookingService bookingService
        -HttpServer server
        +start() void
        +stop() void
        -handle(HttpExchange) void
        -handleApi(HttpExchange, String) void
        -handleStatic(HttpExchange, String) void
    }

    class StaticResourceHandler {
        <<utility>>
        +serve(HttpExchange, String) boolean
    }

    class CatalogService {
        -AirlineCluster cluster
        -Clock clock
        +meta() JsonObject
        +health() JsonObject
    }

    class TripSearchService {
        -AirlineCluster cluster
        -Clock clock
        +search(Map params) JsonObject
        -buildTrip(LocalDate, List legs, List connections, int passengers) TripCandidate
        -parseAirlines(String raw) List
    }

    class BookingService {
        -AirlineCluster cluster
        -Clock clock
        -SecureRandom random
        +book(JsonObject body) JsonObject
        +getBooking(String ref, String passport) JsonObject
        +cancelBooking(String ref, JsonObject body) JsonObject
        -validateItinerary(List legs) void
        -generateBookingRef(LocalDate, Set codes) String
        -compensate(String ref, List reserved) void
        -loadAndVerify(String ref, String passport) List
    }

    class PriceCalculator {
        <<utility>>
        +calculate(List lines, int passengerCount) PricingBreakdown
    }

    class PricingBreakdown {
        +boolean sameAirline
        +String discountAirlineCode
        +String discountAirlineName
        +BigDecimal discountPercent
        +BigDecimal basePricePerPerson
        +BigDecimal discountPerPerson
        +BigDecimal pricePerPerson
        +int passengerCount
        +BigDecimal baseTotal
        +BigDecimal discountTotal
        +BigDecimal totalPrice
        +toJson() JsonObject
    }

    class PriceLine {
        +String airlineCode
        +String airlineName
        +BigDecimal fare
        +BigDecimal ownDiscount
    }

    class TripCandidate {
        +String id
        +LocalDate date
        +List legs
        +List connections
        +int durationMinutes
        +pricing() PricingBreakdown
        +stops() int
        +toJson(boolean bestPrice, boolean bestTime) JsonObject
    }

    class ConnectionInfo {
        +String airportCode
        +String airportName
        +String city
        +int requiredMinutes
        +int layoverMinutes
    }

    class ReceiptBuilder {
        <<utility>>
        +build(String ref, List reservations, String issuedAt) JsonObject
    }

    class AirlineCluster {
        -Map gateways
        +gateways() Collection
        +contains(String code) boolean
        +find(String code) AirlineGateway
        +codes() Collection
    }

    class AirlineGateway {
        <<interface>>
        +code() String
        +fetchInfo() AirlineInfo
        +fetchFlights(LocalDate date) List
        +reserve(JsonObject request) ReservationView
        +findReservations(String bookingRef) List
        +cancel(long reservationId) ReservationView
    }

    class HttpAirlineGateway {
        -String code
        -String baseUrl
        -HttpClient client
        -send(String method, String path, JsonObject payload) JsonObject
    }

    class AirlineCallException {
        -String code
        -int httpStatus
        -boolean unavailable
        -JsonObject details
    }

    CoordinatorServer --> CoordinatorHttpServer : creates
    CoordinatorServer --> CatalogService : wires
    CoordinatorServer --> TripSearchService : wires
    CoordinatorServer --> BookingService : wires
    CoordinatorServer --> AirlineCluster : wires
    CoordinatorServer --> HttpAirlineGateway : creates
    CoordinatorHttpServer --> StaticResourceHandler : uses
    CoordinatorHttpServer --> CatalogService : delegates
    CoordinatorHttpServer --> TripSearchService : delegates
    CoordinatorHttpServer --> BookingService : delegates
    CatalogService --> AirlineCluster : uses
    CatalogService --> AirlineInfo : aggregates
    TripSearchService --> AirlineCluster : uses
    TripSearchService --> TripCandidate : produces
    TripSearchService --> ConnectionInfo : produces
    TripCandidate --> PricingBreakdown : contains
    TripCandidate --> ConnectionInfo : contains
    PriceCalculator --> PriceLine : consumes
    PriceCalculator --> PricingBreakdown : creates
    ReceiptBuilder --> PriceCalculator : uses
    ReceiptBuilder --> ReservationView : aggregates
    BookingService --> AirlineCluster : uses
    BookingService --> ReceiptBuilder : uses
    BookingService --> AirlineCallException : handles/compensates
    AirlineCluster o-- AirlineGateway : manages
    HttpAirlineGateway ..|> AirlineGateway : implements
    HttpAirlineGateway --> AirlineCallException : throws
    HttpAirlineGateway --> AirlineInfo : fetches
    HttpAirlineGateway --> FlightView : fetches
    HttpAirlineGateway --> ReservationView : reserves/cancels
```

### 3.2 航空公司服务器（数据自治层）

```mermaid
classDiagram
    direction LR

    class AirlineServer {
        -AirlineConfig config
        -AirlineDatabase database
        -AirlineHttpServer httpServer
        +start() void
        +port() int
        +baseUrl() String
        +close() void
    }

    class AirlineConfig {
        +String key
        +String code
        +String name
        +BigDecimal ownDiscount
        +int port
        +String databaseName
        +String dbUser
        +String dbPassword
        +databaseFileBase(Path dataDir) Path
        +defaults(int portOffset) List
        +defaultFor(String key, Path dataDir, Integer portOverride) AirlineConfig
    }

    class AirlineDatabase {
        -JdbcConnectionPool pool
        -Path fileBase
        +getConnection() Connection
        +deleteFiles(Path dataDir, String databaseName) void
        +close() void
        -initSchemaAndSeed(AirlineConfig config) void
        -seed(Connection conn, AirlineConfig config) void
    }

    class AirlineRepository {
        -AirlineDatabase database
        -AirlineConfig config
        -Object instanceLock
        -Object writeLock
        +getAirlineInfo() AirlineInfo
        +getFlights(LocalDate date) List
        +createReservation(String bookingRef, LocalDate date, String flightNumber, SeatPreference pref, List passengers) ReservationView
        +findReservations(String bookingRef) List
        +getReservation(long id) ReservationView
        +cancelReservation(long id) ReservationView
        -ensureInstances(LocalDate date) void
        -createReservationTx(...) ReservationView
        -loadReservation(Connection conn, long id) ReservationView
    }

    class AirlineService {
        -AirlineRepository repository
        -AirlineConfig config
        +info() JsonObject
        +flightsResponse(String dateRaw) JsonObject
        +reserve(JsonObject body) ReservationView
        +findReservations(String bookingRefRaw) JsonObject
        +getReservation(String idRaw) ReservationView
        +cancelReservation(String idRaw) ReservationView
    }

    class AirlineHttpServer {
        -AirlineService service
        -HttpServer server
        -ExecutorService executor
        +start() void
        +port() int
        +stop() void
        -handle(HttpExchange) void
        -route(HttpExchange) void
    }

    class AirlineSeedData {
        <<utility / seed data>>
        +AIRPORTS
        +airplanesFor(String key) List
        +flightsFor(String key) List
    }

    class AirlineInfo {
        <<DTO>>
        +String code
        +String name
        +BigDecimal ownDiscount
        +List airports
    }

    class FlightView {
        <<DTO>>
        +String airlineCode
        +String airlineName
        +BigDecimal ownDiscount
        +String flightNumber
        +LocalDate date
        +Airport origin
        +Airport destination
        +LocalDateTime departureAt
        +LocalDateTime arrivalAt
        +BigDecimal fare
        +SeatAvailability seats
    }

    class ReservationView {
        <<DTO>>
        +long id
        +String bookingRef
        +ReservationStatus status
        +String flightNumber
        +Airport origin
        +Airport destination
        +BigDecimal fare
        +BigDecimal ownDiscount
        +SeatPreference seatPreference
        +List passengers
        +String createdAt
        +String cancelledAt
    }

    AirlineServer --> AirlineConfig : configured by
    AirlineServer --> AirlineDatabase : owns
    AirlineServer --> AirlineHttpServer : owns
    AirlineServer --> AirlineRepository : creates
    AirlineServer --> AirlineService : creates
    AirlineHttpServer --> AirlineService : delegates
    AirlineService --> AirlineRepository : calls
    AirlineRepository --> AirlineDatabase : uses JDBC
    AirlineDatabase --> AirlineSeedData : seeds from
    AirlineRepository --> AirlineInfo : returns
    AirlineRepository --> FlightView : returns
    AirlineRepository --> ReservationView : creates/returns
```

### 3.3 公共模型与工具类（`com.airline.model` / `com.airline.common`）

| 包 | 类 / record | 职责 |
|---|---|---|
| `com.airline.model` | `Airport`、`AirlineInfo`、`SeatAvailability`、`FlightView`、`PassengerInput`、`SeatAssignment`、`PassengerSeat`、`ReservationView` | 跨进程共享的不可变 DTO（Java `record`），每个类提供 `toJson()` / `fromJson()`，构成协调服务器与航司服务器之间的契约。 |
| `com.airline.model` | `SeatPreference`（WINDOW / AISLE / MIDDLE）、`ReservationStatus`（CONFIRMED / CANCELLED） | 枚举。 |
| `com.airline.common` | `ApiException`、`DataAccessException`、`Validation`、`HttpUtil` | 统一错误响应；日期/证件/姓名/乘客/座位偏好校验；HTTP 请求体/JSON/查询参数/响应工具。 |
| `com.airline.common.json` | `Json`、`JsonObject`、`JsonArray`、`JsonException` | 零第三方依赖的轻量 JSON 解析与序列化（实现只使用 JDK + H2，离线可运行）。 |

## 4. 关键方法职责说明（设计说明）

| 类 / 方法 | 职责与关键逻辑 |
|---|---|
| `TripSearchService.search` | 校验参数 → 对所选航司逐个 `fetchFlights(date)`（部分航司失败时记录 `warnings`；全部失败返回 502）→ 过滤余票不足/已起飞的航班 → 生成直飞和“出发城市→中转机场→到达城市（同一机场）”的一次中转候选 → 校验 `departureAt(second) ≥ arrivalAt(first) + destination.connectionMinutes` → 调用 `PriceCalculator` → 按 `price` 或 `time` 排序 → 标记 `bestPriceTripId` / `bestTimeTripId`。 |
| `PriceCalculator.calculate` | 输入 `PriceLine( airlineCode, airlineName, fare, ownDiscount )` 列表与人数。若所有航段 `airlineCode` 相同，则 `discountPercent = ownDiscount`、`discountPerPerson = round(base × pct / 100, 2)`；否则折扣为 0。全部使用 `BigDecimal` 与 `HALF_UP` 保留 2 位小数，浏览器不参与计算。 |
| `BookingService.book` | 重新拉取航班（不信任客户端价格）→ `parseLegs`（1–2 段，校验航司/航班号格式/重复）→ `Validation.parsePassengers` → `validateItinerary`（连续性、无重复机场/返回出发地、中转时间）→ 校验每段 `seats.total` 和 `seats.count(pref) ≥ 人数` → 生成唯一 `bookingRef` → 逐段 `reserve` → 任一段返回异常则 `compensate` 逆序取消已成功航段 → `ReceiptBuilder.build`。 |
| `BookingService.cancelBooking` | `loadAndVerify`：向三家航司 `findReservations(ref)` 聚合并校验“存在 + 证件号匹配任一乘机人”，否则统一 404；对 CONFIRMED 航段逐个 `cancel(reservationId)`；返回更新回执。重复取消直接返回已取消回执（幂等）。 |
| `ReceiptBuilder.build` | 按 `departureAt` 排序航段；汇总乘客名单、每个航段座位；用 `PriceCalculator` 重新计算价格明细；状态判定：全部 CONFIRMED→`CONFIRMED`，全部 CANCELLED→`CANCELLED`，否则 `PARTIALLY_CANCELLED`；取最早 `createdAt` 作为出票时间、最晚 `cancelledAt` 作为取消时间。 |
| `AirlineRepository.ensureInstances` | 在 `instanceLock` 下检查某日期是否已有全部 `flight_instance`；缺失时在事务中批量创建实例和 `flight_seat`（每排 A–F 列，按列映射座位类型）。按需生成避免了预先构造未来一年全部座位数据。 |
| `AirlineRepository.createReservation` | 在 `writeLock` + JDBC 事务中执行：加载实例与航班 → 检查重复预订 → 统计各类型余票 → 查询同类型空座（按排号、列字母升序取前 n 个）→ 插入 `reservation`（返回自增 ID）→ 为每位乘客插入 `booking_passenger` 并 `UPDATE flight_seat SET is_empty=FALSE, reservation_id=? WHERE ... AND is_empty=TRUE`（断言影响行数=1）→ 提交；任何异常回滚。 |
| `AirlineRepository.cancelReservation` | 在 `writeLock` + 事务中：读取预订（不存在→404；已取消→幂等返回）→ `UPDATE flight_seat SET is_empty=TRUE, reservation_id=NULL WHERE reservation_id=?` → 更新 `reservation.status='CANCELLED'` 与 `cancelled_at` → 提交并返回最新 `ReservationView`。 |
| `HttpAirlineGateway` | 封装 JDK `HttpClient`：连接超时 2s、请求超时 6s；解析航司错误 JSON 为 `AirlineCallException(code, message, httpStatus, unavailable, details)`；网络异常/超时统一为 `unavailable=true`（对应 502）。 |
| `CoordinatorHttpServer` | 对外公开 7 个端点（见 README），同时从 classpath `/web` 托管 Vue 3 前端（含 CSP、X-Frame-Options、nosniff 等安全响应头）。浏览器不直接访问航司服务器。 |

## 5. 在 Visio 中重绘类图的要点（供书面报告使用）

1. **领域类图（第 2 节）**：矩形类框分三栏（类名 / 属性 / 方法），按以下 15 条关联连线并标注多重性：
   - `Airline 1 ── 0..* Airplane`（owns）
   - `Airline 1 ── 1..* Flight`（operates）
   - `Airline 1 ── 0..* Reservation`（holds）
   - `Airplane 1 ── 0..* Flight`（assigned to）
   - `Airport 1 ── 0..* Flight`（departs from）
   - `Airport 1 ── 0..* Flight`（arrives at）
   - `Flight 1 ── 0..* FlightInstance`（instantiated on dates）
   - `FlightInstance 1 ◆── 2..* FlightSeat`（组合）
   - `Reservation 1 ── 1..* FlightSeat`（occupies）
   - `FlightInstance 1 ── 0..* Reservation`（booked for）
   - `Reservation 1 ◆── 1..* BookingPassenger`（组合）
   - `Trip 1 ◆── 1..2 FlightView`（legs）
   - `Trip 1 ◆── 0..1 ConnectionInfo`（connection）
   - `FlightView 1 ◆── 1 SeatAvailability`（live seats）
   - `Airline 1 ── 1..* Airport`（served airports，经由 Flight 推导；可在图中用派生关联虚线标注）
2. **方案一设计类图（第 3.1 / 3.2 节）**：按三个包分组（可用 Visio 包/命名空间容器）：
   - `coordinator`：`CoordinatorServer`、`CoordinatorHttpServer`、`StaticResourceHandler`、`CatalogService`、`TripSearchService`、`BookingService`、`PriceCalculator`、`ReceiptBuilder`、`PricingBreakdown`、`PriceLine`、`TripCandidate`、`ConnectionInfo`、`AirlineCluster`、`AirlineGateway`、`HttpAirlineGateway`、`AirlineCallException`；
   - `airline`：`AirlineServer`、`AirlineConfig`、`AirlineDatabase`、`AirlineRepository`、`AirlineService`、`AirlineHttpServer`、`AirlineSeedData`；
   - `common/model`：`Json/JsonObject/JsonArray`、`HttpUtil`、`Validation`、`ApiException`、以及共享 DTO。
   依赖箭头：`CoordinatorServer → CoordinatorHttpServer`，`CoordinatorHttpServer → 三个 Service`，`BookingService/TripSearchService/CatalogService → AirlineCluster`，`AirlineCluster ◆── AirlineGateway`，`HttpAirlineGateway ⇢ AirlineGateway`（实现），`AirlineHttpServer → AirlineService → AirlineRepository → AirlineDatabase`。
3. **体现瘦客户端架构**：在类图右侧加一个注释框或 `Boundary` 类 `Browser (Vue 3 SPA)`，仅通过 `CoordinatorHttpServer` 的 REST 接口交互，**不要**把 `PriceCalculator`、`BookingService` 等类画到浏览器包中 —— 这是方案一与方案二（厚客户端）在类图上的根本区别。
