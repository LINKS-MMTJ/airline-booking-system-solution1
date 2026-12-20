# 06 · 需求追踪表（Requirement Traceability · 方案一）

> 将题目中的每条要求映射到具体实现位置与验证证据，便于验收与撰写书面报告。

## 1. 功能需求

| 编号 | 题目要求 | 实现位置 | 验证证据 |
|---|---|---|---|
| R-01 | 客户打开页面可选择出发城市与到达城市 | `web/index.html` 搜索面板（#from-city / #to-city，城市列表来自 `/api/meta`）；`CatalogService.meta` | `SelfTest` 第 1 节验证 10 个城市；UI 截图 `docs/screenshots/01-home.png` |
| R-02 | 选择出发日期 | 搜索面板日期输入（min/max 来自元数据）；`TripSearchService` 校验今天至未来 365 天 | `SelfTest` 第 4/8 节；UI 截图 |
| R-03 | 选择航空公司（可多选） | 航司卡片（可多选、全选/取消全选）；`/api/trips?airlines=`；`TripSearchService.parseAirlines` | `SelfTest` 第 4 节：仅选 SB / 仅选 EC / SB,EC 过滤验证 |
| R-04 | 按价格或行程总时间排序 | 搜索面板“价格最低 / 时间最短”排序卡片；`CoordinatorHttpServer` → `TripSearchService` 服务端排序；`sort=price|time` | `SelfTest` 第 3 节：两种排序及顺序断言 |
| R-05 | 选择乘机人数 | 乘客人数下拉（1–9）；`Validation.MAX_PASSENGERS`；`/api/trips`、`/api/bookings` 校验 | `SelfTest` 第 5/8 节 |
| R-06 | 仅考虑余票足够的航班 | `TripSearchService` 过滤 `seats.total < passengers`；`BookingService` 预检；航司 `createReservation` 事务内再次校验 | `SelfTest` 第 5 节：余票 5/4 边界（6 人/5 人/4 人搜索）与绕过搜索直接预订返回 409 |
| R-07 | 可组合不同航空公司的航班（联程） | `TripSearchService` 生成直飞 + 一次中转候选（`legs[0]`、`legs[1]` 可来自不同航司）；`BookingService` 逐段调用不同航司预订并聚合回执 | `SelfTest` 第 3/7 节：`SR102+SB106`、`SB101+EC105` 等跨航司行程；`SR` 与 `SB` 数据库各存一条记录 |
| R-08 | 组合航班时考虑中转机场的 ConnectionTime | `airport.connection_time_min`；`TripSearchService` 校验 `second.departureAt ≥ first.arrivalAt + connectionMinutes`；`BookingService.validateItinerary` 二次校验；`ConnectionInfo` 显示最短/实际停留 | `SelfTest` 第 4 节：15/25 分钟被排除、恰好 45/50 分钟被接受、70/105 分钟被接受；UI 中转徽标 |
| R-09 | 同一航司所有航班时按 OwnDiscount(%) 降价 | `airline.own_discount`；`PriceCalculator.calculate`（`BigDecimal`，HALF_UP 2 位）；`PricingBreakdown`；回执 `pricing` 明细 | `SelfTest` 第 2/3/6/7 节：SR 12% 1900→1672.00、SB 10% 1560→1404.00、EC 8% 1300→1196.00；混合航司 0% |
| R-10 | 预订行程：选择搜索到的行程 | 结果卡片“选择此行程” → `app.js::openBooking` 展示已选行程摘要与价格预览 | E2E（Playwright/Chrome）与 `docs/screenshots/03-booking.png` |
| R-11 | 预订子用例：选择座位偏好（靠窗/过道/中间） | 预订弹窗 03 座位偏好三卡片（显示各航段可用数量）；`SeatPreference`；航司 `flight_seat.seat_type` 分配 | `SelfTest` 第 6/7 节：WINDOW / AISLE 分配断言；第 5/10 节座位不足校验；截图 03 |
| R-12 | 预订子用例：录入乘客数据 | 预订弹窗 02 乘客信息（每位乘客姓名 + 证件号码，随人数动态生成）；`Validation.parsePassengers` | `SelfTest` 第 6/8 节（合法中文姓名、证件格式、重复证件等）；截图 03 |
| R-13 | 预订子用例：提交预订并获取回执 | `POST /api/bookings` → `BookingService.book` → `ReceiptBuilder.build`；回执页（状态横幅、订单号、行程单、乘客与座位、费用明细、打印） | `SelfTest` 第 6/7 节；截图 04 |
| R-14 | 取消行程（Cancel a trip） | 回执页“取消订单”→ 二次确认 → `POST /api/bookings/{ref}/cancel` → `BookingService.cancelBooking` → 各航司释放座位并置 CANCELLED → 返回更新回执 | `SelfTest` 第 6/7 节：取消、幂等重复取消、错误证件 404、库存恢复；截图 05 |
| R-15 | 其他可考虑用例 | ① 管理预订/回执查询（订单号+证件号）；② 航司服务健康状态显示；③ 打印回执；④ 离线航司搜索降级告警；⑤ 空结果快捷换日期 | `SelfTest` 第 1/6/7 节；截图 06 |
| R-16 | 三家航空公司（数据库账户）用于测试 | `AirlineConfig.defaults`：SB/EC/SR，独立端口 8101–8103、独立 H2 文件、独立数据库账号（`sb_user` / `ec_user` / `sr_user`） | 启动输出；`data/airline-a/b/c.mv.db`；`SelfTest` 第 6/7 节“数据隔离”断言 |
| R-17 | 每家航司拥有自己的数据库 | `AirlineDatabase` 每航司独立连接池与文件；`AirlineRepository` 只操作本航司数据库；`AirlineServer` 独立进程/端口 | 代码结构；`SelfTest` 中直接查询航司 API 验证各自数据 |

