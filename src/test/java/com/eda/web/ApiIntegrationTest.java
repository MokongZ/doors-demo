package com.eda.web;

import com.eda.agent.AgentChannel;
import com.eda.domain.enums.TriggerType;
import com.eda.domain.model.ExternalResource;
import com.eda.domain.model.ExtractionScope;
import com.eda.persistence.DoorsDataRepository;
import com.eda.store.DxlTsvParser;
import com.eda.store.LocalSnapshotStore;
import com.eda.testutil.TestFixtures;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.core.io.ByteArrayResource;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.TestPropertySource;
import org.springframework.util.LinkedMultiValueMap;
import org.springframework.util.MultiValueMap;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * REST 层集成测试（真实 HTTP + 真实 Spring 上下文 + 真实落库）。
 *
 * <p>覆盖：查询 API、快照删除、投递上传（zip）、提取提交与状态轮询、Windows 反向轮询通道、
 * DXL 脚本下发与路径穿越防护。
 *
 * <p>这些端点以前完全没测过 —— 它们恰恰是页面与 DOORS 机器直接依赖的契约面。
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@ActiveProfiles("test")
@TestPropertySource(
        properties = {
            "spring.datasource.url=${EDA_TEST_DB_URL:jdbc:h2:mem:eda_api;MODE=PostgreSQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1}",
            "eda.snapshot.storeDir=target/test-work/api/store",
            "eda.snapshot.dropDir=target/test-work/api/drop",
            "eda.doors.timeout-minutes=1"
        })
class ApiIntegrationTest {

    private static final Charset GBK = Charset.forName("GBK");
    /** 每轮唯一，保证测试可反复跑在同一个持久化库上 */
    private static final String RUN_TAG = Long.toString(System.nanoTime(), 36);
    private static final String SNAP = "snap-api-" + RUN_TAG;
    private static final String MODULE = "/api/mod-" + RUN_TAG;

    @Autowired
    private TestRestTemplate rest;

    @Autowired
    private DoorsDataRepository repo;

    @Autowired
    private ObjectMapper json;

    @Autowired
    private AgentChannel agentChannel;

    @Value("${eda.snapshot.dropDir}")
    private String dropDirProp;

    private long firstObjectId;

    @BeforeEach
    void seed() throws IOException {
        repo.deleteSnapshot(SNAP);
        wipe(Path.of(dropDirProp).toAbsolutePath());

        List<ExternalResource> seeded = List.of(
                TestFixtures.full(1, "登录需求", Map.of("Priority", "High"),
                        List.of(TestFixtures.link("LS", 2, "LS")), List.of(),
                        false, true, true, 1700000000L, 0L),
                TestFixtures.full(2, "验证码", Map.of(),
                        List.of(), List.of(TestFixtures.link("LS", 1, "LS")),
                        false, false, true, 1700000000L, 0L),
                TestFixtures.full(3, "已删需求", Map.of(),
                        List.of(), List.of(), true, false, true, 0L, 0L));
        repo.persistSnapshot(
                SNAP,
                1L,
                "ds-api",
                new ExtractionScope(MODULE, false),
                List.of(new LocalSnapshotStore.PartContent(MODULE, "Formal", seeded, List.of(), List.of()))
                        .iterator());
        repo.persistBaselines(SNAP, 1L, new ExtractionScope(MODULE, false),
                List.of(new LocalSnapshotStore.PartContent(MODULE, "Formal", List.of(),
                        List.of(new DxlTsvParser.BaselineInfo(
                                "0", "1", "7", "备注", "Administrator", "10 September 2026")),
                        List.of()))
                        .iterator());
        repo.persistViews(SNAP, 1L, new ExtractionScope(MODULE, false),
                List.of(new LocalSnapshotStore.PartContent(MODULE, "Formal", List.of(), List.of(),
                        List.of("需求工程师", "跟踪和影响")))
                        .iterator());

        firstObjectId = repo.pageObjects(
                new com.eda.persistence.query.ObjectQuery(SNAP, null, null, null, null), 0, 1).get(0).getId();
    }

    // ------------------------------------------------------------------
    // 查询 API
    // ------------------------------------------------------------------

    @Test
    @DisplayName("GET /api/doors/snapshots：返回快照聚合（含链接计数）")
    void testSnapshots() {
        JsonNode body = json(rest.getForEntity("/api/doors/snapshots", String.class));

        assertTrue(body.isArray() && body.size() >= 1);
        JsonNode mine = find(body, "snapshotId", SNAP);
        assertEquals(3, mine.get("objectCount").asInt());
        assertEquals(1, mine.get("deletedCount").asInt());
        assertEquals(1, mine.get("modifiedCount").asInt());
        assertEquals(2, mine.get("linkCount").asInt(), "出链 1 + 入链 1");
    }

