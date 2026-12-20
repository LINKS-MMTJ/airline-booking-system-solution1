# 01 · 用例模型（Use Case Model）

> 对应作业 **Analysis：Domain Model / Use Case Diagram & Use Case Description** 中与方案一直接相关的部分。
> 本文档给出用例图（Mermaid，可在 Typora / VS Code / mermaid.live 渲染）、用例描述表，以及用例与界面、REST API、实现类的对应关系。

## 1. 参与者（Actors）

| 参与者 | 类型 | 说明 |
|---|---|---|
| 客户（Customer） | 主要参与者 | 通过浏览器访问瘦客户端页面，搜索、预订、查询、取消机票 |
| 协调服务器（Coordinator） | 次要参与者（系统） | 方案一中的核心业务处理者：聚合三家航司数据、组合行程、校验中转时间、计价、编排预订与补偿 |
| 航空公司系统（Airline System，SB / EC / SR） | 次要参与者（系统） | 各自拥有独立数据库账户，维护本公司航班计划、每日航班实例与座位库存，并执行本航司的预订/释放事务 |

## 2. 用例图

```mermaid
flowchart LR
    Customer["客户"]

    subgraph SYSTEM["在线机票预订系统 · 方案一（瘦客户端）"]
        UC01(["搜索行程<br/>Find best trip(s)"])
        UC01a(["选择出发城市"])
        UC01b(["选择到达城市"])
        UC01c(["选择出发日期"])
        UC01d(["选择排序方式<br/>价格 / 总时长"])
        UC01e(["选择乘机人数"])
        UC01f(["选择航空公司（可多选）"])

        UC02(["预订行程<br/>Book a trip"])
        UC02a(["选择搜索结果中的行程"])
        UC02b(["选择座位偏好<br/>靠窗 / 靠过道 / 中间"])
        UC02c(["录入乘机人信息"])
        UC02d(["提交预订并获取回执"])

        UC03(["取消行程<br/>Cancel a trip"])
        UC04(["查询预订 / 回执<br/>（扩展用例）"])
        UC05(["查看航司服务状态<br/>（扩展用例）"])
    end

    Airline["航空公司系统<br/>（SB / EC / SR）"]

    Customer --> UC01
    Customer --> UC02
    Customer --> UC03
    Customer --> UC04
    Customer --> UC05

    UC01 -.->|"«include»"| UC01a
    UC01 -.->|"«include»"| UC01b
    UC01 -.->|"«include»"| UC01c
    UC01 -.->|"«include»"| UC01d
    UC01 -.->|"«include»"| UC01e
    UC01 -.->|"«extend»<br/>可选筛选"| UC01f

    UC02 -.->|"«include»"| UC02a
    UC02 -.->|"«include»"| UC02b
    UC02 -.->|"«include»"| UC02c
    UC02 -.->|"«include»"| UC02d
    UC02 -.->|"«include»"| UC04

    UC03 -.->|"«extend»<br/>仅 CONFIRMED 状态可取消"| UC04

    UC01 -.->|"查询航班与余票"| Airline
    UC02 -.->|"逐航段预订 / 失败补偿释放"| Airline
    UC03 -.->|"逐航段取消并释放座位"| Airline
    UC04 -.->|"按订单号聚合查询"| Airline
    UC05 -.->|"GET /api/airline/info"| Airline
```

### 2.1 用例图说明

- **包含（«include»）**：搜索行程必然包含选择出发城市、到达城市、出发日期、排序方式、乘机人数；预订行程必然包含选择行程、选择座位偏好、录入乘客信息、提交并获取回执。
- **扩展（«extend»）**：`选择航空公司` 是对 `搜索行程` 的可选扩展（默认为全部在线航司；用户可只选部分航司）；`查询预订` 既可以独立触发（页头“管理预订”），也可以在预订成功或取消后被包含/扩展调用。
- 方案一采用瘦客户端，**客户只与浏览器页面交互**；所有 `«include»` 业务规则由协调服务器完成，协调服务器再通过 HTTP/JSON 调用航空公司系统。

## 3. 用例描述（Use Case Descriptions）

### UC-01 搜索行程（Find best trip(s) between A and B）

