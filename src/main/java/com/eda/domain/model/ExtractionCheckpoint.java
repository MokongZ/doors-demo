package com.eda.domain.model;

import com.eda.domain.enums.AccessMode;
import com.eda.domain.enums.CheckpointType;

/** 推进基线（V5 §10.1）：dataSource + scope + accessMode 粒度；乐观锁防并发 */
public final class ExtractionCheckpoint {

    /** 数据源实例（同 extraction_run.data_source_id） */
    private final String dataSourceId;

    /** 范围键（同 run.scope_key，模块路径） */
    private final String scopeKey;

    /** 访问模式（DXL/OSLC；同 scope 双模式可并存） */
    private final AccessMode accessMode;

    /** 推进方式（DOORS 首期固定 SNAPSHOT） */
    private CheckpointType type = CheckpointType.SNAPSHOT;

    /** 增量位置（CURSOR/TIMESTAMP 预留；SNAPSHOT 不用） */
    private String position;

    /** 最近一次成功快照 id —— diff 的 prev 基准，失败不推进 */
    private String lastSuccessSnapshotId;

    /** 最近一次尝试的快照 id（无论成败，审计用） */
    private String lastAttemptedSnapshotId;

    /** 最近一次 run id */
    private Long lastRunId;

    /** 乐观锁状态：IDLE / RUNNING */
    private String status = "IDLE";

    /** 最近一次失败原因 */
    private String errorMessage;

    public ExtractionCheckpoint(String dataSourceId, String scopeKey, AccessMode accessMode) {
        this.dataSourceId = dataSourceId;
        this.scopeKey = scopeKey;
        this.accessMode = accessMode;
    }

    public String dataSourceId() {
        return dataSourceId;
    }

    public String scopeKey() {
        return scopeKey;
    }

    public AccessMode accessMode() {
        return accessMode;
    }

    public CheckpointType type() {
        return type;
    }

    public void type(CheckpointType type) {
        this.type = type;
    }

    public String position() {
        return position;
    }

    public void position(String position) {
        this.position = position;
    }

    public String lastSuccessSnapshotId() {
        return lastSuccessSnapshotId;
    }

    public void lastSuccessSnapshotId(String v) {
        this.lastSuccessSnapshotId = v;
    }

    public String lastAttemptedSnapshotId() {
        return lastAttemptedSnapshotId;
    }

    public void lastAttemptedSnapshotId(String v) {
        this.lastAttemptedSnapshotId = v;
    }

    public Long lastRunId() {
        return lastRunId;
    }

    public void lastRunId(Long v) {
        this.lastRunId = v;
    }

    public String status() {
        return status;
    }

    public void status(String v) {
        this.status = v;
    }

    public String errorMessage() {
        return errorMessage;
    }

    public void errorMessage(String v) {
        this.errorMessage = v;
    }

    /** 若同一 scope 已在跑，返回 true */
    public boolean isRunning() {
        return "RUNNING".equals(status);
    }
}
