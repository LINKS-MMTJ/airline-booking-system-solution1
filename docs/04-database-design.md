# 04 · 数据库设计（Database Design）

> 对应作业 **Design：First the database must be designed. To simplify the project we assume that all airlines use the same database model. However, some use Oracle, others MySQL.** 与 **For testing three airlines (database accounts) should be used.**

## 1. 设计原则

1. **每家航空公司一个独立数据库/账户**：方案一中三家航司服务器分别连接自己的数据库文件（`airline-a.mv.db`、`airline-b.mv.db`、`airline-c.mv.db`），使用独立账号；任何航司都不能直接访问其他航司的表。
2. **共享同一数据模型**：三家航司使用完全相同的 8 张表结构，便于统一 SQL/DAO；实际部署时可以把 H2 替换为 MySQL 或 Oracle 账户（参见 `db/schema-mysql.sql`、`db/schema-oracle.sql`）。
3. **参考数据按航司保存**：`airport` 表在每家航司数据库中各有一份（10 个机场及最短中转时间）；`airline` 表只有本航司的一行；`airplane`、`flight` 为本航司数据。
4. **每日航班实例按需生成**：`flight` 保存每日重复的航班计划；首次查询某日期时，航司服务器在事务中生成该日期的 `flight_instance` 及对应座位 `flight_seat`，避免预先存储一年的大量空数据。
5. **货币与时间**：金额使用 `DECIMAL(10,2)` / `BigDecimal`（人民币 CNY）；日期时间在 Java 层使用 `LocalDate` / `LocalDateTime`（航班计划为当地时间），审计时间 `created_at` / `cancelled_at` 使用 UTC `TIMESTAMP WITH TIME ZONE` / `OffsetDateTime`。
6. **本实验数据库选型**：使用纯 Java 嵌入式 **H2 2.2.224**（`lib/h2-2.2.224.jar`），无需安装数据库服务、离线可运行、支持标准 SQL 与事务；JDBC 访问集中在 `AirlineRepository`，迁移到 MySQL/Oracle 只需更换 JDBC URL、驱动与少量方言。

## 2. 三个数据库账户（航空公司独立库存）

| 航空公司 | 代码 | 服务器端口 | 数据库文件（默认 `data/` 目录） | 数据库账号 | 密码（仅实验用） | OwnDiscount |
|---|---|---|---|---|---|---|
| 天桥航空 SkyBridge | `SB` | 8101 | `airline-a.mv.db` | `sb_user` | `sb_pass_2026` | 10% |
| 东云航空 EastCloud | `EC` | 8102 | `airline-b.mv.db` | `ec_user` | `ec_pass_2026` | 8% |
| 丝路航空 SilkRoad | `SR` | 8103 | `airline-c.mv.db` | `sr_user` | `sr_pass_2026` | 12% |

JDBC URL 形如：`jdbc:h2:file:<绝对路径>/airline-a;DB_CLOSE_ON_EXIT=FALSE;LOCK_TIMEOUT=5000`（见 `AirlineDatabase.java`）。账号密码仅用于本地实验演示，不是生产凭据。

## 3. E-R 图

```mermaid
erDiagram
    AIRLINE ||--o{ AIRPLANE : owns
    AIRLINE ||--o{ FLIGHT : operates
    AIRLINE ||--o{ RESERVATION : holds
    AIRPLANE ||--o{ FLIGHT : assigned_to
    AIRPORT ||--o{ FLIGHT : departure_of
    AIRPORT ||--o{ FLIGHT : arrival_of
    FLIGHT ||--o{ FLIGHT_INSTANCE : instantiated_as
    FLIGHT_INSTANCE ||--o{ FLIGHT_SEAT : contains
    FLIGHT_INSTANCE ||--o{ RESERVATION : booked_for
    RESERVATION ||--o{ FLIGHT_SEAT : occupies
    RESERVATION ||--o{ BOOKING_PASSENGER : includes
```

> 说明：`AIRPORT` 与 `FLIGHT` 之间有两条外键关联（`origin_code` 与 `destination_code`）；`FLIGHT_SEAT.reservation_id` 可空（未售出时为 NULL）。

## 4. 表结构字典

### 4.1 `airline` — 航空公司

| 列名 | 类型 | 约束 | 说明 |
|---|---|---|---|
| `code` | VARCHAR(4) | PK | 航司代码（SB / EC / SR） |
| `name` | VARCHAR(80) | NOT NULL | 航司名称 |
| `own_discount` | DECIMAL(5,2) | NOT NULL, CHECK 0..100 | 全程同一航司时的折扣百分比 |

### 4.2 `airport` — 机场

