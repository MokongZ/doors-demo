package com.eda.dto.resp;

import com.eda.persistence.entity.ExternalBaselineEntity;

/**
 * 基线清单响应（模块级元数据）。
 *
 * @param label      major.minor[.suffix] 的可读形式
 * @param annotation 基线标注（自由文本，可能为空）
 * @param user       基线创建人
 * @param date       基线日期（DOORS 原始文本，如 {@code 10 September 2026}）
 */
public record BaselineResp(
        String snapshotId,
        String modulePath,
        String major,
        String minor,
        String suffix,
        String label,
        String annotation,
        String user,
        String date) {

    public static BaselineResp from(ExternalBaselineEntity e) {
        return new BaselineResp(
                e.getSnapshotId(),
                e.getModulePath(),
                e.getMajor(),
                e.getMinor(),
                e.getSuffix(),
                e.getLabel(),
                e.getAnnotation(),
                e.getCreatedBy(),
                e.getBaselineDate());
    }
}