    @Test
    @DisplayName("GET /api/doors/objects：分页 + 关键字 + 软删过滤")
    void testObjects() {
        JsonNode all = json(rest.getForEntity("/api/doors/objects?snapshotId=" + SNAP, String.class));
        assertEquals(3, all.get("total").asInt());
        assertEquals(3, all.get("items").size());
        assertEquals(1, all.get("items").get(0).get("absoluteNumber").asInt(), "按绝对号升序");

        JsonNode keyword = json(rest.getForEntity(
                "/api/doors/objects?snapshotId=" + SNAP + "&keyword=需求", String.class));
        assertEquals(2, keyword.get("total").asInt(), "命中「登录需求」与「已删需求」");

        JsonNode notDeleted = json(rest.getForEntity(
                "/api/doors/objects?snapshotId=" + SNAP + "&deleted=false", String.class));
        assertEquals(2, notDeleted.get("total").asInt());

        JsonNode modified = json(rest.getForEntity(
                "/api/doors/objects?snapshotId=" + SNAP + "&modified=true", String.class));
        assertEquals(1, modified.get("total").asInt());

        JsonNode paged = json(rest.getForEntity(
                "/api/doors/objects?snapshotId=" + SNAP + "&offset=1&limit=1", String.class));
        assertEquals(3, paged.get("total").asInt(), "total 是过滤后的总数，不是本页数");
        assertEquals(1, paged.get("items").size());
        assertEquals(2, paged.get("items").get(0).get("absoluteNumber").asInt());
    }

    @Test
    @DisplayName("GET /api/doors/objects：未知快照返回空页而不是报错")
    void testObjects_UnknownSnapshotReturnsEmptyPage() {
        ResponseEntity<String> resp = rest.getForEntity("/api/doors/objects?snapshotId=不存在", String.class);
        assertEquals(HttpStatus.OK, resp.getStatusCode());
        JsonNode body = json(resp);
        assertEquals(0, body.get("total").asInt());
        assertTrue(body.get("items").isEmpty());
    }

    @Test
    @DisplayName("GET /api/doors/objects/{id}：详情含正文、属性与出入链")
    void testObjectDetail() {
        JsonNode detail = json(rest.getForEntity("/api/doors/objects/" + firstObjectId, String.class));

        assertEquals("登录需求", detail.get("heading").asText());
        assertEquals("MOD-1", detail.get("externalId").asText());
        assertEquals(MODULE, detail.get("modulePath").asText());
        assertTrue(detail.get("modified").asBoolean());
        assertEquals("High", detail.get("attributes").get("Priority").asText());
        assertEquals(1, detail.get("outLinks").size(), "出链");
        assertTrue(detail.get("inLinks").isEmpty(), "abs=1 没有入链");
    }

    @Test
    @DisplayName("GET /api/doors/objects/{id}：不存在的对象不返回 200（当前为 5xx，宜改 404）")
    void testObjectDetail_UnknownId() {
        ResponseEntity<String> resp = rest.getForEntity("/api/doors/objects/999999999", String.class);
        assertFalse(resp.getStatusCode().is2xxSuccessful(),
                "未知 id 不应返回 200；当前实现抛 EdaException 落到 5xx（缺少全局异常处理，建议改 404）");
    }

    @Test
    @DisplayName("GET /api/doors/stats：统计口径")
    void testStats() {
        JsonNode stats = json(rest.getForEntity("/api/doors/stats?snapshotId=" + SNAP, String.class));

        assertEquals(SNAP, stats.get("snapshotId").asText());
        assertEquals(3, stats.get("objects").asInt());
        assertEquals(1, stats.get("deleted").asInt());
        assertEquals(1, stats.get("modified").asInt());
        assertEquals(1, stats.get("outLinks").asInt());
        assertEquals(1, stats.get("inLinks").asInt());

        // 五类数据的覆盖度 —— 现场验证只看 API（内嵌库部署时没有 psql 可查）
        // 种子：obj1 有 1 个属性、obj2/obj3 属性为 {} 空对象
        assertEquals(1, stats.get("attributes").asInt(), "属性键值对总数（空 {} 不应计入）");
        assertEquals(1, stats.get("objectsWithAttributes").asInt(), "有属性的对象数");
        // 种子里所有对象的 parentExternalId 都是空串：这里断言 0，守的是 SQL 里的 `<> ''`
        // （只写 IS NOT NULL 会把全部 3 个对象都算成"有父"，层级覆盖度就虚高了）
        assertEquals(0, stats.get("objectsWithParent").asInt(), "空串父引用不得计入层级");
        assertEquals(1, stats.get("baselines").asInt());
        assertEquals(2, stats.get("views").asInt());
    }