## 2. 分析与设计交付物

| 编号 | 题目要求 | 交付物 |
|---|---|---|
| D-01 | Analysis：细化概念模型为领域模型，给出全部关联；模型决定可管理的航司类型 | `docs/02-class-diagram.md` 第 1–2 节（细化说明、领域类图、15 条关联与多重性、适用航司类型及扩展方向） |
| D-02 | Use Case Diagram & Use Case Description | `docs/01-use-case.md`（用例图 + UC-01～UC-05 描述 + UI/API/类映射） |
| D-03 | 数据库设计（各航司同一数据模型；Oracle/MySQL 说明） | `docs/04-database-design.md`、`db/schema-h2.sql`、`db/schema-mysql.sql`、`db/schema-oracle.sql` |
| D-04 | 方案一设计：类图 | `docs/02-class-diagram.md` 第 3 节（协调服务器、航司服务器、公共模型设计类图） |
| D-05 | 方案一时序图 | `docs/03-sequence-diagrams.md`（搜索、预订成功、预订失败补偿、取消、查询共 5 张） |
| D-06 | 方案一 Java 编码 | `src/main/java/com/airline/`（42 个 Java 源文件，JDK 21 语法；`com.airline.Launcher` 入口）与 `src/main/resources/web/`（Vue 3 前端） |
| D-07 | 浏览器端使用 Vue 3 | `web/vendor/vue.global.prod.js`（Vue 3.5.13，本地运行时，非 CDN）、`web/index.html`（模板）、`web/app.js`（Composition API 逻辑）、`web/styles.css` |
| D-08 | Java 工具选择（Eclipse 推荐） | 提供 `.project` / `.classpath`（Eclipse 可直接导入）、`pom.xml`（Maven 可选）、`lib/h2-2.2.224.jar`；同时提供无 Maven/Gradle 的 `build.bat`/`run.bat`/`test.bat` 与 `build.sh`/`run.sh`/`test.sh` |
| D-09 | 方案一架构说明（含 ATAM 讨论材料） | `docs/05-architecture.md` |
| D-10 | 书面/口头报告支撑材料 | `README.md`、`docs/` 全部文档、`docs/screenshots/` 7 张实际运行截图、`src/test/java/com/airline/SelfTest.java`（168 项自动断言） |

## 3. 题目架构图对应

