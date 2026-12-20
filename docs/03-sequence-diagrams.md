# 03 · 时序图（Sequence Diagrams · 方案一 瘦客户端）

> 对应作业：**Design & implementation for the 1st Solution — Sequence Diagrams**。
> 方案一的关键特征是：**所有业务逻辑在协调服务器完成**，浏览器只发送粗粒度请求并渲染结果；协调服务器再通过 HTTP/JSON 调用三家航空公司服务器，每家航司维护独立数据库。

参与对象（Lifelines）：

| 别名 | 说明 |
|---|---|
| `U` | 客户（操作 Vue 3 浏览器瘦客户端） |
| `CH` | 协调服务器 HTTP 入口 `CoordinatorHttpServer`（:8080，同时托管静态页面） |
| `TS / BS` | 协调服务器业务服务：`TripSearchService` / `BookingService`（以及 `PriceCalculator`、`ReceiptBuilder`） |
| `GW` | `AirlineCluster` + `HttpAirlineGateway`（远程网关，连接三家航司） |
| `AS_A / AS_B / AS_C` | 航空公司服务器：`SB :8101`、`EC :8102`、`SR :8103` |
| `DB_A / DB_B / DB_C` | 各航司独立数据库：`airline-a.mv.db` / `airline-b.mv.db` / `airline-c.mv.db` |

---

## 1. 搜索行程（按价格或总时长）

场景：客户查询 **乌鲁木齐 → 昆明**、2 位乘客、按价格排序，三家航司全部勾选。

```mermaid
sequenceDiagram
    autonumber
    actor U as 客户（Vue 3 浏览器）
    participant CH as CoordinatorHttpServer
    participant TS as TripSearchService
    participant PC as PriceCalculator
    participant GW as AirlineCluster / HttpAirlineGateway
    participant A as 航空公司服务器（SB/EC/SR）
    participant DB as 各航司独立数据库

    U->>CH: GET /api/trips?from=乌鲁木齐&to=昆明&date=2026-12-22&passengers=2&sort=price&airlines=SB,EC,SR
    CH->>TS: search(params)
    TS->>TS: 校验城市/日期(今起365天)/人数(1-9)/排序/航司代码

    loop 对每家所选航司
        TS->>GW: fetchFlights(date)
        GW->>A: GET /api/airline/flights?date=2026-12-22（HTTP/JSON，6s 超时）
        A->>DB: 按需生成该日期 flight_instance 与 flight_seat（事务）
        A->>DB: 查询航班 + 各类型余票（WINDOW/AISLE/MIDDLE）
        DB-->>A: 航班与余票统计
        A-->>GW: 200 {airline, date, flights[]}
        GW-->>TS: List<FlightView>
        Note over TS,GW: 单家航司失败时记入 warnings；全部失败→502 AIRLINES_UNAVAILABLE
    end

    TS->>TS: 过滤：余票总数 < 2 或已起飞的航班
    TS->>TS: 组装候选：直飞；一次中转（同机场，出发城市→中转→到达城市）
    TS->>TS: 校验中转：下一段起飞 ≥ 上一段到达 + 机场 ConnectionTime
    loop 每个候选行程（直飞 / 中转）
        TS->>PC: calculate(PriceLine[], passengerCount=2)
        PC-->>TS: PricingBreakdown（同航司折扣 / 跨航司无折扣）
    end
    TS->>TS: 排序（price: 单价↑, 时长↑, 出发↑；时间: 时长↑, 单价↑, 出发↑）
    TS->>TS: 标记 bestPriceTripId / bestTimeTripId，生成 TripCandidate.toJson
    TS-->>CH: 200 {query, trips[], bestPriceTripId, bestTimeTripId, warnings}
    CH-->>U: JSON 响应
    U->>U: 渲染结果卡片（最低总价 / 时间最短标签、中转停留、价格明细）
```

