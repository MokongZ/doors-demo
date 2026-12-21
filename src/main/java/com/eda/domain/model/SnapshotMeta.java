package com.eda.domain.model;

import java.time.Instant;

/**
 * Snapshot 元数据（V5 §9）：落 {@code snapshot} 表，数据本体在 Store 目录。
 *
 * @param checksum 内容指纹（SHA-256 十六进制），与快照 id 的内容寻址口径一致：内容相同即相同校验和
 */
public record SnapshotMeta(
        String snapshotId,
        long runId,
        String dataSourceId,
        String scopeKey,
        String status, // CREATING / READY / RETENTION / DELETED
        String storageLocation,
        String checksum,
        long resourceCount,
        long relationCount,
        String sourceVersion, // baseline / view（DOORS 状态），MVP null
        Instant createdAt,
        Instant completedAt) {
    public static SnapshotMeta ready(
            String snapshotId,
            long runId,
            String dataSourceId,
            String scopeKey,
            String storageLocation,
            String checksum,
            long resourceCount) {
        return new SnapshotMeta(
                snapshotId,
                runId,
                dataSourceId,
                scopeKey,
                "READY",
                storageLocation,
                checksum,
                resourceCount,
                0,
                null,
                Instant.now(),
                Instant.now());
    }
}
