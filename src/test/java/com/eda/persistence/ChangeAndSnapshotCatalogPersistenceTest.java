package com.eda.persistence;

import com.eda.domain.enums.AccessMode;
import com.eda.domain.enums.ChangeType;
import com.eda.domain.enums.ExtractionType;
import com.eda.domain.enums.TriggerType;
import com.eda.domain.model.ExternalChange;
import com.eda.domain.model.ExtractionCheckpoint;
import com.eda.domain.model.ExtractionRun;
import com.eda.domain.model.SnapshotMeta;
import com.eda.persistence.entity.ChangeEntity;
import com.eda.persistence.entity.SnapshotEntity;
import com.eda.persistence.mapper.ChangeMapper;
import com.eda.testutil.TestFixtures;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.TestPropertySource;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 变更审计表与快照目录表的落库契约（真实 SQL + 真实表结构）。
 *
 * <p>覆盖三个此前被真机/评审暴露的缺陷：
 *
 * <ol>
 *   <li><b>变更行没有模块列</b>：整库范围下绝对号跨模块重复（21 个模块里 1..N 大量重号），
 *       只有 {@code external_id} 无法回答「这是哪个模块的第 1 号」。
 *   <li><b>source_instance_id 写死常量</b>（{@code doors-plant-a}）：实际 run 的 dataSourceId 是
 *       {@code doors-dxl-drop}，导致变更行的来源与本 run 不一致，多数据源接入后审计会串源。
 *   <li><b>snapshot 表零行</b>：{@code LocalSnapshotStore.ingest} 早已返回完整 {@code SnapshotMeta}，
 *       却没人写；结果「这个快照是哪个 run 产出的、内容校验和是什么」无从查询。
 * </ol>
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.NONE)
@ActiveProfiles("test")
@TestPropertySource(
        properties = {
            "spring.datasource.url=${EDA_TEST_DB_URL:jdbc:h2:mem:eda_catalog;MODE=PostgreSQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1}",
            "eda.snapshot.storeDir=target/test-work/catalog/store",
            "eda.snapshot.dropDir=target/test-work/catalog/drop"
        })
class ChangeAndSnapshotCatalogPersistenceTest {

    /** 每轮唯一前缀：同一套用例可在持久化库（真实 PG）上反复跑而不互相污染 */
    private static final String TAG = Long.toString(System.nanoTime(), 36);

    private static final String DS_DROP = "doors-dxl-drop";
    private static final String MODULE_A = "/cat-" + TAG + "/A";
    private static final String MODULE_B = "/cat-" + TAG + "/B";

    @Autowired ChangeRepository changeRepo;
    @Autowired CheckpointRepository checkpoints;
    @Autowired SnapshotCatalogRepository catalog;
    @Autowired RunRepository runRepo;
    @Autowired ChangeMapper changeMapper;

    /** 建一个真实 run（external_change.run_id / snapshot.run_id 都有外键约束） */
    private ExtractionRun newRun(String scopeKey) {
        ExtractionRun run =
                new ExtractionRun(DS_DROP, scopeKey, ExtractionType.FULL, TriggerType.MANUAL);
        runRepo.insert(run);
        assertNotNull(run.id(), "insert 应回填自增主键");
        return run;
    }

    /** 绝对号 1 在两个模块里都存在 —— 整库范围下的常态 */
    private static final long ABS_IN_BOTH_MODULES = 1L;

    @Test
    @DisplayName("变更行带上模块路径与真实来源实例，不再写死 doors-plant-a")
    void testSaveAll_RecordsModulePathAndRealSourceInstance() {
        ExtractionRun run = newRun("/cat-" + TAG);
        long runId = run.id();

        changeRepo.saveAll(
                runId,
                DS_DROP,
                List.of(
                        ExternalChange.of(
                                ChangeType.CREATE,
                                TestFixtures.res(MODULE_A, ABS_IN_BOTH_MODULES, "A1"),
                                null,
                                "hash-a1"),
                        ExternalChange.of(
                                ChangeType.CREATE,
                                TestFixtures.res(MODULE_B, ABS_IN_BOTH_MODULES, "B1"),
                                null,
                                "hash-b1")));

        List<ChangeEntity> rows =
                changeMapper.selectList(
                        Wrappers.<ChangeEntity>lambdaQuery()
                                .eq(ChangeEntity::getRunId, runId)
                                .orderByAsc(ChangeEntity::getModulePath));

        assertEquals(2, rows.size());
        assertEquals(MODULE_A, rows.get(0).getModulePath());
        assertEquals(MODULE_B, rows.get(1).getModulePath());
        for (ChangeEntity e : rows) {
            assertEquals(
                    DS_DROP,
                    e.getSourceInstanceId(),
                    "来源实例必须取自本次 run，不能写死 " + DS_DROP + " 以外的常量");
            // 夹具的 externalId 形如 MOD-<abs>；关键是两个模块的 externalId 相同（绝对号重号）
            assertEquals("MOD-" + ABS_IN_BOTH_MODULES, e.getExternalId());
        }
    }

