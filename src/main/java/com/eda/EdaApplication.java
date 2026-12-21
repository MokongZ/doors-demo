package com.eda;

import com.eda.config.DxlProperties;
import com.eda.dxl.DxlScriptInstaller;
import com.eda.util.NetworkSanitizer;

import javax.sql.DataSource;
import java.sql.Connection;
import java.sql.DatabaseMetaData;
import java.util.ArrayList;
import java.util.List;

import org.mybatis.spring.annotation.MapperScan;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.WebApplicationType;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.context.ConfigurableApplicationContext;

/**
 * DOORS 9.6 对接 Demo 服务入口。
 *
 * <p>启动前须：本地（或可达的）PG 存在 eda 库（schema.sql 自动建表）。
 *
 * <p>访问 DOORS 的两种模式（eda.doors.access-mode）：
 *
 * <ul>
 *   <li>OSLC（<b>默认</b>）：服务与 DOORS 可分机部署，只要 HTTP 可达 DWA 的 OSLC 端点即可，适合日常调试
 *   <li>DXL：需与 doors.exe 同机，用批处理导出全量镜像（兜底）
 * </ul>
 */
@SpringBootApplication
@MapperScan("com.eda.persistence.mapper") // MyBatis-Plus Mapper 扫描
public class EdaApplication {

    private static final Logger log = LoggerFactory.getLogger(EdaApplication.class);

    public static void main(String[] args) {
        String clearedProxy = NetworkSanitizer.clearSocksProxyIfPresent();
        if (clearedProxy != null) {
            log.info(
                    "[net] cleared system SOCKS proxy (socksProxyHost={}) to keep JDBC/OSLC direct connections working",
                    clearedProxy);
        }

        // CLI 模式：只把 jar 内的 DXL 脚本提取+渲染到指定目录，然后退出 —— 不启 Spring、不连数据库。
        //
        // 用途：服务与 DOORS 不同机时（如服务在 Linux、DOORS 在 Windows），
        // DOORS 那侧机器需要一个「只拿脚本」的入口：它不想跑服务，也连不上数据库。
        // 放在 Spring 启动【之前】是因为这样根本不需要数据库 —— 若做成 profile 或
        // 排除自动配置，@MapperScan 仍会把 SqlSessionFactory 拉进来，反而更脆。
        //
        // 用法：
        //   java -jar eda.jar --eda.dxl.extract-only=true --eda.dxl.dir=D:\eda\dxl
        String extractOnly = argValue(args, EXTRACT_ONLY_FLAG);
        if (extractOnly != null) {
            String dir = argValue(args, "--eda.dxl.dir=");
            DxlScriptInstaller installer =
                    new DxlScriptInstaller(new DxlProperties(dir == null ? "dxl" : dir));
            try {
                installer.run(null);
            } catch (java.io.IOException e) {
                log.error("[dxl] 脚本提取失败", e);
                System.exit(1);
            }
            return;
        }

        // CLI 模式：只做一次真实数据库登录校验，然后退出（不启 web、不跑业务）。
        //
        // 为什么需要它：启动脚本里的"端口可达"检查只能证明 TCP 通，
        // 看不到 pg_hba.conf 是否放行、认证方式是否匹配、库是否存在 ——
        // 现场真踩过：端口检查通过，服务启动却死在
        // "FATAL: no pg_hba.conf entry for host ..., user ..., database ..., no encryption"，
        // 而那段 Hikari 堆栈对现场排查没有帮助。
        // 这里用【同一套配置解析】+ 真实驱动登录一次，把结论讲成人话。
        if (argValue(args, DB_CHECK_FLAG) != null) {
            System.exit(runDatabaseCheck(args));
        }

        SpringApplication.run(EdaApplication.class, args);
    }

    /** 只做数据库登录校验并退出 */
    private static final String DB_CHECK_FLAG = "--eda.db.check-only=";

