package com.eda.store;

import com.eda.domain.model.ExternalResource;
import com.eda.domain.model.SnapshotMeta;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.ObjectMapper;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HexFormat;
import java.util.Iterator;
import java.util.List;
import java.util.NoSuchElementException;
import java.util.stream.Stream;

/**
 * 本地文件 Snapshot Store（V5 §9.2/§9.3）。 Snapshot 目录契约：metadata.json{batchId,recordCount,partCount,...}
 * + part_{0..partCount-1}.json（数组）。 part 内元素按 absoluteNumber 升序；跨 part 顺序拼接。
 */
public class LocalSnapshotStore implements SnapshotStore {

    public static final String METADATA = "metadata.json";
    public static final String PART_PREFIX = "part_";

    /** 快照内容指纹文件名（随快照一同归档，用于判定“同 id 是否同内容”） */
    private static final String FINGERPRINT = ".content-fingerprint";
    private static final TypeReference<List<ExternalResource>> LIST_RES = new TypeReference<>() {};

    private final Path root;
    private final ObjectMapper mapper;

    public LocalSnapshotStore(Path root) {
        this(root, new ObjectMapper());
    }

    public LocalSnapshotStore(Path root, ObjectMapper mapper) {
        this.root = root;
        this.mapper = mapper;
        // DXL 产物在旧契约基础上扩展了字段（对象记录 createdBy/lastModifiedBy/parentInScope/modified、
        // metadata scopeMode/viewName/baselineCount/viewColumnCount/includeDeleted）：忽略未知属性保证新旧产物兼容。
        this.mapper.configure(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES, false);
    }

    @Override
    public SnapshotMeta ingest(Path rawDir, long runId, String dataSourceId, String scopeKey) {
        Metadata md = readMetadata(rawDir);
        // 校验：part 文件全部存在且可解析，条数和 == recordCount（SNAPSHOT_READY 门禁）
        long total = 0;
        for (int i = 0; i < md.partCount(); i++) {
            total += readPartContent(rawDir, i).resources().size();
        }
        if (total != md.recordCount()) {
            throw new SnapshotInvalidException(
                    "recordCount mismatch: metadata=" + md.recordCount() + " actual=" + total);
        }
        // 归一到 store 根（不可变副本）
        //
        // 快照 id 采用“内容寻址”：metadata.batchId 是 DXL/写入方给的批次名，对同一批导出往往不变，
        // 若直接拿它当 id，内容变了也会命中下游的“已存在则跳过”，从而静默丢失新数据。
        // 因此：内容与已有同 id 快照一致 -> 复用（幂等重放）；不一致 -> 派生 batchId-<短哈希>，
        // 两份内容各自保留为不可变快照。
        String fingerprint = fingerprint(rawDir, md);
        String snapshotId = resolveSnapshotId(md.batchId(), fingerprint);
        Path target = location(snapshotId);
        copyDir(rawDir, target);
        writeFingerprint(target, fingerprint);
        return SnapshotMeta.ready(
                snapshotId, runId, dataSourceId, scopeKey, target.toString(), fingerprint, total);
    }

    /**
     * 决定快照 id：
     * <ul>
     *   <li>目标目录不存在 -> 用 {@code batchId}（首次）</li>
     *   <li>目标目录指纹与本次一致 -> 复用 {@code batchId}（幂等重放）</li>
     *   <li>目录存在但无指纹（历史快照）或指纹不一致 -> 派生 {@code batchId-<短哈希>}，不覆盖旧快照</li>
     * </ul>
     */
    private String resolveSnapshotId(String batchId, String fingerprint) {
        Path plain = location(batchId);
        if (!Files.isDirectory(plain)) {
            return batchId;
        }
        String stored = readFingerprint(plain);
        if (fingerprint.equals(stored)) {
            return batchId;
        }
        String derived = batchId + "-" + fingerprint.substring(0, 8);
        String storedDerived = readFingerprint(location(derived));
        if (storedDerived != null && !storedDerived.equals(fingerprint)) {
            // 极罕见的短哈希前缀冲突：退化为全哈希
            return batchId + "-" + fingerprint;
        }
        return derived;
    }

