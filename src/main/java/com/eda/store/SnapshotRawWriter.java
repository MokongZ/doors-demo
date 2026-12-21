package com.eda.store;

import com.eda.domain.model.ExternalResource;
import com.fasterxml.jackson.databind.ObjectMapper;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 原始快照目录写入器（Java 侧产出，供非 DXL 的 Connector 使用）。
 *
 * <p>产出<b>与 DXL 通道相同</b>的目录契约，因此下游（{@link LocalSnapshotStore} 摄入、diff、落库）完全不用区分来源：
 *
 * <pre>
 *   {dir}/part_0.json … part_N.json   对象数组（每 chunkSize 条一个文件）
 *   {dir}/metadata.json               batchId / recordCount / partCount（就绪信号：最后写）
 *   {dir}/manifest.json               产物清单（诊断用）
 * </pre>
 *
 * <p>写入顺序保证「metadata.json 最后出现」= SNAPSHOT_READY 判定条件。
 */
public class SnapshotRawWriter {

    public static final String METADATA = "metadata.json";
    public static final String MANIFEST = "manifest.json";
    public static final String PART_PREFIX = "part_";

    private final Path dir;
    private final ObjectMapper json;
    private final String batchId;
    private final int chunkSize;
    private final List<ExternalResource> buffer = new ArrayList<>();

    private int partCount;
    private long recordCount;
    private long relationCount;

    public SnapshotRawWriter(Path dir, String batchId, int chunkSize, ObjectMapper json) {
        this.dir = dir;
        this.batchId = batchId;
        this.chunkSize = chunkSize <= 0 ? 5000 : chunkSize;
        this.json = json;
    }

    /** 追加一条对象记录（满 chunkSize 自动落一个 part 文件） */
    public void write(ExternalResource resource) {
        buffer.add(resource);
        recordCount++;
        if (resource.outLinks() != null) {
            relationCount += resource.outLinks().size();
        }
        if (resource.inLinks() != null) {
            relationCount += resource.inLinks().size();
        }
        if (buffer.size() >= chunkSize) {
            flushPart();
        }
    }

    /**
     * 收尾：写出剩余 part，再写 metadata.json（就绪信号）与 manifest.json。
     *
     * @param extraMeta 追加到 metadata 的字段（如 scopeMode/viewName/accessMode）
     * @return 写入的对象总数
     */
    public int finish(Map<String, Object> extraMeta) {
        flushPart();
        try {
            Map<String, Object> meta = new LinkedHashMap<>();
            meta.put("batchId", batchId);
            meta.put("recordCount", recordCount);
            meta.put("partCount", partCount);
            meta.put("relationCount", relationCount);
            meta.put("extractedAt", Instant.now().toString());
            if (extraMeta != null) {
                meta.putAll(extraMeta);
            }
            json.writerWithDefaultPrettyPrinter()
                    .writeValue(dir.resolve(METADATA).toFile(), meta);

            Map<String, Object> manifest = new LinkedHashMap<>();
            manifest.put("batchId", batchId);
            manifest.put("status", "READY");
            manifest.put("partCount", partCount);
            manifest.put("recordCount", recordCount);
            manifest.put("writtenAt", Instant.now().toString());
            json.writerWithDefaultPrettyPrinter()
                    .writeValue(dir.resolve(MANIFEST).toFile(), manifest);
        } catch (IOException e) {
            throw new UncheckedIOException("cannot finalize snapshot dir " + dir, e);
        }
        return (int) recordCount;
    }

    public long recordCount() {
        return recordCount;
    }

    public int partCount() {
        return partCount;
    }

    // ------------------------------------------------------------------

    /** 落一个 part 文件（缓冲为空时不产生空文件，保证 partCount 与内容一致） */
    private void flushPart() {
        if (buffer.isEmpty()) {
            return;
        }
        Path part = dir.resolve(PART_PREFIX + partCount + ".json");
        try {
            Files.createDirectories(dir);
            json.writeValue(part.toFile(), buffer);
        } catch (IOException e) {
            throw new UncheckedIOException("cannot write snapshot part " + part, e);
        }
        buffer.clear();
        partCount++;
    }
}
