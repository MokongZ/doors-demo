package com.eda.web;

import com.eda.domain.model.ExtractionScope;
import com.eda.persistence.DoorsDataRepository;
import com.eda.persistence.RunRepository;
import com.eda.persistence.query.ObjectQuery;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.core.io.ByteArrayResource;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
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
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 「投递后自动触发提取」的端到端验证（真实 HTTP + 真实管线）。
 *
 * <p>这条通道的意义：把「上传快照」与「发起提取」合成一跳，链路才真正无人值守。
 *
 * <p><b>范围只认快照声明的 {@code metadata.module}</b>：不是为了省事，而是因为猜错范围的代价是
 * 把其它模块全判成 DELETE（静默数据丢失）。所以"没声明就跳过并给出原因"是本设计的核心用例之一。
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@ActiveProfiles("test")
@TestPropertySource(
        properties = {
            "spring.datasource.url=${EDA_TEST_DB_URL:jdbc:h2:mem:eda_auto;MODE=PostgreSQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1}",
            "eda.snapshot.storeDir=target/test-work/auto/store",
            "eda.snapshot.dropDir=target/test-work/auto/drop",
            // 本类专测自动触发：显式打开（其余测试默认关，见 application-test.yml）
            "eda.drop.auto-extract=true",
            "eda.drop.data-source-id=doors-dxl-drop"
        })
class DropAutoExtractTest {

    /** 每轮唯一：同一套用例可在持久化库上反复跑 */
    private static final String TAG = Long.toString(System.nanoTime(), 36);

    private static final Charset GBK = Charset.forName("GBK");
    private static final String OBJECT_HEADER =
            "abs\tid\tlevel\tdeleted\tmodified\tcreatedOn\tcreatedBy\tparentAbs\theading\ttext";

    @Autowired TestRestTemplate rest;
    @Autowired DoorsDataRepository dataRepo;
    @Autowired RunRepository runRepo;
    @Autowired com.eda.persistence.CheckpointRepository checkpointRepo;

    @Value("${eda.snapshot.dropDir}")
    String dropDirProp;

    private final ObjectMapper mapper = new ObjectMapper();

    // ------------------------------------------------------------------

    @Test
    @DisplayName("上传快照后自动发起提取：runId 随响应返回，数据落库（无需再手工触发）")
    void testDrop_AutoTriggersExtraction() throws Exception {
        String module = "/auto/mod-" + TAG;
        String dir = "snapshot_auto_" + TAG;

        ResponseEntity<String> resp =
                upload(dir, Map.of(
                        dir + "/metadata.json",
                        "{\"batchId\":\"" + dir + "\",\"module\":\"" + module
                                + "\",\"recordCount\":2,\"partCount\":1}",
                        dir + "/part_0.txt", moduleTsv(module, 2)));

        assertEquals(HttpStatus.OK, resp.getStatusCode());
        JsonNode auto = json(resp).get("autoExtract");
        assertNotNull(auto, "响应必须说明自动触发的结果，否则现场无从判断");
        JsonNode first = auto.get("results").get(0);
        assertEquals(module, first.get("module").asText());
        long runId = first.get("runId").asLong();
        assertTrue(runId > 0, "应自动发起提取: " + auto);

        // 自动发起的 run 应真的跑通并落库
        JsonNode run = waitForTerminal(runId);
        assertEquals("SUCCEEDED", run.get("status").asText(), "错误信息: " + run.get("errorMessage"));
        assertEquals("DROP", run.get("triggerType").asText(), "触发类型应标明是投递事件，便于与手工触发区分");
        assertEquals(2, run.get("recordsCreated").asInt());
        String snapshotId = run.get("snapshotId").asText();
        assertEquals(
                2,
                dataRepo.countObjects(new ObjectQuery(snapshotId, null, null, null, null)),
                "自动触发也必须真的落库");

        rest.exchange("/api/snapshots/" + snapshotId, org.springframework.http.HttpMethod.DELETE, null, String.class);
    }

    @Test
    @DisplayName("快照未声明 module：跳过自动触发并说明原因（绝不猜范围）")
    void testDrop_NoModuleDeclared_SkipsWithReason() throws Exception {
        String dir = "snapshot_nomod_" + TAG;

        ResponseEntity<String> resp =
                upload(dir, Map.of(
                        dir + "/metadata.json",
                        "{\"batchId\":\"" + dir + "\",\"recordCount\":0,\"partCount\":0}",
                        dir + "/part_0.txt", ""));
        int runsBefore = runRepo.recent(1000).size();

        JsonNode auto = json(resp).get("autoExtract");
        JsonNode first = auto.get("results").get(0);
        assertTrue(first.has("skipped"), "未声明模块时必须跳过而不是猜: " + auto);
        assertTrue(
                first.get("skipped").asText().contains("no module key"),
                "原因要能定位: " + first.get("skipped").asText());
        assertEquals(
                runsBefore,
                runRepo.recent(1000).size(),
                "跳过时不得创建任何 run（猜错范围会把别的模块判成 DELETE）");
    }

