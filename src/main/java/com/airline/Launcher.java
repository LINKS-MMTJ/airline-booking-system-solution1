package com.airline;

import com.airline.airline.AirlineConfig;
import com.airline.airline.AirlineDatabase;
import com.airline.airline.AirlineServer;
import com.airline.coordinator.CoordinatorServer;

import java.awt.Desktop;
import java.net.URI;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

/**
 * Entry point for the thin-client (Solution 1) demonstration.
 *
 * Modes:
 *   all          (default) start three airline servers and the coordinator in one JVM
 *   airline      start one airline server: --airline A|B|C [--port 8101]
 *   coordinator  start only the coordinator (expects airline servers on 8101-8103)
 *
 * Common options:
 *   --port <n>       coordinator port in "all"/"coordinator" mode (default 8080)
 *   --data-dir <p>   folder for the three separate H2 databases (default ./data)
 *   --reset          delete the airline database files before starting
 *   --no-browser     do not open the default browser automatically
 */
public final class Launcher {
    private Launcher() {
    }

    public static void main(String[] args) {
        try {
            run(args);
        } catch (IllegalArgumentException e) {
            System.err.println("参数错误: " + e.getMessage());
            printHelp();
            System.exit(2);
        } catch (Exception e) {
            System.err.println("启动失败: " + e.getMessage());
            e.printStackTrace(System.err);
            System.exit(1);
        }
    }

    private static void run(String[] args) throws Exception {
        String mode = "all";
        String airlineKey = null;
        Integer port = null;
        Path dataDir = Path.of("data");
        boolean reset = false;
        boolean openBrowser = true;

        for (int i = 0; i < args.length; i++) {
            String arg = args[i];
            switch (arg) {
                case "--help", "-h" -> {
                    printHelp();
                    return;
                }
                case "--mode" -> mode = nextValue(args, ++i, "--mode");
                case "--airline" -> airlineKey = nextValue(args, ++i, "--airline");
                case "--port" -> port = parsePort(nextValue(args, ++i, "--port"));
                case "--data-dir" -> dataDir = Path.of(nextValue(args, ++i, "--data-dir"));
                case "--reset" -> reset = true;
                case "--no-browser" -> openBrowser = false;
                default -> throw new IllegalArgumentException("未知参数: " + arg);
            }
        }
        dataDir = dataDir.toAbsolutePath().normalize();

        switch (mode.toLowerCase()) {
            case "all" -> runAll(dataDir, port == null ? 8080 : port, reset, openBrowser);
            case "airline" -> runAirline(dataDir, airlineKey, port, reset);
            case "coordinator" -> runCoordinator(port == null ? 8080 : port, openBrowser);
            default -> throw new IllegalArgumentException("--mode 必须是 all、coordinator 或 airline");
        }
    }

    private static void runAll(Path dataDir, int coordinatorPort, boolean reset, boolean openBrowser) throws Exception {
        List<AirlineConfig> configs = AirlineConfig.defaults(0);
        if (reset) {
            for (AirlineConfig config : configs) {
                AirlineDatabase.deleteFiles(dataDir, config.databaseName());
            }
        }
        List<AirlineServer> airlineServers = new ArrayList<>();
        List<CoordinatorServer.AirlineEndpoint> endpoints = new ArrayList<>();
        CoordinatorServer coordinator = null;
        try {
            for (AirlineConfig config : configs) {
                AirlineServer server = new AirlineServer(config, dataDir);
                server.start();
                airlineServers.add(server);
                endpoints.add(new CoordinatorServer.AirlineEndpoint(config.code(), server.baseUrl()));
                System.out.println("[Airline " + config.key() + "] " + config.name() + " (" + config.code()
                        + ", OwnDiscount=" + config.ownDiscount() + "%) -> " + server.baseUrl()
                        + " | DB: " + config.databaseFileBase(dataDir) + ".mv.db");
            }
            coordinator = new CoordinatorServer(coordinatorPort, endpoints);
            coordinator.start();
            System.out.println();
            System.out.println("============================================================");
            System.out.println("  在线机票预订系统 - 方案一：瘦客户端（三层 C/S 架构）");
            System.out.println("  浏览器(Vue 3 瘦客户端) -> 协调服务器 -> 3 家航空公司服务器 -> 3 个独立数据库");
            System.out.println("  请打开: http://localhost:" + coordinator.port());
            System.out.println("  数据目录: " + dataDir);
            System.out.println("  按 Ctrl+C 停止全部服务（请保持本窗口开启）");
            System.out.println("============================================================");
            if (openBrowser) {
                System.out.println("正在尝试自动打开默认浏览器；若未打开，请手动访问上面的地址。");
                openBrowserAsync("http://localhost:" + coordinator.port());
            }
            awaitShutdown(coordinator, airlineServers);
        } catch (Exception e) {
            if (coordinator != null) {
                coordinator.close();
            }
            for (AirlineServer server : airlineServers) {
                server.close();
            }
            throw e;
        }
    }

