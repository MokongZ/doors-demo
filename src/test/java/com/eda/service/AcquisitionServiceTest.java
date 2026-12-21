package com.eda.service;

import com.eda.agent.AgentChannel;
import com.eda.config.DoorsProperties;
import com.eda.config.DropProperties;
import com.eda.config.ScheduleProperties;
import com.eda.domain.enums.AcquisitionMode;
import com.eda.domain.enums.AcquisitionOutcome;
import com.eda.domain.enums.AccessMode;
import com.eda.domain.enums.ExtractionStatus;
import com.eda.domain.enums.TriggerType;
import com.eda.domain.model.AcquisitionRecord;
import com.eda.domain.model.ExtractionCheckpoint;
import com.eda.persistence.AcquisitionRepository;
import com.eda.persistence.CheckpointRepository;
import com.eda.persistence.RunRepository;
import com.eda.store.SnapshotRawWriter;
import com.eda.connector.DataSourceConnector;
import com.eda.connector.drop.LocalDropConnector;
import com.eda.domain.model.ExtractionRequest;
import com.eda.domain.model.ExtractionTask;
import com.eda.testutil.TestFixtures;
import com.fasterxml.jackson.databind.ObjectMapper;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.TestPropertySource;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 采集触发（「让 DOORS 侧产生新快照」）的验证。
 *
 * <p>重点不在"能触发成功"，而在<b>触发的两个安全边界</b>：
 * <ol>
 *   <li><b>不许冲掉通道里已有的任务</b> —— agent 通道是单槽位，硬投会让"调度看起来在跑，
 *       DOORS 侧却没反应"，而且丢的是已经排在队里那一轮；</li>
 *   <li><b>配置缺失时宁可失败也不投递</b> —— 投一个必然失败的任务（如服务地址没配）
 *       比不投更糟：无人值守时没人会去看对端的报错。</li>
 * </ol>
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.NONE)
@ActiveProfiles("test")
@TestPropertySource(
        properties = {
            "spring.datasource.url=${EDA_TEST_DB_URL:jdbc:h2:mem:eda_acq;MODE=PostgreSQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1}",
            "eda.snapshot.storeDir=target/test-work/acq/store",
            "eda.snapshot.dropDir=target/test-work/acq/drop",
            "eda.drop.auto-extract=false",
            "eda.schedule.enabled=false",
            "eda.schedule.mode=AGENT",
            "eda.schedule.scope=DATABASE",
            "eda.schedule.base-url=http://10.0.0.9:8090"
        })
class AcquisitionServiceTest {

    private static final String TAG = Long.toString(System.nanoTime(), 36);

    @Autowired AcquisitionService acquisitionService;
    @Autowired ExtractionService extractionService;
    @Autowired DoorsProperties doorsProps;
    @Autowired DropProperties dropProps;
    @Autowired AcquisitionRepository acquisitionRepo;
    @Autowired AgentChannel agentChannel;
    @Autowired RunRepository runRepo;
    @Autowired CheckpointRepository checkpointRepo;

    /** 本机 DXL 直连形态需要一个 doors 连接器：用最小的假实现（产出真快照、走真下游） */
    @TestConfiguration
    static class StubDoorsConnectorConfig {

        @Bean
        DataSourceConnector stubDoorsConnector(
                @org.springframework.beans.factory.annotation.Value("${eda.snapshot.dropDir}") String dropDir) {
            return new StubLocalConnector("doors-plant-a", Path.of(dropDir).resolve("stub-local"));
        }
    }

    /**
     * 假连接器：把一份真快照写进目录，之后完全委托给真的 {@link LocalDropConnector}。
     *
     * <p>这样被测的是"提交→连接器→摄入→diff→落库"的完整下游，只有"数据从哪来"被替换。
     */
    static class StubLocalConnector implements DataSourceConnector {

        private final String dataSourceId;
        private final Path dir;
        private final LocalDropConnector delegate;
        private final java.util.Set<String> written = new java.util.HashSet<>();

        StubLocalConnector(String dataSourceId, Path dir) {
            this.dataSourceId = dataSourceId;
            this.dir = dir;
            this.delegate = new LocalDropConnector(dataSourceId, dir);
        }