**本场景在测试中的验证点**（`SelfTest` 第 3–4 节）：
- 乌鲁木齐→昆明 2 人共 6 个合法行程；最低价为同航司 `SR104+SR106`：原价 ¥1,880.00 × 0.88 = **¥1,654.40/人**；最快为直飞 `SR121`（200 分钟）；跨航司 `SR102+SB106` 无折扣 ¥1,880.00。
- 中转时间：`SR104→SR117`（西安 15 分钟）被排除；`SR102→SB108`（西安恰好 45 分钟）被接受；`SR116→SB106`（西安 25 分钟）被排除而 `SR116→SR106`（70 分钟）被接受。
- 北京→昆明：按时间排序首项为直飞 `SB105`（210 分钟），按价格排序首项为同航司 `SR111+SR106`（¥1,337.60/人）—— 体现两种排序的差异。

---

## 2. 预订行程（成功路径：跨航司两段）

场景：客户选择 `SR102（乌鲁木齐 12:00→西安 15:15）+ SB106（西安 18:15→昆明 20:25）`，1 位乘客，靠过道座位。

```mermaid
sequenceDiagram
    autonumber
    actor U as 客户（Vue 3 浏览器）
    participant CH as CoordinatorHttpServer
    participant BS as BookingService
    participant GW as AirlineCluster / HttpAirlineGateway
    participant SA as 丝路航空服务器 :8103
    participant DBA as 数据库 airline-c
    participant SB as 天桥航空服务器 :8101
    participant DBB as 数据库 airline-a

    U->>CH: POST /api/bookings {date, legs:[SR102, SB106], passengers:[{name,passportNumber}], seatPreference:"AISLE"}
    CH->>BS: book(body)
    BS->>BS: 解析/校验参数（日期、1-2 段、乘客 1-9、姓名/证件、偏好）

    BS->>GW: fetchFlights(SR, date) 与 fetchFlights(SB, date)
    GW->>SA: GET /api/airline/flights?date=...
    SA-->>GW: SR 航班与实时余票
    GW->>SB: GET /api/airline/flights?date=...
    SB-->>GW: SB 航班与实时余票
    GW-->>BS: 航段最新 FlightView（不采用浏览器传来的价格）
    BS->>BS: 校验航段连续、西安停留 180≥45 分钟、无回环、余票与过道座位 ≥1
    BS->>BS: 生成唯一 bookingRef（BK+日期+随机码，核对未冲突）

    BS->>GW: reserve(SR102, bookingRef, passengers, AISLE)
    GW->>SA: POST /api/airline/reservations {bookingRef,date,flightNumber,seatPreference,passengers}
    SA->>SA: 进入 writeLock + JDBC 事务
    SA->>DBA: 校验实例/重复预订/余票 → 选取空座 → 写 reservation、booking_passenger → 占用 flight_seat
    DBA-->>SA: COMMIT
    SA-->>GW: 201 ReservationView(id=27, status=CONFIRMED, seats=[3C AISLE])
    GW-->>BS: 保存已预订航段

    BS->>GW: reserve(SB106, bookingRef, passengers, AISLE)
    GW->>SB: POST /api/airline/reservations {...}
    SB->>SB: writeLock + JDBC 事务
    SB->>DBB: 校验/分配座位/写 reservation、booking_passenger/占用 flight_seat
    DBB-->>SB: COMMIT
    SB-->>GW: 201 ReservationView(id=31, status=CONFIRMED, seats=[3C AISLE])
    GW-->>BS: 保存已预订航段

    BS->>BS: ReceiptBuilder.build：排序航段、汇总乘客/座位、PriceCalculator 重算价格（跨航司无折扣）
    BS-->>CH: 201 receipt（CONFIRMED, totalPrice=1880.00, canCancel=true）
    CH-->>U: 电子回执 JSON
    U->>U: 展示绿色“预订成功，行程已确认”回执与订单号
```

**说明**：同一航司两段（如 `SR102+SR106`）时，协调服务器会对丝路航空调用两次 `reserve`，生成两条不同 `reservation`，但共享同一个 `bookingRef`；价格计算时因为航段 `airlineCode` 全部相同，自动应用丝路航空 12% 折扣。

---

## 3. 预订行程（失败与补偿路径）

场景：第一段 `SR102` 预订成功，第二段 `SB106` 在并发中被其他客户抢走最后一个靠窗座位，天桥航空返回 `409 SEAT_UNAVAILABLE`。协调服务器必须回滚第一段，避免出现“半张票”。