| 项目 | 内容 |
|---|---|
| 用例编号 / 名称 | UC-01 搜索行程（按价格或总时长查找 A→B 的最优行程） |
| 主要参与者 | 客户 |
| 次要参与者 | 协调服务器、航空公司系统（SB/EC/SR） |
| 前置条件 | 系统已启动；协调服务器可访问三家航空公司服务器；客户已打开浏览器页面 |
| 触发条件 | 客户在搜索面板点击“搜索航班” |
| 基本流程 | 1. 客户选择出发城市（如“乌鲁木齐 URC”）。<br/>2. 客户选择到达城市（如“昆明 KMG”）。<br/>3. 客户选择出发日期（今天至未来 365 天）。<br/>4. 客户选择排序偏好：价格最低（先看总价）或时间最短（先看总时长）。<br/>5. 客户选择乘机人数（1–9 人）。<br/>6. （可选）客户勾选/取消航空公司；不勾选时默认全部在线航司。<br/>7. 浏览器校验必填项后调用 `GET /api/trips`。<br/>8. 协调服务器向所选航司查询当日航班实例及实时余票。<br/>9. 协调服务器过滤余票不足或已起飞的航班，组装“直飞”与“最多一次中转”的行程；对每次中转校验 `停留时间 ≥ 中转机场 ConnectionTime`。<br/>10. 协调服务器计价：全程同一航司时按该航司 `OwnDiscount(%)` 打折；跨航司组合无折扣。<br/>11. 按价格或总时长排序，标记最低价（`isBestPrice`）与最快（`isBestTime`）；返回行程列表。<br/>12. 浏览器渲染结果卡片与最低总价/时间最短标签。 |
| 备选流程 | **A1 无可用行程**：`totalFound = 0`，返回空列表；页面提示换日期或勾选更多航司。<br/>**A2 部分航司离线**：协调服务器继续使用其余航司并返回 `warnings`，页面顶部告警。<br/>**A3 全部所选航司离线**：返回 `502 AIRLINES_UNAVAILABLE`。<br/>**A4 参数非法**：同城、过去日期、人数越界、未知排序/航司等返回 `400` 及中文原因。 |
| 后置条件 | 无数据变更（首次查询某日期时，各航司数据库会按需生成该日期的 `flight_instance` 与 `flight_seat` 初始库存）。 |
| 业务规则 | BR-01 仅考虑余票总数 ≥ 乘机人数的航班（搜索用）；<br/>BR-02 中转必须在同一机场衔接，且 `下一段起飞时间 − 上一段到达时间 ≥ 该机场 connection_time_min`；<br/>BR-03 全程同一航司才应用 OwnDiscount，折扣按 `单价 = 基础价 × (1 − discount/100)`、四舍五入到分；<br/>BR-04 总时长 = 最后一段到达时间 − 第一段出发时间（含中转等待）；<br/>BR-05 每人价格、总价均由服务端计算，浏览器只展示。 |
| 对应实现 | 前端 `index.html` 搜索面板 / `app.js::runSearch`；`CoordinatorHttpServer` → `TripSearchService.search` → `HttpAirlineGateway.fetchFlights` → `AirlineRepository.getFlights`；`PriceCalculator`、`TripCandidate`。 |

### UC-02 预订行程（Book a trip）