        @Override
        public String dataSourceId() {
            return dataSourceId;
        }

        @Override
        public ExtractionTask startExtraction(ExtractionRequest request, long runId) {
            String scope = request.scope().scopeKey();
            if (written.add(scope)) {
                writeFixture(scope);
            }
            return delegate.startExtraction(request, runId);
        }

        @Override
        public ExtractionTask getStatus(ExtractionTask task) {
            return delegate.getStatus(task);
        }

        @Override
        public Path retrieve(ExtractionTask task) {
            return delegate.retrieve(task);
        }

        @Override
        public void cancel(ExtractionTask task) {
            delegate.cancel(task);
        }

        private void writeFixture(String module) {
            Path snapshot = dir.resolve("snapshot_" + Integer.toHexString(module.hashCode()));
            try {
                Files.createDirectories(snapshot);
                SnapshotRawWriter writer =
                        new SnapshotRawWriter(snapshot, "stub", 100, new ObjectMapper());
                writer.write(TestFixtures.res(module, 1, "自动采集对象1"));
                writer.write(TestFixtures.res(module, 2, "自动采集对象2"));
                writer.finish(Map.of("module", module, "scopeMode", "DATABASE"));
            } catch (IOException e) {
                throw new IllegalStateException("cannot write stub snapshot", e);
            }
        }
    }

    // ------------------------------------------------------------------ AGENT 形态

    @Test
    @DisplayName("AGENT：把导出任务投给通道，且服务地址按配置替换（脚本里不留死 IP）")
    void testAcquire_AgentMode_PublishesRenderedTask() {
        AcquisitionRecord r =
                acquisitionService.acquire(TriggerType.MANUAL, AcquisitionMode.AGENT, "/acq/a-" + TAG);

        assertEquals(AcquisitionOutcome.DISPATCHED, r.outcome());
        assertEquals(TriggerType.MANUAL, r.triggerType());
        assertNull(r.runId(), "AGENT 形态下 run 要等对端回推后才产生");

        String task = agentChannel.take();
        assertTrue(
                !task.contains(ScheduleProperties.BASE_URL_PLACEHOLDER),
                "投出去的任务里不能残留占位符（对端会照着字面执行）");
        // 逐条比对渲染后的 URL，而不是用 contains 松断言：
        // 曾经因为占位符与配置各带一次 http:// 渲染出 "http://http://host:8090/..."，
        // 而 contains("http://host:8090") 对这种错误**照样通过**，只有在真机上 curl 才暴露。
        assertTrue(
                task.lines().anyMatch(l -> l.contains("http://10.0.0.9:8090/dxl/sync_scripts.ps1")),
                "脚本同步地址应精确渲染: " + task);
        assertTrue(
                task.lines().anyMatch(l -> l.contains("http://10.0.0.9:8090/api/drop")),
                "回推地址应精确渲染: " + task);
        assertTrue(
                task.lines().noneMatch(l -> l.contains("http://http")),
                "不得渲染出重复协议（对端会报 Could not resolve host: http）: " + task);
        assertTrue(
                task.lines().noneMatch(l -> l.contains(":8090//")),
                "端口后不得出现双斜杠（base-url 结尾的斜杠没被规范化）: " + task);
    }

    @Test
    @DisplayName("AGENT：通道里有未取走的任务时不覆盖 —— 宁可跳过，也不能丢已经在队里的那一轮")
    void testAcquire_AgentMode_DoesNotOverwritePendingTask() {
        acquisitionService.acquire(TriggerType.MANUAL, AcquisitionMode.AGENT, "/acq/b-" + TAG);
        String first = agentChannel.take();

        // 再触发一次：此时通道空闲 → 会投出第二条
        acquisitionService.acquire(TriggerType.SCHEDULED, AcquisitionMode.AGENT, "/acq/b-" + TAG);
        String second = agentChannel.take();
        assertNotNull(second);

        // 关键：模拟"对端还没来取" —— 通道里已有一条待执行任务，此时再触发必须跳过
        agentChannel.publishIfIdle("pending-not-yet-taken", TriggerType.SCHEDULED.name());
        AcquisitionRecord r =
                acquisitionService.acquire(TriggerType.SCHEDULED, AcquisitionMode.AGENT, "/acq/b-" + TAG);

        assertEquals(AcquisitionOutcome.SKIPPED, r.outcome());
        assertTrue(r.message().contains("pending task"), r.message());
        // 跳过原因必须带通道现场：只有一句"忙"无法区分"刚撞上"与"已卡了十几小时"
        assertTrue(r.message().contains("origin=SCHEDULED"), r.message());
        assertTrue(r.message().contains("age="), r.message());
        assertEquals(
                "pending-not-yet-taken",
                agentChannel.take(),
                "跳过时绝不能覆盖通道里已有的任务（否则那一轮导出就永远丢了）");
        assertEquals(first.length() > 0, second.length() > 0);
    }

