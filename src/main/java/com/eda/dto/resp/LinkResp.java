package com.eda.dto.resp;

import com.eda.persistence.entity.ExternalLinkEntity;

/** 链接行（direction OUT=出链；IN=入链） */
public record LinkResp(
        String direction,
        String linkModule,
        String otherModule,
        Long otherAbsNo,
        String otherVersion,
        String relationType) {

    public static LinkResp from(ExternalLinkEntity e) {
        return new LinkResp(
                e.getDirection(),
                e.getLinkModule(),
                e.getOtherModule(),
                e.getOtherAbsNo(),
                e.getOtherVersion(),
                e.getRelationType());
    }
}