| 项目 | 内容 |
|---|---|
| 用例编号 / 名称 | UC-02 预订行程（Book a trip） |
| 主要参与者 | 客户 |
| 次要参与者 | 协调服务器、相关航空公司系统（1 家或跨航司 2 家） |
| 前置条件 | 客户已获得至少一条有效行程（UC-01）；该行程航段尚未起飞 |
| 触发条件 | 客户在结果卡片点击“选择此行程”，并在弹窗点击“确认并提交预订” |
| 基本流程 | 1. 客户从搜索结果中选择一条行程（系统弹出“确认行程与乘客信息”）。<br/>2. 系统展示已选行程摘要与右侧“订单金额预估”。<br/>3. 客户选择座位偏好（靠窗 WINDOW / 靠过道 AISLE / 中间 MIDDLE）；界面显示各航段可用数量，不足时不可选。<br/>4. 客户为每位乘客录入姓名与证件号码。<br/>5. 客户点击“确认并提交预订”，浏览器仅提交日期、航段标识（航司代码+航班号）、乘客信息与座位偏好。<br/>6. 协调服务器重新向航司查询实时航班与余票，校验航段连续性、中转时间、总余票与所选类型座位数量，并重新计价。<br/>7. 协调服务器生成唯一订单号（`BK` + 日期 + 随机码），逐航段调用对应航司 `POST /api/airline/reservations`。<br/>8. 每家航司在自己的数据库事务中分配同类型座位、写入 `reservation` / `booking_passenger`、占用 `flight_seat`。<br/>9. 全部航段成功后，协调服务器聚合各航司记录生成电子回执（CONFIRMED），页面展示回执与订单号。 |
| 备选流程 | **B1 某航段余票/首选座位不足（并发被抢）**：该航司返回 `409 SEAT_UNAVAILABLE`；协调服务器按逆序调用已成功航段的 `cancel` 接口补偿释放座位，整个预订失败并提示原因（不产生部分预订）。<br/>**B2 某航司服务不可用**：返回 `502`，同样补偿已占航段。<br/>**B3 输入校验失败**：姓名/证件格式、重复证件、乘客人数（1–9）、非法座位偏好等在协调服务器与航司服务器双重校验并返回 `400`。<br/>**B4 航班已起飞**：返回 `409 FLIGHT_DEPARTED`。 |
| 后置条件 | 成功：各航司数据库中相应 `flight_seat.is_empty = FALSE`，`reservation` 为 CONFIRMED，客户获得回执；失败：各航司均无有效占座（补偿完成）。 |
| 业务规则 | BR-06 至少 1 名、最多 9 名乘客；同一订单内证件号码不可重复；<br/>BR-07 座位类型按 3-3 布局：A/F 靠窗、C/D 靠过道、B/E 中间；同类型座位按排号、列字母升序分配（此系统版本不保证连座）；<br/>BR-08 价格在提交时由服务端重新核验，不信任浏览器传来的价格；<br/>BR-09 同一航司多个航段会生成多条 `reservation`，共享同一 `booking_ref`。 |
| 对应实现 | 前端预订弹窗 `bookingOpen/bookingView==='book'`；`BookingService.book`、`PriceCalculator`、`ReceiptBuilder`；`AirlineRepository.createReservation`；`SelfTest` 第 5–7、9–10 节。 |

### UC-03 取消行程（Cancel a trip）

| 项目 | 内容 |
|---|---|
| 用例编号 / 名称 | UC-03 取消行程（Cancel a trip） |
| 主要参与者 | 客户 |
| 次要参与者 | 协调服务器、所有相关航空公司系统 |
| 前置条件 | 存在订单，且至少一个航段为 CONFIRMED；客户知道订单号及任一乘机人证件号码 |
| 触发条件 | 客户在回执页点击“取消订单”，再次确认“确认取消” |
| 基本流程 | 1. 客户在回执页点击“取消订单”。<br/>2. 页面显示二次确认（提示将释放全部航段座位且不可恢复）。<br/>3. 客户确认后，调用 `POST /api/bookings/{ref}/cancel`，提交证件号码。<br/>4. 协调服务器向三家航司按 `bookingRef` 查询订单记录并聚合。<br/>5. 校验证件号码与任一乘机人匹配；订单存在且匹配后，逐个对 CONFIRMED 的航段调用 `POST /api/airline/reservations/{id}/cancel`。<br/>6. 每家航司在事务中释放该预订占用的 `flight_seat`（`is_empty = TRUE, reservation_id = NULL`），将 `reservation.status` 置为 CANCELLED 并记录 `cancelled_at`。<br/>7. 协调服务器返回更新后的回执（CANCELLED，`canCancel = false`）；页面变为深红色“订单已取消，座位已释放”，座位卡片显示“座位已释放”。 |
| 备选流程 | **C1 订单不存在或证件不匹配**：返回 `404 BOOKING_NOT_FOUND`（统一提示“未找到该预订，或证件号码不匹配”，避免枚举订单号）。<br/>**C2 重复取消**：已取消航段不再处理，幂等返回 `200` 与已取消回执。<br/>**C3 部分航司不可用**：返回 `502`，页面提示重新查询订单状态。 |
| 后置条件 | 所有航段 `reservation.status = CANCELLED`，座位库存恢复；搜索结果中该航班余票增加。 |
| 业务规则 | BR-10 取消须验证订单号 + 证件号码；<br/>BR-11 取消按航段逐个事务提交；单个航司内取消幂等；<br/>BR-12 本实验不涉及退款计算。 |
| 对应实现 | `BookingService.cancelBooking`、`loadAndVerify`；`AirlineRepository.cancelReservation`；`SelfTest` 第 6–7 节。 |