    @Test
    @DisplayName("AGENT：服务地址没配时拒绝投递并记 FAILED（投一个必然失败的任务更糟）")
    void testAcquire_AgentMode_MissingBaseUrl_FailsWithoutPublishing() {
        AcquisitionService bare = agentServiceWith(realTaskFile(), "");

        AcquisitionRecord r = bare.acquire(TriggerType.MANUAL, AcquisitionMode.AGENT, "/acq/c-" + TAG);

        assertEquals(AcquisitionOutcome.FAILED, r.outcome());
        assertTrue(r.message().contains("base-url"), r.message());
        assertEquals("NONE", agentChannel.take(), "失败时绝不能向通道投任何东西");
    }

    @Test
    @DisplayName("AGENT：任务脚本不存在 → FAILED，原因里带出路径（便于现场定位）")
    void testAcquire_AgentMode_MissingTaskFile_Fails() {
        AcquisitionService bare = agentServiceWith("target/definitely-missing-task.txt", "http://x:1");

        AcquisitionRecord r = bare.acquire(TriggerType.MANUAL, AcquisitionMode.AGENT, "/acq/d-" + TAG);

        assertEquals(AcquisitionOutcome.FAILED, r.outcome());
        assertTrue(r.message().contains("definitely-missing-task.txt"), r.message());
    }

    @Test
    @DisplayName("AGENT：base-url 结尾带斜杠时会被规范化，不产生 // 路径")
    void testAcquire_BaseUrlTrailingSlashNormalized() {
        AcquisitionRecord r = agentServiceWith(realTaskFile(), "http://10.0.0.9:8090/")
                .acquire(TriggerType.MANUAL, AcquisitionMode.AGENT, "/acq/slash-" + TAG);
        assertEquals(AcquisitionOutcome.DISPATCHED, r.outcome());

        String task = agentChannel.take();
        assertTrue(task.lines().noneMatch(l -> l.contains(":8090//")), task);
        assertTrue(task.lines().anyMatch(l -> l.contains("http://10.0.0.9:8090/api/drop")), task);
    }

    @Test
    @DisplayName("AGENT：base-url 缺协议时拒绝投递（否则对端只会报 Could not resolve host）")
    void testAcquire_BaseUrlWithoutScheme_Fails() {
        AcquisitionRecord r = agentServiceWith(realTaskFile(), "10.0.0.9:8090")
                .acquire(TriggerType.MANUAL, AcquisitionMode.AGENT, "/acq/noscheme-" + TAG);
        assertEquals(AcquisitionOutcome.FAILED, r.outcome());
        assertTrue(r.message().contains("http://"), r.message());
        assertEquals("NONE", agentChannel.take(), "失败时不得投递");
    }

    /** 只替换 ScheduleProperties 的 AGENT 形态服务（其余依赖取上下文里的真实实现，避免手工拼装配置） */
    private AcquisitionService agentServiceWith(String taskFile, String baseUrl) {
        return new AcquisitionService(
                new ScheduleProperties(
                        Boolean.FALSE,
                        null,
                        null,
                        AcquisitionMode.AGENT,
                        "DATABASE",
                        taskFile,
                        baseUrl),
                dropProps,
                doorsProps,
                acquisitionRepo,
                extractionService,
                agentChannel);
    }

    /**
     * 真实任务脚本路径 = DxlScriptInstaller 从 jar 提取出来的副本。
     *
     * <p>脚本已随 jar 发布（classpath:dxl/templates/task_export_database.txt），
     * 源码目录里不再有 dxl/ —— 所以这里必须指向提取目录（见 application-test.yml 的 eda.dxl.dir）。
     */
    private static String realTaskFile() {
        return Path.of(System.getProperty("java.io.tmpdir"), "eda-test", "dxl", "task_export_database.txt")
                .toString();
    }