    @Test
    @DisplayName("同一 external_id 分属不同模块时可按 (来源, 模块, 外部id) 精确定位")
    void testSaveAll_SameExternalIdAcrossModules_IsAddressable() {
        ExtractionRun run = newRun("/cat-" + TAG + "/addr");
        long runId = run.id();
        // 真实哈希恒为 64 位十六进制（before_hash/after_hash 是 CHAR(64)，短字符串会被空格填充）
        String beforeA = "a".repeat(64);
        String afterA = "b".repeat(64);
        changeRepo.saveAll(
                runId,
                DS_DROP,
                List.of(
                        ExternalChange.of(
                                ChangeType.UPDATE,
                                TestFixtures.res(MODULE_A, ABS_IN_BOTH_MODULES, "A1"),
                                beforeA,
                                afterA),
                        ExternalChange.of(
                                ChangeType.DELETE,
                                TestFixtures.res(MODULE_B, ABS_IN_BOTH_MODULES, "B1"),
                                "c".repeat(64),
                                null)));

        // 这是修复的核心价值：不带模块时命中 2 条（歧义），带模块时精确 1 条
        List<ChangeEntity> ambiguous =
                changeMapper.selectList(
                        Wrappers.<ChangeEntity>lambdaQuery()
                                .eq(ChangeEntity::getSourceInstanceId, DS_DROP)
                                .eq(ChangeEntity::getExternalId, "MOD-" + ABS_IN_BOTH_MODULES)
                                .eq(ChangeEntity::getChangeType, "UPDATE")
                                .eq(ChangeEntity::getModulePath, MODULE_A));
        assertEquals(1, ambiguous.size(), "按 (来源, 模块, external_id, 类型) 必须精确命中 1 条");
        assertEquals(afterA, ambiguous.get(0).getAfterHash(), "64 位哈希必须原样往返，不得被 CHAR(64) 填充");
        assertEquals(beforeA, ambiguous.get(0).getBeforeHash());
        assertEquals("DOORS_CLASSIC", ambiguous.get(0).getSourceSystem());
    }

    @Test
    @DisplayName("快照目录行写入一次即幂等：重复 ingest 不重复插，校验和/条数/所属 run 可查")
    void testSaveIfAbsent_WritesCatalogRowOnce() {
        ExtractionRun run = newRun("DATABASE");
        long runId = run.id();
        String snapshotId = "cat-" + TAG + "-1";
        String checksum = "0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef";

        SnapshotMeta meta =
                SnapshotMeta.ready(
                        snapshotId, runId, DS_DROP, "DATABASE", "/tmp/store/" + snapshotId, checksum, 278L);

        assertTrue(catalog.saveIfAbsent(meta), "首次应写入");
        assertFalse(catalog.saveIfAbsent(meta), "重复 ingest 同一快照必须幂等（内容寻址会复用 id）");

        SnapshotEntity row = catalog.findById(snapshotId).orElseThrow();
        assertEquals(runId, row.getRunId());
        assertEquals(DS_DROP, row.getDataSourceId());
        assertEquals("DATABASE", row.getScopeKey());
        assertEquals("READY", row.getStatus());
        assertEquals(checksum, row.getChecksum());
        assertEquals(64, row.getChecksum().length(), "checksum 列是 CHAR(64)，与内容指纹口径一致");
        assertEquals(278L, row.getResourceCount());
        assertEquals("/tmp/store/" + snapshotId, row.getStorageLocation());
        assertNotNull(row.getCreatedAt());
        assertNotNull(row.getCompletedAt());
    }

    @Test
    @DisplayName("快照目录按 id 批量取，缺失的 id 不报错（历史快照早于目录表启用）")
    void testByIds_BatchLookupIsLenient() {
        ExtractionRun run = newRun("DATABASE");
        long runId = run.id();
        String existing = "cat-" + TAG + "-2";
        catalog.saveIfAbsent(
                SnapshotMeta.ready(
                        existing, runId, DS_DROP, "DATABASE", "/tmp/store/" + existing, null, 1L));

        Map<String, SnapshotEntity> found = catalog.byIds(List.of(existing, "cat-" + TAG + "-missing"));

        assertEquals(1, found.size());
        assertTrue(found.containsKey(existing));
        assertEquals(
                "DATABASE",
                found.get(existing).getScopeKey(),
                "整库范围的 scopeKey 必须是 DATABASE，而不是某个模块路径");
    }

    @Test
    @DisplayName("删除快照会解绑指向它的推进基线（否则该 scope 下次运行读已删快照而永久失败）")
    void testClearSnapshotReferences_UnbindsOnlyMatchingCheckpoint() {
        String scope = "/cat-" + TAG + "/cp";
        String other = "/cat-" + TAG + "/cp-other";

        ExtractionCheckpoint target = new ExtractionCheckpoint(DS_DROP, scope, AccessMode.DXL);
        target.lastSuccessSnapshotId("gone-" + TAG);
        target.lastAttemptedSnapshotId("gone-" + TAG);
        target.status("IDLE");
        checkpoints.save(target);

        ExtractionCheckpoint untouched = new ExtractionCheckpoint(DS_DROP, other, AccessMode.DXL);
        untouched.lastSuccessSnapshotId("keep-" + TAG);
        untouched.status("IDLE");
        checkpoints.save(untouched);

        int affected = checkpoints.clearSnapshotReferences("gone-" + TAG);

        assertEquals(1, affected, "只应解绑指向该快照的那一条");
        assertNull(
                checkpoints.findBy(DS_DROP, scope, AccessMode.DXL).orElseThrow()
                        .lastSuccessSnapshotId(),
                "已删快照的基线必须清空，否则下次运行会读不到快照目录");
        assertEquals(
                "keep-" + TAG,
                checkpoints.findBy(DS_DROP, other, AccessMode.DXL).orElseThrow()
                        .lastSuccessSnapshotId(),
                "其他 scope 的基线不得被牵连");
    }

    @Test
    @DisplayName("快照目录行可删除，避免留下指向已删目录的孤儿行")
    void testDeleteById() {
        ExtractionRun run = newRun("DATABASE");
        long runId = run.id();
        String snapshotId = "cat-" + TAG + "-3";
        catalog.saveIfAbsent(
                SnapshotMeta.ready(
                        snapshotId, runId, DS_DROP, "DATABASE", "/tmp/store/" + snapshotId, null, 1L));

        catalog.deleteById(snapshotId);

        assertTrue(catalog.findById(snapshotId).isEmpty());
    }
}
