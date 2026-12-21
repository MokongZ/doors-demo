package com.eda.service;

import com.eda.config.DoorsProperties;
import com.eda.domain.enums.ExtractionStatus;
import com.eda.domain.enums.ExtractionType;
import com.eda.domain.enums.TriggerType;
import com.eda.domain.model.ExtractionCheckpoint;
import com.eda.domain.model.ExtractionRequest;
import com.eda.domain.model.ExtractionRun;
import com.eda.domain.model.ExtractionScope;
import com.eda.exception.ConcurrentExtractionException;
import com.eda.exception.EdaException;
import com.eda.persistence.CheckpointRepository;
import com.eda.persistence.DoorsDataRepository;
import com.eda.persistence.RunRepository;
import com.eda.persistence.query.ObjectQuery;
import com.eda.store.SnapshotStore;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.TestPropertySource;

import java.io.IOException;
import java.nio.charset.Charset;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Comparator;
import java.util.List;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * {@link ExtractionService} 编排测试：Run 状态机 + checkpoint 乐观锁 + 快照门禁 + 落库幂等。
 *
 * <p><b>零 mock、零真机</b>：走的是真实管线 —— 投递目录里的真机形状产物 →
 * {@code LocalDropConnector} → {@code LocalSnapshotStore.ingest}（含内容寻址）→
 * {@code DxlTsvParser} → diff → MyBatis 落库 → checkpoint 推进。
 * 只是把"DOORS 机器产出产物"这一步换成了本地写文件。
 *
 * <p>每个用例用<b>各自独立的 modulePath</b>：checkpoint 以 (dataSourceId, scopeKey, accessMode)
 * 为唯一键，共用 modulePath 会让用例之间通过 checkpoint 串味。
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.NONE)
@ActiveProfiles("test")
@TestPropertySource(
        properties = {
            "spring.datasource.url=${EDA_TEST_DB_URL:jdbc:h2:mem:eda_svc;MODE=PostgreSQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1}",
            "eda.snapshot.storeDir=target/test-work/svc/store",
            "eda.snapshot.dropDir=target/test-work/svc/drop",
            "eda.doors.timeout-minutes=1"
        })
class ExtractionServiceTest {

    private static final Charset GBK = Charset.forName("GBK");
    private static final String DS = "doors-dxl-drop";

    /**
     * 本次运行专属的模块路径前缀。
     *
     * <p>为什么必须唯一：checkpoint 以 (dataSourceId, scopeKey, accessMode) 为唯一键且<b>会被复用</b>，
     * setUp 又会清空快照目录 —— 若复用固定 modulePath，上一次运行的 checkpoint 会指向已被删除的快照目录，
     * diff 阶段直接报 "snapshot dir missing"。
     * 用唯一前缀后，本组测试可反复跑在<b>同一个持久化库</b>上（H2 内存库每次是新的，掩盖不了这个问题）。
     */
    private static final String RUN_TAG = Long.toString(System.nanoTime(), 36);

    /** 对象表表头（与真机 export_snapshot.dxl 一致，自由文本 text 排在最后一列） */
    private static final String OBJECT_HEADER =
            "abs\tid\tlevel\tdeleted\tmodified\tcreatedOn\tcreatedBy\tparentAbs\theading\ttext";

    @Autowired
    private ExtractionService service;

    @Autowired
    private DoorsDataRepository dataRepo;

    @Autowired
    private RunRepository runRepo;

    @Autowired
    private CheckpointRepository cpRepo;

    @Autowired
    private SnapshotStore store;

    /** checkpoint 的唯一键含 accessMode，测试要按同一 accessMode 取回，故直接读配置 */
    @Autowired
    private DoorsProperties doorsProps;

    @Value("${eda.snapshot.dropDir}")
    private String dropDirProp;

    private Path dropDir;

    @BeforeEach
    void setUp() throws IOException {
        dropDir = Path.of(dropDirProp).toAbsolutePath();
        wipe(Path.of("target/test-work/svc/store"));
        wipe(dropDir);
        Files.createDirectories(dropDir);
    }

    @AfterEach
    void tearDown() throws IOException {
        wipe(dropDir);
    }

    // ------------------------------------------------------------------
    // 正常路径
    // ------------------------------------------------------------------