    // ------------------------------------------------------------------ LOCAL 形态

    @Test
    @DisplayName("LOCAL：直接提交提取并真的跑通（run 记录 trigger 与来源一致）")
    void testAcquire_LocalMode_SubmitsRealRun() throws Exception {
        String scope = "/acq/local-" + TAG;
        AcquisitionRecord r =
                acquisitionService.acquire(TriggerType.SCHEDULED, AcquisitionMode.LOCAL, scope);

        assertEquals(AcquisitionOutcome.DISPATCHED, r.outcome());
        assertNotNull(r.runId(), "LOCAL 形态下应立即得到 runId");
        assertEquals("doors-plant-a", r.dataSourceId(), "LOCAL 必须落在 DOORS 连接器上，而不是投递通道");

        ExtractionStatus status = waitForTerminal(r.runId());
        assertEquals(ExtractionStatus.SUCCEEDED, status, "假连接器产出的是真快照，应能走通全链路");

        var run = runRepo.findById(r.runId()).orElseThrow();
        assertEquals(TriggerType.SCHEDULED, run.triggerType(), "run 的触发来源要与采集触发一致");
        assertEquals(scope, run.scopeKey());
    }

    @Test
    @DisplayName("LOCAL：同 scope 已在跑时跳过（不制造注定被乐观锁拒掉的 run）")
    void testAcquire_LocalMode_BusySkips() {
        String scope = "/acq/busy-" + TAG;
        ExtractionCheckpoint cp = new ExtractionCheckpoint("doors-plant-a", scope, AccessMode.OSLC);
        cp.status("RUNNING");
        checkpointRepo.save(cp);

        AcquisitionRecord r =
                acquisitionService.acquire(TriggerType.SCHEDULED, AcquisitionMode.LOCAL, scope);
        assertEquals(AcquisitionOutcome.SKIPPED, r.outcome());
        assertTrue(r.message().contains("in progress"), r.message());
        assertNull(r.runId());
    }

    // ------------------------------------------------------------------ 留痕可查

    @Test
    @DisplayName("留痕：每次触发（含跳过）都落一条记录，可查、新在前")
    void testAcquire_RecordsEveryAttempt() {
        // 按【本用例专属 scope】过滤，而不是数全局总数或靠 id 基线：
        // 同一套用例要能在同一个持久化库里反复跑（行会累积，recent 还有 500 上限），
        // 而且别的测试上下文的调度器可能正在后台往同一个库写行 —— 只有 scope 能把自己人的行认出来。
        String scope = "/acq/e-" + TAG;
        acquisitionService.acquire(TriggerType.MANUAL, AcquisitionMode.AGENT, scope);
        agentChannel.publishIfIdle("block", TriggerType.SCHEDULED.name()); // 占住通道，让下一次必然"跳过"
        AcquisitionRecord skipped =
                acquisitionService.acquire(TriggerType.SCHEDULED, AcquisitionMode.AGENT, scope);
        agentChannel.take();

        List<AcquisitionRecord> mine = acquisitionRepo.recent(500).stream()
                .filter(r -> scope.equals(r.scopeKey()))
                .toList();
        assertEquals(2, mine.size(), "跳过也要留痕：无人值守最怕的是失败了没人知道");
        assertEquals(AcquisitionOutcome.SKIPPED, skipped.outcome());
        assertTrue(mine.get(0).id() > mine.get(1).id(), "应按新→旧返回");
        assertTrue(
                acquisitionRepo.lastDispatched().isPresent(),
                "至少有一条 DISPATCHED，供页面显示「上次采集」");
    }

    private ExtractionStatus waitForTerminal(Long runId) throws Exception {
        for (int i = 0; i < 200; i++) {
            var run = runRepo.findById(runId).orElseThrow();
            if (run.status() == ExtractionStatus.SUCCEEDED || run.status() == ExtractionStatus.FAILED) {
                return run.status();
            }
            Thread.sleep(50);
        }
        throw new AssertionError("run 未在 10s 内到达终态");
    }
}