    @Test
    @DisplayName("GET /api/doors/modules：快照内模块路径")
    void testModules() {
        JsonNode modules = json(rest.getForEntity("/api/doors/modules?snapshotId=" + SNAP, String.class));
        assertEquals(1, modules.size());
        assertEquals(MODULE, modules.get(0).asText());
    }

    @Test
    @DisplayName("GET /api/doors/baselines：基线字段（label 在服务端派生）")
    void testBaselines() {
        JsonNode baselines = json(rest.getForEntity("/api/doors/baselines?snapshotId=" + SNAP, String.class));

        assertEquals(1, baselines.size());
        JsonNode b = baselines.get(0);
        assertEquals("0", b.get("major").asText());
        assertEquals("1", b.get("minor").asText());
        assertEquals("7", b.get("suffix").asText());
        assertEquals("0.1.7", b.get("label").asText());
        assertEquals("Administrator", b.get("user").asText());
        assertEquals("10 September 2026", b.get("date").asText());
    }

    // ------------------------------------------------------------------
    // 快照删除
    // ------------------------------------------------------------------

    @Test
    @DisplayName("DELETE /api/snapshots/{id}：库行清空，重复删除幂等")
    void testDeleteSnapshot() {
        String victim = "snap-api-victim";
        repo.persistSnapshot(victim, 9L, "ds-api", new ExtractionScope("/api/victim", false),
                List.of(new LocalSnapshotStore.PartContent("/api/victim", "Formal",
                        List.of(TestFixtures.res(1, "x", "t")), List.of(), List.of()))
                        .iterator());

        JsonNode first = json(rest.exchange(
                "/api/snapshots/" + victim, HttpMethod.DELETE, null, String.class));
        assertEquals(victim, first.get("snapshotId").asText());
        assertEquals(1, first.get("deletedObjectRows").asInt());
        assertEquals(0, repo.countObjects(new com.eda.persistence.query.ObjectQuery(victim, null, null, null, null)));

        JsonNode second = json(rest.exchange(
                "/api/snapshots/" + victim, HttpMethod.DELETE, null, String.class));
        assertEquals(0, second.get("deletedObjectRows").asInt(), "重复删除不报错");
    }

    // ------------------------------------------------------------------
    // 投递上传
    // ------------------------------------------------------------------

    @Test
    @DisplayName("POST /api/drop：上传 zip 解压到投递目录（含 Windows 反斜杠条目）")
    void testDropUpload() throws Exception {
        byte[] zip = zipOf(Map.of(
                "snapshot_up\\metadata.json", "{\"batchId\":\"up\",\"recordCount\":1,\"partCount\":1}",
                "snapshot_up\\part_0.txt", "#module\t/api/up\n#count\t1\n"));

        JsonNode body = json(rest.postForEntity("/api/drop", multipart(zip), String.class));

        assertTrue(body.get("ok").asBoolean());
        assertEquals(2, body.get("files").asInt());
        assertTrue(Files.isRegularFile(Path.of(dropDirProp).toAbsolutePath().resolve("snapshot_up/metadata.json")),
                "反斜杠条目必须被归一化为子目录，而不是当成文件名");
    }

    @Test
    @DisplayName("POST /api/drop：路径穿越条目必须被拒绝")
    void testDropUpload_RejectsZipSlip() throws Exception {
        byte[] zip = zipOf(Map.of("../evil.txt", "pwned"));

        ResponseEntity<String> resp = rest.postForEntity("/api/drop", multipart(zip), String.class);

        assertTrue(resp.getStatusCode().isError(), "含 .. 的条目应被拒绝，实际: " + resp.getStatusCode());
        assertFalse(Files.exists(Path.of(dropDirProp).toAbsolutePath().getParent().resolve("evil.txt")),
                "绝不能把文件写到投递目录之外");
    }

    @Test
    @DisplayName("GET /api/drop：列出待导入快照")
    void testDropList() throws Exception {
        Files.createDirectories(Path.of(dropDirProp).toAbsolutePath().resolve("snapshot_list"));
        Files.writeString(Path.of(dropDirProp).toAbsolutePath().resolve("snapshot_list/metadata.json"), "{}");

        JsonNode body = json(rest.getForEntity("/api/drop", String.class));
        assertTrue(body.get("snapshots").toString().contains("snapshot_list"));
    }

    // ------------------------------------------------------------------
    // 提取：端到端（投递目录 → 落库 → 查询 API）
    // ------------------------------------------------------------------

