package com.eda.domain.enums;

/** 变更类型 */
public enum ChangeType {
    /** 新出现（含软删对象恢复可见） */
    CREATE,
    /** 内容/属性/层级变化 */
    UPDATE,
    /** 消失或标记软删（由 includeDeleted 语义决定） */
    DELETE
}
