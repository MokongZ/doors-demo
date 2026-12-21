package com.eda.schedule;

import com.eda.config.ScheduleProperties;
import com.eda.domain.enums.AcquisitionMode;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.TestPropertySource;

import java.time.Duration;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 生产形态的调度配置必须能<b>启动</b>。
 *
 * <p>这是一条回归保护，对应一个真实踩过的坑：{@code @Scheduled(fixedDelayString="${...}")}
 * 只接受纯数字（毫秒）或 ISO-8601，配置里惯用的 {@code 30m} 会让它在启动时抛
 * {@code NumberFormatException} —— 也就是"一开调度，服务就起不来"。
 * 现在周期改由 {@code SchedulingConfig} 用 {@link Duration} 编程式注册，
 * 因此这里刻意用生产同款写法（{@code 30m}/{@code 1m}）验证上下文能正常起来。
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.NONE)
@ActiveProfiles("test")
@TestPropertySource(
        properties = {
            "spring.datasource.url=${EDA_TEST_DB_URL:jdbc:h2:mem:eda_schedcfg;MODE=PostgreSQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1}",
            "eda.snapshot.storeDir=target/test-work/schedcfg/store",
            "eda.snapshot.dropDir=target/test-work/schedcfg/drop",
            "eda.drop.auto-extract=false",
            // 生产同款：人类写法（30m / 1m），不是 ISO-8601
            "eda.schedule.enabled=true",
            "eda.schedule.fixed-delay=30m",
            "eda.schedule.initial-delay=1m",
            "eda.schedule.mode=LOCAL",
            "eda.schedule.scope=DATABASE"
        })
class ScheduleConfigBindingTest {

    @Autowired ScheduleProperties props;
    @Autowired SchedulingConfig schedulingConfig;

    @Test
    @DisplayName("30m / 1m 这类写法能被解析（且调度装配真的生效）")
    void testScheduleProperties_HumanFriendlyDurations() {
        assertEquals(Duration.ofMinutes(30), props.fixedDelay());
        assertEquals(Duration.ofMinutes(1), props.initialDelay());
        assertEquals(AcquisitionMode.LOCAL, props.mode());
        assertTrue(Boolean.TRUE.equals(props.enabled()));
        assertNotNull(schedulingConfig, "eda.schedule.enabled=true 时应装配调度");
    }
}
