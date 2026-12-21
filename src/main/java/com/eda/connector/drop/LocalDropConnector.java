package com.eda.connector.drop;

import com.eda.connector.DataSourceConnector;
import com.eda.domain.enums.ExtractionTaskStatus;
import com.eda.domain.model.ExtractionRequest;
import com.eda.domain.model.ExtractionScope;
import com.eda.domain.model.ExtractionTask;
import com.eda.exception.EdaException;
import com.fasterxml.jackson.databind.ObjectMapper;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.stream.Stream;

/**
 * 本地投递 Connector：把「别处产出的快照目录」当作数据源摄入。
 *
 * <p>典型用法（跨机 DXL 拓扑）：DOORS 机器上跑 {@code export_snapshot.dxl} 产出快照文件 → 上传到本机投递目录
 * （{@code POST /api/drop}）→ 本服务用本 Connector 直接进入 SNAPSHOT_READY，后续 ingest / diff / 落库
 * 与 DXL 就地导出完全一致。
 *
 * <p>它<b>不接触 DOORS</b>，因此可运行在任何机器上；`startExtraction` 只做一次目录查找。
 */
public class LocalDropConnector implements DataSourceConnector {

    private static final Logger log = LoggerFactory.getLogger(LocalDropConnector.class);

    /** 默认数据源实例标识（触发导入时用这个 id） */
    public static final String DEFAULT_DATA_SOURCE_ID = "doors-dxl-drop";

    private static final String SNAPSHOT_PREFIX = "snapshot_";
    private static final String METADATA = "metadata.json";

    private final String dataSourceId;
    private final Path dropDir;
    private final ObjectMapper json = new ObjectMapper();
    private final Map<String, Path> resolved = new ConcurrentHashMap<>();

    public LocalDropConnector(String dataSourceId, Path dropDir) {
        this.dataSourceId = dataSourceId;
        this.dropDir = dropDir;
    }

    @Override
    public String dataSourceId() {
        return dataSourceId;
    }

    @Override
    public ExtractionTask startExtraction(ExtractionRequest request, long runId) {
        Path snapshot = findLatest(request.scope());
        if (snapshot == null) {
            throw new EdaException("no dropped snapshot matching scope "
                    + request.scope().scopeKey()
                    + " in "
                    + dropDir
                    + " (expected a "
                    + SNAPSHOT_PREFIX
                    + "* directory whose metadata 'module' equals the scope; pending: "
                    + listPending()
                    + "; upload one via POST /api/drop)");
        }
        String taskId = "drop_" + snapshot.getFileName();
        resolved.put(taskId, snapshot);
        log.info("[drop] run {}: using snapshot dir {}", runId, snapshot);
        return new ExtractionTask(
                taskId, runId, ExtractionTaskStatus.SNAPSHOT_READY, "local drop " + snapshot.getFileName());
    }

    @Override
    public ExtractionTask getStatus(ExtractionTask task) {
        return task;
    }

    @Override
    public Path retrieve(ExtractionTask task) {
        Path dir = resolved.get(task.taskId());
        if (dir == null) {
            throw new EdaException("task not found: " + task.taskId());
        }
        return dir;
    }

    @Override
    public void cancel(ExtractionTask task) {
        // 本地目录导入无外部进程可取消
    }

    // ------------------------------------------------------------------

    /**
     * 选最近投递的快照目录：只接受「能证明与 scope 同范围」的目录，按最后修改时间倒序取第一个。
     *
     * <p>跳过 metadata.json 缺失/不可解析的半成品。
     */
    private Path findLatest(ExtractionScope scope) {
        if (!Files.isDirectory(dropDir)) {
            return null;
        }
        try (Stream<Path> stream = Files.list(dropDir)) {
            List<Path> candidates =
                    stream.filter(Files::isDirectory)
                            .filter(p -> p.getFileName().toString().startsWith(SNAPSHOT_PREFIX))
                            .filter(p -> Files.isRegularFile(p.resolve(METADATA)))
                            .sorted(
                                    Comparator.comparing(
                                                    (Path p) -> lastModified(p))
                                            .reversed())
                            .toList();
            List<String> rejected = new java.util.ArrayList<>();
            for (Path p : candidates) {
                String module = readModule(p);
                if (matchesModule(scope, module)) {
                    return p;
                }
                rejected.add(p.getFileName() + "(module=" + module + ")");
            }
            if (!rejected.isEmpty()) {
                log.warn(
                        "[drop] {} snapshot(s) skipped: scope module={} but snapshots carry {}",
                        rejected.size(),
                        scope.modulePath(),
                        rejected);
            }
            return null;
        } catch (IOException e) {
            throw new UncheckedIOException("cannot scan drop dir " + dropDir, e);
        }
    }

