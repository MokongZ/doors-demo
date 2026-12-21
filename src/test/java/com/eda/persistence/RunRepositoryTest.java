package com.eda.persistence;

import com.eda.domain.enums.ExtractionStatus;
import com.eda.domain.enums.ExtractionType;
import com.eda.domain.enums.TriggerType;
import com.eda.domain.model.ExtractionRun;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.TestPropertySource;

import java.time.Duration;
import java.time.Instant;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * extraction_run 读写往返契约。
 *
 * <p>回归一个真实缺陷：{@code ExtractionRun.startedAt} 是 final 且构造器写 {@code Instant.now()}，
 * 而 {@code toDomain()} 重建对象时从不恢复它 —— 于是
 *
 * <ul>
 *   <li>读接口返回的 startedAt 是「读取时刻」，算出的时长毫无意义（真机上出现过 finishedAt 早于 startedAt）
 *   <li>重建后的 {@code update()} 会把库里的 started_at 覆盖成当前时间
 * </ul>
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.NONE)
@ActiveProfiles("test")
@TestPropertySource(
        properties = {
            "spring.datasource.url=${EDA_TEST_DB_URL:jdbc:h2:mem:eda_run;MODE=PostgreSQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1}",
            "eda.snapshot.storeDir=target/test-work/run/store",
            "eda.snapshot.dropDir=target/test-work/run/drop"
        })
class RunRepositoryTest {

    /** 每轮唯一：同一套用例可反复跑在同一持久化库上 */
    private static final String TAG = Long.toString(System.nanoTime(), 36);

    @Autowired RunRepository runRepo;

    private ExtractionRun newRun(String scope) {
        ExtractionRun r =
                new ExtractionRun("ds-run-" + TAG, scope, ExtractionType.FULL, TriggerType.MANUAL);
        runRepo.insert(r);
        return r;
    }

    @Test
    @DisplayName("重建后 startedAt 必须等于入库值，不能被重写成 now()")
    void testFindById_RestoresStartedAt() {
        ExtractionRun created = newRun("/run-" + TAG + "/started");
        Instant persisted = created.startedAt();

        // 稍等一下，让「now()」与真实值明显可区分
        ExtractionRun reloaded = runRepo.findById(created.id()).orElseThrow();

        assertEquals(persisted, reloaded.startedAt(), "重建必须恢复真实开始时间，而不是读取时刻");
        assertEquals(
                persisted,
                runRepo.findById(created.id()).orElseThrow().startedAt(),
                "多次读取必须稳定返回同一个开始时间");
    }

    @Test
    @DisplayName("重建后 update() 不得覆盖库里的 started_at")
    void testUpdate_DoesNotClobberStartedAt() {
        ExtractionRun created = newRun("/run-" + TAG + "/update");
        Instant persisted = created.startedAt();

        // 模拟真实流程：重新加载 → 迁移状态 → update
        ExtractionRun reloaded = runRepo.findById(created.id()).orElseThrow();
        reloaded.transitionTo(ExtractionStatus.EXTRACTING);
        reloaded.transitionTo(ExtractionStatus.SUCCEEDED);
        runRepo.update(reloaded);

        ExtractionRun after = runRepo.findById(created.id()).orElseThrow();
        assertEquals(persisted, after.startedAt(), "update 不得改写 started_at");
        assertEquals(ExtractionStatus.SUCCEEDED, after.status());
        assertTrue(
                after.finishedAt() != null && !after.finishedAt().isBefore(after.startedAt()),
                "时长不得为负：startedAt=" + after.startedAt() + " finishedAt=" + after.finishedAt());
    }

    @Test
    @DisplayName("全流程时长合理：重建后的 run 不会出现负时长")
    void testDuration_NonNegative() {
        ExtractionRun created = newRun("/run-" + TAG + "/duration");
        ExtractionRun reloaded = runRepo.findById(created.id()).orElseThrow();
        reloaded.transitionTo(ExtractionStatus.EXTRACTING);
        reloaded.addStats(3, 0, 0);
        reloaded.transitionTo(ExtractionStatus.SUCCEEDED);
        runRepo.update(reloaded);

        ExtractionRun after = runRepo.findById(created.id()).orElseThrow();
        Duration d = Duration.between(after.startedAt(), after.finishedAt());
        assertFalse(d.isNegative(), "修复前这里会是负值（startedAt 被重写成读取时刻）");
        assertTrue(d.toSeconds() < 3600, "时长应在合理范围: " + d);
    }
}
