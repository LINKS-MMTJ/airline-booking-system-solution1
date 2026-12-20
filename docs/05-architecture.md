# 05 · 方案一架构说明（Thin Client · 三层 C/S）

> 本文件面向 **方案一设计与实现** 以及小组 **Architecture evaluation（ATAM）** 中关于方案一的讨论材料。
> 方案二（厚客户端）由组内其他同学完成，本文件只在第 7 节给出对比要点，不替代小组完整的 ATAM 报告。

## 1. 架构总览（题目中的 First Solution）

```mermaid
flowchart TB
    subgraph CLIENT["客户端层 · 瘦客户端"]
        B["浏览器（Vue 3 SPA）<br/>仅输入、展示、调用公共 API<br/>无价格/余票/中转/折扣逻辑"]
    end

    subgraph COORD["协调服务器层 · 业务逻辑（:8080）"]
        CH["CoordinatorHttpServer<br/>REST API + 静态资源托管"]
        SVC["CatalogService<br/>TripSearchService<br/>BookingService<br/>PriceCalculator / ReceiptBuilder"]
        GW["AirlineCluster<br/>HttpAirlineGateway × 3"]
    end

    subgraph AIRLINE["航空公司服务器层 · 数据自治"]
        A1["AirlineServer SB · 天桥航空 :8101"]
        A2["AirlineServer EC · 东云航空 :8102"]
        A3["AirlineServer SR · 丝路航空 :8103"]
    end

    subgraph DATA["数据库层 · 每家航司独立数据库与账户"]
        D1[("airline-a.mv.db<br/>sb_user")]
        D2[("airline-b.mv.db<br/>ec_user")]
        D3[("airline-c.mv.db<br/>sr_user")]
    end

    B -->|"HTTP/JSON（同源）<br/>/api/meta /api/trips /api/bookings /api/health"| CH
    CH --> SVC
    SVC --> GW
    GW -->|"HTTP/JSON"| A1
    GW -->|"HTTP/JSON"| A2
    GW -->|"HTTP/JSON"| A3
    A1 --> D1
    A2 --> D2
    A3 --> D3
```

题目原图对应关系：`Client → Server (Coordination work is done here) → Airline Server A/B/C → DB A/B/C`。在本实现中：

- **Client** = 浏览器中运行的 Vue 3 单页应用（`src/main/resources/web/`），由协调服务器托管，无独立业务后端。
- **Server（Coordination）** = `com.airline.coordinator` 包对应的协调服务器进程，监听 8080，负责全部协调工作。
- **Airline Server** = `com.airline.airline` 包对应的航空公司服务器，监听 8101/8102/8103（可独立进程部署，也可在同一 JVM 中启动以便演示）。
- **DB** = 每个航空公司服务器私有的 H2 文件数据库与账号。

## 2. 分层职责