| 列名 | 类型 | 约束 | 说明 |
|---|---|---|---|
| `code` | VARCHAR(4) | PK | IATA 三字码（PEK、PVG、URC…） |
| `name` | VARCHAR(100) | NOT NULL | 机场全称 |
| `city` | VARCHAR(60) | NOT NULL | 所在城市（搜索按城市匹配） |
| `country` | VARCHAR(60) | NOT NULL | 国家 |
| `connection_time_min` | INT | NOT NULL, CHECK ≥ 0 | 在该机场中转所需最短时间（分钟），即概念模型中的 `ConnectionTime` |

本实验 10 个机场及最短中转时间：北京 PEK 60、上海 PVG 60、广州 CAN 60、成都 CTU 50、西安 XIY 45、昆明 KMG 45、乌鲁木齐 URC 50、深圳 SZX 45、杭州 HGH 45、武汉 WUH 45。

### 4.3 `airplane` — 机型/飞机

| 列名 | 类型 | 约束 | 说明 |
|---|---|---|---|
| `id` | VARCHAR(16) | PK | 如 `SB-A320`、`SR-B738` |
| `airline_code` | VARCHAR(4) | FK → airline | 所属航司 |
| `name` | VARCHAR(60) | NOT NULL | 展示名称（如“空客 A320”） |
| `type` | VARCHAR(40) | NOT NULL | 机型代码（A320 / B737-800 / A321） |
| `seat_rows` | INT | NOT NULL, CHECK > 0 | 排数；与 6 列（A–F）相乘得到总座位数 |

座位布局（3-3）：每排 `A B C | D E F`；`A/F = WINDOW`（靠窗）、`C/D = AISLE`（靠过道）、`B/E = MIDDLE`（中间）。A320=12 排=72 座；B737-800=14 排=84 座；A321=16 排=96 座。

### 4.4 `flight` — 航班计划（每日重复）

| 列名 | 类型 | 约束 | 说明 |
|---|---|---|---|
| `airline_code` | VARCHAR(4) | PK(复合), FK → airline | 航司代码 |
| `flight_number` | VARCHAR(8) | PK(复合) | 航班号（SB101、EC105、SR102…），全局唯一所以实际主键也可仅用 flight_number，本设计采用复合键 |
| `origin_code` | VARCHAR(4) | FK → airport | 出发机场 |
| `destination_code` | VARCHAR(4) | FK → airport | 到达机场，CHECK ≠ origin |
| `departure_time` | TIME | NOT NULL | 每日起飞时刻（当地时间） |
| `arrival_time` | TIME | NOT NULL | 每日到达时刻（若 ≤ 起飞时刻由应用层视为次日到达） |
| `fare` | DECIMAL(10,2) | NOT NULL, CHECK > 0 | 每人票面价 |
| `airplane_id` | VARCHAR(16) | FK → airplane | 执飞机型 |

索引：`idx_flight_route(origin_code, destination_code)`（按路线查询计划）。

### 4.5 `flight_instance` — 航班实例（某一天）

| 列名 | 类型 | 约束 | 说明 |
|---|---|---|---|
| `id` | VARCHAR(40) | PK | 如 `SR-SR104-20261222` |
| `airline_code` | VARCHAR(4) | NOT NULL | 航司代码 |
| `flight_number` | VARCHAR(8) | NOT NULL | 航班号 |
| `flight_date` | DATE | NOT NULL | 航班日期 |
| `status` | VARCHAR(12) | NOT NULL DEFAULT 'SCHEDULED' | 实例状态（保留扩展） |

约束：`UNIQUE(airline_code, flight_number, flight_date)`；`FK(airline_code, flight_number) → flight`。索引：`idx_instance_date(flight_date)`。

### 4.6 `flight_seat` — 航班座位库存（每实例 × 每座）

| 列名 | 类型 | 约束 | 说明 |
|---|---|---|---|
| `instance_id` | VARCHAR(40) | PK(复合), FK → flight_instance | 所属航班实例 |
| `row_no` | INT | PK(复合) | 排号（1..seat_rows） |
| `seat_letter` | VARCHAR(2) | PK(复合) | 列字母（A–F） |
| `seat_type` | VARCHAR(8) | NOT NULL, CHECK IN ('WINDOW','AISLE','MIDDLE') | 座位类型 |
| `is_empty` | BOOLEAN | NOT NULL DEFAULT TRUE | 是否可售（TRUE=空） |
| `reservation_id` | BIGINT | NULL, FK → reservation | 占用该座位的预订（`reservation.id`） |

索引：`idx_flight_seat_empty(instance_id, is_empty, seat_type)`（余票统计与选座的核心索引）。`reservation_id` 非空时行一定 `is_empty=FALSE`，取消时同时置空/置真。

### 4.7 `reservation` — 预订记录（每航司 × 每航段一条）