    private static void runAirline(Path dataDir, String airlineKey, Integer port, boolean reset) throws Exception {
        if (airlineKey == null) {
            throw new IllegalArgumentException("airline 模式需要 --airline A|B|C");
        }
        AirlineConfig config = AirlineConfig.defaultFor(airlineKey, dataDir, port);
        if (reset) {
            AirlineDatabase.deleteFiles(dataDir, config.databaseName());
        }
        AirlineServer server = new AirlineServer(config, dataDir);
        server.start();
        System.out.println("[Airline " + config.key() + "] " + config.name() + " (" + config.code()
                + ", OwnDiscount=" + config.ownDiscount() + "%) -> " + server.baseUrl()
                + " | DB: " + config.databaseFileBase(dataDir) + ".mv.db");
        awaitShutdown(null, List.of(server));
    }

    private static void runCoordinator(int coordinatorPort, boolean openBrowser) throws Exception {
        CoordinatorServer coordinator = CoordinatorServer.localhost(coordinatorPort);
        coordinator.start();
        System.out.println("[Coordinator] http://localhost:" + coordinator.port()
                + " -> airlines on ports 8101 (SB), 8102 (EC), 8103 (SR)");
        System.out.println("请打开: http://localhost:" + coordinator.port() + " （按 Ctrl+C 停止）");
        if (openBrowser) {
            openBrowserAsync("http://localhost:" + coordinator.port());
        }
        awaitShutdown(coordinator, List.of());
    }

    /** Best-effort launch of the system default browser; never blocks server startup. */
    private static void openBrowserAsync(String url) {
        Thread thread = new Thread(() -> {
            try {
                if (Desktop.isDesktopSupported() && Desktop.getDesktop().isSupported(Desktop.Action.BROWSE)) {
                    Desktop.getDesktop().browse(URI.create(url));
                    return;
                }
            } catch (Exception ignored) {
                // Fall through to OS-specific commands or the manual hint below.
            }
            try {
                String os = System.getProperty("os.name", "").toLowerCase();
                if (os.contains("win")) {
                    new ProcessBuilder("rundll32", "url.dll,FileProtocolHandler", url).start();
                } else if (os.contains("mac")) {
                    new ProcessBuilder("open", url).start();
                } else {
                    new ProcessBuilder("xdg-open", url).start();
                }
            } catch (Exception e) {
                System.out.println("未能自动打开浏览器，请手动访问: " + url);
            }
        }, "open-browser");
        thread.setDaemon(true);
        thread.start();
    }

    private static void awaitShutdown(CoordinatorServer coordinator, List<AirlineServer> airlineServers) throws InterruptedException {
        java.util.concurrent.CountDownLatch neverReleasedBeforeExit = new java.util.concurrent.CountDownLatch(1);
        Runtime.getRuntime().addShutdownHook(new Thread(() -> {
            System.out.println("\n正在停止服务...");
            try {
                if (coordinator != null) {
                    coordinator.close();
                }
            } catch (RuntimeException ignored) {
                // Best effort during shutdown.
            }
            for (AirlineServer server : airlineServers) {
                try {
                    server.close();
                } catch (RuntimeException ignored) {
                    // Best effort during shutdown.
                }
            }
            neverReleasedBeforeExit.countDown();
        }, "shutdown-hook"));
        neverReleasedBeforeExit.await();
    }

    private static String nextValue(String[] args, int index, String option) {
        if (index >= args.length) {
            throw new IllegalArgumentException(option + " 缺少参数值");
        }
        return args[index];
    }

    private static int parsePort(String raw) {
        try {
            int port = Integer.parseInt(raw);
            if (port < 0 || port > 65535) {
                throw new NumberFormatException("out of range");
            }
            return port;
        } catch (NumberFormatException e) {
            throw new IllegalArgumentException("端口必须是 0-65535 的整数");
        }
    }

    private static void printHelp() {
        System.out.println("""
                在线机票预订系统 - 方案一（瘦客户端）启动器
                用法:
                  java -cp "build/classes;lib/*" com.airline.Launcher [选项]
                选项:
                  --mode all|airline|coordinator   启动模式，默认 all
                  --airline A|B|C                  airline 模式下指定航空公司
                  --port <端口>                    all/coordinator: 协调服务器端口(默认 8080)
                                                    airline: 航空公司服务器端口
                  --data-dir <目录>                数据库目录，默认 ./data
                  --reset                          启动前清空数据库（恢复初始演示数据）
                  --no-browser                     启动后不自动打开默认浏览器
                  --help                           显示本帮助
                示例:
                  java -cp "build/classes;lib/*" com.airline.Launcher --reset
                  java -cp "build/classes;lib/*" com.airline.Launcher --mode airline --airline A
                  java -cp "build/classes;lib/*" com.airline.Launcher --mode coordinator
                """);
    }
}
