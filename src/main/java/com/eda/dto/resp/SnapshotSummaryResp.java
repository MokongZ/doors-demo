package com.eda.dto.resp;

import com.eda.persistence.entity.SnapshotEntity;
import com.eda.persistence.query.SnapshotAggregate;

import java.time.Instant;

/**
 * 快照概况（页面选择器 + 概览卡片）。
 *
 * <p>计数字段来自 DOORS 事实表现算（准确）；编排字段（runId/status/checksum）来自 {@code snapshot}
 * 目录表，历史快照可能在目录表开始写之前产生，此时为 null。
 */
public record SnapshotSummaryResp(
        String snapshotId,
        long objectCount,
        long deletedCount,
        long modifiedCount,
        long linkCount,
        Instant createdAt,
        /** 产出该快照的 run（目录表缺行时 null） */
        Long runId,
        /** 快照状态 READY / RETENTION / ...（目录表缺行时 null） */
        String status,
        /** 内容校验和 SHA-256（目录表缺行时 null） */
        String checksum) {

    public static SnapshotSummaryResp from(SnapshotAggregate agg, long linkCount) {
        return of(agg, null, linkCount);
    }

    public static SnapshotSummaryResp of(
            SnapshotAggregate agg, SnapshotEntity catalog, long linkCount) {
        return new SnapshotSummaryResp(
                agg.getSnapshotId(),
                nz(agg.getObjectCount()),
                nz(agg.getDeletedCount()),
                nz(agg.getModifiedCount()),
                linkCount,
                agg.getCreatedAt(),
                catalog == null ? null : catalog.getRunId(),
                catalog == null ? null : catalog.getStatus(),
                catalog == null ? null : catalog.getChecksum());
    }

    private static long nz(Long v) {
        return v == null ? 0L : v;
    }
}
