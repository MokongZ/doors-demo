package com.eda.store;

import com.eda.domain.model.ExternalResource;
import com.eda.domain.model.SnapshotMeta;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.charset.Charset;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * {@link LocalSnapshotStore} 内容寻址行为测试。
 *
 * <p>要点：{@code metadata.batchId} 由导出方给出，对同一批次往往恒定不变。
 * 若直接把它当快照 id，"内容变了但 id 没变"就会命中下游的"已存在则跳过"，
 * 新数据被静默丢弃（真机联调时就踩到了这个坑）。因此快照 id 必须内容寻址。
 */
class LocalSnapshotStoreTest {

    private static final Charset GBK = Charset.forName("GBK");

    /** 造一份 DXL 通道契约产物：metadata.json + part_0.txt(TSV) */
    private Path writeSnapshot(Path dir, String batchId, String heading) throws IOException {
        Files.createDirectories(dir);
        Files.writeString(dir.resolve("metadata.json"),
                "{\"batchId\":\"" + batchId + "\",\"recordCount\":1,\"partCount\":1}", GBK);
        Files.writeString(dir.resolve("part_0.txt"), String.join("\n",
                "#module\t/testCases/module",
                "#count\t1",
                "#section\tobjects",
                "abs\tid\tlevel\tdeleted\theading\ttext",
                "1\t1\t1\tfalse\t" + heading + "\t",
                ""), GBK);
        return dir;
    }

    @Test
    void testIngest_FirstTime_UsesBatchIdAsSnapshotId(@TempDir Path tmp) throws IOException {
        LocalSnapshotStore store = new LocalSnapshotStore(tmp.resolve("store"));
        Path raw = writeSnapshot(tmp.resolve("raw1"), "b1", "标题A");

        SnapshotMeta meta = store.ingest(raw, 1L, "ds", "/m");

        assertEquals("b1", meta.snapshotId());
        assertEquals(1L, meta.resourceCount());
    }

    @Test
    void testIngest_SameContentTwice_ReusesSnapshotId(@TempDir Path tmp) throws IOException {
        LocalSnapshotStore store = new LocalSnapshotStore(tmp.resolve("store"));
        Path raw1 = writeSnapshot(tmp.resolve("raw1"), "b1", "标题A");
        Path raw2 = writeSnapshot(tmp.resolve("raw2"), "b1", "标题A");

        assertEquals("b1", store.ingest(raw1, 1L, "ds", "/m").snapshotId());
        // 内容完全一致 -> 幂等复用，不产生新快照
        assertEquals("b1", store.ingest(raw2, 2L, "ds", "/m").snapshotId());
    }

    @Test
    void testIngest_ChangedContent_DerivesNewSnapshotId(@TempDir Path tmp) throws IOException {
        LocalSnapshotStore store = new LocalSnapshotStore(tmp.resolve("store"));
        Path raw1 = writeSnapshot(tmp.resolve("raw1"), "b1", "标题A");
        Path raw2 = writeSnapshot(tmp.resolve("raw2"), "b1", "标题B");

        assertEquals("b1", store.ingest(raw1, 1L, "ds", "/m").snapshotId());

        String second = store.ingest(raw2, 2L, "ds", "/m").snapshotId();

        // 内容变了 -> 派生新 id，且不覆盖旧快照
        assertNotEquals("b1", second);
        assertTrue(second.startsWith("b1-"), "派生 id 应为 batchId-<短哈希>，实际=" + second);
        // 两份快照都可读，内容各自独立
        assertEquals("标题A", firstHeading(store, "b1"));
        assertEquals("标题B", firstHeading(store, second));
    }

    @Test
    void testIngest_LegacySnapshotWithoutFingerprint_DoesNotOverwrite(@TempDir Path tmp) throws IOException {
        LocalSnapshotStore store = new LocalSnapshotStore(tmp.resolve("store"));
        // 模拟历史快照：目录存在但没有指纹文件（本次改动之前写入的）
        Path legacy = tmp.resolve("store").resolve("b1");
        writeSnapshot(legacy, "b1", "旧内容");

        Path raw = writeSnapshot(tmp.resolve("raw"), "b1", "新内容");
        String id = store.ingest(raw, 1L, "ds", "/m").snapshotId();

        assertNotEquals("b1", id, "无指纹的历史快照不得被覆盖");
        assertEquals("旧内容", firstHeading(store, "b1"), "旧快照应保持原样");
        assertEquals("新内容", firstHeading(store, id));
    }

    private String firstHeading(LocalSnapshotStore store, String snapshotId) throws IOException {
        List<ExternalResource> list = DxlTsvParser.parse(store.location(snapshotId).resolve("part_0.txt"))
                .resources();
        return list.get(0).heading();
    }

