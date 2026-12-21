package com.eda.store;

import com.eda.domain.model.ExternalResource;
import com.eda.domain.model.SnapshotMeta;

import java.nio.file.Path;
import java.util.Iterator;
import java.util.NoSuchElementException;

/** Snapshot Store：不可变快照事实的登记 / 校验 / 读取。 MVP 为本地目录实现；未来可换对象存储（接口不变）。 */
public interface SnapshotStore {

    /**
     * 登记 Connector 已产出的原始导出目录为 Snapshot。 校验：metadata.json + part_*.json 可解析 + recordCount
     * 一致（SNAPSHOT_READY 门禁，V5 §9.3）。
     *
     * @param rawDir Connector 产出的目录（含 metadata.json / part_N.json）
     */
    SnapshotMeta ingest(Path rawDir, long runId, String dataSourceId, String scopeKey);

    /** 按 snapshotId 打开目录（供 diff 读取） */
    Path location(String snapshotId);

    /** 快照目录是否仍存在（checkpoint 可能指向已被删除的快照） */
    default boolean exists(String snapshotId) {
        return snapshotId != null && java.nio.file.Files.isDirectory(location(snapshotId));
    }

    /** Snapshot 内资源读取器：part 内按 absoluteNumber 升序（DXL 遍历保证），跨 part 顺序拼接 */
    Iterator<ExternalResource> resources(String snapshotId);

    /**
     * 逐 part 读出「模块归属 + 对象 + 该模块基线」。
     *
     * <p>多模块快照（整库 / 项目范围）必须走这个方法才能保留每个对象的所属模块；
     * {@link #resources(String)} 是它的扁平视图，适用于不需模块归属的场景（如 diff 归并）。
     */
    Iterator<LocalSnapshotStore.PartContent> parts(String snapshotId);

    /**
     * 快照中的模块基线清单（多模块快照下为各模块基线的并集）。
     *
     * <p>默认返回空列表，兼容不产生基线的通道（如 OSLC/drop 的 JSON 产物）。
     */
    default java.util.List<DxlTsvParser.BaselineInfo> baselines(String snapshotId) {
        return java.util.List.of();
    }

    /**
     * 删除快照的落库副本（快照目录）。
     *
     * <p>不可变语义依赖“快照一旦写入不再变”，但保留策略/人工确认后允许删除整份快照。
     *
     * @return 目录存在且删除成功返回 true；不存在返回 false
     */
    default boolean delete(String snapshotId) {
        return false;
    }

    /** 单资源读取（retrieve 后校验用） */
    static Iterator<ExternalResource> empty() {
        return new Iterator<>() {
            @Override
            public boolean hasNext() {
                return false;
            }

            @Override
            public ExternalResource next() {
                throw new NoSuchElementException();
            }
        };
    }
}
