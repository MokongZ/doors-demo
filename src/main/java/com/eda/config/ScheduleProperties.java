package com.eda.config;

import com.eda.domain.enums.AcquisitionMode;

import org.springframework.boot.context.properties.ConfigurationProperties;

import java.time.Duration;

/**
 * 定时采集调度配置（{@code eda.schedule.*}）。
 *
 * <p><b>为什么用「固定间隔 + 忙则跳过」而不是 cron</b>：一轮采集的耗时取决于 DOORS 侧
 * 有多少模块（当前整库约 1~2 分钟，将来数据量增长会变长），并且必须等对端把 zip 推回来才算走完。
 * cron 是"到点就发"，会在上一轮还没结束时就再发一次；固定间隔（从上一轮结束算起）+
 * 忙则跳过，天然不会堆叠。需要"每天凌晨跑一次"这种日历语义时，可另外加 cron 开关。
 *
 * @param enabled      是否启用（默认 false：不显式打开就不动 DOORS 侧）
 * @param fixedDelay   两次采集之间的固定间隔（从上一轮结束算起）
 * @param initialDelay 启动后延迟多久开始第一次（留出服务自检时间）
 * @param mode         执行方式：AGENT（跨机推送）/ LOCAL（同机直连）
 * @param scope        采集范围（默认 DATABASE = 整库）
 * @param taskFile     跨机形态下要推给 DOORS 机器的任务脚本文件
 * @param baseUrl      本服务对 DOORS 机器可达的地址（用于替换任务脚本里的 {@code __EDA_BASE_URL__}）
 */
@ConfigurationProperties(prefix = "eda.schedule")
public record ScheduleProperties(
        Boolean enabled,
        Duration fixedDelay,
        Duration initialDelay,
        AcquisitionMode mode,
        String scope,
        String taskFile,
        String baseUrl) {

    /**
     * 任务脚本里表示「本服务地址」的占位符（占位符 = <b>含协议的完整 base URL</b>）。
     *
     * <p>之所以连协议一起占位：曾经把它设计成"只占主机端口"，而脚本里又自带 {@code http://}，
     * 配置里也自带 {@code http://}，一叠加就渲染成 {@code http://http://host:8090/...}，
     * 对端 curl 只会报 {@code Could not resolve host: http} —— 很难一眼看出的低级错误。
     * 占位符吃掉整段，就不会有两处各自补协议的机会。
     */
    public static final String BASE_URL_PLACEHOLDER = "__EDA_BASE_URL__";

    public ScheduleProperties {
        if (enabled == null) {
            enabled = Boolean.FALSE;
        }
        if (fixedDelay == null) {
            fixedDelay = Duration.ofMinutes(30);
        }
        if (initialDelay == null) {
            initialDelay = Duration.ofMinutes(1);
        }
        if (mode == null) {
            mode = AcquisitionMode.AGENT;
        }
        if (scope == null || scope.isBlank()) {
            scope = "DATABASE";
        }
        if (taskFile == null || taskFile.isBlank()) {
            taskFile = System.getProperty("user.dir") + "/work/dxl/task_export_database.txt";
            // 注意：脚本已打进 jar（classpath:dxl/**），由 DxlScriptInstaller 提取到 eda.dxl.dir。
            // 这里的默认值必须与 eda.dxl.dir 的默认值一致，否则跨机形态找不到任务脚本。
        }
        if (baseUrl == null) {
            baseUrl = "";
        }
    }
}