    @Test
    @DisplayName("上一快照已被删除：重新基线化（0 变更），既不报假 CREATE 也不永久卡死")
    void testExecute_PreviousSnapshotDeleted_RebaselinesWithoutFakeChanges() throws IOException {
        String module = module("/gone");
        writeSnapshot("snapshot_gone1", module, 1,
                "1\t1\t1\tfalse\tfalse\t10 September 2026\tAdministrator\t\t甲\t");
        ExtractionRun first = service.execute(request(module));
        assertEquals(ExtractionStatus.SUCCEEDED, first.status());
        String goneId = first.snapshotId();

        // 模拟运维清理快照：目录没了，但 checkpoint 还指着它
        // （修复前：该 scope 之后每次运行都报 "snapshot dir missing" → 永久卡死）
        assertTrue(store.delete(goneId), "快照目录应被删除");
        // 换内容 → 内容寻址得到新 id，不会顺手把被删的那个重建出来
        writeSnapshot("snapshot_gone2", module, 1,
                "1\t1\t1\tfalse\tfalse\t10 September 2026\tAdministrator\t\t甲已改\t");

        ExtractionRun second = service.execute(request(module));

        assertEquals(ExtractionStatus.SUCCEEDED, second.status(), "不得因上一快照缺失而失败");
        assertNotEquals(goneId, second.snapshotId());
        assertEquals(goneId, second.previousSnapshotId());
        // 若退化成空 prev，这 1 个对象会被报成 CREATE（假变更）；正确行为是本次不发射任何变更
        assertEquals(
                0,
                second.recordsCreated() + second.recordsUpdated() + second.recordsDeleted(),
                "读不到上一快照时应重新基线化，而不是把全部对象报成新增");
    }

    @Test
    @DisplayName("INCREMENTAL：无成功基线时降级为 FULL；有基线后如实记录 INCREMENTAL")
    void testExecute_IncrementalTypeResolution() throws IOException {
        String module = module("/type");

        // ① 全新 scope：checkpoint 里没有 lastSuccessSnapshotId
        writeSnapshot("snapshot_type", module, 1,
                "1\t1\t1\tfalse\tfalse\t10 September 2026\tAdministrator\t\t甲\t");
        ExtractionRun first = service.execute(incremental(module));

        // 若不降级，这一次「增量」会把范围内所有对象报成 CREATE，看起来像批量新增
        assertEquals(ExtractionType.FULL, first.type(),
                "无成功基线时 INCREMENTAL 必须降级为 FULL（DOORS 无源端增量，全量读取是必然）");
        assertEquals(ExtractionStatus.SUCCEEDED, first.status());

        // ② 已有成功基线 → 按请求的 INCREMENTAL 执行
        writeSnapshot("snapshot_type2", module, 1,
                "1\t1\t1\tfalse\tfalse\t10 September 2026\tAdministrator\t\t甲\t");
        ExtractionRun second = service.execute(incremental(module));

        assertEquals(ExtractionType.INCREMENTAL, second.type(),
                "有基线时 run 表记录的类型必须如实反映请求");
        assertEquals(ExtractionStatus.SUCCEEDED, second.status());
    }

    private static ExtractionRequest incremental(String modulePath) {
        return new ExtractionRequest(
                DS,
                new ExtractionScope(modulePath, false),
                ExtractionType.INCREMENTAL,
                TriggerType.MANUAL);
    }

    @Test
    @DisplayName("主流程：REQUESTED → SUCCEEDED，快照落库、基线落库、checkpoint 推进")
    void testExecute_HappyPath() throws IOException {
        String module = module("/happy");
        writeSnapshot("snapshot_happy", module, 3,
                "1\t1\t1\tfalse\tfalse\t10 September 2026\tAdministrator\t\t登录\t正文1",
                "2\t2\t2\tfalse\ttrue\t10 September 2026\tAdministrator\t1\t验证码\t正文2",
                "3\t3\t1\ttrue\tfalse\t11 September 2026\tAdministrator\t\t已删需求\t");

        ExtractionRun run = service.execute(request(module));

        assertEquals(ExtractionStatus.SUCCEEDED, run.status());
        assertNotNull(run.snapshotId());
        assertNotNull(run.finishedAt());

        assertEquals(3, dataRepo.countObjects(new ObjectQuery(run.snapshotId(), null, null, null, null)),
                "对象应全部落库");
        List<com.eda.persistence.entity.ExternalBaselineEntity> baselines = dataRepo.baselinesOf(run.snapshotId());
        assertEquals(1, baselines.size(), "基线随快照归档");
        assertEquals("0.1", baselines.get(0).getLabel());
        assertEquals("基线备注", baselines.get(0).getAnnotation());

        // 首跑：无前序快照，3 条全是 CREATE
        assertEquals(3, run.recordsCreated());
        assertEquals(0, run.recordsUpdated());
        assertEquals(0, run.recordsDeleted());

        ExtractionCheckpoint cp = cpRepo.findBy(DS, module, doorsProps.accessMode()).orElseThrow();
        assertEquals(run.snapshotId(), cp.lastSuccessSnapshotId(), "成功后 checkpoint 必须推进");
        assertEquals("IDLE", cp.status(), "结束后释放并发锁");
        assertNull(cp.errorMessage());
    }

