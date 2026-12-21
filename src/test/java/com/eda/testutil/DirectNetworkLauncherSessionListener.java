package com.eda.testutil;

import com.eda.util.NetworkSanitizer;

import org.junit.platform.launcher.LauncherSession;
import org.junit.platform.launcher.LauncherSessionListener;

/**
 * 测试进程的「直连」保障：在任何测试类被执行之前清掉系统 SOCKS 代理。
 *
 * <p><b>为什么需要它</b>：生产入口 {@code EdaApplication.main} 会做这件事，
 * 但测试<b>从不调用 {@code main()}</b>。于是装了安全客户端（自动设 {@code socksProxyHost=127.0.0.1}）的
 * 机器上，surefire fork 出的 JVM 继承了该属性，pgjdbc 会把 {@code 127.0.0.1:5432} 也交给 SOCKS 代理，
 * 报出 {@code UnknownHostException: 127.0.0.1} —— 而 H2 用例全绿（内存库不开 socket），
 * 症状表现为"只有连真实 PG 的用例整片挂"，很容易被当成代码问题去查。
 *
 * <p>用 {@link LauncherSessionListener} 而不是 {@code @BeforeAll} 或 JUnit 扩展：
 * 它的 {@code launcherSessionOpened} 在<b>测试发现之前</b>执行，时序有保证；
 * 若放在 {@code @BeforeAll} 里，Spring 扩展可能已经先把上下文建起来了。
 *
 * <p>注册方式见 {@code src/test/resources/META-INF/services/}（ServiceLoader 自动发现）。
 */
public class DirectNetworkLauncherSessionListener implements LauncherSessionListener {

    @Override
    public void launcherSessionOpened(LauncherSession session) {
        String cleared = NetworkSanitizer.clearSocksProxyIfPresent();
        if (cleared != null) {
            // 用 stdout 而非日志框架：这是测试引导阶段的事，且需要在不看日志配置时也可见
            System.out.println("[test-net] 已清除系统 SOCKS 代理 (socksProxyHost=" + cleared
                    + ")，否则真实 PG / 本机 HTTP 用例会走代理失败");
        }
    }
}
