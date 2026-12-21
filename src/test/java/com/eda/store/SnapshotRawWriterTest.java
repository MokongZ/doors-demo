package com.eda.store;

import static org.assertj.core.api.Assertions.assertThat;

import com.eda.domain.model.ExternalResource;
import com.eda.domain.model.SnapshotMeta;
import com.fasterxml.jackson.databind.ObjectMapper;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

/** 快照目录写入器：分片、就绪信号（metadata 最后写）、与 LocalSnapshotStore 摄入契约一致。 */
class SnapshotRawWriterTest {

    @TempDir Path rawDir;

    @TempDir Path storeDir;

    private static ExternalResource res(long absNo) {
        return new ExternalResource(
                null,
                "MOD-" + absNo,
                absNo,
                "标题" + absNo,
                1,
                "",
                true,
                "正文" + absNo,
                0L,
                0L,
                false,
                false,
                Map.of("Priority", "High"),
                List.of(),
                List.of());
    }

    @Test
    @DisplayName("按 chunkSize 分片，metadata.json 记录总数与分片数")
    void testFinish_WritesPartsAndMetadata() throws Exception {
        SnapshotRawWriter writer = new SnapshotRawWriter(rawDir, "snap7", 2, new ObjectMapper());
        writer.write(res(1));
        writer.write(res(2));
        writer.write(res(3));

        int count = writer.finish(Map.of("scopeMode", "OSLC"));

        assertThat(count).isEqualTo(3);
        assertThat(writer.partCount()).isEqualTo(2);
        assertThat(rawDir.resolve("part_0.json")).exists();
        assertThat(rawDir.resolve("part_1.json")).exists();
        assertThat(rawDir.resolve("part_2.json")).doesNotExist();
        assertThat(rawDir.resolve(SnapshotRawWriter.METADATA)).exists();

        @SuppressWarnings("unchecked")
        Map<String, Object> meta =
                new ObjectMapper().readValue(rawDir.resolve(SnapshotRawWriter.METADATA).toFile(), Map.class);
        assertThat(meta).containsEntry("batchId", "snap7");
        assertThat(meta).containsEntry("recordCount", 3);
        assertThat(meta).containsEntry("partCount", 2);
        assertThat(meta).containsEntry("scopeMode", "OSLC");
    }

    @Test
    @DisplayName("空快照：不产生空 part 文件，recordCount=0")
    void testFinish_EmptySnapshot_WritesNoPart() {
        SnapshotRawWriter writer = new SnapshotRawWriter(rawDir, "snap8", 100, new ObjectMapper());

        int count = writer.finish(Map.of());

        assertThat(count).isZero();
        assertThat(writer.partCount()).isZero();
        assertThat(rawDir.resolve("part_0.json")).doesNotExist();
    }

    @Test
    @DisplayName("写出的目录可直接被 LocalSnapshotStore 摄入（跨组件契约）")
    void testWrittenDir_IsIngestibleBySnapshotStore() {
        SnapshotRawWriter writer = new SnapshotRawWriter(rawDir, "snap9", 2, new ObjectMapper());
        writer.write(res(11));
        writer.write(res(12));
        writer.write(res(13));
        writer.finish(Map.of("scopeMode", "OSLC"));

        LocalSnapshotStore store = new LocalSnapshotStore(storeDir);
        SnapshotMeta meta = store.ingest(rawDir, 42L, "doors-plant-a", "/Demo/需求模块#System Requirements");

        assertThat(meta.snapshotId()).isEqualTo("snap9");
        assertThat(meta.resourceCount()).isEqualTo(3);
        assertThat(meta.runId()).isEqualTo(42L);
        assertThat(Files.isDirectory(store.location("snap9"))).isTrue();

        // 摄入后的对象可流式读回，且按 absoluteNumber 有序
        var it = store.resources("snap9");
        assertThat(it.next().absoluteNumber()).isEqualTo(11L);
        assertThat(it.next().absoluteNumber()).isEqualTo(12L);
        assertThat(it.next().absoluteNumber()).isEqualTo(13L);
        assertThat(it.hasNext()).isFalse();
    }
}
