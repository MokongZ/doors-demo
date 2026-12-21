package com.eda.domain.enums;

/** ExtractionRun 主状态机（V5 §7.1） */
public enum ExtractionStatus {
    /** 已提交待执行 */
    REQUESTED,
    /** 源端提取中（DXL 进程运行 / 引擎轮询） */
    EXTRACTING,
    /** Snapshot 校验就绪（可重放切入点） */
    SNAPSHOT_READY,
    /** 与上次成功快照比对中 */
    DIFFING,
    /** 变更投递中 */
    DELIVERING,
    /** 成功（此时才推进 checkpoint） */
    SUCCEEDED,
    /** 失败（保留 snapshot，允许 replay） */
    FAILED,
    /** 取消（超时/中断） */
    CANCELLED
}
