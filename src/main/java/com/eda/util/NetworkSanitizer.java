package com.eda.util;

/**
 * 网络属性清理：抹掉 JVM 从操作系统读到的 SOCKS 代理。
 *
 * <p><b>为什么必须做</b>：macOS 上装了安全客户端（企业 VPN / 代理工具）时，JVM 启动就会自动带上
 * {@code socksProxyHost=127.0.0.1}。这个属性一旦存在，<b>pgjdbc 会把本地库地址也交给 SOCKS 代理</b>，
 * 于是连 {@code 127.0.0.1:5432} 报 {@code UnknownHostException: 127.0.0.1} —— 一个看起来像 DNS 故障、
 * 实际与代理强相关的错误。访问内网 DOORS 的 HTTP 请求同样会被系统代理劫持。
 *
 * <p><b>为什么抽成工具类</b>：同一段清理在生产入口（{@code EdaApplication.main}）和
 * 测试进程里都需要，而测试<b>从不调用 {@code main()}</b> —— 只写在 {@code main} 里的话，
 * 测试侧完全没有保护（真机表现为：H2 全绿、一连真实 PG 就整片报错，因为 H2 是内存库不开 socket）。
 *
 * <p>确实需要走企业代理出网时，用 {@code -Deda.network.keep-socks-proxy=true} 保留。
 */
public final class NetworkSanitizer {

    /** 保留 SOCKS 代理的开关属性 */
    public static final String KEEP_SOCKS_PROXY_PROPERTY = "eda.network.keep-socks-proxy";

    private NetworkSanitizer() {
    }

    /**
     * 清除系统层面的 SOCKS 代理设置（幂等）。
     *
     * @return 被清除的代理主机；本就无需清除（未设置或被开关保留）时返回 {@code null}
     */
    public static String clearSocksProxyIfPresent() {
        if (Boolean.getBoolean(KEEP_SOCKS_PROXY_PROPERTY)) {
            return null;
        }
        String host = System.getProperty("socksProxyHost");
        if (host == null || host.isBlank()) {
            return null;
        }
        System.clearProperty("socksProxyHost");
        System.clearProperty("socksProxyPort");
        return host;
    }
}
