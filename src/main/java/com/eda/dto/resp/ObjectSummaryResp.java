package com.eda.dto.resp;

import com.eda.persistence.entity.ExternalObjectEntity;

/** 对象列表行（不含正文/属性，减小列表体积） */
public record ObjectSummaryResp(
        long id,
        String externalId,
        long absoluteNumber,
        String heading,
        int level,
        String parentExternalId,
        boolean parentInScope,
        boolean deleted,
        boolean modified) {

    public static ObjectSummaryResp from(ExternalObjectEntity e) {
        return new ObjectSummaryResp(
                e.getId(),
                e.getExternalId(),
                e.getAbsoluteNumber() == null ? 0L : e.getAbsoluteNumber(),
                e.getHeading(),
                e.getObjectLevel() == null ? 0 : e.getObjectLevel(),
                e.getParentExternalId(),
                !Boolean.FALSE.equals(e.getParentInScope()),
                Boolean.TRUE.equals(e.getDeleted()),
                Boolean.TRUE.equals(e.getModified()));
    }
}
