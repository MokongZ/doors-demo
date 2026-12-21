package com.eda.persistence.query;

import lombok.Data;

import java.time.Instant;

/** 快照维度聚合结果（external_object GROUP BY snapshot_id） */
@Data
public class SnapshotAggregate {

    private String snapshotId;
    private Long objectCount;
    private Long deletedCount;
    private Long modifiedCount;
    private Instant createdAt;
}