| 列名 | 类型 | 约束 | 说明 |
|---|---|---|---|
| `id` | BIGINT | PK, 自增（H2 identity） | 航司内部预订记录号，用于取消/补偿 |
| `booking_ref` | VARCHAR(24) | NOT NULL | 协调服务器生成的全局订单号（如 `BK261222-K7M2QX`） |
| `airline_code` | VARCHAR(4) | NOT NULL, FK → airline | 本航司代码 |
| `instance_id` | VARCHAR(40) | NOT NULL, FK → flight_instance | 预订的航班实例 |
| `seat_preference` | VARCHAR(8) | NOT NULL | WINDOW / AISLE / MIDDLE |
| `status` | VARCHAR(12) | NOT NULL DEFAULT 'CONFIRMED', CHECK IN ('CONFIRMED','CANCELLED') | 预订状态 |
| `created_at` | TIMESTAMP WITH TIME ZONE | NOT NULL | 创建时间（UTC） |
| `cancelled_at` | TIMESTAMP WITH TIME ZONE | NULL | 取消时间（UTC） |

约束：`UNIQUE(booking_ref, instance_id)`（同一订单不能重复预订同一航班实例）；索引 `idx_reservation_ref(booking_ref)`（按订单号聚合查询）。

### 4.8 `booking_passenger` — 预订乘客与分配座位

| 列名 | 类型 | 约束 | 说明 |
|---|---|---|---|
| `id` | BIGINT | PK, 自增 | 乘客记录号 |
| `reservation_id` | BIGINT | NOT NULL, FK → reservation | 所属预订 |
| `passenger_name` | VARCHAR(80) | NOT NULL | 乘机人姓名（快照） |
| `passport_no` | VARCHAR(24) | NOT NULL | 证件号码（大写规范化） |
| `row_no` | INT | NOT NULL | 分配到的排号 |
| `seat_letter` | VARCHAR(2) | NOT NULL | 分配到的列 |
| `seat_type` | VARCHAR(8) | NOT NULL | 分配到的座位类型 |

约束：`UNIQUE(reservation_id, passport_no)`（同一航段同一证件只能出现一次）。

## 5. 关键数据操作与事务设计

### 5.1 查询某日航班与余票（读）

```sql
SELECT f.airline_code, al.name, al.own_discount, f.flight_number, fi.id AS instance_id, fi.flight_date,
       f.departure_time, f.arrival_time, f.fare, ...
       (SELECT COUNT(*) FROM flight_seat fs WHERE fs.instance_id = fi.id AND fs.is_empty = TRUE) AS avail_total,
       (SELECT COUNT(*) FROM flight_seat fs WHERE fs.instance_id = fi.id AND fs.is_empty = TRUE AND fs.seat_type = 'WINDOW') AS avail_window,
       ...
FROM flight_instance fi
JOIN flight f  ON f.airline_code = fi.airline_code AND f.flight_number = fi.flight_number
JOIN airline al ON al.code = f.airline_code
JOIN airplane ap ON ap.id = f.airplane_id
JOIN airport o  ON o.code = f.origin_code
JOIN airport d  ON d.code = f.destination_code
WHERE fi.airline_code = ? AND fi.flight_date = ?;
```

### 5.2 按需实例化（`ensureInstances`）

- 在 `AirlineRepository.instanceLock` 内执行；先统计当日实例数，若少于航班计划数，则在事务内为缺失的 `(flight, date)` 插入 `flight_instance`，并批量插入 `flight_seat`（`seat_rows × 6` 行）。
- 首次查询某日期的成本约为 20–25 个航班 × 72–96 座 ≈ 1,600–2,300 行批量插入；后续查询直接命中。

### 5.3 创建预订（`createReservation`，单个航司内原子）

1. 进入 `writeLock` 与 JDBC 事务（`autoCommit=false`）。
2. 查询实例/航班（`flightNumber + date`）；若不存在 → `FLIGHT_NOT_FOUND`。
3. 检查同 `(booking_ref, instance_id)` 是否已存在 → `DUPLICATE_BOOKING`。
4. 统计空座：总数与各类型数量；不足 → `409 SEAT_UNAVAILABLE`（带 `available` 明细）。
5. 按 `ORDER BY row_no, seat_letter` 取所需数量的同类型空座（不要求连座）。
6. 插入 `reservation` 获取自增 `id`。
7. 对每位乘客：插入 `booking_passenger`；执行
   `UPDATE flight_seat SET is_empty=FALSE, reservation_id=? WHERE instance_id=? AND row_no=? AND seat_letter=? AND is_empty=TRUE`，断言影响行数 = 1。
8. `COMMIT`；任何异常 `ROLLBACK` 并转换为 `ApiException` / `DataAccessException`。

`AirlineHttpServer` 使用固定线程池（8 线程）处理请求，因此对同一数据库存在并发请求；`writeLock` 将同一航司服务器进程内的“预订/取消”串行化，`instanceLock` 串行化实例生成；JDBC 事务保证崩溃/异常时不留下半成品。若未来同一航司数据库被多个服务进程共享，可将 `writeLock` 替换为数据库行锁（`SELECT ... FOR UPDATE`）。

