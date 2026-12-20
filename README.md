![请使用 Start.bat 一键启动整个程序：自动检查环境、缺少自动下载、就绪后直接运行并打开浏览器](docs/start-here-red.svg)

<p style="color:#d32f2f;font-weight:800;font-size:1.15em;margin:0 0 12px 0;">
  <font color="#d32f2f"><strong>🔴 请使用 Start.bat 一键启动整个程序：自动检查 Java 21、H2 驱动、Vue 运行时与编译产物，缺少的会自动联网下载，全部就绪后直接运行并打开浏览器。</strong></font>
</p>

# 在线机票预订系统 · 方案一：瘦客户端（Thin Client）

[![License: MIT](https://img.shields.io/badge/License-MIT-green.svg)](LICENSE)

> 软件体系结构分组实验 · **方案一设计与实现（瘦客户端 / 三层客户机-服务器结构）**
> 技术栈：**Vue 3（浏览器瘦客户端）+ Java 21 协调服务器 + 三家独立航空公司服务器 + 三家航司各自独立的 H2 数据库**
> 零 Maven / Gradle / Node 构建依赖：JDK 21 即可编译运行，前端 Vue 3 运行时随项目本地提供，离线可用。
>
> **老师 / 验收者请看这里**：解压后直接打开 [`START_HERE.txt`](START_HERE.txt)，**双击 [`Start.bat`](Start.bat)** 即可 —— 会自动检查并按需下载 Java 21 / H2 / Vue 等环境，全部就绪后直接启动并打开浏览器；若电脑已装 JDK 21，也可以直接双击 `run.bat`。详细说明见下文第 3 节。
>
> **不想克隆仓库 / 配置环境？** 可直接在 GitHub [Releases](https://github.com/LINKS-MMTJ/airline-booking-system-solution1/releases/latest) 下载打包好的 `AirlineBooking-Solution1-ThinClient.zip`（已含预编译程序、H2 驱动与 Vue 运行时），解压后双击 `Start.bat` 即可运行（无 Java 21 时会自动联网下载便携版）。

![首页截图](docs/screenshots/01-home.png)

---

## 1. 项目简介

本系统按题目 *An airline booking system* 的要求实现 **First Solution（A thin client）**：

```
浏览器（Vue 3 瘦客户端）
        │  HTTP/JSON  （只做输入、展示与调用 API）
        ▼
协调服务器 Coordinator Server :8080     ← 所有业务逻辑在这里（组合、校验、计价、编排、补偿）
        │  HTTP/JSON
        ├──────────────┬──────────────┐
        ▼              ▼              ▼
 航空公司服务器 A   航空公司服务器 B   航空公司服务器 C
   SB 天桥航空       EC 东云航空       SR 丝路航空
     :8101             :8102             :8103
        │              │              │
        ▼              ▼              ▼
   airline-a.mv.db  airline-b.mv.db  airline-c.mv.db
   （sb_user 账户）  （ec_user 账户）  （sr_user 账户）
```

- **瘦客户端（浏览器）**：只负责收集搜索条件、调用公共 REST API、展示行程卡片 / 预订弹窗 / 电子回执；不包含任何价格、折扣、余票、中转时间计算逻辑。
- **协调服务器**：校验参数 → 聚合三家航司航班 → 组合直飞与跨航司中转 → 校验机场最短中转时间 → 过滤余票 → 计算同航司折扣 → 排序并标记最低价/最快 → 逐航段预订（失败自动补偿）→ 聚合订单查询/取消 → 生成回执。
- **航空公司服务器**：每家航司独立进程/端口/数据库账户，负责本公司航班计划、按需生成每日航班实例与座位库存、执行本航司的座位分配与释放事务。
- **三家测试航司**（题目要求）：

| 航空公司 | 代码 | 端口 | OwnDiscount（同航司折扣） | 数据库文件 | 数据库账号 |
|---|---|---|---|---|---|
| 天桥航空 SkyBridge（北京枢纽） | `SB` | 8101 | 10% | `data/airline-a.mv.db` | `sb_user` / `sb_pass_2026` |
| 东云航空 EastCloud（上海枢纽） | `EC` | 8102 | 8% | `data/airline-b.mv.db` | `ec_user` / `ec_pass_2026` |
| 丝路航空 SilkRoad（西安枢纽） | `SR` | 8103 | 12% | `data/airline-c.mv.db` | `sr_user` / `sr_pass_2026` |

> 说明：题目指出真实航司可能使用 Oracle 或 MySQL，但共享同一数据库模型。为满足“离线可运行、无需安装数据库服务”，本实验用 **H2 2.2.224** 模拟三家航司各自的数据库与账户，同时在 [`docs/04-database-design.md`](docs/04-database-design.md) 与 [`db/`](db/) 中给出 MySQL 8 / Oracle 19c+ 的等价 DDL 与迁移说明。

### 实际运行截图

| 行程搜索结果（最低总价 / 时间最短 / 跨航司组合） | 预订弹窗（右侧深色价格预估） |
|---|---|
| ![结果](docs/screenshots/02-results.png) | ![预订](docs/screenshots/03-booking.png) |
| **预订成功回执（CONFIRMED）** | **取消后回执（CANCELLED）** |
| ![回执成功](docs/screenshots/04-receipt-confirmed.png) | ![回执取消](docs/screenshots/05-receipt-cancelled.png) |

更多截图：[管理预订](docs/screenshots/06-manage-booking.png)、[移动端](docs/screenshots/07-mobile-home.png)。

---

## 2. 功能清单（对应题目 Requirements）

### 2.1 用例 1：搜索最优行程（Find best trip(s) between A and B）

| 子用例 | 实现方式 |
|---|---|
| 选择出发城市 / 到达城市 | 页面城市下拉（`北京 PEK`、`上海 PVG`、`广州 CAN`、`成都 CTU`、`西安 XIY`、`昆明 KMG`、`乌鲁木齐 URC`、`深圳 SZX`、`杭州 HGH`、`武汉 WUH`），支持一键交换 |
| 选择日期 | 日期选择器，限制为今天至未来 365 天（由协调服务器再次校验） |
| 选择排序方式 | “价格最低（先看总价）”或“时间最短（先看总时长）”；点击排序卡片会立即用当前条件重新查询，**排序在协调服务器完成** |
| 选择乘机人数 | 1–9 人；仅保留每个航段余票总数 ≥ 人数的行程 |
| 选择航空公司（可多选） | 三家航司卡片可勾选/取消；不选时默认全部在线航司 |
| 组合不同航司航班 | 支持直飞与 **最多一次中转**；中转必须在同一机场，两段可由不同航司执飞 |
| 机场最短中转时间 ConnectionTime | 每个机场配置 `connection_time_min`（PEK/PVG/CAN=60、CTU/URC=50、XIY/KMG/SZX/HGH/WUH=45…）；`下一段起飞 ≥ 上一段到达 + ConnectionTime`，界面显示“中转城市（机场）· 停留时间” |
| 同航司折扣 OwnDiscount | 所有航段属于同一航司时按该航司折扣计算：`折后价 = 基础价 × (1 − OwnDiscount/100)`，`BigDecimal` 四舍五入到分；跨航司组合无折扣 |

**演示查询建议**（默认填好“乌鲁木齐 → 昆明”、2 人、价格最低；任意日期均可）：

- **乌鲁木齐 → 昆明**：共 6 个行程。
  - 最低价：`SR104 + SR106`（丝路航空同航司 12% 折扣），原价 ¥1,880.00 → **¥1,654.40/人**，2 人合计 **¥3,308.80**（含 7 小时 15 分中转等待，总时长 12 小时 40 分）。
  - 最快：`SR121` 直飞 16:00–19:20，3 小时 20 分，同航司 12% 折扣后 ¥1,936.00/人。
  - 跨航司：`SR102 + SB106`（丝路航空 + 天桥航空），无折扣 ¥1,880.00/人。
- **北京 → 昆明**：按时间最短第一项为直飞 `SB105`（07:00–10:30，3.5 小时，¥1,710.00/人）；按价格最低第一项为同航司组合 `SR111 + SR106`（¥1,337.60/人）。
- **乌鲁木齐 → 杭州**：仅显示满足西安 ≥45 分钟中转的 `SR104+SR125` / `SR102+SR125`；15 分钟的 `SR104+SR117` 被排除。
- **乌鲁木齐 → 北京**：包含在西安恰好 45 分钟中转的 `SR102 + SB108`（边界合法）。
- **广州 → 昆明**：排除 25 分钟的 `SR116 + SB106`，保留 70 分钟的 `SR116 + SR106` 与直飞 `EC122`。

### 2.2 用例 2：预订行程（Book a trip）

1. 在结果卡片点击 **“选择此行程”**，打开“确认行程与乘客信息”弹窗（右侧为深色价格预估栏）。
2. **已选行程**：展示出发/到达城市、各航段航班号/机型/日期/时间/时长、中转城市与停留时间。
3. **乘客信息**：按人数动态生成乘客表单（姓名 + 证件号码）；支持中文姓名（如“买买提江·吾布力喀斯木”）与字母姓名（如“ZHANG SAN”）。
4. **座位偏好**：靠窗 `WINDOW`（A/F 列）、靠过道 `AISLE`（C/D 列）、中间 `MIDDLE`（B/E 列）；每张卡片显示“全程可用数量”与“各航段可用数量”，不足时禁用。
5. **提交预订**：协调服务器**重新获取航班、校验航段连续性与中转时间、校验余票与所选座位类型、重新计价**，生成全局订单号（如 `BK261222-K7M2QX`），逐航段调用对应航司预订；全部成功后返回电子回执。
6. **电子回执**：绿色状态横幅、订单号（可一键复制）、行程单（各航段飞行时长、票面价/人、中转停留）、乘客与座位（每位乘客在每个航段的座位号与类型）、费用明细（票面原价、同航司优惠、应付合计）、下单时间；支持“打印 / 保存回执”。
7. **失败补偿（Saga）**：若跨航司行程中后面的航段失败（例如并发被抢座），协调服务器自动取消前面已成功航段并释放座位，不会产生“半张票”。

### 2.3 用例 3：取消行程（Cancel a trip）

- 回执页点击 **“取消订单”** → 页面内二次确认 → 调用取消 API。
- 协调服务器向三家航司按订单号聚合记录，校验证件号匹配任一乘机人（不匹配与不存在统一返回 404，避免枚举订单号），逐个取消 CONFIRMED 航段；各航司在自己的事务中释放 `flight_seat` 并将 `reservation` 置为 `CANCELLED`。
- 回执变为深红色“订单已取消，座位已释放”，座位卡片显示“座位已释放”；重复取消幂等；取消后搜索结果余票恢复。

### 2.4 其他用例（Other use cases considered）

- **管理预订 / 查询回执**：页头“管理预订”输入订单号 + 证件号码，随时查看回执、状态、取消订单。
- **航司在线状态**：页头显示“3/3 家航空公司在线”与探测耗时（每 30 秒轮询 `/api/health`）。
- **部分航司离线降级**：搜索时跳过离线航司并展示告警；所依赖航司离线时，预订/查询/取消返回清晰错误。
- **空结果快捷操作**：一键“换后一天 / 换后两天 / 勾选全部航空公司”。
- **打印回执**：专门的 `@media print` 样式，仅打印电子回执。

---

## 3. 快速开始

### 3.1 环境要求

- **Windows 10 / 11**（系统自带 PowerShell 5.1 即可，无需管理员权限）。
- **推荐直接使用 [`Start.bat`](Start.bat) 一键启动器**：它会自动检查 H2 驱动、Vue 3 运行时、Java 21、编译产物与端口；**缺少的依赖会自动联网下载到项目目录**（不修改系统环境），全部就绪后直接启动并打开浏览器。
  - **Java 21**：若电脑已安装 JDK/JRE 21+ 且 PATH 可用，直接使用，不下载任何东西；若未安装或版本低于 21，自动从清华 TUNA 镜像下载便携版 **Temurin JRE 21**（约 47 MB）解压到 `tools\jre-21`；若编译产物缺失需要 JDK，则下载便携版 **Temurin JDK 21**（约 196 MB）到 `tools\jdk-21`。仅缺少环境时需要联网（下载源：清华镜像 → Adoptium 官方 API → Azul CDN 备用）。
  - **H2 驱动**（`lib\h2-2.2.224.jar`）：缺失或 SHA-1 校验不通过时，自动从阿里云 Maven 镜像 / Maven Central 下载并校验。
  - **Vue 3 运行时**：缺失时自动从 npmmirror / jsDelivr / unpkg 下载。
- 任意现代浏览器（Chrome / Edge / Firefox）。
- 不需要安装 Maven、Gradle、Node.js 或任何数据库服务。

### 3.2 Windows（老师 / 验收最简方式）

> 给老师的说明：压缩包里附有 [`START_HERE.txt`](START_HERE.txt)，可直接阅读。**解压后双击 `Start.bat` 即可** —— 已有 Java 21 会直接启动；没有 Java 21 时首次会自动下载便携版并继续启动，随后自动打开默认浏览器进入系统。

直接双击或在命令行（项目根目录，本 `README.md` 所在目录）执行：

```bat
:: ★ 推荐：一键检查环境 + 自动补齐缺失项 + 启动（并自动打开浏览器）
Start.bat

:: 重置演示数据后启动（等价于双击 run-reset.bat）
Start.bat --reset

:: 启动但不自动打开浏览器
Start.bat --no-browser

:: 已有 JDK 21 时也可以直接使用 run.bat（跳过自动下载检查）
run.bat --reset
run.bat

:: 仅编译 / 运行完整自动测试（168 项断言，需要 JDK 21）
build.bat
test.bat
```

**`Start.bat` 的四个检查步骤（屏幕会逐项显示 `[OK]` / `[INFO]`）**：

1. `[1/4]` 检查运行依赖：H2 数据库驱动（校验 SHA-1）、Vue 3 运行时；缺失自动下载。
2. `[2/4]` 检查 Java 21 环境：系统 Java 21+ → 已下载的 `tools\jre-21` / `tools\jdk-21` → 自动下载便携版 Temurin 21。
3. `[3/4]` 检查并准备程序文件：`build\classes` 缺失时自动用 JDK 21 编译 42 个 Java 源文件并复制前端资源。
4. `[4/4]` 检查端口与运行状态：若系统已在 `http://localhost:8080` 运行，直接打开浏览器并退出，不会重复启动；若 8080/8101–8103 被其他程序占用，会给出明确提示。否则启动全部服务并自动打开浏览器。

**高级诊断命令（不下载、不启动，仅生成环境检查报告）**：

```bat
powershell -NoProfile -ExecutionPolicy Bypass -File tools\bootstrap.ps1 -CheckOnly
:: 仅准备/下载环境但不启动服务：
powershell -NoProfile -ExecutionPolicy Bypass -File tools\bootstrap.ps1 -PrepareOnly
```

启动后程序会**自动打开默认浏览器**访问 **<http://localhost:8080>**（若系统限制未自动打开，手动在浏览器输入该地址即可）。运行期间保持命令行窗口开启，按 `Ctrl+C` 或关闭窗口停止全部服务。

> 说明：`--reset` 会删除 `data/` 下三个航司数据库文件并重建（清除之前的测试预订，恢复初始余票）；不想清空时直接运行 `Start.bat` 或 `run.bat`。压缩包内的 `build\classes` 已用 JDK 21 预编译好，因此老师机器即使只装了 JRE 21 也能直接运行；`Start.bat` 首次下载的便携版 Java 放在 `tools\jre-21`（或 `tools\jdk-21`），再次运行直接复用，不联网、不写系统注册表/PATH。

### 3.3 Git Bash / Linux / macOS

```bash
./build.sh            # 编译 Java + 复制前端静态资源到 build/classes
./run.sh --reset      # 启动三家航司服务器 + 协调服务器
./test.sh             # 运行集成自测（168 项断言）
```

打开 **<http://localhost:8080>**。

### 3.4 手动编译运行（不依赖脚本）

```bash
# 编译（Windows 下 classpath 用 ; 分隔；Linux/macOS 用 : 分隔）
javac -encoding UTF-8 --release 21 -cp "lib/h2-2.2.224.jar" -d build/classes $(find src/main/java -name '*.java')
cp -R src/main/resources/. build/classes/

# 运行：all 模式
java -Dfile.encoding=UTF-8 -cp "build/classes;lib/*" com.airline.Launcher --reset
```

### 3.5 启动模式与参数

| 参数 | 说明 |
|---|---|
| `--mode all`（默认） | 同一 JVM 中启动 3 个航空公司服务器（独立端口/独立数据库/独立连接池）和协调服务器 |
| `--mode airline --airline A`（或 `B` / `C`，也支持 `SB`/`EC`/`SR`） | 只启动一家航空公司服务器；单机多进程部署时使用 |
| `--mode coordinator` | 只启动协调服务器（默认连接 `127.0.0.1:8101-8103`） |
| `--port <n>` | `all`/`coordinator` 模式为协调服务器端口（默认 8080）；`airline` 模式为航司服务器端口 |
| `--data-dir <目录>` | 数据库文件目录，默认 `./data` |
| `--reset` | 启动前删除对应航司数据库文件（`airline-*.mv.db` 等），恢复初始演示数据 |
| `--no-browser` | `all`/`coordinator` 模式启动后不自动打开默认浏览器（便于脚本化/四进程部署） |
| `--help` | 显示帮助 |

**严格按题目架构图的四进程部署方式**（Windows 用 `run.bat`，Git Bash 用 `./run.sh`）：

```bat
:: 终端 1：天桥航空 SB :8101
run.bat --mode airline --airline A --reset
:: 终端 2：东云航空 EC :8102
run.bat --mode airline --airline B
:: 终端 3：丝路航空 SR :8103
run.bat --mode airline --airline C
:: 终端 4：协调服务器 :8080
run.bat --mode coordinator
```

> 提示：`--reset` 只应在航司服务器未运行时执行，否则可能遇到 H2 文件被占用（数据库文件锁）。

### 3.6 在 Eclipse 中导入（可选）

项目已包含 `.project`、`.classpath` 与 `pom.xml`：

1. **直接导入现有项目**：`File → Import → General → Existing Projects into Workspace`，选择本 `code` 目录；Build Path 使用 `lib/h2-2.2.224.jar`（已配置），JRE 使用 JDK 21。
2. 若 Eclipse 提示 JRE 名称不匹配：`项目属性 → Java Build Path → Libraries`，将 JRE System Library 改为你的 JDK 21。
3. 运行配置：`Run As → Java Application`，主类 `com.airline.Launcher`，Program arguments 填 `--reset`；或双击 `run.bat`。
4. 也可以 `File → Import → Maven → Existing Maven Projects` 导入 `pom.xml`（需要 Eclipse 自带 m2e 与联网下载 H2，或使用本地仓库）。
5. 前端静态资源位于 `src/main/resources/web/`，修改后重新执行 `build.bat` / `./build.sh`（复制到 `build/classes/web`）并刷新浏览器即可；服务端静态资源从 classpath 读取，无需重启协调服务器（Java 类改动需要重启）。

---

## 4. 项目结构

```
code/
├── README.md                       ← 本文件（完整文档）
├── START_HERE.txt                  ← 给老师/验收者的快速开始说明（UTF-8 BOM，记事本可直接打开）
├── Start.bat                       ← ★ 一键启动器（自动检查 H2/Vue/Java 21/编译产物/端口，缺失自动下载，就绪后启动并打开浏览器）
├── run.bat / run-reset.bat         ← 已有 JDK 21 时直接启动 / 重置演示数据后启动（run-reset.bat 内部调用 Start.bat --reset）
├── tools/
│   └── bootstrap.ps1               ← Start.bat 调用的 PowerShell 引导脚本（环境检查、便携 Java/H2/Vue 下载、自动编译、错误处理；兼容 PowerShell 5.1）
├── build.bat / test.bat            ← Windows 一键编译 / 自动测试
├── build.sh  / run.sh  / test.sh   ← Git Bash / Linux / macOS 脚本
├── pom.xml                         ← Maven 可选配置（H2 2.2.224，Java 21）
├── LICENSE                         ← MIT License
├── docs/github-actions-ci.yml      ← 可选 GitHub Actions 工作流示例（配置后自动运行 168 项测试）
├── .project / .classpath           ← Eclipse 导入配置
├── lib/
│   └── h2-2.2.224.jar              ← 纯 Java 嵌入式数据库驱动（2.6 MB）
├── db/
│   ├── schema-h2.sql               ← 实际运行 DDL（H2）
│   ├── schema-mysql.sql            ← MySQL 8 等价 DDL（参考）
│   └── schema-oracle.sql           ← Oracle 19c+ 等价 DDL（参考）
├── docs/
│   ├── 01-use-case.md              ← 用例图 + UC-01~05 用例描述 + UI/API/类映射
│   ├── 02-class-diagram.md         ← 细化领域模型类图 + 设计类图 + Visio 重绘要点
│   ├── 03-sequence-diagrams.md     ← 搜索/预订成功/预订补偿/取消/查询 5 张时序图
│   ├── 04-database-design.md       ← E-R 图、8 张表数据字典、事务与迁移说明
│   ├── 05-architecture.md          ← 方案一架构、设计决策、ATAM 讨论材料、与方案二对比要点
│   ├── 06-requirement-traceability.md ← 题目要求 → 代码 → 测试证据追踪表
│   └── screenshots/                ← 实际运行界面截图（01~07）
├── src/
│   ├── main/
│   │   ├── java/com/airline/
│   │   │   ├── Launcher.java               ← 启动入口（all / airline / coordinator）
│   │   │   ├── common/                     ← 通用：ApiException、Validation、HttpUtil、DataAccessException
│   │   │   │   └── json/                   ← 自研轻量 JSON（Json、JsonObject、JsonArray）
│   │   │   ├── model/                      ← 共享 DTO / 枚举（Airport、FlightView、ReservationView 等）
│   │   │   ├── airline/                    ← 航空公司服务器（5 个核心类 + 种子数据）
│   │   │   │   ├── AirlineConfig.java      ← 航司代码/端口/折扣/数据库账号配置
│   │   │   │   ├── AirlineDatabase.java    ← H2 连接池、建表、种子数据
│   │   │   │   ├── AirlineRepository.java  ← JDBC 数据访问、按需建实例、预订/取消事务
│   │   │   │   ├── AirlineService.java     ← 航司业务校验与转换
│   │   │   │   ├── AirlineHttpServer.java  ← /api/airline/* 内部 API
│   │   │   │   ├── AirlineServer.java      ← 航司服务器生命周期门面
│   │   │   │   └── AirlineSeedData.java    ← 10 机场、3 航司机型与 70 条每日航班计划
│   │   │   └── coordinator/                ← 协调服务器（业务逻辑）
│   │   │       ├── CoordinatorServer.java
│   │   │       ├── CoordinatorHttpServer.java  ← 公共 REST API + 静态资源
│   │   │       ├── StaticResourceHandler.java
│   │   │       ├── CatalogService.java         ← /api/meta、/api/health
│   │   │       ├── TripSearchService.java      ← 搜索、中转组合、排序、标记
│   │   │       ├── BookingService.java         ← 预订、补偿、查询、取消
│   │   │       ├── PriceCalculator.java / PricingBreakdown.java / PriceLine.java
│   │   │       ├── TripCandidate.java / ConnectionInfo.java / ReceiptBuilder.java
│   │   │       ├── AirlineCluster.java / AirlineGateway.java / HttpAirlineGateway.java
│   │   │       └── AirlineCallException.java
│   │   └── resources/web/                  ← Vue 3 瘦客户端（★ 前端源码）
│   │       ├── index.html                  ← 页面模板（Vue 3 DOM 模板）
│   │       ├── app.js                      ← Vue 3 Composition API 应用逻辑
│   │       ├── styles.css                  ← 全部样式（响应式 + 打印 + 无障碍）
│   │       ├── favicon.svg
│   │       └── vendor/vue.global.prod.js   ← Vue 3.5.13 本地运行时（MIT，非 CDN）
│   └── test/java/com/airline/SelfTest.java ← 无第三方依赖的集成自测（168 项断言）
├── build/                          ← 编译输出（build/classes、build/test-classes）
└── data/                           ← 运行后生成的三个航司 H2 数据库文件（默认目录）
```

---

## 5. 关键设计说明

### 5.1 业务规则（全部在服务端）

1. **行程组合**：直飞（1 段）或一次中转（2 段，`出发城市 → 中转机场 → 到达城市`）；中转两段必须使用同一个机场，不允许返回出发地或重复经过同一机场。
2. **最短中转时间**：`second.departureAt ≥ first.arrivalAt + originAirport(second).connectionMinutes`。注意 `≥`：恰好等于也合法（测试用例覆盖 45、50 分钟边界）。
3. **余票过滤**：搜索阶段过滤 `seats.total < passengers` 和已起飞的航班；预订阶段协调服务器与航司服务器各自再校验一次。
4. **座位偏好**：3-3 布局（A/F 靠窗、C/D 靠过道、B/E 中间）；航司按 `ORDER BY row_no, seat_letter` 分配同类型空座（不保证连座）。
5. **计价**：
   - 基础单人价 = 各航段 `fare` 之和；
   - 若全部航段属于同一航司：`discountPerPerson = round(base × ownDiscount / 100, 2)`，`pricePerPerson = base − discountPerPerson`；
   - 否则折扣为 0；
   - 总价 = `pricePerPerson × passengerCount`。全部使用 `BigDecimal` + `HALF_UP`。
6. **排序与最优标记**：
   - `price`：`pricePerPerson ↑` → `durationMinutes ↑` → 出发时间 ↑ → 中转次数 ↑ → id；
   - `time`：`durationMinutes ↑` → `pricePerPerson ↑` → 出发时间 ↑ → 中转次数 ↑ → id；
   - 总时长 = 最后一段到达 − 第一段出发（包含中转等待）；
   - 返回 `bestPriceTripId` 与 `bestTimeTripId`，前端在卡片上显示“最低总价 / 时间最短”。
7. **并发与一致性**：
   - 航司服务器内：`writeLock` 串行化预订/取消，`instanceLock` 保护按需实例化；H2 JDBC 事务保证原子性；
   - 跨航司：Saga 补偿 —— 逐段调用 `reserve`，任一航段失败则逆序调用已成功航段的 `cancel` 释放座位；
   - 取消幂等；查询/取消需“订单号 + 任一乘机人证件号”，错误统一返回 404。
8. **订单存储位置**：协调服务器**不保存订单数据**（无状态），订单事实存储在参与航司各自的数据库中（每个航段一条 `reservation`，共享 `booking_ref`）；查询、取消、回执均由协调服务器实时向三家航司聚合生成。

### 5.2 数据库与演示数据（详见 `docs/04-database-design.md`）

- 8 张表：`airline`、`airport`、`airplane`、`flight`、`flight_instance`、`flight_seat`、`reservation`、`booking_passenger`。
- 航班计划：SB 21 班/日、EC 24 班/日、SR 25 班/日；每天首次被查询时按需生成 `flight_instance` 与 `flight_seat`（A320 72 座、B737-800 84 座、A321 96 座）。
- `data/` 下三个数据库文件独立；删除 `data/`（或 `--reset`）即可恢复初始状态。

---

## 6. API 文档

### 6.1 公共 API（协调服务器 :8080，浏览器调用）

| 方法 | 路径 | 参数 / 请求体 | 成功响应 |
|---|---|---|---|
| GET | `/api/meta` | — | `{airlines[], cities[], today, minDate, maxDate, maxPassengers, seatPreferences[], warnings[]}` |
| GET | `/api/health` | — | `{status:"UP"/"DEGRADED", service:"coordinator", airlines:[{code,name,status,latencyMs}]}` |
| GET | `/api/trips` | `from`（城市名）、`to`、`date=YYYY-MM-DD`、`passengers=1..9`、`sort=price|time`、`airlines=SB,EC,SR`（可选，缺省全部） | `{query, trips[], bestPriceTripId, bestTimeTripId, totalFound, warnings[], currency}` |
| POST | `/api/bookings` | `{date, legs:[{airlineCode, flightNumber}], passengers:[{name, passportNumber}], seatPreference}` | `201` 电子回执 JSON（`bookingRef, status, issuedAt, passengers[], segments[], pricing{}, canCancel`） |
| GET | `/api/bookings/{bookingRef}` | 查询参数 `passport`（任一乘机人证件号） | `200` 电子回执 JSON |
| POST | `/api/bookings/{bookingRef}/cancel` | `{passportNumber}` | `200` 更新后的回执 JSON（`status:"CANCELLED"`, `cancelledAt`） |

**行程对象（`trips[]`）主要字段**：`id`、`legs[]`（每段含 `airlineCode/airlineName/ownDiscount/flightNumber/date/origin/destination/departureAt/arrivalAt/durationMinutes/fare/airplane/seats`）、`connections[]`（`airportCode/city/requiredMinutes/layoverMinutes`）、`stops`、`durationMinutes`、`sameAirline`、`discountPercent`、`basePricePerPerson`、`discountPerPerson`、`pricePerPerson`、`passengerCount`、`baseTotal`、`discountTotal`、`totalPrice`、`isBestPrice`、`isBestTime`。

**电子回执主要字段**：

```json
{
  "bookingRef": "BK261222-R74FNH",
  "status": "CONFIRMED",
  "issuedAt": "2026-12-20T06:15:00.000Z",
  "cancelledAt": null,
  "passengerCount": 2,
  "passengers": [{ "name": "买买提江·吾布力喀斯木", "passportNumber": "E12345678" }],
  "segments": [{
    "reservationId": 27, "status": "CONFIRMED",
    "airlineCode": "SR", "airlineName": "丝路航空 SilkRoad", "flightNumber": "SR104",
    "date": "2026-12-22", "origin": { "...": "..." }, "destination": { "...": "..." },
    "departureAt": "2026-12-22T08:30", "arrivalAt": "2026-12-22T11:45",
    "fare": 1060.00, "seatPreference": "WINDOW",
    "seats": [{ "passengerName": "买买提江·吾布力喀斯木", "passportNumber": "E12345678", "row": 1, "letter": "A", "type": "WINDOW", "label": "1A" }]
  }],
  "pricing": {
    "currency": "CNY", "sameAirline": true, "discountAirlineCode": "SR",
    "discountAirlineName": "丝路航空 SilkRoad", "discountPercent": 12.00,
    "basePricePerPerson": 1880.00, "discountPerPerson": 225.60, "pricePerPerson": 1654.40,
    "passengerCount": 2, "baseTotal": 3760.00, "discountTotal": 451.20, "totalPrice": 3308.80
  },
  "currency": "CNY",
  "canCancel": true
}
```

**统一错误响应**：`{"error":{"code":"...","message":"中文提示","details":{...}}}`。
HTTP 状态码约定：`400` 参数/业务校验错误；`404` 航班/预订不存在或证件不匹配；`405` 方法不允许；`409` 余票不足/重复预订/航班已起飞；`413` 请求体过大；`500` 内部错误；`502` 上游航司不可用或返回异常。

**常见错误码**：`MISSING_ROUTE`、`SAME_CITY`、`INVALID_DATE`、`DATE_OUT_OF_RANGE`、`INVALID_PASSENGERS`、`INVALID_SORT`、`UNKNOWN_AIRLINE`、`INVALID_ITINERARY`、`FLIGHT_NOT_FOUND`、`FLIGHT_DEPARTED`、`SEAT_UNAVAILABLE`、`INVALID_PASSENGER_NAME`、`INVALID_PASSPORT`、`DUPLICATE_PASSPORT`、`INVALID_SEAT_PREFERENCE`、`INVALID_BOOKING_REF`、`MISSING_PASSPORT`、`BOOKING_NOT_FOUND`、`AIRLINES_UNAVAILABLE`、`AIRLINE_UNAVAILABLE`、`CANCEL_INCOMPLETE`、`INVALID_JSON`、`NOT_FOUND`、`METHOD_NOT_ALLOWED`。

### 6.2 航空公司内部 API（:8101–8103，协调服务器调用）

| 方法 | 路径 | 说明 |
|---|---|---|
| GET | `/api/airline/health` | 存活探测 |
| GET | `/api/airline/info` | `{code, name, ownDiscount, airports[]}` |
| GET | `/api/airline/flights?date=YYYY-MM-DD` | `{airline:{...}, date, flights:[FlightView...]}`（首次查询按需生成实例） |
| POST | `/api/airline/reservations` | `{bookingRef, date, flightNumber, seatPreference, passengers}` → `201 ReservationView` |
| GET | `/api/airline/reservations?bookingRef=...` | `{reservations:[ReservationView...]}`（含已取消记录） |
| GET | `/api/airline/reservations/{id}` | 单条预订记录 |
| POST | `/api/airline/reservations/{id}/cancel` | 取消并释放座位（幂等；协调服务器补偿/取消共用） |

### 6.3 curl 示例（Git Bash 下中文参数建议用 URL 编码或 Python）

```bash
# 健康检查
curl http://localhost:8080/api/health

# 元数据
curl http://localhost:8080/api/meta

# 搜索（中文 URL 编码后；日期替换为今天+2天）
curl "http://localhost:8080/api/trips?from=%E4%B9%8C%E9%B2%81%E6%9C%A8%E9%BD%90&to=%E6%98%86%E6%98%8E&date=2026-12-22&passengers=2&sort=price&airlines=SB,EC,SR"

# 预订（示例：单航段直飞 SR121，1 人靠窗）
curl -X POST http://localhost:8080/api/bookings -H "Content-Type: application/json" -d '{
  "date":"2026-12-22",
  "legs":[{"airlineCode":"SR","flightNumber":"SR121"}],
  "passengers":[{"name":"ZHANG SAN","passportNumber":"E12345678"}],
  "seatPreference":"WINDOW"
}'
```

> Windows CMD 下 `curl` 传中文/JSON 引号较繁琐，建议改用 Git Bash、Postman 或浏览器页面。

---

## 7. 自动测试

运行：

```bat
test.bat
```

或 Git Bash / Linux / macOS：

```bash
./test.sh
```

`src/test/java/com/airline/SelfTest.java` 不依赖 JUnit，会真实启动三家航司服务器（临时目录中各自独立的 H2 数据库，随机端口）、真实协调服务器，然后通过 HTTP 完成 **168 项断言**：

| 编号 | 测试组 | 覆盖内容 |
|---|---|---|
| 1 | 健康检查、元数据与静态资源 | `/api/health`、`/api/meta`、10 城市与中转时间、OwnDiscount、Vue 运行时与前端资源可访问、路径穿越拒绝、404/405 |
| 2 | 计价规则 | 同航司 1900×0.88=1672.00；跨航司无折扣；不同航司折扣率 |
| 3 | 行程搜索核心 | 6 个合法行程、价格/时间排序正确、每条行程的折扣与总价、总时长包含中转等待、bestPrice/bestTime 标记、跨航司与同航司组合 |
| 4 | 中转时间与航司筛选 | 15 分钟拒绝、45/50 分钟边界接受、25 分钟拒绝、70 分钟接受；仅 SB/仅 EC 过滤；PEK→KMG 时间最优为直飞 SB105、价格最优为 SR111+SR106 |
| 5 | 余票过滤 | 通过航司内部 API 将 SR121 耗尽至 5 座、SR106 耗尽至 4 座；验证 6/5/4 人搜索边界与直接预订的 409 拒绝 |
| 6 | 同航司预订/查询/取消 | 201 回执、订单号格式、计费 3760/451.20/3308.80、每人不同靠窗座位、航司库存减少、另一航司无记录（数据隔离）、证件号查询、错误证件 404、取消幂等、库存恢复 |
| 7 | 跨航司预订/查询/取消 | 无折扣 1880、SR 与 SB 各保存一条记录、取消两段均 CANCELLED、双方库存恢复 |
| 8 | 输入校验 | 19 类非法输入（同城、过去/超期日期、人数越界、非法排序/航司、中转不足、航段不连续、返回出发地、重复航段、三段、非法 JSON、重复证件等） |
| 9 | 失败补偿（确定性） | Stub 网关模拟第二航司 409，验证第一段被 `cancel` 补偿、无 CONFIRMED 残留 |
| 10 | 并发抢票与补偿不变量 | 8 线程抢最后 1 个靠窗座位：恰好 1 个 201 + 7 个 409；SR102 余票仅减少 1，证明失败请求已补偿释放、无泄漏 |

最近一次运行结果：**168 通过，0 失败**。此外曾用无头 Chrome（Playwright 驱动）完成页面端到端验证：首页加载与搜索 → 切换排序 → 打开预订弹窗 → 空表单校验 → 填写 2 位乘客并提交 → 展示回执 → 取消 → 管理预订按订单号查询已取消订单 → 错误订单号 404 提示；浏览器控制台除故意触发的 404 请求外无错误。

---

## 8. 文档与报告索引

| 文档 | 内容 |
|---|---|
| [`docs/01-use-case.md`](docs/01-use-case.md) | 参与者、用例图（Mermaid）、UC-01～UC-05 用例描述表、用例 ↔ UI/API/类对应 |
| [`docs/02-class-diagram.md`](docs/02-class-diagram.md) | 概念模型细化说明、领域模型类图、方案一设计类图（协调/航司/公共）、关键方法职责、Visio 重绘要点与 15 条关联清单 |
| [`docs/03-sequence-diagrams.md`](docs/03-sequence-diagrams.md) | 搜索、跨航司预订成功、预订失败补偿、取消、查询回执共 5 张 Mermaid 时序图与测试证据 |
| [`docs/04-database-design.md`](docs/04-database-design.md) | 三数据库账户、E-R 图、8 张表字典、查询/事务设计、MySQL/Oracle 迁移说明、演示数据 |
| [`docs/05-architecture.md`](docs/05-architecture.md) | 方案一架构图、分层职责、公共/内部 API、部署模式、设计决策、**ATAM（安全/性能/可修改性/增长场景）讨论材料**、与方案二对比要点 |
| [`docs/06-requirement-traceability.md`](docs/06-requirement-traceability.md) | 题目逐条要求 → 实现文件 → 测试证据；交付物清单；已知限制 |
| [`db/schema-h2.sql`](db/schema-h2.sql) / [`schema-mysql.sql`](db/schema-mysql.sql) / [`schema-oracle.sql`](db/schema-oracle.sql) | 共享数据库模型的三种 DDL |
| [`docs/screenshots/`](docs/screenshots/) | 实际运行截图：首页、结果、预订、成功回执、取消回执、管理预订、移动端 |

**给书面报告 / 口头报告的建议**：可直接使用 `docs/screenshots/` 中的实际截图与 `docs/03-sequence-diagrams.md` 的时序图；UML 图若要求 Visio 格式，按 `docs/02-class-diagram.md` 第 5 节的关联清单重绘，类名、方法、多重性均可直接照抄；ATAM 部分可将 `docs/05-architecture.md` 第 6.1 节与组员的方案二分析合并。

---

## 9. 常见问题（Troubleshooting）

| 现象 | 原因与解决 |
|---|---|
| 启动提示端口被占用（`Address already in use` / `无法启动…端口 8080`） | 上一次启动的进程仍在运行。若系统已经在运行，直接打开 <http://localhost:8080> 即可（`Start.bat` 也会自动识别）；否则关闭旧窗口，或 `netstat -ano | findstr ":8080 :8101 :8102 :8103"` 找到 PID 后 `taskkill /PID <pid> /F`。 |
| 电脑没有安装 Java 21 | 直接双击 `Start.bat`：会自动从清华镜像下载便携版 Temurin JRE 21（约 47 MB）到 `tools\jre-21` 并继续启动，无需管理员权限；若只需要检查环境可运行 `powershell -NoProfile -ExecutionPolicy Bypass -File tools\bootstrap.ps1 -CheckOnly`。 |
| `Start.bat` 下载失败 / 无法联网 | 仅当电脑缺少 Java 21、H2 驱动或 Vue 运行时才需要网络。可连接网络后重试；或手动安装 JDK 21 并配置 PATH 后运行 `run.bat`；也可按 `docs/04-database-design.md` 与 README 第 11 节手动放置 `lib\h2-2.2.224.jar` 与 `vendor\vue.global.prod.js`。 |
| `run.bat` 报 `javac` 不是内部或外部命令 / 版本过低 | `run.bat` 是给已装 JDK 21 的机器的快捷入口；未安装或版本过低时请改用 `Start.bat`（自动下载便携版），或手动安装 JDK 21 并加入 PATH。 |
| 启动或操作时报数据库文件被占用 / 无法删除 `.mv.db` | 仍有航司服务器进程在使用该 `data/` 目录。先停止全部 Java 进程再执行 `--reset`；或换一个 `--data-dir data2`。 |
| 页面显示“暂时无法加载航班服务” | 航空公司服务器未启动或已崩溃。检查启动窗口日志与 `http://localhost:8080/api/health`；点击页面“重新连接”。 |
| 页头显示“2/3 家航空公司在线” | 某家航司离线：搜索仍可用但会有告警；查询/预订/取消涉及该航司会返回 502。检查对应端口与 `run.bat --mode coordinator` 的日志。 |
| 中文在控制台显示乱码 | 脚本已设置 `chcp 65001` 与 `-Dstdout.encoding=UTF-8`；旧版 Windows 控制台可改用 Windows Terminal 或 Git Bash。页面显示不受影响（HTTP 始终 UTF-8）。 |
| 搜索无结果 | 确认日期在未来 365 天内、乘客人数不超过余票、所选航司确实执飞该路线。可点击空结果卡片中的“换后一天/换后两天/勾选全部航空公司”。注意默认日期会随系统日期变化。 |
| 预订提示“首选座位不足” | 并发下所选座位类型被其他用户占用。关闭弹窗重新查询余票，或改选其他座位偏好/行程。 |
| 修改前端后页面没变化 | 需重新运行 `build.bat` 或 `./build.sh`（把 `src/main/resources/web` 复制到 `build/classes/web`）；浏览器强制刷新 `Ctrl+F5`。 |
| 修改 Java 代码后没生效 | 停止进程 → 重新 `build.bat`/`./build.sh` → 重新启动。 |
| Eclipse 中报找不到 `org.h2` / JRE 版本错误 | 确认 `.classpath` 中 `lib/h2-2.2.224.jar` 存在且未被删除；Build Path 的 JRE 改为 JDK 21（或导入 `pom.xml`）。 |

---

## 10. 已知限制（与诚实声明）

1. 本实验用三家独立 H2 数据库账户模拟航司数据库；**未在真实 Oracle/MySQL 实例上运行**，但提供等价 DDL 与迁移说明（`docs/04-database-design.md`）。
2. 最多支持 **一次中转（2 个航段）**，且中转需在同一机场、同一自然日内完成；不支持跨日过夜中转、往返/多目的地、开口程。
3. 航班为每日固定班期；未建模星期几班期、多舱位/动态票价、经停/代码共享。
4. 座位按同类型“排号+列字母”升序分配，不保证同行乘客相邻。
5. 不接入真实支付、退款、实名认证与用户账户体系。
6. 本地实验环境使用 HTTP 明文；航司内部 API 未加认证；前端 CSP 因 Vue 浏览器内模板编译而允许 `'unsafe-eval'`；生产化改造建议见 `docs/05-architecture.md`。
7. 跨航司取消/预订的一致性基于应用层补偿；若补偿请求本身失败仅记录日志，生产环境应增加重试、对账与告警任务。
8. 协调服务器的三家航司端点当前在启动入口配置（`CoordinatorServer.localhost` / `Launcher`），新增航司需在入口处追加端点。

---

## 11. 第三方组件与许可

| 组件 | 版本 | 用途 | 许可 | 位置 |
|---|---|---|---|---|
| H2 Database Engine | 2.2.224 | 航司独立嵌入式数据库 | MPL 2.0 / EPL 1.0（双许可） | `lib/h2-2.2.224.jar`（SHA-1 `7bdade27d8cd197d9b5ce9dc251f41d2edc5f7ad`，来自 Maven Central） |
| Vue.js | 3.5.13 | 浏览器端瘦客户端框架（全局生产构建） | MIT | `src/main/resources/web/vendor/vue.global.prod.js`（来自 npm registry `vue@3.5.13`） |

其余全部为 JDK 标准库（`com.sun.net.httpserver.HttpServer`、`java.net.http.HttpClient`、`java.sql`/JDBC、`java.util.logging` 等）与项目自研代码（含零依赖 JSON 工具）。

本项目自身代码与文档采用 **MIT License**（见 [`LICENSE`](LICENSE)）。仓库另提供 GitHub Actions 工作流示例 [`docs/github-actions-ci.yml`](docs/github-actions-ci.yml)：在拥有 `workflow` 权限的 GitHub 账号下将其复制为 `.github/workflows/ci.yml` 并推送，即可在每次提交时自动用 Ubuntu + Temurin JDK 21 编译并运行 `./test.sh` 的全部 168 项断言。