    @Test
    @DisplayName("同一 scope 已有 run 在跑时跳过，不制造注定被乐观锁拒掉的 run")
    void testDrop_ScopeBusy_SkipsInsteadOfFailing() throws Exception {
        String module = "/auto/busy-" + TAG;

        // 先把该 scope 的 checkpoint 置为 RUNNING（模拟上一次提取还在跑）
        var cp = new com.eda.domain.model.ExtractionCheckpoint(
                "doors-dxl-drop", module, com.eda.domain.enums.AccessMode.OSLC);
        cp.status("RUNNING");
        checkpointRepo.save(cp);

        String dir = "snapshot_busy_" + TAG;
        ResponseEntity<String> resp =
                upload(dir, Map.of(
                        dir + "/metadata.json",
                        "{\"batchId\":\"" + dir + "\",\"module\":\"" + module
                                + "\",\"recordCount\":1,\"partCount\":1}",
                        dir + "/part_0.txt", moduleTsv(module, 1)));

        JsonNode first = json(resp).get("autoExtract").get("results").get(0);
        assertTrue(first.has("skipped"), "忙时应跳过: " + first);
        assertTrue(
                first.get("skipped").asText().contains("in progress"),
                "原因要说明是并发: " + first.get("skipped").asText());
        assertTrue(!first.has("runId"), "跳过时不应有 runId");
    }

    // ------------------------------------------------------------------

    private ResponseEntity<String> upload(String dirName, Map<String, String> entries) throws IOException {
        MultiValueMap<String, Object> form = new LinkedMultiValueMap<>();
        form.add("file", new ByteArrayResource(zipOf(entries)) {
            @Override
            public String getFilename() {
                return dirName + ".zip";
            }
        });
        HttpHeaders h = new HttpHeaders();
        h.setContentType(MediaType.MULTIPART_FORM_DATA);
        return rest.postForEntity("/api/drop", new HttpEntity<>(form, h), String.class);
    }

    private static byte[] zipOf(Map<String, String> entries) throws IOException {
        ByteArrayOutputStream bos = new ByteArrayOutputStream();
        try (ZipOutputStream zip = new ZipOutputStream(bos)) {
            for (Map.Entry<String, String> e : entries.entrySet()) {
                zip.putNextEntry(new ZipEntry(e.getKey()));
                // 编码按条目区分：TSV 产物是真机约定 —— DXL 的 write() 按系统 ANSI 落盘，
                // 中文 Windows 上是 GBK；用 UTF-8 写会直接解析失败（part unparseable）。
                // metadata.json 由 Jackson 按 UTF-8 读。
                zip.write(e.getValue().getBytes(
                        e.getKey().endsWith(".txt") ? GBK : StandardCharsets.UTF_8));
                zip.closeEntry();
            }
        }
        return bos.toByteArray();
    }

    /** 真机形状的 TSV 分区产物 */
    private static String moduleTsv(String module, int count) {
        Map<String, String> rows = new LinkedHashMap<>();
        for (int i = 1; i <= count; i++) {
            rows.put(String.valueOf(i),
                    i + "\t" + i + "\t1\tfalse\tfalse\t10 September 2026\tAdministrator\t\t对象" + i + "\t");
        }
        return String.join("\n",
                "#module\t" + module,
                "#type\tFormal",
                "#count\t" + count,
                "#section\tobjects",
                OBJECT_HEADER,
                String.join("\n", rows.values()),
                "#section\tlinks",
                "ownerAbs\totherAbs\tdirection",
                "#section\tattributes",
                "abs\tname\tvalue",
                "#section\tbaselines",
                "major\tminor\tsuffix\tuser\tdate\tannotation",
                "#section\tviews",
                "name",
                "需求工程师",
                "");
    }

    private JsonNode waitForTerminal(long runId) throws Exception {
        for (int i = 0; i < 100; i++) {
            JsonNode run = json(rest.getForEntity("/api/extractions/" + runId, String.class));
            String status = run.get("status").asText();
            if ("SUCCEEDED".equals(status) || "FAILED".equals(status)) {
                return run;
            }
            Thread.sleep(100);
        }
        throw new AssertionError("run 未在 10s 内到达终态");
    }

    private JsonNode json(ResponseEntity<String> resp) throws IOException {
        return mapper.readTree(resp.getBody());
    }
}
