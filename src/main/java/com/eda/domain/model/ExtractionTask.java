package com.eda.domain.model;

import com.eda.domain.enums.ExtractionTaskStatus;

/** Connector 侧提取任务（V5 §6.1 ExtractionTask），单机内存态 + 文件就绪探测 */
public record ExtractionTask(
        /** Connector 内唯一任务 id（= 渲染后 DXL 脚本/产物目录批次号） */
        String taskId,
        /** 归属的 extraction_run.id */
        long runId,
        /** 子状态机（REQUESTED…SNAPSHOT_READY/FAILED） */
        ExtractionTaskStatus status,
        /** 状态说明（失败时带退出码/输出尾部） */
        String message) {
    /** 状态更新便捷拷贝 */
    public ExtractionTask withStatus(ExtractionTaskStatus s, String msg) {
        return new ExtractionTask(taskId, runId, s, msg);
    }
}