### UC-04 查询预订 / 回执（Manage booking，扩展用例）

| 项目 | 内容 |
|---|---|
| 用例编号 / 名称 | UC-04 查询预订 / 回执（Manage booking） |
| 主要参与者 | 客户 |
| 次要参与者 | 协调服务器、三家航空公司系统 |
| 前置条件 | 客户持有订单号与任一乘机人证件号码（订单可能 CONFIRMED 或 CANCELLED） |
| 触发条件 | 客户点击页头“管理预订”，输入订单号与证件号并点击“查询订单”；或在预订成功/取消后自动进入回执页 |
| 基本流程 | 1. 浏览器调用 `GET /api/bookings/{ref}?passport=...`。<br/>2. 协调服务器校验参数，向三家航司查询该 `bookingRef` 的记录并聚合。<br/>3. 校验证件号是否匹配任一乘客；不匹配或不存在返回 404。<br/>4. `ReceiptBuilder` 还原回执：航段、乘客、座位、计价、状态（全部 CONFIRMED→CONFIRMED；全部 CANCELLED→CANCELLED；混合→PARTIALLY_CANCELLED）。<br/>5. 页面显示电子回执；若为 CONFIRMED 可继续取消，或打印/保存回执。 |
| 备选流程 | **D1 任一航司服务不可用**：无法保证回执完整，返回 `502 AIRLINES_UNAVAILABLE` 让客户稍后重试。<br/>**D2 格式错误**：返回 `400`（缺少证件号 `MISSING_PASSPORT`、证件格式 `INVALID_PASSPORT`、订单号 `INVALID_BOOKING_REF`）。 |
| 后置条件 | 无状态变更。 |
| 对应实现 | `BookingService.getBooking`、`ReceiptBuilder`；前端 `openLookup/queryBooking`、`SelfTest` 第 6–7 节。 |

### UC-05 查看航空公司服务状态（扩展用例）

| 项目 | 内容 |
|---|---|
| 用例编号 / 名称 | UC-05 查看航司服务状态 |
| 参与者 | 客户、协调服务器、航空公司系统 |
| 基本流程 | 页面加载与每 30 秒调用 `GET /api/health`，协调服务器逐一探测 `GET /api/airline/info` 并返回在线状态与耗时；页头显示“3/3 家航空公司在线”。 |
| 对应实现 | `CatalogService.health`、`CoordinatorHttpServer`、`index.html` 页头 `.health-pill`、`app.js::loadHealth`。 |

## 4. 用例与 UI / API / 代码对应表

| 用例 | 前端触发点 | 公共 API（协调服务器，:8080） | 协调服务器处理类 | 航空公司服务器 API（:8101–8103） |
|---|---|---|---|---|
| UC-01 搜索行程 | 搜索面板“搜索航班”、排序卡片、航司卡片、人数下拉 | `GET /api/trips` | `TripSearchService`、`PriceCalculator` | `GET /api/airline/flights?date=` |
| UC-02 预订行程 | 结果卡片“选择此行程”→ 预订弹窗 → “确认并提交预订” | `POST /api/bookings` | `BookingService.book`、`ReceiptBuilder` | `GET /api/airline/flights`、`POST /api/airline/reservations`、失败补偿 `POST /api/airline/reservations/{id}/cancel` |
| UC-03 取消行程 | 回执页“取消订单”→“确认取消” | `POST /api/bookings/{ref}/cancel` | `BookingService.cancelBooking` | `GET /api/airline/reservations?bookingRef=`、`POST /api/airline/reservations/{id}/cancel` |
| UC-04 查询预订 | 页头“管理预订”、回执页 | `GET /api/bookings/{ref}?passport=` | `BookingService.getBooking`、`ReceiptBuilder` | `GET /api/airline/reservations?bookingRef=` |
| UC-05 航司状态 | 页头在线状态胶囊 | `GET /api/health` | `CatalogService.health` | `GET /api/airline/info` |
| 元数据加载 | 页面初始化 | `GET /api/meta` | `CatalogService.meta` | `GET /api/airline/info` |
