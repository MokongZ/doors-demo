package com.eda.service;

import com.eda.config.DoorsProperties;
import com.eda.connector.DataSourceConnector;
import com.eda.connector.DataSourceConnectorRegistry;
import com.eda.delivery.DeliveryPort;
import com.eda.diff.ChangeDetector;
import com.eda.domain.enums.AccessMode;
import com.eda.domain.enums.ExtractionStatus;
import com.eda.domain.enums.ExtractionType;
import com.eda.domain.enums.ExtractionTaskStatus;
import com.eda.domain.model.ExternalChange;
import com.eda.domain.model.ExtractionCheckpoint;
import com.eda.domain.model.ExtractionRequest;
import com.eda.domain.model.ExtractionRun;
import com.eda.domain.model.ExtractionScope;
import com.eda.domain.model.ExtractionTask;
import com.eda.domain.model.SnapshotMeta;
import com.eda.exception.ConcurrentExtractionException;
import com.eda.exception.EdaException;
import com.eda.persistence.ChangeRepository;
import com.eda.persistence.CheckpointRepository;
import com.eda.persistence.DoorsDataRepository;
import com.eda.persistence.RunRepository;
import com.eda.persistence.SnapshotCatalogRepository;
import com.eda.store.SnapshotStore;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * 提取引擎（V5 §7 ExtractionEngine）：ExtractionRun 状态机编排。
 *
 * <p>主流程：REQUESTED → EXTRACTING(轮询 ExtractionTask) → SNAPSHOT_READY(校验) → DIFFING → DELIVERING →
 * SUCCEEDED；任意失败 → FAILED。 铁律：失败不推进 checkpoint；retry/replay 优先重放 Snapshot，不重打 DOORS。
 */
@Service
public class ExtractionService {

    private static final Logger log = LoggerFactory.getLogger(ExtractionService.class);

    /** 访问模式从配置读取（eda.doors.access-mode，默认 OSLC）：决定走哪个 Connector，并作为 checkpoint 隔离键 */
    private AccessMode accessMode() {
        AccessMode mode = props.accessMode();
        return mode == null ? AccessMode.OSLC : mode;
    }
    private static final long POLL_INTERVAL_MS = 1_000L;

    private final DataSourceConnectorRegistry connectors;
    private final SnapshotStore store;
    private final ChangeDetector detector;
    private final DeliveryPort delivery;
    private final RunRepository runRepo;
    private final CheckpointRepository cpRepo;
    private final ChangeRepository changeRepo;
    private final DoorsDataRepository dataRepository;
    private final SnapshotCatalogRepository snapshotCatalog;
    private final DoorsProperties props;
    private final ExecutorService executor = Executors.newFixedThreadPool(2);

    public ExtractionService(
            DataSourceConnectorRegistry connectors,
            SnapshotStore store,
            ChangeDetector detector,
            DeliveryPort delivery,
            RunRepository runRepo,
            CheckpointRepository cpRepo,
            ChangeRepository changeRepo,
            DoorsDataRepository dataRepository,
            SnapshotCatalogRepository snapshotCatalog,
            DoorsProperties props) {
        this.connectors = connectors;
        this.store = store;
        this.detector = detector;
        this.delivery = delivery;
        this.runRepo = runRepo;
        this.cpRepo = cpRepo;
        this.changeRepo = changeRepo;
        this.dataRepository = dataRepository;
        this.snapshotCatalog = snapshotCatalog;
        this.props = props;
    }

    // ------------------------------------------------------------------
    // 对外入口
    // ------------------------------------------------------------------

    /** 提交异步提取（立即返回 runId；后台执行完整状态机） */
    public long submit(ExtractionRequest request) {
        ExtractionRun run = newRun(request);
        runRepo.insert(run);
        executor.submit(() -> runExisting(run.id(), true));
        return run.id();
    }

