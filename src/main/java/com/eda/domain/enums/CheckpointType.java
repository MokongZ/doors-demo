package com.eda.domain.enums;

/** Checkpoint 类型（V5 §10.1）：DOORS 首期 = SNAPSHOT */
public enum CheckpointType {
    /** 快照式推进基线（DOORS 全量 diff 用） */
    SNAPSHOT,
    /** 游标式增量位置（预留 OSLC） */
    CURSOR,
    /** 时间戳式增量位置（预留 OSLC） */
    TIMESTAMP,
    /** 无推进（一次性/手动） */
    NONE
}