    @Test
    void testDelete_RemovesSnapshotDir(@TempDir Path tmp) throws IOException {
        LocalSnapshotStore store = new LocalSnapshotStore(tmp.resolve("store"));
        Path raw = writeSnapshot(tmp.resolve("raw1"), "b1", "标题A");
        store.ingest(raw, 1L, "ds", "/m");

        assertTrue(java.nio.file.Files.isDirectory(store.location("b1")));
        assertTrue(store.delete("b1"));
        assertFalse(java.nio.file.Files.exists(store.location("b1")), "快照目录应被删除");
        // 重复删除返回 false（幂等）
        assertFalse(store.delete("b1"));
    }

    @Test
    void testDelete_MissingSnapshot_ReturnsFalse(@TempDir Path tmp) {
        LocalSnapshotStore store = new LocalSnapshotStore(tmp.resolve("store"));
        assertFalse(store.delete("not-exist"));
    }

    @Test
    @DisplayName("多模块快照：parts() 保留每个 part 的模块归属；baselines() 返回各模块并集（不再只读 part 0）")
    void testParts_MultiModule_KeepsModuleAttribution(@TempDir Path tmp) throws IOException {
        LocalSnapshotStore store = new LocalSnapshotStore(tmp.resolve("store"));
        Path raw = tmp.resolve("rawdb");
        java.nio.file.Files.createDirectories(raw);
        java.nio.file.Files.writeString(raw.resolve("metadata.json"),
                "{\"batchId\":\"db1\",\"recordCount\":3,\"partCount\":2,\"scope\":\"DATABASE\"}", GBK);
        // part 0：模块一（2 个对象 + 1 条基线）
        java.nio.file.Files.writeString(raw.resolve("part_0.txt"), String.join("\n",
                "#module\t/testCases/软件需求",
                "#count\t2",
                "#section\tobjects",
                "abs\tid\tlevel\tdeleted\theading\ttext",
                "1\t1\t1\tfalse\t需求A\t",
                "2\t2\t2\tfalse\t需求B\t",
                "#section\tbaselines",
                "major\tminor\tsuffix\tuser\tdate\tannotation",
                "0\t1\t\tAdministrator\t10 September 2026\t模块一的基线",
                ""), GBK);
        // part 1：模块二（1 个对象 + 1 条基线，绝对号与模块一重叠也没关系）
        java.nio.file.Files.writeString(raw.resolve("part_1.txt"), String.join("\n",
                "#module\t/猎鹰/空调",
                "#count\t1",
                "#section\tobjects",
                "abs\tid\tlevel\tdeleted\theading\ttext",
                "1\t1\t1\tfalse\t空调需求\t",
                "#section\tbaselines",
                "major\tminor\tsuffix\tuser\tdate\tannotation",
                "0\t2\t\tAdministrator\t14 September 2026\t模块二的基线",
                ""), GBK);

        store.ingest(raw, 7L, "doors-dxl-drop", "DATABASE");

        List<LocalSnapshotStore.PartContent> parts = new java.util.ArrayList<>();
        store.parts("db1").forEachRemaining(parts::add);
        assertEquals(2, parts.size());
        assertEquals("/testCases/软件需求", parts.get(0).modulePath());
        assertEquals("/猎鹰/空调", parts.get(1).modulePath());
        assertEquals(2, parts.get(0).resources().size());
        assertEquals(1, parts.get(1).resources().size());
        assertEquals("需求A", parts.get(0).resources().get(0).heading());

        // 关键回归：以前只读 part 0，整库快照会丢掉除第一个模块外的所有基线
        var baselines = store.baselines("db1");
        assertEquals(2, baselines.size(), "应返回各模块基线的并集");
        assertEquals("模块一的基线", baselines.get(0).annotation());
        assertEquals("模块二的基线", baselines.get(1).annotation());

        // 扁平视图仍可用（diff 归并用），总数 = 各 part 之和
        long count = 0;
        var it = store.resources("db1");
        while (it.hasNext()) {
            it.next();
            count++;
        }
        assertEquals(3, count);
    }

    @Test
    void testBaselines_ReadFromPartZero(@TempDir Path tmp) throws IOException {
        LocalSnapshotStore store = new LocalSnapshotStore(tmp.resolve("store"));
        Path raw = tmp.resolve("raw");
        java.nio.file.Files.createDirectories(raw);
        java.nio.file.Files.writeString(raw.resolve("metadata.json"),
                "{\"batchId\":\"b1\",\"recordCount\":1,\"partCount\":1}", GBK);
        java.nio.file.Files.writeString(raw.resolve("part_0.txt"), String.join("\n",
                "#module\t/testCases/module",
                "#section\tobjects",
                "abs\tid\tlevel\theading",
                "1\t1\t1\t标题",
                "#section\tbaselines",
                "major\tminor\tsuffix\tuser\tdate\tannotation",
                "0\t1\t\tAdministrator\t10 September 2026\t标注",
                ""), GBK);

        store.ingest(raw, 1L, "ds", "/m");
        var baselines = store.baselines("b1");

        assertEquals(1, baselines.size());
        assertEquals("0.1", baselines.get(0).label());
        assertEquals("标注", baselines.get(0).annotation());
    }
}
