package com.eda.persistence;

import com.eda.domain.model.SnapshotMeta;
import com.eda.persistence.entity.SnapshotEntity;

import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/** 快照目录仓储（snapshot 表）：记录每个快照的编排元数据 */
public interface SnapshotCatalogRepository {

    /**
     * 写入快照目录行；已存在则不动（同一内容寻址快照可能被多次 ingest / replay，必须幂等）。
     *
     * @return true = 新写入；false = 已存在（跳过）
     */
    boolean saveIfAbsent(SnapshotMeta meta);

    Optional<SnapshotEntity> findById(String snapshotId);

    /** 批量取（避免列表接口 N+1） */
    Map<String, SnapshotEntity> byIds(Collection<String> snapshotIds);

    /** 按创建时间倒序 */
    List<SnapshotEntity> recent(int limit);

    /** 删除快照目录行（快照下架时调用） */
    void deleteById(String snapshotId);
}
