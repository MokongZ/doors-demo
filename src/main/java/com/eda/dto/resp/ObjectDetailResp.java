package com.eda.dto.resp;

import java.util.List;
import java.util.Map;

/** 对象详情（含正文、自定义属性、出/入链） */
public record ObjectDetailResp(
        long id,
        String snapshotId,
        String modulePath,
        String viewName,
        String externalId,
        long absoluteNumber,
        String heading,
        String text,
        int level,
        String parentExternalId,
        boolean parentInScope,
        boolean deleted,
        boolean modified,
        long createdOn,
          /** 源端最后修改时间（epoch 毫秒）；null = 未知（DXL 默认不导出该列，见 ExternalResource） */
          Long lastModifiedOn,
        Map<String, String> attributes,
        List<LinkResp> outLinks,
        List<LinkResp> inLinks) {}