    /**
     * 该 scope 空闲时才提交（否则返回 empty）。
     *
     * <p>给「投递后自动触发」用：投递是外部事件，可能在上一次提取还没跑完时到达。
     * 直接 submit 会造出一个注定被乐观锁拒绝的 run（还会在 run 历史里留一条 FAILED），
     * 所以这里先看 checkpoint 状态，忙就跳过。真正的兜底仍是乐观锁。
     *
     * @return 提交成功返回 runId；该 scope 正在运行则返回 {@code Optional.empty()}
     */
    public java.util.Optional<Long> submitIfIdle(ExtractionRequest request) {
        ExtractionCheckpoint cp =
                cpRepo.findBy(
                                request.dataSourceId(),
                                request.scope().scopeKey(),
                                accessMode())
                        .orElse(null);
        if (cp != null && cp.isRunning()) {
            return java.util.Optional.empty();
        }
        return java.util.Optional.of(submit(request));
    }

    /** 同步执行（单测 / CLI / 排障用） */
    public ExtractionRun execute(ExtractionRequest request) {
        ExtractionRun run = newRun(request);
        runRepo.insert(run);
        return runExisting(run.id(), true);
    }

    /** 重放（V5 §10.2 铁律）：失败 run 若已有 Snapshot，跳过 EXTRACTING 从 SNAPSHOT_READY 续跑 */
    public ExtractionRun replay(long runId) {
        ExtractionRun run =
                runRepo.findById(runId)
                        .orElseThrow(() -> new EdaException("run not found: " + runId));
        if (run.status() != ExtractionStatus.FAILED && run.status() != ExtractionStatus.CANCELLED) {
            throw new EdaException(
                    "replay only allowed for FAILED/CANCELLED run, current=" + run.status());
        }
        if (run.snapshotId() == null) {
            throw new EdaException("run has no snapshot to replay: " + runId);
        }
        return runExisting(runId, false);
    }

    public ExtractionRun getRun(long runId) {
        return runRepo.findById(runId).orElse(null);
    }

    public List<ExtractionRun> recent(int limit) {
        return runRepo.recent(limit);
    }

    // ------------------------------------------------------------------

    private ExtractionRun newRun(ExtractionRequest request) {
        return new ExtractionRun(
                request.dataSourceId(),
                request.scope().scopeKey(),
                resolveEffectiveType(request),
                request.triggerType());
    }

    /**
     * 归一「实际执行」的提取类型（语义见 {@link com.eda.domain.enums.ExtractionType}）。
     *
     * <p>为什么必须有这一步：DOORS 侧没有原生增量，INCREMENTAL 与 FULL 都要全量读取快照 ——
     * 区别只在于是否声明「相对上次成功基线」。若放任 INCREMENTAL 在没有基线时执行，
     * 本次 run 会把范围内所有对象都报成 CREATE，看起来像「批量新增」，其实只是首次全量。
     * 降级为 FULL + 告警后，run 表里的 extraction_type 如实反映发生过什么。
     */
    private ExtractionType resolveEffectiveType(ExtractionRequest request) {
        ExtractionType requested = request.type() == null ? ExtractionType.FULL : request.type();
        if (requested != ExtractionType.INCREMENTAL) {
            return requested;
        }
        ExtractionCheckpoint cp =
                cpRepo.findBy(request.dataSourceId(), request.scope().scopeKey(), accessMode())
                        .orElse(null);
        if (cp == null || cp.lastSuccessSnapshotId() == null) {
            log.warn(
                    "INCREMENTAL requested for scope {} but no successful baseline exists"
                            + " → running as FULL (DOORS has no source-side delta; all objects would be CREATE)",
                    request.scope().scopeKey());
            return ExtractionType.FULL;
        }
        return ExtractionType.INCREMENTAL;
    }

