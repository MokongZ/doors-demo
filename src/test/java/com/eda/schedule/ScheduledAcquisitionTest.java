package com.eda.schedule;

import com.eda.agent.AgentChannel;
import com.eda.domain.enums.AcquisitionOutcome;
import com.eda.domain.enums.TriggerType;
import com.eda.domain.model.AcquisitionRecord;
import com.eda.persistence.AcquisitionRepository;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.TestPropertySource;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 验证「定时调度真的会自己跑」。
 *
 * <p>这里<b>不调用</b> {@code runOnce()}，也不调用任何 REST —— 只等后台线程按配置的间隔触发，
 * 然后检查留痕里出现了 SCHEDULED 记录。这样才真的覆盖了
 * {@code @EnableScheduling} + {@code @Scheduled} + 占位符解析（{@code 300ms} 这类简写）
 * 这条链；直接调 {@code runOnce()} 的话，上面三样任何一个配错都测不出来。
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.NONE)
@ActiveProfiles("test")
@TestPropertySource(
        properties = {
            "spring.datasource.url=${EDA_TEST_DB_URL:jdbc:h2:mem:eda_sched;MODE=PostgreSQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1}",
            "eda.snapshot.storeDir=target/test-work/sched/store",
            "eda.snapshot.dropDir=target/test-work/sched/drop",
            "eda.drop.auto-extract=false",
            // 打开调度，并把周期压到毫秒级，让用例不必真的等 30 分钟
            "eda.schedule.enabled=true",
            "eda.schedule.initial-delay=100ms",
            // 2s 而非 300ms：调度器一旦启动就会一直跑到整个测试 JVM 结束（上下文是缓存的），
            // 间隔太短会在共享库里堆出成百上千行无意义留痕
            "eda.schedule.fixed-delay=2s",
            "eda.schedule.mode=AGENT",
            // 用本类专属的 scope 识别"本轮调度写的行"：库里累积着历次运行、以及别的测试类
            // （甚至其它上下文的调度器）写下的留痕，靠 id 窗口或全局计数都不可靠
            "eda.schedule.scope=/scheduled-test",
            "eda.schedule.task-file=${java.io.tmpdir}/eda-test/dxl/task_export_database.txt",
            "eda.schedule.base-url=http://10.0.0.9:8090"
        })
class ScheduledAcquisitionTest {

    /** 本类专属 scope（见 @TestPropertySource 里的说明） */
    private static final String SCOPE = "/scheduled-test";

    @Autowired AcquisitionRepository repository;
    @Autowired AgentChannel agentChannel;

    @Test
    @DisplayName("调度自己触发一次采集（无需任何手工调用），并推进 agent 通道")
    void testSchedule_FiresWithoutManualCall() throws Exception {
        AcquisitionOutcome firstOutcome = waitForFirstScheduledOutcome();

        // 通道空闲时第一次触发必然成功投出；之后的触发会因为"通道已有未取走任务"而跳过
        assertEquals(
                AcquisitionOutcome.DISPATCHED,
                firstOutcome,
                "第一次触发时通道是空的，应能投出（SKIPPED 说明通道一开始就被占住了）");
        assertTrue(agentChannel.hasPendingTask(), "通道里应留下待执行任务（对端还没来取）");
    }

    /** 返回本类专属 scope 下**最早**一次调度触发的结果 */
    private AcquisitionOutcome waitForFirstScheduledOutcome() throws Exception {
        for (int i = 0; i < 150; i++) {
            var own = repository.recent(500).stream()
                    .filter(r -> SCOPE.equals(r.scopeKey()))
                    .filter(r -> r.triggerType() == TriggerType.SCHEDULED)
                    .min(java.util.Comparator.comparingLong(AcquisitionRecord::id));
            if (own.isPresent()) {
                return own.get().outcome();
            }
            Thread.sleep(100);
        }
        throw new AssertionError("调度未在 15s 内触发采集（检查 @EnableScheduling / @Scheduled 配置是否生效）");
    }
}
