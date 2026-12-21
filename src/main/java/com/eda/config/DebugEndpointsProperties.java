package com.eda.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * 调试期端点开关（{@code eda.debug-endpoints.enabled}）。
 *
 * <p>默认 true：联调期每天都在用。正式部署应为 false 或直接删除标注了
 * {@code @DebugOnly} 的类 —— 其中 {@code /api/agent/**} 是 DOORS 机器上的远程执行入口。
 */
@ConfigurationProperties(prefix = "eda.debug-endpoints")
public record DebugEndpointsProperties(Boolean enabled) {

    public DebugEndpointsProperties {
        if (enabled == null) {
            enabled = Boolean.TRUE;
        }
    }
}