    @Test
    @DisplayName("层级与属性：真机形状产物经全管线后父号/级别/属性都在库里")
    void testExecute_HierarchyAndAttributesLandInDb() throws IOException {
        String module = module("/hier");
        writeSnapshot("snapshot_hier", module, 2,
                "1\t1\t1\tfalse\tfalse\t10 September 2026\tAdministrator\t\t根\t",
                "2\t2\t2\tfalse\tfalse\t10 September 2026\tAdministrator\t1\t子\t");

        ExtractionRun run = service.execute(request(module));
        assertEquals(ExtractionStatus.SUCCEEDED, run.status());

        List<com.eda.persistence.entity.ExternalObjectEntity> objs = dataRepo.pageObjects(
                new ObjectQuery(run.snapshotId(), null, null, null, null), 0, 10);
        assertEquals(2, objs.size());
        assertEquals(2, objs.get(1).getObjectLevel());
        // 注意：parent_external_id 存的是【父对象的绝对号字符串】，不是 externalId（"MOD-1"）。
        // 此处如实锤定当前契约；若要统一为 externalId 属语义变更，需另评估。
        assertEquals("1", objs.get(1).getParentExternalId());
        assertEquals(Boolean.TRUE, objs.get(1).getParentInScope());
    }

    @Test
    @DisplayName("幂等：同一批次号 + 同一内容重跑 → 复用快照、不重复落库、无变更")
    void testExecute_SameBatchSameContent_IsIdempotent() throws IOException {
        String module = module("/idem");
        writeSnapshot("snapshot_idem", module, 2,
                "1\t1\t1\tfalse\tfalse\t10 September 2026\tAdministrator\t\tA\t",
                "2\t2\t1\tfalse\tfalse\t10 September 2026\tAdministrator\t\tB\t");

        ExtractionRun first = service.execute(request(module));
        ExtractionRun second = service.execute(request(module));

        assertEquals(ExtractionStatus.SUCCEEDED, second.status());
        assertEquals(first.snapshotId(), second.snapshotId(), "内容一致 + 批次号一致 → 内容寻址复用同一快照");
        assertEquals(0, second.recordsCreated(), "与自己比没有变更");
        assertEquals(0, second.recordsUpdated());
        assertEquals(0, second.recordsDeleted());
        assertEquals(2, dataRepo.countObjects(new ObjectQuery(second.snapshotId(), null, null, null, null)),
                "重复落库不产生重复行（persistIfAbsent + 先删后插）");
    }

    @Test
    @DisplayName("变更检测：同批次号内容变了 → 派生新快照，CREATED/UPDATE/DELETED 统计正确")
    void testExecute_ContentChanged_DetectsChanges() throws IOException {
        String module = module("/diff");
        writeSnapshot("snapshot_diff", module, 3,
                "1\t1\t1\tfalse\tfalse\t10 September 2026\tAdministrator\t\tA\t",
                "2\t2\t1\tfalse\tfalse\t10 September 2026\tAdministrator\t\tB\t",
                "3\t3\t1\tfalse\tfalse\t10 September 2026\tAdministrator\t\tC\t");
        ExtractionRun first = service.execute(request(module));

        // 改标题（UPDATE）+ 加对象（CREATE）+ 删对象（DELETE）
        writeSnapshot("snapshot_diff", module, 3,
                "1\t1\t1\tfalse\tfalse\t10 September 2026\tAdministrator\t\tA-改\t",
                "2\t2\t1\tfalse\tfalse\t10 September 2026\tAdministrator\t\tB\t",
                "4\t4\t1\tfalse\tfalse\t10 September 2026\tAdministrator\t\tD\t");
        ExtractionRun second = service.execute(request(module));

        assertEquals(ExtractionStatus.SUCCEEDED, second.status());
        assertNotEquals(first.snapshotId(), second.snapshotId(), "内容变了必须派生新快照，不能覆盖旧快照");
        assertEquals(first.snapshotId(), second.previousSnapshotId(), "与上一次成功快照比对");
        assertEquals(1, second.recordsCreated(), "D 是新增");
        assertEquals(1, second.recordsUpdated(), "A 的标题变了");
        assertEquals(1, second.recordsDeleted(), "C 没了");

        assertEquals(3, dataRepo.countObjects(new ObjectQuery(second.snapshotId(), null, null, null, null)));
        assertTrue(dataRepo.countObjects(new ObjectQuery(first.snapshotId(), null, null, null, null)) > 0,
                "旧快照数据不被覆盖（不可变快照语义）");
    }