```mermaid
sequenceDiagram
    autonumber
    actor U as 客户（Vue 3 浏览器）
    participant CH as CoordinatorHttpServer
    participant BS as BookingService
    participant GW as AirlineCluster / HttpAirlineGateway
    participant SA as 丝路航空服务器 :8103
    participant DBA as 数据库 airline-c
    participant SB as 天桥航空服务器 :8101
    participant DBB as 数据库 airline-a

    Note over BS: 前置：参数、中转时间、实时余票预检均通过（但并发下座位可能瞬间变化）
    BS->>GW: reserve(SR102, bookingRef, ...)
    GW->>SA: POST /api/airline/reservations
    SA->>DBA: 事务：分配座位并写入 reservation（CONFIRMED）
    DBA-->>SA: COMMIT
    SA-->>GW: 201 ReservationView(id, SR)
    GW-->>BS: 已成功航段列表 reserved=[SR reservation]

    BS->>GW: reserve(SB106, bookingRef, ...)
    GW->>SB: POST /api/airline/reservations
    SB->>DBB: 事务：检查靠窗空座 < 需要数量 → 回滚
    DBB-->>SB: ROLLBACK（本航段无任何写入）
    SB-->>GW: 409 {error:{code:"SEAT_UNAVAILABLE", message:"航班 SB106 的过道/靠窗座位不足…"}}
    GW-->>BS: 抛出 AirlineCallException(httpStatus=409, unavailable=false)

    Note over BS: 补偿（Saga）：逆序取消已经成功的航段
    BS->>GW: cancel(SR reservationId)
    GW->>SA: POST /api/airline/reservations/{id}/cancel
    SA->>DBA: 事务：flight_seat 释放（is_empty=TRUE, reservation_id=NULL）<br/>reservation.status=CANCELLED, cancelled_at=NOW
    DBA-->>SA: COMMIT
    SA-->>GW: 200 ReservationView(CANCELLED)
    GW-->>BS: 补偿成功（若补偿也失败仅记录 SEVERE 日志）

    BS-->>CH: 409 SEAT_UNAVAILABLE（message: "...预订未完成，已释放其他航段座位"）
    CH-->>U: 错误 JSON（弹窗内红色提示，不生成回执）
```

**测试证据**：
- `SelfTest` 第 9 节（确定性单元测试）：用内存 Stub 网关模拟第二航司返回 409，验证第一航司 `reserve` 1 次、`cancel` 1 次、无任何 CONFIRMED 残留。
- `SelfTest` 第 10 节（真实并发）：天桥航空 SB106 仅剩 1 个靠窗座位时，8 个并发请求同时预订 `SR102+SB106`（靠窗）；结果 **恰好 1 个 201、7 个 409**，丝路航空 SR102 余票只减少 1（84→83），证明 7 个失败请求的第一段均已补偿释放，无座位泄漏。测试日志中可见 7 条 `Compensated reservation ... for failed booking ...`。

---

## 4. 取消行程

场景：客户在回执页点击“取消订单”，输入/携带任一乘机人证件号码确认。订单可能是跨航司的两段。