| 层 | 组件 / 包 | 职责 | 明确不负责的内容 |
|---|---|---|---|
| 表现层（浏览器） | `web/index.html`、`web/app.js`、`web/styles.css`、`web/vendor/vue.global.prod.js` | 收集搜索条件、调用公共 REST API、渲染行程列表 / 预订弹窗 / 回执、基础输入格式提示（非权威校验）、复制订单号、打印回执 | 不计算价格或折扣；不判断中转是否合法；不决定余票；不直接访问航司服务器或数据库 |
| 协调服务器（Web + 业务逻辑） | `CoordinatorHttpServer`、`StaticResourceHandler` | 托管静态资源；接收公共 API；统一错误 JSON；设置安全响应头（CSP、X-Frame-Options、nosniff 等） | 不保存业务订单数据（无中心订单库，保持无状态） |
| 协调服务器（业务服务） | `CatalogService`、`TripSearchService`、`BookingService`、`PriceCalculator`、`ReceiptBuilder`、`TripCandidate`、`PricingBreakdown` | 元数据聚合；搜索参数校验；聚合航司航班；组合直飞/一次中转；中转时间校验；余票过滤；计价与折扣；排序与最优标记；预订编排；Saga 补偿；订单聚合查询；取消协调；回执生成 | 不直接使用 JDBC 访问航司数据库；不依赖浏览器传入的价格 |
| 协调服务器（远程网关） | `AirlineCluster`、`AirlineGateway`、`HttpAirlineGateway`、`AirlineCallException` | 封装对三家航司的 HTTP 调用；连接/请求超时；把航司错误与网络故障转换为统一异常 | 不包含业务规则 |
| 航空公司服务器 | `AirlineServer`、`AirlineHttpServer`、`AirlineService`、`AirlineRepository`、`AirlineDatabase`、`AirlineConfig`、`AirlineSeedData` | 暴露内部 API；本航司航司信息/航班查询；按需生成实例与座位；在事务中执行本航司预订/取消与座位库存变更；输入二次校验 | 不跨航司组合行程；不计算跨航司订单总价；不访问其他航司数据库 |
| 数据层 | H2 `airline-a/b/c.mv.db` | 航司私有数据持久化（见 `04-database-design.md`） | — |

## 3. 公共 API 契约（浏览器 ↔ 协调服务器，:8080）

| 方法 | 路径 | 说明 |
|---|---|---|
| GET | `/api/meta` | 航司列表（代码、名称、OwnDiscount、在线状态）、城市/机场列表（含 ConnectionMinutes）、可选日期范围、最大乘客数。 |
| GET | `/api/trips?from=&to=&date=&passengers=&sort=&airlines=` | 搜索行程。`sort=price|time`；`airlines` 为逗号分隔（缺省为全部）。 |
| POST | `/api/bookings` | 预订。请求体：`{date, legs:[{airlineCode, flightNumber}], passengers:[{name, passportNumber}], seatPreference}`。 |
| GET | `/api/bookings/{bookingRef}?passport=` | 查询订单/回执（需订单号 + 任一乘机人证件号）。 |
| POST | `/api/bookings/{bookingRef}/cancel` | 取消订单；请求体 `{passportNumber}`。 |
| GET | `/api/health` | 协调服务器与三家航司健康状态、探测耗时。 |
| GET | `/`、`/app.js`、`/styles.css`、`/vendor/*`、`/favicon.svg` | 静态前端资源（classpath `/web`）。 |

统一错误响应：

```json
{
  "error": {
    "code": "SEAT_UNAVAILABLE",
    "message": "航班 SB106 的靠窗座位不足：剩余 0 个，需要 1 个，请返回更改座位偏好",
    "details": { "airlineCode": "SB", "flightNumber": "SB106", "seatPreference": "WINDOW", "available": { "total": 48, "window": 0, "aisle": 24, "middle": 24 } }
  }
}
```

常用错误码：`INVALID_DATE`、`DATE_OUT_OF_RANGE`、`MISSING_ROUTE`、`SAME_CITY`、`INVALID_PASSENGERS`、`INVALID_SORT`、`UNKNOWN_AIRLINE`、`INVALID_ITINERARY`、`FLIGHT_NOT_FOUND`、`FLIGHT_DEPARTED`、`SEAT_UNAVAILABLE`、`INVALID_PASSPORT`、`DUPLICATE_PASSPORT`、`INVALID_PASSENGER_NAME`、`INVALID_SEAT_PREFERENCE`、`BOOKING_NOT_FOUND`、`AIRLINES_UNAVAILABLE`、`AIRLINE_UNAVAILABLE`、`CANCEL_INCOMPLETE`、`INVALID_JSON`、`NOT_FOUND`、`METHOD_NOT_ALLOWED`。

## 4. 航空公司内部 API（协调服务器 ↔ 航司服务器，:8101–8103）