    @Test
    @DisplayName("POST /api/extractions：异步提交 → SUCCEEDED → 数据可从查询 API 读到")
    void testExtraction_EndToEnd() throws Exception {
        String module = "/api/e2e-" + RUN_TAG;
        // 本用例内的其他用例也可能往投递目录写快照，且 LocalDropConnector 会取"最新那个"，
        // 所以这里必须在写入前清空，否则可能误取到别的用例留下的快照
        wipe(Path.of(dropDirProp).toAbsolutePath());
        writeDropSnapshot("snapshot_e2e", module);

        ResponseEntity<String> submit = rest.postForEntity(
                "/api/extractions",
                jsonEntity(Map.of("dataSourceId", "doors-dxl-drop", "modulePath", module)),
                String.class);
        assertEquals(HttpStatus.ACCEPTED, submit.getStatusCode(), "提交应返回 202");
        long runId = json(submit).get("runId").asLong();
        assertTrue(runId > 0);

        // 后台执行，轮询到终态（drop 通道无需等待外部进程，通常几百毫秒内完成）
        String status = null;
        for (int i = 0; i < 100; i++) {
            JsonNode run = json(rest.getForEntity("/api/extractions/" + runId, String.class));
            status = run.get("status").asText();
            if ("SUCCEEDED".equals(status) || "FAILED".equals(status)) {
                assertEquals("SUCCEEDED", status, "错误信息: " + run.get("errorMessage"));
                assertEquals(2, run.get("recordsCreated").asInt());
                String snapshotId = run.get("snapshotId").asText();

                JsonNode objects = json(rest.getForEntity(
                        "/api/doors/objects?snapshotId=" + snapshotId, String.class));
                assertEquals(2, objects.get("total").asInt(), "数据应能从查询 API 读到");

                // 清理，保持库与快照目录干净（可重复跑）
                rest.exchange("/api/snapshots/" + snapshotId, HttpMethod.DELETE, null, String.class);
                return;
            }
            Thread.sleep(100);
        }
        throw new AssertionError("run 未在 10s 内到达终态，最后状态: " + status);
    }

    @Test
    @DisplayName("POST /api/extractions：缺少 modulePath 返回 400（不是 500），且带可读错误体")
    void testExtraction_MissingModulePath() {
        ResponseEntity<String> resp = rest.postForEntity(
                "/api/extractions", jsonEntity(Map.of("view", "v")), String.class);

        // 修复前：IllegalArgumentException 无全局处理 → 500，调用方分不清「参数错」与「服务炸了」
        assertEquals(HttpStatus.BAD_REQUEST, resp.getStatusCode(), "实际: " + resp.getStatusCode());
        JsonNode body = json(resp);
        assertEquals(400, body.get("status").asInt());
        assertEquals("modulePath is required", body.get("message").asText());
        assertEquals("/api/extractions", body.get("path").asText());
    }

    @Test
    @DisplayName("GET /api/extractions/{id}：未知 run 返回 404（修复前 null 透传 NPE → 500）")
    void testGetRun_UnknownId_NotFound() {
        ResponseEntity<String> resp =
                rest.getForEntity("/api/extractions/999999999", String.class);

        assertEquals(HttpStatus.NOT_FOUND, resp.getStatusCode(), "实际: " + resp.getStatusCode());
        assertEquals(404, json(resp).get("status").asInt());
    }

    @Test
    @DisplayName("GET /api/doors/objects/{id}：未知主键返回 404 而非 500")
    void testObjectDetail_UnknownId_NotFound() {
        ResponseEntity<String> resp = rest.getForEntity("/api/doors/objects/999999999", String.class);

        assertEquals(HttpStatus.NOT_FOUND, resp.getStatusCode(), "实际: " + resp.getStatusCode());
    }

    @Test
    @DisplayName("快照目录：提取成功后 snapshot 表有行（runId/checksum/status 可查）")
    void testExtraction_WritesSnapshotCatalogRow() throws Exception {
        String module = "/api/cat-" + RUN_TAG;
        wipe(Path.of(dropDirProp).toAbsolutePath());
        writeDropSnapshot("snapshot_cat", module);

        long runId = submitAndWait(module, true);
        String snapshotId =
                json(rest.getForEntity("/api/extractions/" + runId, String.class))
                        .get("snapshotId")
                        .asText();

        // 修复前 snapshot 表零行，页面只能从 external_object 现算，拿不到「哪个 run 产出的」
        JsonNode list = json(rest.getForEntity("/api/doors/snapshots?limit=50", String.class));
        JsonNode mine = null;
        for (JsonNode n : list) {
            if (snapshotId.equals(n.get("snapshotId").asText())) {
                mine = n;
            }
        }
        assertNotNull(mine, "快照列表中应包含 " + snapshotId);
        assertEquals(runId, mine.get("runId").asLong(), "目录行必须记录产出它的 run");
        assertEquals("READY", mine.get("status").asText());
        assertEquals(64, mine.get("checksum").asText().length(), "checksum = 内容指纹 SHA-256");

        rest.exchange("/api/snapshots/" + snapshotId, HttpMethod.DELETE, null, String.class);
        // 目录行也要随之删除，否则留下指向已删目录的孤儿行
        JsonNode after = json(rest.getForEntity("/api/doors/snapshots?limit=50", String.class));
        for (JsonNode n : after) {
            assertFalse(snapshotId.equals(n.get("snapshotId").asText()), "目录行应随快照删除");
        }
    }