| 题目架构图元素 | 本实现 |
|---|---|
| Client（thin client） | 浏览器 + Vue 3 SPA（`web/`），只通过公共 REST API 交互 |
| Server（Coordination work is done here） | `CoordinatorServer` / `CoordinatorHttpServer` + `CatalogService` / `TripSearchService` / `BookingService` / `PriceCalculator` / `ReceiptBuilder` |
| Airline Server A / B / C | 三个 `AirlineServer` 实例（SB :8101、EC :8102、SR :8103），各自运行 `AirlineHttpServer`、`AirlineService`、`AirlineRepository`、`AirlineDatabase` |
| DB A / B / C | `data/airline-a.mv.db`（`sb_user`）、`data/airline-b.mv.db`（`ec_user`）、`data/airline-c.mv.db`（`sr_user`） |

## 4. 非功能与质量属性

| 质量属性 | 本实现的措施 | 证据/说明 |
|---|---|---|
| 安全性 | 业务规则与价格全部服务端计算；预订时重新拉取航班与计价；服务端 + 航司双重校验；错误统一 JSON 不泄露内部信息；静态资源路径穿越防护；前端 CSP / X-Frame-Options / nosniff；查询/取消需证件号且失败统一 404 | `SelfTest` 第 1、8 节；`05-architecture.md` 6.1；已知限制：无 TLS、内部 API 无认证、无限流 |
| 性能 | 协调服务器无状态 + 固定线程池；航司连接池（H2 `JdbcConnectionPool` 12 连接）；余票统计走 `idx_flight_seat_empty` 索引；航司写操作使用锁 + 事务避免超卖；按需实例化减少预置数据 | 本地 smoke/E2E 响应正常；并发测试（8 线程抢 1 座，恰好 1 成功 7 冲突）；增长分析见 `05-architecture.md` 6.1 |
| 可修改性 | 分层分包；`AirlineGateway` 接口；`AirlineRepository` 隔离 SQL；`PriceCalculator` 独立；三套 DDL；前端与后端契约解耦 | `02-class-diagram.md`；`SelfTest` 包含内存 Stub 网关替换测试（第 9 节）证明网关可替换 |
| 可靠性/一致性 | 单航司本地事务 + 进程内锁；跨航司 Saga 补偿；取消幂等；查询/取消对离线航司保守失败 | `SelfTest` 第 9 节确定性补偿、第 10 节并发补偿不变量（无座位泄漏） |
| 可用性/易用性 | 默认填充演示查询；结果卡片标签（最低总价/时间最短/直飞/中转/同航司优惠）；中文错误提示；客户端即时格式校验；响应式布局（桌面与 390px 移动端实测）；空状态/加载骨架/告警/Toast | E2E 截图 `docs/screenshots/`；`SelfTest` 静态资源检查 |

## 5. 已知限制与边界（诚实声明）

1. **数据库产品**：题目提到航司可能使用 Oracle 或 MySQL；本实现为离线可运行使用三家航司各自的 H2 数据库账户，并保持同一数据模型，提供 MySQL/Oracle 参考 DDL 与迁移说明；未在真实 Oracle/MySQL 实例上运行。
2. **中转次数**：搜索与预订最多支持一次中转（2 个航段）；中转必须在同一机场、同一自然日内完成；不支持跨日过夜中转、开口程、往返程。
3. **航班计划**：所有航班为每日运行的固定班期，未建模星期几/季节性班期、经停、代码共享、多舱位与动态票价。
4. **座位分配**：按所选类型的可用座位“排号、列字母升序”分配，不保证同一订单乘客相邻/连座；界面文案已如实说明。
5. **支付与实名**：不接入支付、退款与实名认证（回执即时生成，取消不计算退款）。
6. **身份与传输**：无用户账户体系，以“订单编号 + 任一乘机人证件号”作为查询/取消凭据；本地 HTTP 明文且内部航司 API 无鉴权，仅适用于实验环境。
7. **前端 CSP**：因使用 Vue 3 含模板编译器的浏览器构建，`script-src` 允许 `'unsafe-eval'`；生产可改为预编译模板的 runtime-only 构建以去掉该例外。
8. **协调服务器配置**：`AirlineCluster` 的三家端点目前在 `CoordinatorServer.localhost` / `Launcher` 中配置；新增航司需在启动入口加入对应端点（已在 `05-architecture.md` 说明扩展方式）。
