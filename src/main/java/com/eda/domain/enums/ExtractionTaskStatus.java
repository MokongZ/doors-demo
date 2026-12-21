package com.eda.domain.enums;

/** ExtractionTask 子状态机（Connector 侧，V5 §7.2） */
public enum ExtractionTaskStatus {
    /** 已发起 */
    REQUESTED,
    /** DXL 进程运行中 */
    EXTRACTING,
    /** 产物目录就绪（metadata.json 出现 = 就绪信号） */
    SNAPSHOT_READY,
    /** 进程非零退出或无 OK 标记 */
    FAILED,
    /** 被引擎取消（释放 license） */
    CANCELLED
}
