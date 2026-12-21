package com.eda.domain.model;

import com.eda.domain.enums.ChangeSubjectType;
import com.eda.domain.enums.ChangeType;

/**
 * 一次变更事件（V5 §5 ExternalChange，MVP 资源侧）。 供 ChangeDetector → DeliveryPort 流式传递；beforeHash/afterHash
 * 供审计。
 */
public record ExternalChange(
        /** 主体类型（MVP 仅 RESOURCE） */
        ChangeSubjectType subjectType,
        /** 变更方向（CREATE/UPDATE/DELETE） */
        ChangeType type,
        /** 变更后的资源内容（DELETE 时为最后一次快照中的旧值） */
        ExternalResource resource,
        /** 上一快照内容哈希（首见=null） */
        String beforeHash,
        /** 本次内容哈希 */
        String afterHash) {
    /** 资源变更便捷构造（subjectType 恒为 RESOURCE） */
    public static ExternalChange of(
            ChangeType type, ExternalResource resource, String beforeHash, String afterHash) {
        return new ExternalChange(
                ChangeSubjectType.RESOURCE, type, resource, beforeHash, afterHash);
    }
}
