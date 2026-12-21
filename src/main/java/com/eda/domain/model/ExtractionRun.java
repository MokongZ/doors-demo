package com.eda.domain.model;

import com.eda.domain.enums.ExtractionStatus;
import com.eda.domain.enums.ExtractionType;
import com.eda.domain.enums.TriggerType;

import java.time.Instant;
import java.util.Objects;

/** 一次提取执行（V5 §5 ExtractionRun）：状态机主记录，可落 extraction_run 表 */
public final class ExtractionRun {

    // ---- 标识与范围 ----
    /** 自增主键（insert 后由 DB 回填） */
    private Long id;

    /** 数据源实例标识（如 doors-plant-a），决定走哪个 Connector */
    private final String dataSourceId;

    /** 范围键 = modulePath 或 modulePath#viewName（view 范围时与该视图的 checkpoint 绑定） */
    private final String scopeKey;

    /** FULL / INCREMENTAL（DOORS 只用 FULL） */
    private final ExtractionType type;

    /** 触发来源（MANUAL 默认） */
    private final TriggerType triggerType;

    // ---- 快照指针（diff 基准） ----
    /** 本次成功摄入的 snapshotId（失败时也可能有值 = 可重放点） */
    private String snapshotId;

    /** 上次成功快照（diff 的 prev 侧，来自 checkpoint） */
    private String previousSnapshotId;

    // ---- 状态机与统计 ----
    /**
     * 真实开始时间。
     *
     * <p><b>非 final 且必须由持久化层恢复</b>：本类被重建（{@code MybatisRunRepository.toDomain}）时
     * 构造器会把 startedAt 置为 {@code Instant.now()}，若重建后不恢复真实值，就会出现两个后果：
     * ① 读接口返回的 startedAt 是「读取时刻」，算出的时长毫无意义甚至为负；
     * ② 随后的 {@code update()} 会把库里的 started_at 覆盖成当前时间。
     * 见 {@link #restoreStartedAt(Instant)}。
     */
    private Instant startedAt;
    private Instant finishedAt;
    private ExtractionStatus status;
    private long recordsCreated;
    private long recordsUpdated;
    private long recordsDeleted;

    /** 失败原因（超长截断到 2000 字符） */
    private String errorMessage;

    public ExtractionRun(
            String dataSourceId, String scopeKey, ExtractionType type, TriggerType triggerType) {
        this.dataSourceId = dataSourceId;
        this.scopeKey = scopeKey;
        this.type = type;
        this.triggerType = triggerType;
        this.status = ExtractionStatus.REQUESTED;
        this.startedAt = Instant.now();
    }

    public Long id() {
        return id;
    }

    public void assignId(Long id) {
        this.id = id;
    }

    public ExtractionStatus status() {
        return status;
    }

    /**
     * 状态迁移：MVP 不做合法性校验（直接赋值），以支持 replay 的 FAILED → SNAPSHOT_READY 续跑。
     * 迁移到终态（SUCCEEDED/FAILED/CANCELLED）时记录 finishedAt。
     */
    public void transitionTo(ExtractionStatus next) {
        Objects.requireNonNull(next);
        this.status = next;
        if (next == ExtractionStatus.SUCCEEDED
                || next == ExtractionStatus.FAILED
                || next == ExtractionStatus.CANCELLED) {
            this.finishedAt = Instant.now();
        }
    }

    /** 持久化恢复（基础设施专用：不改 finishedAt 语义） */
    public void restore(ExtractionStatus s, Instant finishedAt) {
        this.status = s;
        this.finishedAt = finishedAt;
    }

    /**
     * 持久化恢复真实开始时间（基础设施专用）。
     *
     * <p>只在重建路径调用。传入 null 时保持原值，避免把「库里没写」误当成「时间未知」。
     */
    public void restoreStartedAt(Instant persistedStartedAt) {
        if (persistedStartedAt != null) {
            this.startedAt = persistedStartedAt;
        }
    }

    public void fail(String errorMessage) {
        this.errorMessage = errorMessage;
        transitionTo(ExtractionStatus.FAILED);
    }

    public String dataSourceId() {
        return dataSourceId;
    }

    public String scopeKey() {
        return scopeKey;
    }

    public ExtractionType type() {
        return type;
    }

    public TriggerType triggerType() {
        return triggerType;
    }

    public String snapshotId() {
        return snapshotId;
    }

    public void snapshotId(String snapshotId) {
        this.snapshotId = snapshotId;
    }

    public String previousSnapshotId() {
        return previousSnapshotId;
    }

    public void previousSnapshotId(String previousSnapshotId) {
        this.previousSnapshotId = previousSnapshotId;
    }

    public Instant startedAt() {
        return startedAt;
    }

    public Instant finishedAt() {
        return finishedAt;
    }

    public long recordsCreated() {
        return recordsCreated;
    }

    public long recordsUpdated() {
        return recordsUpdated;
    }

    public long recordsDeleted() {
        return recordsDeleted;
    }

    public void addStats(long created, long updated, long deleted) {
        this.recordsCreated += created;
        this.recordsUpdated += updated;
        this.recordsDeleted += deleted;
    }

    public String errorMessage() {
        return errorMessage;
    }

    public void errorMessage(String errorMessage) {
        this.errorMessage = errorMessage;
    }
}
