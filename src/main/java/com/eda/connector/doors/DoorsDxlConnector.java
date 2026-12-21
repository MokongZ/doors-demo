package com.eda.connector.doors;

import com.eda.config.DoorsProperties;
import com.eda.connector.DataSourceConnector;
import com.eda.domain.enums.ExtractionTaskStatus;
import com.eda.domain.model.ExtractionRequest;
import com.eda.domain.model.ExtractionScope;
import com.eda.domain.model.ExtractionTask;
import com.eda.exception.EdaException;
import com.eda.store.LocalSnapshotStore;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicReference;

/**
 * DOORS 9.6 DXL Connector（V5 §14.4）：渲染 export.dxl 模板 → 拉起 doors.exe batch → 探测产物就绪（snapshot 目录
 * metadata.json 出现 = SNAPSHOT_READY）。 单机进程内一次提取 = 一个 doors.exe 进程（占 1 client license，由 eda.doors
 * 并发控制）。
 */
public class DoorsDxlConnector implements DataSourceConnector {

    private static final Logger log = LoggerFactory.getLogger(DoorsDxlConnector.class);

    private static final DateTimeFormatter BATCH_FMT =
            DateTimeFormatter.ofPattern("yyyyMMdd_HHmmss");

    /**
     * DXL 脚本编码。
     *
     * <p>中文 Windows 上 DOORS 按系统 ANSI（GBK/CP936）读取脚本文件，所以模板读取与渲染产
     * 物都必须用 GBK；否则中文模块路径会变成乱码，导致 {@code read()} 打开失败。
     */
    private static final Charset DXL_CHARSET = Charset.forName("GBK");

    private final DoorsProperties props;
    private final ExecutorService executor = Executors.newCachedThreadPool();
    private final Map<String, TaskState> tasks = new ConcurrentHashMap<>();

    public DoorsDxlConnector(DoorsProperties props) {
        this.props = props;
    }

    /** 任务运行态：进程句柄 + 产物目录 + 可变状态引用 */
    private record TaskState(
            String batchId,
            Path dxlScript,
            Path snapDir,
            Process process,
            AtomicReference<ExtractionTask> stateRef) {}

    @Override
    public String dataSourceId() {
        return props.dataSourceId();
    }

    @Override
    public ExtractionTask startExtraction(ExtractionRequest request, long runId) {
        Path exe = Path.of(props.doorsExe());
        if (!Files.isExecutable(exe)) {
            throw new EdaException(
                    "DOORS executable not found/executable: "
                            + exe
                            + " (set eda.doors.doorsExe; engine must run on DOORS 9.6 client machine)");
        }
        ExtractionScope scope = request.scope();
        String batchId = "snap" + runId + "_" + LocalDateTime.now().format(BATCH_FMT);
        Path workDir;
        try {
            workDir = Path.of(props.workDir()).toAbsolutePath();
            Files.createDirectories(workDir);
        } catch (IOException e) {
            throw new EdaException("cannot create work dir " + props.workDir(), e);
        }
        Path snapDir = workDir.resolve("snapshot_" + batchId);
        try {
            Files.createDirectories(snapDir);
        } catch (IOException e) {
            throw new EdaException("cannot create snapshot dir " + snapDir, e);
        }

        // 渲染 export.dxl 模板（占位符替换；路径值做 DXL 字符串转义）
        Path dxlScript = render(workDir, batchId, scope);
        AtomicReference<ExtractionTask> stateRef =
                new AtomicReference<>(
                        new ExtractionTask(
                                batchId,
                                runId,
                                ExtractionTaskStatus.EXTRACTING,
                                "process starting"));

        try {
            ProcessBuilder pb =
                    new ProcessBuilder(
                            exe.toString(),
                            "-u",
                            props.user(),
                            "-P",
                            props.password(),
                            "-b",
                            dxlScript.toString());
            pb.redirectErrorStream(true);
            Process process = pb.start();
            executor.submit(
                    () -> {
                        // 读取 stdout（阻塞线程），按 "ERROR:" / "OK: exported" 判定
                        String out;
                        try {
                            out =
                                    new String(
                                            process.getInputStream().readAllBytes(),
                                            StandardCharsets.UTF_8);
                        } catch (IOException e) {
                            stateRef.set(
                                    new ExtractionTask(
                                            batchId,
                                            runId,
                                            ExtractionTaskStatus.FAILED,
                                            "read stdout failed: " + e.getMessage()));
                            return;
                        }
                        int code;
                        try {
                            code = process.waitFor();
                        } catch (InterruptedException e) {
                            Thread.currentThread().interrupt();
                            code = 1;
                        }
                        ExtractionTask updated;
                        // 成功判定：以「产物就绪」为准（metadata.json 出现 = 导出完成），stdout 标记仅作辅助。
                        // 原因：Windows 上 doors.exe 是 GUI 子系统程序，批处理模式下 stdout 可能拿不到，
                        // 只认 stdout 会把已成功的导出误判为 FAILED。
                        boolean artifactReady =
                                Files.isRegularFile(
                                        snapDir.resolve(LocalSnapshotStore.METADATA));
                        boolean okMarker = out.contains("OK: exported");
                        if (code == 0 && (artifactReady || okMarker)) {
                            updated =
                                    new ExtractionTask(
                                            batchId,
                                            runId,
                                            ExtractionTaskStatus.SNAPSHOT_READY,
                                            "export done (artifactReady="
                                                    + artifactReady
                                                    + ", okMarker="
                                                    + okMarker
                                                    + ")");
                            log.info(
                                    "[doors] run {}: export OK (artifactReady={}), snapDir={}",
                                    runId,
                                    artifactReady,
                                    snapDir);
                        } else {
                            updated =
                                    new ExtractionTask(
                                            batchId,
                                            runId,
                                            ExtractionTaskStatus.FAILED,
                                            "doors exited=" + code + " tail=" + tail(out));
                            log.warn(
                                    "[doors] run {}: export FAILED exit={} tail={}",
                                    runId,
                                    code,
                                    tail(out));
                        }
                        stateRef.set(updated);
                    });
            tasks.put(batchId, new TaskState(batchId, dxlScript, snapDir, process, stateRef));
            return stateRef.get();
        } catch (IOException e) {
            throw new EdaException("failed to start doors batch", e);
        }
    }