    /**
     * 严格模块匹配：只有「能证明相等」才算命中。
     *
     * <p>修复前的口径是「{@code module == null}（快照未写模块）→ 不据此排除」，看似宽松无害，实际很危险：
     * 一份未声明模块的快照会被当成任意 range 的产物摄入 —— 请求整库时把单模块快照当整库，
     * 会让其余 20 个模块全部变成 DELETE（静默数据丢失）。故现在：
     *
     * <ul>
     *   <li>scope 未限定模块（null/空白）→ 接受任何快照
     *   <li>scope 限定了模块 → 快照必须显式声明相同的模块；未声明视为<b>无法证明</b>，拒绝
     * </ul>
     */
    static boolean matchesModule(ExtractionScope scope, String snapshotModule) {
        String wanted = scope.modulePath();
        if (wanted == null || wanted.isBlank()) {
            return true;
        }
        return snapshotModule != null
                && !snapshotModule.isBlank()
                && wanted.equals(snapshotModule);
    }

    private static java.nio.file.attribute.FileTime lastModified(Path p) {
        try {
            return Files.getLastModifiedTime(p);
        } catch (IOException e) {
            return java.nio.file.attribute.FileTime.fromMillis(0);
        }
    }

    /**
     * 读 metadata.json 的模块路径。
     *
     * <p>键名兼容两种契约：DXL 脚本写 {@code module}，Java 侧 {@code SnapshotRawWriter} 写 {@code modulePath}。
     */
    private String readModule(Path snapshotDir) {
        String module = readModuleOf(snapshotDir, json);
        if (module == null) {
            log.warn("[drop] metadata of {} declares no module key", snapshotDir);
        }
        return module;
    }

    /**
     * 读快照目录 metadata 里声明的模块（静态版，供投递端点/自动触发复用）。
     *
     * <p>键名兼容两种契约：DXL 脚本写 {@code module}，Java 侧 {@code SnapshotRawWriter} 写 {@code modulePath}。
     *
     * @return 声明的模块；缺失或不可解析时返回 {@code null}（调用方必须把它当成"无法证明范围"处理）
     */
    public static String readModuleOf(Path snapshotDir, ObjectMapper mapper) {
        Path meta = snapshotDir.resolve(METADATA);
        if (!Files.isRegularFile(meta)) {
            return null;
        }
        try {
            Map<?, ?> m = mapper.readValue(meta.toFile(), Map.class);
            Object module = m.get("module");
            if (module == null) {
                module = m.get("modulePath");
            }
            return module == null ? null : module.toString();
        } catch (Exception e) {
            return null;
        }
    }

    /** 供上传端点/诊断使用：列出投递目录中的快照及其 module */
    public List<String> listPending() {
        if (!Files.isDirectory(dropDir)) {
            return List.of();
        }
        try (Stream<Path> stream = Files.list(dropDir)) {
            return stream.filter(Files::isDirectory)
                    .filter(p -> p.getFileName().toString().startsWith(SNAPSHOT_PREFIX))
                    .map(p -> p.getFileName() + " (module=" + Optional.ofNullable(readModule(p)).orElse("?") + ")")
                    .sorted()
                    .toList();
        } catch (IOException e) {
            throw new UncheckedIOException("cannot scan drop dir " + dropDir, e);
        }
    }

    public Path dropDir() {
        return dropDir;
    }
}