    /** 执行既有 run：extract=true 走完整提取；false 视为已有 Snapshot，直接 diff+deliver（重放） */
    private ExtractionRun runExisting(long runId, boolean extract) {
        ExtractionRun run =
                runRepo.findById(runId)
                        .orElseThrow(() -> new EdaException("run not found: " + runId));
        ExtractionCheckpoint cp = loadOrCreateCheckpoint(run);

        // 乐观锁：同一 scope 不允许并发运行
        if (cp.isRunning() && run.status() == ExtractionStatus.REQUESTED) {
            run.fail("concurrent run in progress for scope " + run.scopeKey());
            runRepo.update(run);
            throw new ConcurrentExtractionException("scope already running: " + run.scopeKey());
        }
        cp.status("RUNNING");
        cpRepo.save(cp);

        try {
            // ---- EXTRACTING（重放时跳过，用已有 snapshotId）----
            if (extract) {
                run.transitionTo(ExtractionStatus.EXTRACTING);
                runRepo.update(run);
                Path rawDir = extractAndRetrieve(run, runId);
                SnapshotMeta meta = store.ingest(rawDir, runId, run.dataSourceId(), run.scopeKey());
                run.snapshotId(meta.snapshotId());
                log.info(
                        "run {}: snapshot ready id={} records={}",
                        runId,
                        meta.snapshotId(),
                        meta.resourceCount());
                // 快照目录落库：紧跟 ingest 写入，把「已 ingest 但目录缺行」的窗口压到最小
                if (snapshotCatalog.saveIfAbsent(meta)) {
                    log.info("run {}: snapshot catalog row written for {}", runId, meta.snapshotId());
                }
            }

            // ---- SNAPSHOT_READY ----
            run.transitionTo(ExtractionStatus.SNAPSHOT_READY);
            cp = cpRepo.findBy(run.dataSourceId(), run.scopeKey(), accessMode()).orElse(cp);
            run.previousSnapshotId(cp.lastSuccessSnapshotId());
            runRepo.update(run);

            // ---- 落库：对象/链接写入查询表（查看页面与后续交付的底座）----
            persistIfAbsent(run, runId);

            // ---- DIFFING + DELIVERING ----
            run.transitionTo(ExtractionStatus.DIFFING);
            run.transitionTo(ExtractionStatus.DELIVERING);
            runRepo.update(run);

            List<ExternalChange> changes = new ArrayList<>();
            ChangeDetector.Stats stats;
            // 上一快照可能已被删除（运维清理/手工 SQL），但 checkpoint 还指着它。
            // 直接读会抛「快照目录不存在」并让该 scope 永久卡死；退化成空 prev 又会报出一堆假 CREATE。
            // 因此这里走「重新基线化」：不发射任何变更（本次 run diff 为 0），下一轮恢复正常比对。
            boolean previousAvailable =
                    run.previousSnapshotId() == null || store.exists(run.previousSnapshotId());
            if (!previousAvailable) {
                log.warn(
                        "run {}: previous snapshot {} is gone for scope {} → re-baselining without diff"
                                + " (0 changes this run; next run compares against {})",
                        runId,
                        run.previousSnapshotId(),
                        run.scopeKey(),
                        run.snapshotId());
                stats = new ChangeDetector.Stats(0, 0, 0);
            } else {
                Iterator<com.eda.domain.model.ExternalResource> prev =
                        run.previousSnapshotId() == null
                                ? SnapshotStore.empty()
                                : store.resources(run.previousSnapshotId());
                Iterator<com.eda.domain.model.ExternalResource> curr =
                        store.resources(run.snapshotId());
                stats =
                        detector.detect(
                                prev,
                                curr,
                                ch -> {
                                    delivery.deliver(ch);
                                    changes.add(ch);
                                });
            }
            run.addStats(stats.created(), stats.updated(), stats.deleted());
            changeRepo.saveAll(runId, run.dataSourceId(), changes);
            log.info(
                    "run {}: diff done created={} updated={} deleted={}",
                    runId,
                    stats.created(),
                    stats.updated(),
                    stats.deleted());

            // ---- Checkpoint 推进（仅成功后）----
            cp.lastSuccessSnapshotId(run.snapshotId());
            cp.lastAttemptedSnapshotId(run.snapshotId());
            cp.lastRunId(runId);
            cp.status("IDLE");
            cp.errorMessage(null);
            cpRepo.save(cp);

            run.transitionTo(ExtractionStatus.SUCCEEDED);
            runRepo.update(run);
            return run;
        } catch (Exception e) {
            log.error("run {} failed", runId, e);
            String msg = e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage();
            run.fail(msg.length() > 2000 ? msg.substring(0, 2000) : msg);
            runRepo.update(run);
            cp.lastAttemptedSnapshotId(run.snapshotId());
            cp.status("IDLE");
            cp.errorMessage(msg);
            cpRepo.save(cp);
            if (e instanceof EdaException ee) {
                throw ee;
            }
            throw new EdaException("extraction failed: " + msg, e);
        }
    }

