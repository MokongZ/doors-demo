package com.eda.persistence;

import com.eda.domain.enums.AccessMode;
import com.eda.domain.model.ExtractionCheckpoint;

import java.util.Optional;

/** Checkpoint 仓储（推进基线；唯一键 dataSource+scope+accessMode） */
public interface CheckpointRepository {

    /** 按唯一键查推进基线（无则引擎新建） */
    Optional<ExtractionCheckpoint> findBy(
            String dataSourceId, String scopeKey, AccessMode accessMode);

    /** upsert（存在则更新，不存在则插入） */
    ExtractionCheckpoint save(ExtractionCheckpoint checkpoint);

    /**
     * 清除指向该快照的推进基线（快照被删除时调用）。
     *
     * <p>为什么必须做：checkpoint 记录的是「上次成功快照 id」，引擎下次运行会去读它的内容做 diff。
     * 若该快照已被删除，读取会抛「快照目录不存在」，导致这个 scope <b>永久无法再运行</b>。
     * 清空后下次运行为全新基线（FULL 语义），而不是把任务卡死。
     *
     * @return 受影响的 checkpoint 行数
     */
    int clearSnapshotReferences(String snapshotId);
}