| 方法 | 路径 | 说明 |
|---|---|---|
| GET | `/api/airline/info` | 航司代码、名称、OwnDiscount、机场列表（10 个）。 |
| GET | `/api/airline/flights?date=YYYY-MM-DD` | 该日期的全部航班实例与实时余票（按需生成实例）。 |
| POST | `/api/airline/reservations` | 在本航司创建一段预订并分配座位。请求体：`{bookingRef, date, flightNumber, seatPreference, passengers}`；成功返回 201 `ReservationView`。 |
| GET | `/api/airline/reservations?bookingRef=...` | 查询该 `bookingRef` 在本航司的全部航段记录（含 CANCELLED）。 |
| GET | `/api/airline/reservations/{id}` | 按航司内部 ID 查询一条预订记录。 |
| POST | `/api/airline/reservations/{id}/cancel` | 取消预订并释放座位（幂等）；协调服务器补偿时也复用该接口。 |
| GET | `/api/airline/health` | 航司服务器存活探测。 |

> 说明：这些内部接口在实验环境中绑定本地端口，未加认证/HTTPS，属于已知安全限制（见第 6 节）。生产环境应仅允许协调服务器网段访问，并启用 mTLS / 服务令牌与 TLS。

## 5. 部署与进程组织

| 模式 | 命令（Windows） | 说明 |
|---|---|---|
| 一体化演示（默认） | `run.bat --reset` | 同一 JVM 内启动 3 个 `AirlineServer`（各自独立 H2 数据库文件/账号、独立 HTTP 端口）和 `CoordinatorServer`（:8080）。适合课堂演示与实验验收。 |
| 分行部署 | 终端 1：`run.bat --mode airline --airline A --reset`<br/>终端 2：`run.bat --mode airline --airline B`<br/>终端 3：`run.bat --mode airline --airline C`<br/>终端 4：`run.bat --mode coordinator` | 4 个独立 JVM 进程，通过 HTTP 通信，严格对应题目架构图；可在不同主机上运行（修改协调服务器端点配置即可）。 |

数据目录默认为项目根目录下 `data/`，可用 `--data-dir <目录>` 指定；`--reset` 会删除三家航司的 `.mv.db` 文件并在启动时重建种子数据（不影响其他目录）。

## 6. 架构决策与权衡（方案一）

| 决策 | 理由 | 代价 / 权衡 |
|---|---|---|
| 所有业务规则放在协调服务器 | 符合“瘦客户端”要求；浏览器不可信；规则修改只需更新服务端；不同终端行为一致 | 协调服务器承担全部计算与网络扇出，是性能与可用性的关键点；界面交互需要网络往返 |
| 协调服务器**无状态**、不设中心订单库 | 订单事实保存在各航司数据库，符合“each airline will have its own database”的数据自治；协调服务器可水平扩展、无单点数据 | 查询/取消需遍历三家航司聚合；任一航司离线时保守返回 502；订单号设计需全局唯一（`BK + 日期 + 随机 6 位`，生成时跨相关航司查重） |
| 航空公司独立数据库（H2 文件 + 独立账号） | 实验环境零安装；真实体现每航司独立数据与故障边界；JDBC 层集中在 `AirlineRepository` | H2 为嵌入式单机文件库，不是生产级高可用数据库；迁移 MySQL/Oracle 需要适配少量方言（见 `04-database-design.md`） |
| 航司之间不直接通信，只由协调服务器编排 | 拓扑简单；协调服务器是唯一跨航司协调者；航司 API 可独立演进 | 协调服务器成为跨航司流程的协调者；跨航司一致性需应用层补偿 |
| 跨航司预订采用 **Saga 补偿**（逐段预留，失败逆序取消） | 各航司数据库彼此隔离，无法使用单一本地事务；补偿逻辑简单、可验证（`SelfTest` 第 9–10 节） | 极端情况下（补偿请求也失败）可能遗留占座，需要后台对账/重试机制（当前仅记录 SEVERE 日志） |
| 同一航司内使用 `writeLock` + JDBC 事务 | 单进程航司服务器下实现简单、避免超卖；数据库事务保证原子性 | `writeLock` 串行化同一航司的所有写入，写入吞吐受限；多进程共享同一数据库时需改为数据库行锁 |
| 按需生成 `flight_instance` 与 `flight_seat` | 首次查询任一未来日期即可用；避免种子数据膨胀 | 首次查询某日期有批量插入开销；`instanceLock` 保护并发生成 |
| 浏览器端使用本地 Vue 3 运行时（无 CDN、无构建步骤） | 离线实验室可用；前端代码直接可读；避免 Node 构建链 | 使用包含模板编译器的 `vue.global.prod.js`，因此 CSP 需允许 `'unsafe-eval'`；生产可用预编译模板 + runtime-only 构建消除 |
| 校验双端执行（浏览器基础校验 + 服务端权威校验 + 航司二次校验） | 提升体验并保证安全；即便绕过浏览器直接调用 API 也无法越权/篡改价格 | 校验规则存在少量重复（浏览器仅做即时提示，服务端规则为唯一权威） |
| 取消/查询依赖“订单号 + 证件号” | 无用户账户体系下的轻量访问控制；不匹配返回统一 404 防枚举 | 不是强身份认证；知道订单号与证件号的人即可操作，不适用于真实支付场景 |