    // ------------------------------------------------------------------
    // 并发锁
    // ------------------------------------------------------------------

    @Test
    @DisplayName("乐观锁：同一 scope 已在运行 → 拒绝并发并置 run 为 FAILED")
    void testExecute_ConcurrentRunRejected() {
        String module = module("/concurrent");
        ExtractionCheckpoint running =
                new ExtractionCheckpoint(DS, module, doorsProps.accessMode());
        running.status("RUNNING");
        cpRepo.save(running);

        ConcurrentExtractionException ex = assertThrows(
                ConcurrentExtractionException.class, () -> service.execute(request(module)));
        assertTrue(ex.getMessage().contains(module));

        ExtractionRun failed = runRepo.recent(20).stream()
                .filter(r -> module.equals(r.scopeKey()))
                .findFirst()
                .orElseThrow();
        assertEquals(ExtractionStatus.FAILED, failed.status(), "并发冲突的 run 必须落到 FAILED");

        // 失败后不改动 checkpoint 的推进基线
        ExtractionCheckpoint after = cpRepo.findBy(DS, module, doorsProps.accessMode()).orElseThrow();
        assertNull(after.lastSuccessSnapshotId());
    }

    // ------------------------------------------------------------------
    // 快照门禁
    // ------------------------------------------------------------------

    @Test
    @DisplayName("快照门禁：metadata 声明条数与实际分片不符 → run FAILED 且 checkpoint 不推进")
    void testExecute_SnapshotGate_RecordCountMismatch() throws IOException {
        String module = module("/gate");
        // 声明 5 条，实际只写 2 条 —— 模拟产物被截断/写坏
        writeSnapshot("snapshot_gate", module, 5,
                "1\t1\t1\tfalse\tfalse\t10 September 2026\tAdministrator\t\tA\t",
                "2\t2\t1\tfalse\tfalse\t10 September 2026\tAdministrator\t\tB\t");

        EdaException ex = assertThrows(EdaException.class, () -> service.execute(request(module)));
        assertTrue(ex.getMessage().contains("recordCount"), "错误信息应指出条数不符，便于定位，实际: " + ex.getMessage());

        ExtractionRun failed = runRepo.recent(20).stream()
                .filter(r -> module.equals(r.scopeKey()))
                .findFirst()
                .orElseThrow();
        assertEquals(ExtractionStatus.FAILED, failed.status());

        ExtractionCheckpoint cp = cpRepo.findBy(DS, module, doorsProps.accessMode()).orElseThrow();
        assertNull(cp.lastSuccessSnapshotId(), "门禁失败绝不能推进推进基线");
        assertEquals("IDLE", cp.status(), "失败后要释放并发锁，否则该 scope 永久卡死");
        assertNotNull(cp.errorMessage());
    }

    @Test
    @DisplayName("失败路径：投递目录里没有快照 → run FAILED")
    void testExecute_NoSnapshotInDropDir() {
        String module = module("/nodrop");
        EdaException ex = assertThrows(EdaException.class, () -> service.execute(request(module)));
        assertTrue(ex.getMessage().contains("no dropped snapshot"), "实际: " + ex.getMessage());
    }