```mermaid
sequenceDiagram
    autonumber
    actor U as 客户（Vue 3 浏览器）
    participant CH as CoordinatorHttpServer
    participant BS as BookingService
    participant GW as AirlineCluster / HttpAirlineGateway
    participant AS as 航空公司服务器（SB/EC/SR）
    participant DB as 各航司独立数据库

    U->>CH: POST /api/bookings/{bookingRef}/cancel {passportNumber}
    CH->>BS: cancelBooking(bookingRef, body)
    BS->>BS: 校验 bookingRef 与证件号码格式

    loop 三家航司
        BS->>GW: findReservations(bookingRef)
        GW->>AS: GET /api/airline/reservations?bookingRef=...
        AS->>DB: SELECT reservation + booking_passenger
        DB-->>AS: 记录（0..n 条）
        AS-->>GW: {reservations:[ReservationView...]}
        GW-->>BS: 收集
        Note over BS: 任一航司不可用 → 502 AIRLINES_UNAVAILABLE，避免不完整回执
    end

    BS->>BS: 聚合结果为空 → 404 BOOKING_NOT_FOUND
    BS->>BS: 校验 passportNumber 是否匹配任一乘机人；不匹配 → 同一 404 文案
    BS->>BS: 过滤 status=CONFIRMED 的航段（已取消则跳过，保证幂等）

    loop 每个 CONFIRMED 航段（按查询顺序）
        BS->>GW: cancel(reservationId)
        GW->>AS: POST /api/airline/reservations/{id}/cancel
        AS->>AS: writeLock + JDBC 事务
        AS->>DB: 校验状态（已取消则直接返回）<br/>释放 flight_seat<br/>reservation.status=CANCELLED, cancelled_at=...
        DB-->>AS: COMMIT
        AS-->>GW: 200 ReservationView(CANCELLED)
        GW-->>BS: 更新后的航段
        Note over BS: 任一航段取消失败 → 502 CANCEL_INCOMPLETE，提示重新查询状态
    end

    BS->>BS: ReceiptBuilder：全部 CANCELLED → status=CANCELLED, canCancel=false
    BS-->>CH: 200 更新后的回执
    CH-->>U: 回执 JSON
    U->>U: 显示深红色“订单已取消，座位已释放”；座位卡显示“座位已释放”
```

**说明**：
- 航司侧 `cancelReservation` 天然幂等：若记录已是 CANCELLED 直接提交并返回，不重复释放。
- 测试（`SelfTest` 第 6–7 节）验证：错误证件号取消 → 404；正确取消 → 200 CANCELLED；重复取消 → 200 CANCELLED；取消后航司数据库余票恢复（72/24 或 84/72），搜索结果重新出现原行程。

---

## 5. 查询预订 / 回执（管理预订）

```mermaid
sequenceDiagram
    autonumber
    actor U as 客户（Vue 3 浏览器）
    participant CH as CoordinatorHttpServer
    participant BS as BookingService
    participant GW as AirlineCluster / HttpAirlineGateway
    participant AS as 航空公司服务器（SB/EC/SR）
    participant RB as ReceiptBuilder

    U->>CH: GET /api/bookings/{bookingRef}?passport=E12345678
    CH->>BS: getBooking(bookingRef, passport)
    BS->>BS: 校验 bookingRef 和证件号格式
    loop 三家航司
        BS->>GW: findReservations(bookingRef)
        GW->>AS: GET /api/airline/reservations?bookingRef=...
        AS-->>GW: 该航司保存的航段记录（可为 0 条）
        GW-->>BS: 汇总
    end
    alt 任一航司不可用
        BS-->>CH: 502 AIRLINES_UNAVAILABLE
    else 无记录 或 证件号不匹配
        BS-->>CH: 404 BOOKING_NOT_FOUND（"未找到该预订，或证件号码不匹配"）
    else 校验通过
        BS->>RB: build(bookingRef, reservations, null)
        RB->>RB: 排序航段、提取乘客、座位、重新计算 PricingBreakdown、确定状态
        RB-->>BS: receipt JSON
        BS-->>CH: 200 receipt
        CH-->>U: 渲染回执（若 CONFIRMED 显示“取消订单”；CANCELLED 显示取消时间）
    end
```

---

## 6. 时序图中的设计要点总结

1. **瘦客户端边界**：时序图中 `U` 与 `CH` 之间只有 6 个公共 API；`U` 从不直接调用 `AS`，也从不执行价格、折扣、中转、余票规则的判断。
2. **远程调用边界**：`GW`（`HttpAirlineGateway`）是协调服务器唯一访问航司的出口，所有远程错误被转换为 `AirlineCallException`，由 `BookingService`/`TripSearchService` 映射为统一的公共错误码。
3. **数据自治与分布式订单**：每家航司只写自己的数据库；一个 `Trip` 的多个航段通过 `bookingRef` 关联，回执由协调服务器实时聚合生成（协调服务器不保存订单库，天然无单点数据）。
4. **一致性策略**：单航司内用 JDBC 事务 + 进程内写锁保证原子性与并发安全；跨航司预订采用 Saga 补偿（失败时逆序取消已成功航段）；取消操作幂等。
5. **降级**：搜索时允许部分航司离线并告警；查询/取消时若任一航司离线则保守失败（502），避免展示不完整订单或只取消一半。