### 6.1 面向 ATAM 的质量属性分析（方案一视角）

> 题目要求：使用 ATAM 对安全、性能、可修改性进行评估，并预测当系统增长（许多航司、大量并发用户）时会发生什么。以下为方案一可用的分析要点，供小组报告整合。

**（1）安全性（Security）**

- 已采用的策略：业务规则和价格核算全部在服务端；预订时重新拉取航班与计价，不信任客户端提交的价格；乘客/证件/座位偏好服务端校验；跨航司订单查询/取消需要订单号 + 证件号，失败统一 404；前端响应带 CSP、`X-Frame-Options: DENY`、`nosniff`、`Referrer-Policy`；静态资源路径穿越被拒绝（`SelfTest` 已验证）；错误响应不暴露 SQL/堆栈。
- 敏感点/风险：当前为 HTTP 明文（实验 localhost）；内部航司 API 无认证；无用户登录/会话与速率限制；证件号仅做脱敏展示但服务端明文存储；`/api/bookings` 可被暴力尝试订单号+证件号（订单号含 6 位随机码，空间约 8.9 亿，仍建议限流）。增长场景下必须在协调服务器前加 TLS 网关、鉴权、限流与审计，内部链路启用 mTLS/服务令牌。
- 增长时：更多航司意味着更多内部信任边界，协调服务器需要统一的服务身份与最小权限访问控制。

**（2）性能（Performance）**

- 现状：本地测试下 `/api/meta`、`/api/trips` 首次查询包含实例化（约 1–2k 行/航司），后续查询为毫秒级；协调服务器 16 线程、航司 8 线程固定池；每次搜索对所选航司各发一次 `GET flights`（实现为依次调用；可改为并行/`CompletableFuture` 以降低扇出延迟）；价格与组合在内存中完成（当前 3 家航司 × 约 20–25 班/天，候选行程数量很小）。
- 敏感点：协调服务器是唯一入口与计算中心；搜索延迟 ≈ 各航司调用延迟之和 + 组合计算时间；写入延迟受航司 `writeLock` 串行化影响（同航司瞬时抢票时形成队列）；无状态协调服务器可水平扩展，但会放大对航司的查询压力。
- 增长预测：航司数量 K 增加 → 单次搜索扇出 K 次远程调用（若链式调用延迟线性增长，需并行化、缓存航司目录与航班计划、对搜索做短期缓存/只读副本）；用户量 N 增加 → 协调服务器无状态可水平扩容 + 负载均衡，瓶颈转移到航司服务器与数据库；可引入连接池、异步 HTTP、只读缓存（航班余票允许短时最终一致）、数据库索引（现有 `idx_flight_seat_empty`、`idx_instance_date`）与按航司分片；写冲突高时用数据库原子条件更新/行锁替代进程内 `writeLock`。

