package com.eda.dto.req;

import com.eda.domain.enums.ExtractionType;
import com.eda.domain.enums.TriggerType;
import com.eda.domain.model.ExtractionRequest;
import com.eda.domain.model.ExtractionScope;

/** POST /api/extractions 请求体（缺省归一到 FULL + MANUAL；dataSourceId 缺省 doors-plant-a） */
public record RunRequest(
        /** 数据源实例标识（可空，默认 doors-plant-a） */
        String dataSourceId,
        /** DOORS 模块绝对路径（必填；scopeKey 主体） */
        String modulePath,
        /** 视图名（可空：空 = 整模块 MODULE 模式；非空 = 该视图可见对象 VIEW 模式） */
        String view,
        /** 是否纳入软删对象（缺省 false） */
        Boolean includeDeleted,
        /** FULL / INCREMENTAL（可空，默认 FULL） */
        ExtractionType type,
        /** MANUAL / SCHEDULED / RETRY（可空，默认 MANUAL） */
        TriggerType triggerType) {
    public ExtractionRequest toDomain() {
        String ds = dataSourceId == null || dataSourceId.isBlank() ? "doors-plant-a" : dataSourceId;
        if (modulePath == null || modulePath.isBlank()) {
            throw new IllegalArgumentException("modulePath is required");
        }
        return new ExtractionRequest(
                ds,
                new ExtractionScope(modulePath, view, Boolean.TRUE.equals(includeDeleted)),
                type == null ? ExtractionType.FULL : type,
                triggerType == null ? TriggerType.MANUAL : triggerType);
    }
}