    @Test
    @DisplayName("GET /api/doors/views：视图清单可按模块过滤，stats 里有 views 计数")
    void testViews_ListedAndFilterable() {
        JsonNode all = json(rest.getForEntity("/api/doors/views?snapshotId=" + SNAP, String.class));
        assertEquals(2, all.size(), "seed 里有 2 个视图");
        assertTrue(
                all.get(0).get("modulePath").asText().contains("mod-"),
                "视图必须带模块归属，否则整库范围下无法定位： " + all);

        JsonNode filtered = json(rest.getForEntity(
                "/api/doors/views?snapshotId=" + SNAP + "&module=" + MODULE, String.class));
        assertEquals(2, filtered.size());
        JsonNode none = json(rest.getForEntity(
                "/api/doors/views?snapshotId=" + SNAP + "&module=/不存在的模块", String.class));
        assertEquals(0, none.size());

        JsonNode stats = json(rest.getForEntity("/api/doors/stats?snapshotId=" + SNAP, String.class));
        assertEquals(2, stats.get("views").asInt(), "概览应能反映视图数");
    }

    @Test
    @DisplayName("对象详情：支持 (快照, 模块, 绝对号) 稳定寻址；主键路由校验 snapshotId 归属")
    void testObjectDetail_StableAddressing() throws Exception {
        String module = "/api/abs-" + RUN_TAG;
        wipe(Path.of(dropDirProp).toAbsolutePath());
        writeDropSnapshot("snapshot_abs", module);

        long runId = submitAndWait(module, true);
        JsonNode run = json(rest.getForEntity("/api/extractions/" + runId, String.class));
        String snapshotId = run.get("snapshotId").asText();

        JsonNode page =
                json(rest.getForEntity("/api/doors/objects?snapshotId=" + snapshotId, String.class));
        JsonNode first = page.get("items").get(0);
        long pk = first.get("id").asLong();
        long absNo = first.get("absoluteNumber").asLong();

        // ① 稳定寻址：主键会随快照重导变化，(快照, 模块, 绝对号) 不变
        JsonNode byAbs = json(rest.getForEntity(
                "/api/doors/objects/by-abs?snapshotId="
                        + snapshotId
                        + "&module="
                        + module
                        + "&absNo="
                        + absNo,
                String.class));
        assertEquals(absNo, byAbs.get("absoluteNumber").asLong());
        assertEquals(module, byAbs.get("modulePath").asText());

        // ② 主键路由带上 snapshotId 校验归属（修复前 snapshotId 被完全忽略）
        assertEquals(
                HttpStatus.OK,
                rest.getForEntity(
                                "/api/doors/objects/" + pk + "?snapshotId=" + snapshotId,
                                String.class)
                        .getStatusCode());
        assertEquals(
                HttpStatus.NOT_FOUND,
                rest.getForEntity(
                                "/api/doors/objects/" + pk + "?snapshotId=别的快照", String.class)
                        .getStatusCode(),
                "归属不符应 404，而不是照常返回");

        // ③ 稳定寻址命中不到时 404
        assertEquals(
                HttpStatus.NOT_FOUND,
                rest.getForEntity(
                                "/api/doors/objects/by-abs?snapshotId="
                                        + snapshotId
                                        + "&module="
                                        + module
                                        + "&absNo=99999",
                                String.class)
                        .getStatusCode());

        rest.exchange("/api/snapshots/" + snapshotId, HttpMethod.DELETE, null, String.class);
    }

    @Test
    @DisplayName("对象详情：绝对号跨模块重复且未指定模块时返回 409 而非随便挑一条")
    void testObjectDetail_AmbiguousAcrossModules_Conflict() throws Exception {
        wipe(Path.of(dropDirProp).toAbsolutePath());
        // 两个 part = 两个模块，绝对号都是 1（整库范围的常态）
        writeMultiModuleSnapshot("snapshot_multi", "DATABASE");

        long runId = submitAndWait("DATABASE", true);
        String snapshotId =
                json(rest.getForEntity("/api/extractions/" + runId, String.class))
                        .get("snapshotId")
                        .asText();

        ResponseEntity<String> resp = rest.getForEntity(
                "/api/doors/objects/by-abs?snapshotId=" + snapshotId + "&absNo=1", String.class);
        assertEquals(HttpStatus.CONFLICT, resp.getStatusCode(), "实际: " + resp.getStatusCode());
        assertTrue(
                json(resp).get("message").asText().contains("ambiguous"),
                "错误信息应说明歧义并列出候选模块： " + resp.getBody());

        rest.exchange("/api/snapshots/" + snapshotId, HttpMethod.DELETE, null, String.class);
    }

