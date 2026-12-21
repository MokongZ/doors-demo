/**
 * <b>调试/过渡期专用</b>的 REST 端点（整包待删）。
 *
 * <p>联调期为了让链路走通而加的这些入口不是最终产品的一部分。与业务代码分开放，是为了让
 * 「哪些是临时的」在结构上一眼可见 —— 目标架构（服务与 DOORS 同机）落地后，**这个包可以整包删除**：
 *
 * <pre>
 * rm -rf src/main/java/com/eda/web/debug
 * grep -rn "web.debug" src/            # 确认无残留引用
 * </pre>
 *
 * <p>包内每个类同时还标了 {@link com.eda.web.debug.DebugOnly}（它本身就是开关：
 * {@code eda.debug-endpoints.enabled=false} 时这些 Bean 不创建、路径直接 404）。
 * 服务启动时 {@code DebugEndpointsNotice} 会把包内端点与待删原因打成 WARN。
 *
 * <p>⚠️ 其中 {@code AgentController}（{@code /api/agent/**}）会让调用方在 DOORS 机器上执行任意命令，
 * 是联调期特有的敞口 —— 正式环境务必关闭该开关或删除本包。
 */
package com.eda.web.debug;
