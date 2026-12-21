package com.eda.persistence;

import com.eda.domain.model.ExternalResource;
import com.eda.domain.model.ExtractionScope;
import com.eda.persistence.entity.ExternalLinkEntity;
import com.eda.persistence.entity.ExternalObjectEntity;
import com.eda.persistence.entity.ExternalViewEntity;
import com.eda.persistence.query.ObjectQuery;
import com.eda.persistence.query.SnapshotAggregate;
import com.eda.store.DxlTsvParser;
import com.eda.store.LocalSnapshotStore;

import java.util.Iterator;
import java.util.List;
import java.util.Optional;

/**
 * DOORS 快照数据仓储（对象 + 链接事实表）。
 *
 * <p>写入幂等：同一 snapshotId 重复持久化会先清空再写入（replay / 重复 ingest 安全）。
 */
public interface DoorsDataRepository {

    /**
     * 流式落库一个快照的对象与链接；返回写入对象数。
     *
     * <p>按 part 写入：每个对象的 {@code module_path} 取自该 part 的 {@code #module} 头，
     * 而不是统一用 scope 的模块路径 —— 整库/项目范围下一个快照含多个模块，
     * 统一用 scope 会把 21 个模块压成一个。part 无模块信息（JSON 通道）时回退到 scope。
     */
    int persistSnapshot(
            String snapshotId,
            long runId,
            String dataSourceId,
            ExtractionScope scope,
            Iterator<LocalSnapshotStore.PartContent> parts);

    /** 写入快照的模块基线清单（按 part 归属模块；幂等：先删后插） */
    int persistBaselines(
            String snapshotId,
            long runId,
            ExtractionScope scope,
            Iterator<LocalSnapshotStore.PartContent> parts);

    /**
     * 写入快照的模块视图清单（按 part 归属模块；幂等：先删后插）。
     *
     * <p>只写视图名 —— DXL 侧取不到列定义（见 {@code external_view} 表注释）。
     */
    int persistViews(
            String snapshotId,
            long runId,
            ExtractionScope scope,
            Iterator<LocalSnapshotStore.PartContent> parts);

    /**
     * 读取快照的视图清单。
     *
     * <p>排序按 (module_path, view_name)，保证<b>同模块的视图相邻</b>（便于调用方分组）；
     * 但模块内视图名的先后取决于数据库 collation（H2 按码点、PG 按 locale），
     * <b>不要依赖具体行序</b> —— 需要确定顺序请调用方自行排序。
     */
    List<ExternalViewEntity> viewsOf(String snapshotId);

    /** 读取快照的基线清单 */
    java.util.List<com.eda.persistence.entity.ExternalBaselineEntity> baselinesOf(String snapshotId);

    /**
     * 删除快照的全部落库数据（对象/链接/基线），返回删除的对象行数。
     *
     * @return 删除的对象行数；快照不存在时返回 0
     */
    int deleteSnapshot(String snapshotId);

    /** 对象总数（按查询条件） */
    long countObjects(ObjectQuery query);

    /** 对象分页（absoluteNumber 升序） */
    List<ExternalObjectEntity> pageObjects(ObjectQuery query, int offset, int limit);

    /** 按主键取对象详情（主键在快照重导入后会变，仅适合页面内的临时链接） */
    Optional<ExternalObjectEntity> findObject(long id);

    /**
     * 按 {@code (快照, 模块, 绝对号)} 定位对象 —— 对外稳定标识。
     *
     * <p>绝对号只在模块内唯一，故整库/项目范围下必须带模块；{@code modulePath} 为 null 表示不限模块，
     * 此时可能返回多条（调用方需自行判定歧义）。
     */
    List<ExternalObjectEntity> findObjectsByAbs(String snapshotId, String modulePath, long absoluteNumber);

    /** 某对象的全部链接（按 direction 升序，即 IN 在前；调用方通常自行按方向分组） */
    List<ExternalLinkEntity> linksOf(String snapshotId, String ownerExternalId);

    /** 链接总数（direction = OUT / IN；null 表示全部） */
    long countLinks(String snapshotId, String direction);

    /** 有父对象的对象数（Hierarchy 覆盖度） */
    long countObjectsWithParent(String snapshotId);

    /** 非空属性 JSON 列表（Attribute 覆盖度；调用方解析并统计键值对数量） */
    List<String> attributesJsonOf(String snapshotId);

    /** 快照列表聚合（按生成时间倒序） */
    List<SnapshotAggregate> snapshotAggregates(int limit);

    /** 单个快照聚合 */
    SnapshotAggregate snapshotAggregate(String snapshotId);

    /** 快照内的模块路径列表（页面筛选用） */
    List<String> modulePaths(String snapshotId);
}