    /** 提交并轮询到终态，返回 runId */
    private long submitAndWait(String modulePath, boolean expectSuccess) throws Exception {
        ResponseEntity<String> submit = rest.postForEntity(
                "/api/extractions",
                jsonEntity(Map.of("dataSourceId", "doors-dxl-drop", "modulePath", modulePath)),
                String.class);
        assertEquals(HttpStatus.ACCEPTED, submit.getStatusCode());
        long runId = json(submit).get("runId").asLong();
        for (int i = 0; i < 100; i++) {
            JsonNode run = json(rest.getForEntity("/api/extractions/" + runId, String.class));
            String status = run.get("status").asText();
            if ("SUCCEEDED".equals(status) || "FAILED".equals(status)) {
                if (expectSuccess) {
                    assertEquals("SUCCEEDED", status, "错误信息: " + run.get("errorMessage"));
                }
                return runId;
            }
            Thread.sleep(100);
        }
        throw new AssertionError("run 未在 10s 内到达终态");
    }

    /** 两个模块（两个 part），绝对号均为 1 —— 用于验证跨模块歧义与整库范围 */
    private void writeMultiModuleSnapshot(String dirName, String scopeName) throws IOException {
        Path dir = Path.of(dropDirProp).toAbsolutePath().resolve(dirName);
        Files.createDirectories(dir);
        String header = "abs\tid\tlevel\tdeleted\tmodified\tcreatedOn\tcreatedBy\tparentAbs\theading\ttext";
        for (int i = 0; i < 2; i++) {
            String tsv = String.join("\n",
                    "#module\t/api/multi-" + RUN_TAG + "/m" + i,
                    "#type\tFormal",
                    "#count\t1",
                    "#section\tobjects",
                    header,
                    "1\t1\t1\tfalse\tfalse\t10 September 2026\tAdministrator\t\t对象" + i + "\t",
                    "#section\tlinks",
                    "ownerAbs\totherAbs\tdirection",
                    "#section\tattributes",
                    "abs\tname\tvalue",
                    "#section\tbaselines",
                    "major\tminor\tsuffix\tuser\tdate\tannotation",
                    "#section\tviews",
                    "name",
                    "");
            Files.writeString(dir.resolve("part_" + i + ".txt"), tsv, GBK);
        }
        Files.writeString(dir.resolve("metadata.json"),
                "{\"batchId\":\"" + dirName + "\",\"module\":\"" + scopeName
                        + "\",\"recordCount\":2,\"partCount\":2}");
    }

    // ------------------------------------------------------------------
    // Windows 反向轮询通道
    // ------------------------------------------------------------------

    @Test
    @DisplayName("agent 通道：投递 → 取走 → 再取为 NONE（单槽位语义）")
    void testAgentChannel() {
        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.TEXT_PLAIN);
        rest.postForEntity("/api/agent/task",
                new HttpEntity<>("echo hello & dir", headers), String.class);

