package com.eda.web.debug;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;

import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * 标记「调试/过渡期专用」的 REST 端点：<b>不是最终产品的一部分，后续要删</b>。
 *
 * <p>它同时承担两件事，所以不必在每处写两个注解：
 * <ol>
 *   <li><b>语义标注</b>：{@link #value()} 写清"它为什么存在、什么条件下可以删"，
 *       让后来者一眼看出该动哪个；{@code grep -r "@DebugOnly" src/main/java} 就是待删清单。</li>
 *   <li><b>可关闭</b>：本身就是 {@code @ConditionalOnProperty(eda.debug-endpoints.enabled)}，
 *       开关一关，这些 Bean 不再创建，对应路径直接 404。</li>
 * </ol>
 *
 * <p><b>为什么默认开</b>：当前联调期它们每天都在用（跨机取数就靠这几条通道）。
 * 但必须清醒：其中 {@code /api/agent/**} 会让调用方在 DOORS 机器上执行任意命令，
 * {@code /dxl/**} 会下发脚本文件 —— 这在正式环境是明显不该暴露的能力。
 * 服务启动时会对这些端点给出显式告警（见 {@code DebugEndpointsNotice}）。
 */
@Target(ElementType.TYPE)
@Retention(RetentionPolicy.RUNTIME)
@Documented
@ConditionalOnProperty(
        name = "eda.debug-endpoints.enabled",
        havingValue = "true",
        matchIfMissing = true)
public @interface DebugOnly {

    /** 它为什么存在、什么条件下可以删（必填，且会被启动告警打印出来） */
    String value();
}
