package com.eda.connector.doors.oslc;

import com.eda.config.DoorsProperties;
import com.eda.config.OslcProperties;
import com.eda.connector.DataSourceConnector;
import com.eda.domain.enums.ExtractionTaskStatus;
import com.eda.domain.model.ExternalResource;
import com.eda.domain.model.ExtractionRequest;
import com.eda.domain.model.ExtractionScope;
import com.eda.domain.model.ExtractionTask;
import com.eda.exception.EdaException;
import com.eda.store.SnapshotRawWriter;
import com.fasterxml.jackson.databind.ObjectMapper;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;

/**
 * DOORS 9.6 OSLC Connector（日常主路径，默认模式）。
 *
 * <p>与 DXL Connector 的差别只在「怎么把数据拿出来」：这里用 HTTP + OSLC RM 标准接口分页拉取，
 * <b>不需要在 DOORS 机器上部署客户端进程</b>，也不需要与本服务同机，因此跨机调试成本低。
 *
 * <p>产出仍写标准快照目录（见 {@link SnapshotRawWriter}），下游摄入 / diff / 落库完全复用。
 */
public class DoorsOslcConnector implements DataSourceConnector {

    private static final Logger log = LoggerFactory.getLogger(DoorsOslcConnector.class);

    private static final DateTimeFormatter BATCH_FMT = DateTimeFormatter.ofPattern("yyyyMMdd_HHmmss");

    /** 翻页上限（防御 nextPage 环） */
    private static final int MAX_PAGES = 10_000;

    private final DoorsProperties props;
    private final OslcClient client;
    private final OslcDiscovery discovery;
    private final ObjectMapper json = new ObjectMapper();
    private final ExecutorService executor = Executors.newCachedThreadPool();
    private final Map<String, TaskState> tasks = new ConcurrentHashMap<>();

    public DoorsOslcConnector(DoorsProperties props) {
        this.props = props;
        this.client = new OslcClient(props.user(), props.password(), props.oslc());
        this.discovery = new OslcDiscovery(client);
    }

    /** 任务运行态：产物目录 + 可变状态 + 取消标志 */
    private record TaskState(
            String batchId,
            Path snapDir,
            AtomicReference<ExtractionTask> stateRef,
            AtomicBoolean cancelled) {}

    @Override
    public String dataSourceId() {
        return props.dataSourceId();
    }

    @Override
    public ExtractionTask startExtraction(ExtractionRequest request, long runId) {
        OslcProperties oslc = props.oslc();
        if (oslc.baseUrl() == null || oslc.baseUrl().isBlank()) {
            throw new EdaException(
                    "OSLC mode requires eda.doors.oslc.base-url (e.g. http://doors-host:8080/dwa/rm)");
        }
        Path workDir;
        try {
            workDir = Path.of(props.workDir()).toAbsolutePath();
            Files.createDirectories(workDir);
        } catch (IOException e) {
            throw new EdaException("cannot create work dir " + props.workDir(), e);
        }
        String batchId = "snap" + runId + "_" + LocalDateTime.now().format(BATCH_FMT);
        Path snapDir = workDir.resolve("snapshot_" + batchId);
        try {
            Files.createDirectories(snapDir);
        } catch (IOException e) {
            throw new EdaException("cannot create snapshot dir " + snapDir, e);
        }

        AtomicReference<ExtractionTask> stateRef =
                new AtomicReference<>(
                        new ExtractionTask(
                                batchId,
                                runId,
                                ExtractionTaskStatus.EXTRACTING,
                                "oslc extraction started"));
        AtomicBoolean cancelled = new AtomicBoolean(false);
        tasks.put(batchId, new TaskState(batchId, snapDir, stateRef, cancelled));

        executor.submit(
                () -> {
                    try {
                        int count = extract(request.scope(), snapDir, batchId, stateRef, cancelled);
                        if (cancelled.get()) {
                            stateRef.set(
                                    new ExtractionTask(
                                            batchId, runId, ExtractionTaskStatus.CANCELLED, "cancelled"));
                            return;
                        }
                        stateRef.set(
                                new ExtractionTask(
                                        batchId,
                                        runId,
                                        ExtractionTaskStatus.SNAPSHOT_READY,
                                        "oslc extraction done, objects=" + count));
                        log.info("[oslc] run {}: extraction OK, objects={} dir={}", runId, count, snapDir);
                    } catch (Exception e) {
                        log.error("[oslc] run {}: extraction failed", runId, e);
                        stateRef.set(
                                new ExtractionTask(
                                        batchId,
                                        runId,
                                        ExtractionTaskStatus.FAILED,
                                        "oslc failed: " + e.getMessage()));
                    }
                });
        return stateRef.get();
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
        return ts.snapDir();
    }