**（3）可修改性（Modifiability）**

- 已采用策略：分层清晰（浏览器 / 协调业务 / 网关 / 航司 / 仓储 / 数据库）；`AirlineGateway` 接口 + `HttpAirlineGateway` 实现，便于替换协议或增加模拟网关；`AirlineRepository` 集中 SQL，便于切换 MySQL/Oracle；DTO 与领域规则分离；`PriceCalculator` 独立，折扣/计价规则改动影响面小；航司可独立部署与升级自己的 API（只要契约兼容）；前端组件化（Vue 模板 + 状态）与后端解耦。
- 敏感点：`BookingService` 编排逻辑依赖航司 API 契约；新增“多等级票价/行李/支付”会同时影响 `FlightView`、预定流程与前端回执；价格与折扣规则集中在 `PriceCalculator`。
- 增长时：新增一家航司只需部署新的 `AirlineServer` 并在协调服务器 `AirlineCluster` 配置端点（当前 `CoordinatorServer.localhost` 中硬编码三家，可扩展为从配置读取）；修改航司内部实现不影响其他航司或浏览器；方案二（厚客户端）需要将业务逻辑迁移/复制到客户端，修改规则需发布客户端，这与方案一的“服务端集中修改”形成对比。

**（4）可用性/可伸缩性（补充）**

- 单家航司离线：搜索降级继续并显示告警；下单/查询/取消涉及该航司时返回 502；协调服务器或任一关键航司故障会影响相关操作。增长场景建议：多实例部署协调服务器、航司服务多副本 + 健康检查、跨航司 Saga 增加重试与对账任务、集中日志/监控（当前为 JUL 控制台日志）。

## 7. 与方案二（厚客户端）的对比要点（供小组评估参考）

| 维度 | 方案一：瘦客户端（本实现） | 方案二：厚客户端（待与组员实现对照） |
|---|---|---|
| 业务逻辑位置 | 全部在协调服务器（Java）；浏览器仅展示 | 尽可能多的业务逻辑在客户端（Java 桌面/富客户端）；协调服务器主要做数据转发/协调 |
| 安全 | 规则、价格、折扣、校验在服务端，客户端不可篡改；集中鉴权/审计更容易 | 客户端持有并执行规则，可被反编译/篡改；价格/库存校验仍需服务端兜底；代码与规则暴露面更大 |
| 性能 | 每次搜索/预订需网络请求；服务端计算与航司扇出形成延迟；弱客户端设备也流畅；无状态可水平扩展 | 客户端本地计算/缓存减少部分往返，交互响应快、可离线展示；但初始分发/更新客户端成本高，跨航司协调仍依赖服务器 |
| 可修改性 | 规则变更只发布服务端，用户刷新即生效；客户端零安装、跨平台浏览器 | 业务逻辑分布在客户端和服务器（或主要在客户端），升级需分发新客户端；版本碎片化风险 |
| 部署与运维 | 浏览器访问 URL 即可；无客户端安装；服务端需要处理全部并发与扩展 | 客户端需安装/更新（或每次下载 Java 客户端）；服务端负载相对低，但客户端环境多样 |
| 适用场景 | 互联网订票等公共 Web 业务（题目 Commentary 也指出真实世界此类系统采用瘦客户端） | 需要丰富本地交互/离线能力、受控终端的系统（如呼叫中心/票务柜台） |

> 题目 Commentary：真实世界此类系统会采用瘦客户端；厚客户端适合其他类型系统（例如启动时下载 Java 客户端的系统）。完整 ATAM 报告应结合方案二的代码与度量数据，从安全、性能、可修改性三个质量属性出发给出场景、敏感点、权衡点与风险。