    /** 计算产物内容指纹（SHA-256：metadata 计数 + 各 part 文件相对路径与字节） */
    private String fingerprint(Path dir, Metadata md) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            digest.update((md.recordCount() + ":" + md.partCount()).getBytes(StandardCharsets.UTF_8));
            List<Path> files;
            try (Stream<Path> s = Files.walk(dir)) {
                files = s.filter(Files::isRegularFile)
                        .filter(p -> !p.getFileName().toString().startsWith("."))
                        .sorted()
                        .toList();
            }
            for (Path p : files) {
                digest.update(dir.relativize(p).toString().getBytes(StandardCharsets.UTF_8));
                digest.update(Files.readAllBytes(p));
            }
            return HexFormat.of().formatHex(digest.digest());
        } catch (IOException e) {
            throw new UncheckedIOException("fingerprint failed: " + dir, e);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 unavailable", e);
        }
    }

    private String readFingerprint(Path dir) {
        Path f = dir.resolve(FINGERPRINT);
        if (!Files.isRegularFile(f)) {
            return null;
        }
        try {
            return Files.readString(f, StandardCharsets.UTF_8).trim();
        } catch (IOException e) {
            return null;
        }
    }

    private void writeFingerprint(Path dir, String fingerprint) {
        try {
            Files.writeString(dir.resolve(FINGERPRINT), fingerprint, StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new UncheckedIOException("cannot write fingerprint: " + dir, e);
        }
    }

    @Override
    public Path location(String snapshotId) {
        return root.resolve(snapshotId);
    }

    /**
     * 逐 part 读出「模块归属 + 对象 + 该模块基线」。
     *
     * <p>多模块快照（整库/项目范围）必须走这个方法：每个 part 是自己的模块，
     * {@code #module} 头决定了其中对象的 {@code module_path}。
     * 若不区分 part 而把全部对象扁平化，落库时只能拿 scope 当模块，
     * 21 个模块会被压成一个（丢模块归属）。
     */
    @Override
    public Iterator<PartContent> parts(String snapshotId) {
        Path dir = location(snapshotId);
        if (!Files.isDirectory(dir)) {
            throw new SnapshotInvalidException("snapshot dir missing: " + dir);
        }
        return new PartIterator(dir, readMetadata(dir).partCount());
    }

    @Override
    public Iterator<ExternalResource> resources(String snapshotId) {
        Path dir = location(snapshotId);
        if (!Files.isDirectory(dir)) {
            throw new SnapshotInvalidException("snapshot dir missing: " + dir);
        }
        // diff 归并的前提：流必须按 (modulePath, absoluteNumber) 全局升序。
        // part 本身就按模块切分（一个 part = 一个模块，part 内按绝对号升序），
        // 所以把 part 按模块路径排序后依次拼接即可，无需全量载入内存。
        // 注意：不能直接用 part 序号顺序 —— 模块增删会让序号整体平移。
        int partCount = readMetadata(dir).partCount();
        List<Integer> order = new ArrayList<>(partCount);
        for (int i = 0; i < partCount; i++) {
            order.add(i);
        }
        order.sort(Comparator.comparing(i -> nullSafeModule(readModuleHead(dir, i))));
        return new OrderedResourceIterator(dir, order);
    }

    private static String nullSafeModule(String module) {
        return module == null ? "" : module;
    }

    /**
     * 只读 part 头部的 {@code #module}（仅用于排序，避免整份解析）。
     * JSON 通道的 part 无模块头，返回 null。
     */
    private String readModuleHead(Path dir, int index) {
        Path tsv = dir.resolve(PART_PREFIX + index + ".txt");
        if (!Files.isRegularFile(tsv)) {
            return null;
        }
        try (java.io.BufferedReader reader = Files.newBufferedReader(tsv, DxlTsvParser.DXL_CHARSET)) {
            String line;
            for (int i = 0; i < 8 && (line = reader.readLine()) != null; i++) {
                if (line.startsWith("#module")) {
                    int tab = line.indexOf('\t');
                    return tab < 0 ? null : line.substring(tab + 1).trim();
                }
            }
        } catch (IOException e) {
            return null;
        }
        return null;
    }

    @Override
    public java.util.List<DxlTsvParser.BaselineInfo> baselines(String snapshotId) {
        // 基线是模块级元数据：多模块快照下每个 part 各有自己的基线。
        // （早期只读 part 0，整库范围下会丢掉除第一个模块外的所有基线）
        java.util.List<DxlTsvParser.BaselineInfo> all = new ArrayList<>();
        Iterator<PartContent> parts = parts(snapshotId);
        while (parts.hasNext()) {
            all.addAll(parts.next().baselines());
        }
        return all;
    }

    // ------------------------------------------------------------------

    @Override
    public boolean delete(String snapshotId) {
        Path dir = location(snapshotId);
        if (!Files.isDirectory(dir)) {
            return false;
        }
        try (Stream<Path> s = Files.walk(dir)) {
            // 逆序删除（先子后父），否则非空目录删不掉
            for (Path p : s.sorted(java.util.Comparator.reverseOrder()).toList()) {
                Files.deleteIfExists(p);
            }
        } catch (IOException e) {
            throw new UncheckedIOException("snapshot delete failed: " + dir, e);
        }
        return true;
    }

    /**
     * 读取单个 part 文件。
     *
     * <p>兼容两种通道：
     * <ul>
     *   <li>{@code part_N.json} —— OSLC / drop 通道（Jackson 解析）</li>
     *   <li>{@code part_N.txt} —— DXL 通道（{@link DxlTsvParser} 解析）</li>
     * </ul>
     * 两者按绝对编号排序一致（absoluteNumber 升序），故跨 part 顺序拼接语义不变。
     */
    private PartContent readPartContent(Path dir, int index) {
        Path tsvPart = dir.resolve(PART_PREFIX + index + ".txt");
        if (Files.isRegularFile(tsvPart)) {
            try {
                DxlTsvParser.Parsed parsed = DxlTsvParser.parse(tsvPart);
                List<ExternalResource> list = new ArrayList<>(parsed.resources());
                list.sort(Comparator.comparingLong(ExternalResource::absoluteNumber));
                return new PartContent(
                        parsed.modulePath(),
                        parsed.moduleType(),
                        list,
                        parsed.baselines(),
                        parsed.views());
            } catch (IOException e) {
                throw new SnapshotInvalidException("part unparseable: " + tsvPart, e);
            }
        }
        Path jsonPart = dir.resolve(PART_PREFIX + index + ".json");
        if (Files.isRegularFile(jsonPart)) {
            try {
                List<ExternalResource> list = new ArrayList<>(mapper.readValue(jsonPart.toFile(), LIST_RES));
                list.sort(Comparator.comparingLong(ExternalResource::absoluteNumber));
                // JSON 通道（OSLC / drop）无模块头，模块由调用方按 scope 兜底
                return new PartContent(null, null, list, List.of(), List.of());
            } catch (IOException e) {
                throw new SnapshotInvalidException("part unparseable: " + jsonPart, e);
            }
        }
        throw new SnapshotInvalidException(
                "part missing: " + PART_PREFIX + index + ".json / .txt in " + dir);
    }

    private Metadata readMetadata(Path dir) {
        Path meta = dir.resolve(METADATA);
        if (!Files.isRegularFile(meta)) {
            throw new SnapshotInvalidException("metadata missing: " + meta);
        }
        try {
            return mapper.readValue(meta.toFile(), Metadata.class);
        } catch (IOException e) {
            throw new SnapshotInvalidException("metadata unparseable: " + meta, e);
        }
    }

    /** 拷贝原始产物到 store（覆盖同名文件，保证重复 ingest / replay 幂等） */
    private void copyDir(Path from, Path to) {
        try {
            Files.createDirectories(to);
            try (Stream<Path> s = Files.walk(from)) {
                for (Path p : s.filter(Files::isRegularFile).toList()) {
                    Files.copy(
                            p,
                            to.resolve(from.relativize(p).toString()),
                            StandardCopyOption.REPLACE_EXISTING);
                }
            }
        } catch (IOException e) {
            throw new UncheckedIOException("snapshot copy failed: " + from + " -> " + to, e);
        }
    }

    /** 元数据（export.dxl metadata.json 契约字段） */
    public record Metadata(String batchId, long recordCount, int partCount) {}

    /**
     * 一个 part 的内容：模块归属（来自该 part 的 {@code #module} 头）+ 对象 + 该模块基线。
     *
     * <p>{@code modulePath} 为 null 表示该 part 不含模块信息（JSON 通道），
     * 由调用方回退到 scope 的模块路径。
     */
    public record PartContent(
            String modulePath,
            String moduleType,
            List<ExternalResource> resources,
            List<DxlTsvParser.BaselineInfo> baselines,
            /** 模块内的视图名清单（DXL 只能取到名字，列定义不可用；JSON 通道为空） */
            List<String> views) {}

    /** 逐 part 迭代器（按给定顺序，一次仅载入一个 part） */
    private final class OrderedResourceIterator implements Iterator<ExternalResource> {
        private final Path dir;
        private final List<Integer> order;
        private int cursor = 0;
        private Iterator<ExternalResource> inner = List.<ExternalResource>of().iterator();

        OrderedResourceIterator(Path dir, List<Integer> order) {
            this.dir = dir;
            this.order = order;
        }

        @Override
        public boolean hasNext() {
            while (!inner.hasNext() && cursor < order.size()) {
                inner = readPartContent(dir, order.get(cursor++)).resources().iterator();
            }
            return inner.hasNext();
        }

        @Override
        public ExternalResource next() {
            hasNext();
            return inner.next();
        }
    }

    /** 逐 part 迭代器（自然序号，一次仅载入一个 part） */
    private final class PartIterator implements Iterator<PartContent> {
        private final Path dir;
        private final int partCount;
        private int next = 0;

        PartIterator(Path dir, int partCount) {
            this.dir = dir;
            this.partCount = partCount;
        }

        @Override
        public boolean hasNext() {
            return next < partCount;
        }

        @Override
        public PartContent next() {
            if (!hasNext()) {
                throw new NoSuchElementException();
            }
            return readPartContent(dir, next++);
        }
    }
}