    @Override
    public void cancel(ExtractionTask task) {
        TaskState ts = tasks.get(task.taskId());
        if (ts != null) {
            ts.cancelled().set(true);
        }
    }

    /** 释放线程池（应用关闭时） */
    public void shutdown() {
        executor.shutdownNow();
    }

    // ------------------------------------------------------------------

    /** 发现服务 → 分页拉取 → 写快照目录；返回对象条数 */
    private int extract(
            ExtractionScope scope,
            Path snapDir,
            String batchId,
            AtomicReference<ExtractionTask> stateRef,
            AtomicBoolean cancelled) {

        OslcProperties oslc = props.oslc();
        OslcServiceInfo service = discovery.discover(oslc.baseUrl(), oslc.serviceProviderFilter());
        String queryBase =
                oslc.moduleUri() == null || oslc.moduleUri().isBlank()
                        ? service.queryBaseUri()
                        : oslc.moduleUri();

        SnapshotRawWriter writer = new SnapshotRawWriter(snapDir, batchId, props.chunkSize(), json);
        OslcResourceMapper mapper = new OslcResourceMapper(oslc);

        String url = firstPageUrl(queryBase, oslc);
        int page = 0;
        while (url != null) {
            if (cancelled.get()) {
                return (int) writer.recordCount();
            }
            OslcDocument doc = client.getRdf(url);
            for (OslcResource r : doc.resources()) {
                if (isBookkeeping(r)) {
                    continue;
                }
                ExternalResource mapped = mapper.map(r);
                if (mapped.externalId() == null || mapped.externalId().isBlank()) {
                    // 无标识的资源（容器/匿名节点）不写入快照，避免污染 diff 与落库
                    log.debug("[oslc] skip resource without identifier: about={}", r.about());
                    continue;
                }
                writer.write(mapped);
            }
            stateRef.set(
                    new ExtractionTask(
                            batchId,
                            stateRef.get().runId(),
                            ExtractionTaskStatus.EXTRACTING,
                            "oslc page " + (page + 1) + ", objects=" + writer.recordCount()));
            url = nextPage(doc);
            page++;
            if (page >= MAX_PAGES) {
                throw new EdaException("oslc pagination exceeded " + MAX_PAGES + " pages, aborting");
            }
        }

        Map<String, Object> extra = new LinkedHashMap<>();
        extra.put("scopeMode", "OSLC");
        extra.put("sourceSystem", "DOORS_CLASSIC");
        extra.put("accessMode", "OSLC");
        extra.put("viewName", scope.viewName());
        extra.put("includeDeleted", scope.includeDeleted());
        // module / modulePath 双写：DXL 契约用 module，Java 侧习惯 modulePath（LocalDropConnector 两者都认）
        extra.put("module", scope.modulePath());
        extra.put("modulePath", scope.modulePath());
        extra.put("oslcServiceProvider", service.serviceProviderTitle());
        extra.put("oslcQueryBase", queryBase);
        return writer.finish(extra);
    }

    /** 首页 URL：pageSize + select +（可选）where；其余范围条件由配置表达，避免写死 DOORS 查询语法 */
    private String firstPageUrl(String queryBase, OslcProperties oslc) {
        StringBuilder sb = new StringBuilder(queryBase);
        char sep = queryBase.contains("?") ? '&' : '?';
        sb.append(sep).append("oslc.pageSize=").append(oslc.pageSize());
        if (oslc.select() != null && !oslc.select().isBlank()) {
            sb.append("&oslc.select=").append(encode(oslc.select()));
        }
        if (oslc.where() != null && !oslc.where().isBlank()) {
            sb.append("&oslc.where=").append(encode(oslc.where()));
        }
        return sb.toString();
    }

    /** 下一页：OSLC 分页标准约定 oslc:nextPage */
    private static String nextPage(OslcDocument doc) {
        List<String> next = doc.allReferences("nextPage");
        return next.isEmpty() ? null : next.get(0);
    }

    /** 排除查询响应里的 OSLC 记账资源（ResponseInfo / 服务描述等），其余都当业务对象 */
    private static boolean isBookkeeping(OslcResource r) {
        return r.isType(
                        "ResponseInfo",
                        "ServiceProvider",
                        "Service",
                        "QueryCapability",
                        "CreationFactory",
                        "Dialog",
                        "Error")
                || "ResponseInfo".equals(r.nodeType());
    }

    private static String encode(String v) {
        return URLEncoder.encode(v, StandardCharsets.UTF_8);
    }
}