    /**
     * 打开一次真实数据库连接并给出人话结论。
     *
     * @return 0 = 连接成功；1 = 失败（具体原因与建议已打印）
     */
    private static int runDatabaseCheck(String[] args) {
        // 先出声：这一步要拉起 Spring 上下文再真实登录一次，通常 5~20 秒。
        // 没有这行时屏幕会静默十几秒，现场会以为卡住了（真被问过一次）。
        log.info("[db] 正在连接数据库（最多约 20 秒）...");

        List<String> effective = new ArrayList<>(List.of(args));
        effective.add("--spring.main.web-application-type=none");
        // 关键：不要让 Hikari 在【上下文启动阶段】就探连接 ——
        // 那样失败时只会抛一坨启动异常，我们就拿不到"根因一句话"了；
        // 改成 -1 后我们自己在下面 getConnection()，异常干净可读。
        effective.add("--spring.datasource.hikari.initialization-fail-timeout=-1");
        // 收紧超时：不写的话最坏要等 Hikari 默认 30s（连接超时）+ 驱动默认 10s（TCP 超时），
        // 主机不可达（丢包而非拒绝）时会让人干等。这里给一个明确的上界。
        effective.add("--spring.datasource.hikari.connection-timeout=10000");
        effective.add("--spring.datasource.hikari.validation-timeout=5000");
        // 收敛输出：启动前检查的价值在于"一眼看清结论"，
        // 不该被 Spring 横幅、Hikari/MyBatis 的启动日志淹没。
        // 只留 com.eda 的 INFO 以上 —— 也就是我们自己那几行 [db] ...。
        // 不要在启动阶段执行 db/schema.sql：连不上时它会让【上下文刷新失败】，
        // 于是一整段 Spring 启动栈糊在屏幕上，而我们其实只想说一句"密码不对"。
        // 关掉之后上下文能正常起来，连接错误由下面显式的 getConnection() 干净抛出。
        effective.add("--spring.sql.init.mode=never");
        effective.add("--spring.main.banner-mode=off");
        effective.add("--logging.level.root=WARN");
        effective.add("--logging.level.com.eda=INFO");

        ConfigurableApplicationContext ctx = null;
        try {
            ctx = new SpringApplicationBuilder(EdaApplication.class)
                    .web(WebApplicationType.NONE)
                    .run(effective.toArray(new String[0]));
            DataSource ds = ctx.getBean(DataSource.class);
            try (Connection conn = ds.getConnection()) {
                DatabaseMetaData md = conn.getMetaData();
                log.info(
                        "[db] 连接成功: {} {} | url={} | user={}",
                        md.getDatabaseProductName(),
                        md.getDatabaseProductVersion(),
                        md.getURL(),
                        md.getUserName());
                return 0;
            }
        } catch (Exception e) {
            String root = rootMessage(e);
            log.error("[db] 连接失败: {}", root);
            for (String hint : databaseHints(root)) {
                log.error("[db]   {}", hint);
            }
            return 1;
        } finally {
            if (ctx != null) {
                try {
                    ctx.close();
                } catch (Exception ignore) {
                    // 关闭失败不影响结论
                }
            }
        }
    }

    /** 取最深层原因的消息（最贴近现场的"人话"通常在最里层） */
    private static String rootMessage(Throwable t) {
        Throwable cur = t;
        while (cur.getCause() != null && cur.getCause() != cur) {
            cur = cur.getCause();
        }
        String m = cur.getMessage();
        return m == null || m.isBlank() ? cur.getClass().getSimpleName() : m;
    }

    /** 按常见失败特征给出可执行建议（不是泛泛的"检查配置"） */
    private static List<String> databaseHints(String message) {
        String m = message == null ? "" : message.toLowerCase();
        if (m.contains("no pg_hba.conf entry")) {
            return List.of(
                    "PostgreSQL 服务器没有放行这台机器（pg_hba.conf 里没有匹配的规则）。",
                    "最快的办法：开 SSH 隧道，让连接在 PG 看来来自 localhost ——",
                    "  ssh -N -L 5432:127.0.0.1:5432 <用户>@<PG主机>",
                    "  然后把 conf/application.yml 的 url 改成 jdbc:postgresql://127.0.0.1:5432/<库>",
                    "正规做法（需 DBA）：pg_hba.conf 追加一行，再 SELECT pg_reload_conf();",
                    "  host <库> <用户> <本机IP>/32 scram-sha-256",
                    "先自查一件事：PostgreSQL 是不是就在本机？若是，把 url 的主机名改成 127.0.0.1 即可 ——",
                    "  多数安装的 pg_hba.conf 默认只放行 localhost，远端 IP 一律被拒。",
                    "  判断：ipconfig 看本机 IP；netstat -ano | findstr :5432 看本机有没有在监听 5432。");
        }
        if (m.contains("password authentication failed")) {
            return List.of(
                    "账号或密码不对。检查 spring.datasource.username / password。",
                    "若 PG 端角色密码是 md5 存的而 HBA 要求 scram-sha-256，也会报这个 —— 让 DBA 重设一次密码即可。");
        }
        if (m.contains("does not exist") && m.contains("database")) {
            return List.of("库不存在。服务只建表不建库，请先执行：CREATE DATABASE <库名>;");
        }
        // 注意：Hikari 在拿不到连接时抛的是它自己的超时包装
        // （"Connection is not available, request timed out after 10000ms"），
        // 底层的 ConnectException 并不一定挂在 cause 链上 ——
        // 所以这里必须单独认这个特征，否则最需要说清的"连不上"会掉进泛化提示。
        if (m.contains("connection is not available")
                || m.contains("request timed out")
                || m.contains("connection refused")
                || m.contains("connect timed out")) {
            return List.of(
                    "连不上 PostgreSQL：主机不可达 / 服务未启动 / 端口不对 / 防火墙拦截。",
                    "自查：netstat -ano | findstr :5432  看本机是否在监听；",
                    "     ipconfig 看本机 IP，确认 url 里的主机名与端口写对；",
                    "     远端 PG 还需确认服务端防火墙放通 5432。");
        }
        if (m.contains("unknownhost") || m.contains("unknown host")) {
            return List.of("主机名解析失败：检查 url 里的主机名是否写对、能否 ping 通。");
        }
        return List.of("请核对 spring.datasource.url / username / password 与目标库的实际情况。");
    }

    /** 只提取 DXL 脚本并退出（不启服务、不连库） */
    private static final String EXTRACT_ONLY_FLAG = "--eda.dxl.extract-only=";

    /** 取 {@code --key=value} 形式的启动参数；未出现返回 null */
    private static String argValue(String[] args, String prefix) {
        for (String a : args) {
            if (a.startsWith(prefix)) {
                return a.substring(prefix.length()).trim();
            }
        }
        return null;
    }
}
