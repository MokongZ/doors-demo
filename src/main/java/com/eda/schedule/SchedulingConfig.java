package com.eda.schedule;

import com.eda.config.ScheduleProperties;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.annotation.SchedulingConfigurer;
import org.springframework.scheduling.config.IntervalTask;
import org.springframework.scheduling.config.ScheduledTaskRegistrar;

/**
 * 定时调度的装配：只在 {@code eda.schedule.enabled=true} 时启用。
 *
 * <p><b>为什么用 {@link SchedulingConfigurer} 而不是 {@code @Scheduled(fixedDelayString=...)}</b>：
 * 后者对字符串的解析规则与 Spring Boot 的 {@code Duration} 绑定<b>不是一套</b> ——
 * 它只接受"纯数字（毫秒）"或 ISO-8601（{@code PT30M}），
 * 而项目里其它地方（配置文件、{@code ScheduleProperties}）写的都是 {@code 30m} / {@code 1h}。
 * 实测把 {@code fixed-delay=30m} 交给 {@code @Scheduled} 会在启动时抛
 * {@code NumberFormatException: For input string: "30m"}，即<b>一开调度就起不来</b>。
 *
 * <p>改用编程式注册后，周期由 Spring Boot 按 {@code Duration} 解析（{@code 30m} 生效），
 * 全项目只有一种时间写法，也不会出现"配置里写 30m、注解里按毫秒理解"这类静默歧义。
 */
@Configuration
@EnableScheduling
@ConditionalOnProperty(name = "eda.schedule.enabled", havingValue = "true")
public class SchedulingConfig implements SchedulingConfigurer {

    private static final Logger log = LoggerFactory.getLogger(SchedulingConfig.class);

    private final ScheduleProperties props;
    private final ScheduledAcquisitionJob job;

    public SchedulingConfig(ScheduleProperties props, ScheduledAcquisitionJob job) {
        this.props = props;
        this.job = job;
    }

    @Override
    public void configureTasks(ScheduledTaskRegistrar registrar) {
        // 固定间隔：从上一轮结束算起，天然不堆叠（一轮要等对端把 zip 推回来才算走完）
        registrar.addFixedDelayTask(
                new IntervalTask(job::runOnce, props.fixedDelay(), props.initialDelay()));
        log.info(
                "[schedule] 定时采集已启用: mode={} scope={} fixedDelay={} initialDelay={}",
                props.mode(),
                props.scope(),
                props.fixedDelay(),
                props.initialDelay());
    }
}