### 5.4 取消预订（`cancelReservation`）

1. 进入 `writeLock` 与事务；读取预订（不存在→404；已是 CANCELLED→直接提交返回，保证幂等）。
2. `UPDATE flight_seat SET is_empty = TRUE, reservation_id = NULL WHERE reservation_id = ?`。
3. `UPDATE reservation SET status = 'CANCELLED', cancelled_at = ? WHERE id = ?`。
4. 重新读取完整 `ReservationView` 并 `COMMIT`。`booking_passenger` 历史保留，用于回执展示“座位已释放”及乘客信息。

## 6. DDL 脚本与迁移说明

| 文件 | 说明 |
|---|---|
| `db/schema-h2.sql` | 实际运行版本使用的 H2 DDL（与 `AirlineDatabase.DDL` 内嵌 SQL 一致）。 |
| `db/schema-mysql.sql` | 同一模型的 MySQL 8.x 参考 DDL（`AUTO_INCREMENT`、`DATETIME(3)`、`ENGINE=InnoDB`、`utf8mb4`）。 |
| `db/schema-oracle.sql` | 同一模型的 Oracle 19c+ 参考 DDL（`VARCHAR2`、`NUMBER`、`GENERATED BY DEFAULT AS IDENTITY`、`BOOLEAN→NUMBER(1)`、`TIME→VARCHAR2(8)`）。 |

**MySQL / Oracle 迁移注意**：
- 若由 MySQL 保存 `flight.departure_time`（`TIME`），JDBC 可直接读写 `LocalTime`；Oracle 的 `VARCHAR2(8)` 需要 `AirlineRepository` 在参数/结果映射处做 `LocalTime ↔ String` 适配（或改用 `INTERVAL DAY(0) TO SECOND(0)`）。
- MySQL 的 `BOOLEAN` 为 `TINYINT(1)`，`is_empty = TRUE` 仍可用；Oracle 的 `NUMBER(1)` 需要在 SQL 中使用 `is_empty = 1` / `0`（或建立视图/适配 SQL）。
- 自增主键：MySQL `AUTO_INCREMENT`、Oracle `GENERATED BY DEFAULT AS IDENTITY` 均支持 `Statement.RETURN_GENERATED_KEYS`。
- 建议按航司配置 JDBC URL/驱动（例如通过环境变量或配置文件），保持 `AirlineRepository` 依赖的接口不变。

## 7. 演示数据概览

| 航司 | 机型（座位数） | 每日航班数 | 典型航线 |
|---|---|---|---|
| SB 天桥航空（10%） | A320（72）、B737-800（84） | 21 | 北京枢纽：PEK↔PVG/XIY/KMG/CAN/URC/SZX/HGH/WUH/CTU |
| EC 东云航空（8%） | A320（72）、A321（96） | 24 | 上海枢纽：PVG↔PEK/CTU/KMG/CAN/SZX/WUH/HGH，及 CTU/SZX/CAN/KMG 间 |
| SR 丝路航空（12%） | B737-800（84）、A320（72） | 25 | 西安枢纽：XIY↔URC/KMG/PEK/PVG/CAN/HGH/WUH/CTU，及 URC→KMG 等 |

**演示推荐查询（默认日期 = 今天 + 2 天，任意日期均可用）：**

| 查询 | 结果要点 |
|---|---|
| 乌鲁木齐 → 昆明（2 人，按价格） | 6 个行程。最低价 `SR104+SR106`（同航司 12% 折扣）¥1,654.40/人，总价 ¥3,308.80；最快直飞 `SR121` 3小时20分 ¥1,936/人；跨航司 `SR102+SB106` ¥1,880/人无折扣。 |
| 乌鲁木齐 → 昆明（按时间） | 第一项直飞 `SR121`（200 分钟）；最低价仍标记 `SR104+SR106`。 |
| 北京 → 昆明（按价格 vs 按时间） | 按时间为直飞 `SB105`（3.5 小时，¥1,710/人）；按价格为 `SR111+SR106` 同航司组合（14:00–21:10，¥1,337.60/人）。 |
| 乌鲁木齐 → 杭州 | 仅显示合法经西安中转的 `SR104+SR125`、`SR102+SR125`；`SR104+SR117`（15 分钟）与 `SR102+SR117` 因中转不足被排除。 |
| 乌鲁木齐 → 北京 | 包含西安恰好 45 分钟中转的 `SR102+SB108`（边界合法）。 |
| 广州 → 昆明 | 排除西安 25 分钟的 `SR116+SB106`，保留 70 分钟的 `SR116+SR106` 与直飞 `EC122`。 |
