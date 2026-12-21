package com.eda.persistence.query;

/** 对象查询条件（null 字段表示不过滤） */
public record ObjectQuery(
        /** 快照 id（必填） */
        String snapshotId,
        /** 模块路径（可选） */
        String modulePath,
        /** 关键字：匹配 heading 或 externalId（可选） */
        String keyword,
        /** 软删过滤（可选，null=全部） */
        Boolean deleted,
        /** 基线修改过滤（可选，null=全部） */
        Boolean modified) {}