    /** EXTRACTING：start + 轮询 ExtractionTask 直至 SNAPSHOT_READY / FAILED，返回产物目录 */
    private Path extractAndRetrieve(ExtractionRun run, long runId) {
        DataSourceConnector connector = connectors.connectorFor(run.dataSourceId());
        ExtractionRequest request =
                new ExtractionRequest(
                        run.dataSourceId(),
                        ExtractionScope.fromScopeKey(run.scopeKey()),
                        run.type(),
                        run.triggerType());
        ExtractionTask task = connector.startExtraction(request, runId);

        long maxAttempts = Math.max(10L, props.timeoutMinutes() * 60L);
        for (long i = 0; i < maxAttempts; i++) {
            task = connector.getStatus(task);
            if (task.status() == ExtractionTaskStatus.SNAPSHOT_READY) {
                break;
            }
            if (task.status() == ExtractionTaskStatus.FAILED) {
                throw new EdaException("extraction task failed: " + task.message());
            }
            try {
                Thread.sleep(POLL_INTERVAL_MS);
            } catch (InterruptedException ie) {
                Thread.currentThread().interrupt();
                connector.cancel(task);
                throw new EdaException("extraction interrupted", ie);
            }
        }
        if (task.status() != ExtractionTaskStatus.SNAPSHOT_READY) {
            connector.cancel(task);
            throw new EdaException("extraction timeout after " + props.timeoutMinutes() + " min");
        }
        return connector.retrieve(task);
    }

    /**
     * 把快照对象/链接落到查询表（external_object / external_link）。
     *
     * <p>幂等：该快照已有落库数据则跳过（replay 重放不重复写）；落库失败会让整个 run FAILED（保持“快照与可查数据一致”）。
     */
    private void persistIfAbsent(ExtractionRun run, long runId) {
        String snapshotId = run.snapshotId();
        if (snapshotId == null) {
            return;
        }
        if (dataRepository.snapshotAggregate(snapshotId) != null) {
            log.info("run {}: snapshot {} already persisted, skip", runId, snapshotId);
            return;
        }
        ExtractionScope scope = ExtractionScope.fromScopeKey(run.scopeKey());
        int persisted =
                dataRepository.persistSnapshot(
                        snapshotId, runId, run.dataSourceId(), scope, store.parts(snapshotId));
        int baselines =
                dataRepository.persistBaselines(snapshotId, runId, scope, store.parts(snapshotId));
        int views = dataRepository.persistViews(snapshotId, runId, scope, store.parts(snapshotId));
        log.info(
                "run {}: persisted {} objects / {} baselines / {} views of snapshot {} into DB",
                runId,
                persisted,
                baselines,
                views,
                snapshotId);
    }

    private ExtractionCheckpoint loadOrCreateCheckpoint(ExtractionRun run) {
        return cpRepo.findBy(run.dataSourceId(), run.scopeKey(), accessMode())
                .orElseGet(
                        () ->
                                new ExtractionCheckpoint(
                                        run.dataSourceId(), run.scopeKey(), accessMode()));
    }
}