        assertEquals("echo hello & dir",
                rest.getForObject("/api/agent/task", String.class),
                "取到的命令必须原样保留 & 等字符（不能走表单编码）");
        assertEquals("NONE", rest.getForObject("/api/agent/task", String.class), "取走后槽位清空");
    }

    @Test
    @DisplayName("agent 通道：槽位被占用时投递返回 409 且不覆盖（绝不静默销毁待执行任务）")
    void testAgentTask_Busy_Returns409AndKeepsPending() {
        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.TEXT_PLAIN);

        agentChannel.publishIfIdle("collection-task", TriggerType.SCHEDULED.name());
        try {
            ResponseEntity<String> resp = rest.postForEntity(
                    "/api/agent/task", new HttpEntity<>("diagnostic-command", headers), String.class);

            assertEquals(HttpStatus.CONFLICT, resp.getStatusCode(), "忙时必须拒绝而不是覆盖");
            JsonNode body = json(resp);
            assertFalse(body.get("accepted").asBoolean());
            // 409 必须说清"正在丢的是谁、搁了多久"，否则运维无法判断该等还是该覆盖
            assertEquals("SCHEDULED", body.get("pending").get("origin").asText());
            assertNotNull(body.get("pending").get("ageSeconds"));
            assertTrue(body.get("hint").asText().contains("overwrite=true"), body.get("hint").asText());

            assertEquals(
                    "collection-task",
                    rest.getForObject("/api/agent/task", String.class),
                    "被拒的那次绝不能顶掉已在通道里的任务");
        } finally {
            agentChannel.take();
        }
    }

    @Test
    @DisplayName("agent 通道：?overwrite=true 显式覆盖，响应里说明确实丢弃了一条")
    void testAgentTask_OverwriteFlag_DiscardsPending() {
        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.TEXT_PLAIN);

        agentChannel.publishIfIdle("collection-task", TriggerType.SCHEDULED.name());
        try {
            ResponseEntity<String> resp = rest.postForEntity(
                    "/api/agent/task?overwrite=true",
                    new HttpEntity<>("diagnostic-command", headers),
                    String.class);

            assertEquals(HttpStatus.OK, resp.getStatusCode());
            assertTrue(json(resp).get("overwritten").asBoolean(), "应如实告知丢弃了一条");
            assertEquals("diagnostic-command", rest.getForObject("/api/agent/task", String.class));
        } finally {
            agentChannel.take();
        }
    }

    @Test
    @DisplayName("agent 通道：ping 暴露待执行任务的来源与搁置时长（卡死不能是静默的）")
    void testAgentPing_ExposesPendingDetail() {
        JsonNode idle = json(rest.getForEntity("/api/agent/ping", String.class));
        assertTrue(idle.get("ok").asBoolean());
        assertFalse(idle.get("hasPendingTask").asBoolean());
        assertNull(idle.get("pending"), "空闲时不下发 pending 字段");

        agentChannel.publishIfIdle("some-task", TriggerType.DROP.name());
        try {
            JsonNode busy = json(rest.getForEntity("/api/agent/ping", String.class));
            assertTrue(busy.get("hasPendingTask").asBoolean());
            assertEquals("DROP", busy.get("pending").get("origin").asText());
            assertEquals("some-task", busy.get("pending").get("commandPreview").asText());
            assertFalse(busy.get("pending").get("stuck").asBoolean());
        } finally {
            agentChannel.take();
        }
    }

    @Test
    @DisplayName("agent 通道：GBK 回传可被宽容解码（DOORS 机器是 chcp 936）")
    void testAgentOutput_GbkDecoded() {
        String text = "生成快照完成：你好";
        byte[] gbk = text.getBytes(GBK);

        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.APPLICATION_OCTET_STREAM);
        ResponseEntity<String> posted = rest.postForEntity(
                "/api/agent/output?exitCode=0&host=LAPTOP", new HttpEntity<>(gbk, headers), String.class);
        assertEquals(HttpStatus.OK, posted.getStatusCode());

        JsonNode out = json(rest.getForEntity("/api/agent/output", String.class));
        assertEquals(text, out.get("output").asText(), "GBK 字节应被正确还原");
        assertEquals(0, out.get("exitCode").asInt());
        assertEquals("LAPTOP", out.get("host").asText());

        JsonNode empty = json(rest.getForEntity("/api/agent/output", String.class));
        // 注意：application.yml 配了 spring.jackson.default-property-inclusion=non_null，
        // 所以空回传时 output 键会被省略（而不是显式 null），用 path() 取值才不会 NPE。
        assertTrue(empty.path("output").isNull() || empty.path("output").isMissingNode(), "读一次即清空");
        assertEquals("暂无回传", empty.get("note").asText());
    }

    @Test
    @DisplayName("agent 通道：ping 反映待执行任务")
    void testAgentPing() {
        rest.postForEntity("/api/agent/task", new HttpEntity<>("x", textPlain()), String.class);
        assertTrue(json(rest.getForEntity("/api/agent/ping", String.class)).get("hasPendingTask").asBoolean());

        rest.getForObject("/api/agent/task", String.class);
        assertFalse(json(rest.getForEntity("/api/agent/ping", String.class)).get("hasPendingTask").asBoolean());
    }

    // ------------------------------------------------------------------
    // DXL 脚本下发
    // ------------------------------------------------------------------

    @Test
    @DisplayName("GET /dxl/{file}：脚本以二进制下发（避免 GBK 被猜成别的编码）")
    void testDxlDownload() {
        ResponseEntity<byte[]> resp = rest.getForEntity("/dxl/run.bat", byte[].class);

        assertEquals(HttpStatus.OK, resp.getStatusCode());
        assertEquals(MediaType.APPLICATION_OCTET_STREAM, resp.getHeaders().getContentType());
        assertTrue(resp.getBody() != null && resp.getBody().length > 0);
        assertTrue(resp.getHeaders().getFirst(HttpHeaders.CONTENT_DISPOSITION).contains("run.bat"));
    }

    @Test
    @DisplayName("GET /dxl/{file}：支持子目录（probe/）")
    void testDxlDownload_Subdirectory() {
        ResponseEntity<byte[]> resp = rest.getForEntity("/dxl/probe/run_probes.bat", byte[].class);
        assertEquals(HttpStatus.OK, resp.getStatusCode());
    }

    @Test
    @DisplayName("GET /dxl/{file}：路径穿越必须被拒绝")
    void testDxlDownload_PathTraversal() {
        ResponseEntity<byte[]> resp = rest.getForEntity("/dxl/%2e%2e%2fpom.xml", byte[].class);

        assertTrue(resp.getStatusCode().isError(),
                "穿越路径应被拒绝，实际: " + resp.getStatusCode());
        String body = resp.getBody() == null ? "" : new String(resp.getBody(), StandardCharsets.UTF_8);
        assertFalse(body.contains("<artifactId>eda</artifactId>"), "绝不能下发到 dxl/ 之外的文件");
    }

    @Test
    @DisplayName("GET /dxl/{file}：不存在的脚本返回 404")
    void testDxlDownload_NotFound() {
        assertEquals(HttpStatus.NOT_FOUND,
                rest.getForEntity("/dxl/nope.dxl", byte[].class).getStatusCode());
    }

    @Test
    @DisplayName("GET /：查看页面可访问")
    void testIndexPage() {
        ResponseEntity<String> resp = rest.getForEntity("/", String.class);
        assertEquals(HttpStatus.OK, resp.getStatusCode());
        assertNotNull(resp.getBody());
        assertTrue(resp.getBody().toLowerCase().contains("<html"));
    }

    // ------------------------------------------------------------------
    // helpers
    // ------------------------------------------------------------------

    private JsonNode json(ResponseEntity<String> resp) {
        try {
            return json.readTree(resp.getBody());
        } catch (Exception e) {
            throw new AssertionError("响应不是合法 JSON: " + resp.getBody(), e);
        }
    }

    private static JsonNode find(JsonNode array, String field, String value) {
        for (JsonNode n : array) {
            if (value.equals(n.path(field).asText())) {
                return n;
            }
        }
        throw new AssertionError("未找到 " + field + "=" + value);
    }

    private static HttpHeaders textPlain() {
        HttpHeaders h = new HttpHeaders();
        h.setContentType(MediaType.TEXT_PLAIN);
        return h;
    }

    private HttpEntity<String> jsonEntity(Map<String, Object> body) {
        HttpHeaders h = new HttpHeaders();
        h.setContentType(MediaType.APPLICATION_JSON);
        try {
            return new HttpEntity<>(json.writeValueAsString(body), h);
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    private HttpEntity<MultiValueMap<String, Object>> multipart(byte[] zip) {
        HttpHeaders h = new HttpHeaders();
        h.setContentType(MediaType.MULTIPART_FORM_DATA);
        MultiValueMap<String, Object> form = new LinkedMultiValueMap<>();
        form.add("file", new ByteArrayResource(zip) {
            @Override
            public String getFilename() {
                return "snapshot.zip";
            }
        });
        return new HttpEntity<>(form, h);
    }

    private static byte[] zipOf(Map<String, String> entries) throws IOException {
        ByteArrayOutputStream bos = new ByteArrayOutputStream();
        try (ZipOutputStream zip = new ZipOutputStream(bos)) {
            for (Map.Entry<String, String> e : entries.entrySet()) {
                zip.putNextEntry(new ZipEntry(e.getKey()));
                zip.write(e.getValue().getBytes(StandardCharsets.UTF_8));
                zip.closeEntry();
            }
        }
        return bos.toByteArray();
    }

    private void writeDropSnapshot(String dirName, String module) throws IOException {
        Path dir = Path.of(dropDirProp).toAbsolutePath().resolve(dirName);
        Files.createDirectories(dir);
        String tsv = String.join("\n",
                "#module\t" + module,
                "#type\tFormal",
                "#count\t2",
                "#section\tobjects",
                "abs\tid\tlevel\tdeleted\tmodified\tcreatedOn\tcreatedBy\tparentAbs\theading\ttext",
                "1\t1\t1\tfalse\tfalse\t10 September 2026\tAdministrator\t\t甲\t",
                "2\t2\t1\tfalse\tfalse\t10 September 2026\tAdministrator\t\t乙\t",
                "#section\tlinks",
                "ownerAbs\totherAbs\tdirection",
                "#section\tattributes",
                "abs\tname\tvalue",
                "#section\tbaselines",
                "major\tminor\tsuffix\tuser\tdate\tannotation",
                "#section\tviews",
                "name",
                "");
        Files.writeString(dir.resolve("part_0.txt"), tsv, GBK);
        Files.writeString(dir.resolve("metadata.json"),
                "{\"batchId\":\""
                          + dirName
                          + "\",\"module\":\""
                          + module
                          + "\",\"recordCount\":2,\"partCount\":1}");
    }

    private static void wipe(Path dir) throws IOException {
        if (!Files.exists(dir)) {
            return;
        }
        try (var walk = Files.walk(dir)) {
            walk.sorted(java.util.Comparator.reverseOrder()).forEach(p -> {
                if (!p.equals(dir)) {
                    try {
                        Files.deleteIfExists(p);
                    } catch (IOException ignored) {
                        // cleanup best-effort
                    }
                }
            });
        }
    }
}
