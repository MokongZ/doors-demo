package com.eda.domain.model;

import com.eda.domain.enums.ExtractionType;
import com.eda.domain.enums.TriggerType;

/** 一次提取请求（V5 §6.1 ExtractionRequest）：入参归一（缺省 FULL + MANUAL） */
public record ExtractionRequest(
        /** 数据源实例标识（如 doors-plant-a） */
        String dataSourceId,
        /** 抽取范围（当前 = 单 Formal Module） */
        ExtractionScope scope,
        /** FULL/INCREMENTAL（缺省 FULL） */
        ExtractionType type,
        /** MANUAL/SCHEDULED/RETRY（缺省 MANUAL） */
        TriggerType triggerType) {
    public ExtractionRequest {
        if (type == null) {
            type = ExtractionType.FULL;
        }
        if (triggerType == null) {
            triggerType = TriggerType.MANUAL;
        }
    }
}