    @Override
    public ExtractionTask getStatus(ExtractionTask task) {
        TaskState ts = tasks.get(task.taskId());
        if (ts == null) {
            return new ExtractionTask(
                    task.taskId(), task.runId(), ExtractionTaskStatus.FAILED, "task not found");
        }
        return ts.stateRef().get();
    }

    @Override
    public Path retrieve(ExtractionTask task) {
        TaskState ts = tasks.get(task.taskId());
        if (ts == null) {
            throw new EdaException("task not found: " + task.taskId());
        }
        // export.dxl 产物：{outputDir}/snapshot_{batchId}/{metadata.json, part_N.json}
        return ts.snapDir();
    }

    @Override
    public void cancel(ExtractionTask task) {
        TaskState ts = tasks.get(task.taskId());
        if (ts != null && ts.process().isAlive()) {
            ts.process().destroyForcibly();
        }
    }

    /** 释放全部任务（应用关闭时） */
    public void shutdown() {
        tasks.values()
                .forEach(
                        ts -> {
                            if (ts.process().isAlive()) {
                                ts.process().destroyForcibly();
                            }
                        });
        executor.shutdownNow();
    }

    // ------------------------------------------------------------------

    private Path render(Path workDir, String batchId, ExtractionScope scope) {
        Path template = Path.of(props.exportScript());
        String dxl;
        try {
            dxl = Files.readString(template, DXL_CHARSET);
        } catch (IOException e) {
            throw new EdaException("cannot read DXL template: " + template, e);
        }
        String rendered =
                dxl.replace("%MODULE_PATH%", dlEscape(scope.modulePath()))
                        .replace("%VIEW_NAME%", dlEscape(scope.viewName() == null ? "" : scope.viewName()))
                        .replace("%OUTPUT_DIR%", dlEscape(workDir.toString()))
                        .replace("%BATCH_ID%", dlEscape(batchId))
                        .replace("%INCLUDE_DELETED%", scope.includeDeleted() ? "true" : "false")
                        .replace("%SOURCE_SYSTEM%", "DOORS_CLASSIC")
                        .replace("%CHUNK_SIZE%", String.valueOf(props.chunkSize()))
                        // export_snapshot.dxl：9.6 上属性值无法赋给变量，因此只做直出（TSV），不做视图切换
                        // 四数据开关：M0 全量拉取，链接/基线/视图列默认开（旧 export.dxl 无这些占位符，replace 不影响）
                        .replace("%EXPORT_LINKS%", "true")
                        .replace("%EXPORT_BASELINES%", "true")
                        .replace("%EXPORT_VIEWS%", "true");
        Path script = workDir.resolve(batchId + ".dxl");
        try {
            Files.writeString(script, rendered, DXL_CHARSET);
            return script;
        } catch (IOException e) {
            throw new UncheckedIOException("cannot write rendered dxl " + script, e);
        }
    }

    /** DXL 字符串字面量转义（路径可能含 Windows 反斜杠 / 双引号） */
    private static String dlEscape(String s) {
        return s.replace("\\", "\\\\").replace("\"", "\\\"");
    }

    private static String tail(String s) {
        if (s == null || s.isBlank()) {
            return "<no output>";
        }
        String[] lines = s.split("\n");
        int from = Math.max(0, lines.length - 5);
        StringBuilder sb = new StringBuilder();
        for (int i = from; i < lines.length; i++) {
            sb.append(lines[i]).append(" | ");
        }
        return sb.toString();
    }
}