    @Test
    @DisplayName("失败路径：未注册的 dataSourceId → run FAILED（提示可用数据源）")
    void testExecute_UnknownDataSource() throws IOException {
        String module = module("/ds");
        writeSnapshot("snapshot_ds", module, 1,
                "1\t1\t1\tfalse\tfalse\t10 September 2026\tAdministrator\t\tA\t");

        ExtractionRequest req = new ExtractionRequest(
                "no-such-datasource", new ExtractionScope(module, false), ExtractionType.FULL, TriggerType.MANUAL);
        EdaException ex = assertThrows(EdaException.class, () -> service.execute(req));
        assertTrue(ex.getMessage().contains("no connector configured"), "实际: " + ex.getMessage());
        assertTrue(ex.getMessage().contains(DS), "错误里应列出可用数据源");
    }

    // ------------------------------------------------------------------
    // replay 守卫
    // ------------------------------------------------------------------

    @Test
    @DisplayName("replay 守卫：非 FAILED/CANCELLED 的 run 不允许重放")
    void testReplay_RejectedForNonFailedRun() {
        ExtractionRun run = new ExtractionRun(DS, module("/replay-guard"), ExtractionType.FULL, TriggerType.MANUAL);
        runRepo.insert(run);

        EdaException ex = assertThrows(EdaException.class, () -> service.replay(run.id()));
        assertTrue(ex.getMessage().contains("replay only allowed"), "实际: " + ex.getMessage());
    }

    @Test
    @DisplayName("replay 守卫：FAILED 但没有快照的 run 无法重放")
    void testReplay_RejectedWhenNoSnapshot() {
        ExtractionRun run = new ExtractionRun(DS, module("/replay-nosnap"), ExtractionType.FULL, TriggerType.MANUAL);
        runRepo.insert(run);
        ExtractionRun stored = runRepo.findById(run.id()).orElseThrow();
        stored.fail("boom");
        runRepo.update(stored);

        EdaException ex = assertThrows(EdaException.class, () -> service.replay(run.id()));
        assertTrue(ex.getMessage().contains("no snapshot"), "实际: " + ex.getMessage());
    }

    @Test
    @DisplayName("未知 run：getRun 返回 null 而非抛异常")
    void testGetRun_UnknownReturnsNull() {
        assertNull(service.getRun(999_999_999L));
    }

    // ------------------------------------------------------------------
    // helpers
    // ------------------------------------------------------------------

    /** 拼接本次运行专属的模块路径 */
    private static String module(String suffix) {
        return "/test/" + RUN_TAG + suffix;
    }

    private ExtractionRequest request(String modulePath) {
        return new ExtractionRequest(
                DS, new ExtractionScope(modulePath, false), ExtractionType.FULL, TriggerType.MANUAL);
    }

    /**
     * 在投递目录里写一个真机形状的快照目录。
     *
     * @param dirName        目录名（须 {@code snapshot_} 前缀）；同时作为 metadata.batchId
     * @param declaredCount  metadata.json 里声明的条数（可与实际行数不符，用于测门禁）
     */
    private void writeSnapshot(String dirName, String modulePath, int declaredCount, String... objectRows)
            throws IOException {
        Path dir = dropDir.resolve(dirName);
        Files.createDirectories(dir);

        String tsv = String.join("\n",
                "#module\t" + modulePath,
                "#type\tFormal",
                "#count\t" + objectRows.length,
                "#section\tobjects",
                OBJECT_HEADER,
                String.join("\n", objectRows),
                "#section\tlinks",
                "ownerAbs\totherAbs\tdirection",
                "#section\tattributes",
                "abs\tname\tvalue",
                "#section\tbaselines",
                "major\tminor\tsuffix\tuser\tdate\tannotation",
                "0\t1\t\tAdministrator\t10 September 2026\t基线备注",
                "#section\tviews",
                "name",
                "");
        Files.writeString(dir.resolve("part_0.txt"), tsv, GBK);
        Files.writeString(
                dir.resolve("metadata.json"),
                "{\"batchId\":\""
                                  + dirName
                                  + "\",\"module\":\""
                                  + modulePath
                                  + "\",\"recordCount\":"
                                  + declaredCount + ",\"partCount\":1}");
    }

    private static void wipe(Path dir) throws IOException {
        if (!Files.exists(dir)) {
            return;
        }
        try (Stream<Path> walk = Files.walk(dir)) {
            walk.sorted(Comparator.reverseOrder()).forEach(p -> {
                try {
                    if (!p.equals(dir)) {
                        Files.deleteIfExists(p);
                    }
                } catch (IOException ignored) {
                    // 测试清理失败不影响断言
                }
            });
        }
    }
}
