package com.eda.persistence.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.eda.persistence.entity.ExternalObjectEntity;
import com.eda.persistence.query.SnapshotAggregate;

import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import java.util.List;

/** external_object Mapper（批量写入 + 快照聚合统计） */
@Mapper
public interface DoorsObjectMapper extends BaseMapper<ExternalObjectEntity> {

    /** 多值 INSERT 批量写入（调用方按批切分，建议 ≤200 条/批，避免单条语句过大） */
    @Insert(
            "<script>"
                    + "INSERT INTO external_object (snapshot_id, run_id, data_source_id, scope_key, module_path, view_name,"
                    + " external_id, absolute_number, heading, object_text, object_level, parent_external_id, parent_in_scope,"
                    + " deleted, modified, created_on, last_modified_on, attributes_json, content_hash) VALUES "
                    + "<foreach collection='list' item='e' separator=','>"
                    + "(#{e.snapshotId}, #{e.runId}, #{e.dataSourceId}, #{e.scopeKey}, #{e.modulePath}, #{e.viewName},"
                    + " #{e.externalId}, #{e.absoluteNumber}, #{e.heading}, #{e.objectText}, #{e.objectLevel},"
                    + " #{e.parentExternalId}, #{e.parentInScope}, #{e.deleted}, #{e.modified}, #{e.createdOn},"
                    + " #{e.lastModifiedOn}, #{e.attributesJson}, #{e.contentHash})"
                    + "</foreach>"
                    + "</script>")
    int insertBatch(@Param("list") List<ExternalObjectEntity> list);

    /** 快照维度聚合（对象数 / 软删数 / 修改数 / 生成时间），按时间倒序 */
    @Select(
            "SELECT snapshot_id,"
                    + " count(*) AS object_count,"
                    + " count(*) FILTER (WHERE deleted) AS deleted_count,"
                    + " count(*) FILTER (WHERE modified) AS modified_count,"
                    + " max(created_at) AS created_at"
                    + " FROM external_object"
                    + " GROUP BY snapshot_id"
                    + " ORDER BY max(created_at) DESC"
                    + " LIMIT #{limit}")
    List<SnapshotAggregate> selectSnapshotAggregates(@Param("limit") int limit);

    /** 单个快照聚合（页面默认展示最新快照时用） */
    @Select(
            "SELECT snapshot_id,"
                    + " count(*) AS object_count,"
                    + " count(*) FILTER (WHERE deleted) AS deleted_count,"
                    + " count(*) FILTER (WHERE modified) AS modified_count,"
                    + " max(created_at) AS created_at"
                    + " FROM external_object"
                    + " WHERE snapshot_id = #{snapshotId}"
                    + " GROUP BY snapshot_id")
    SnapshotAggregate selectSnapshotAggregate(@Param("snapshotId") String snapshotId);

    /**
     * 有父对象的对象数（Hierarchy 覆盖度）。
     *
     * <p>只用 SQL 判定“非空父引用”，不碰 JSON —— 保证 H2 与 PostgreSQL 都能跑。
     */
    @Select(
            "SELECT count(*) FROM external_object"
                    + " WHERE snapshot_id = #{snapshotId}"
                    + " AND parent_external_id IS NOT NULL AND parent_external_id <> ''")
    long countObjectsWithParent(@Param("snapshotId") String snapshotId);

    /**
     * 非空属性 JSON 的列表（Attribute 覆盖度）。
     *
     * <p>只取 {@code attributes_json} 一列，不拉整行：属性条数需要解析 JSON 才能数出来，
     * 而 JSON 函数在两个库上语法不同（PG 的 {@code jsonb_object_keys} 在 H2 不存在），
     * 所以解析放 Java 侧，SQL 只负责过滤出真正有属性的行。
     */
    @Select(
            "SELECT attributes_json FROM external_object"
                    + " WHERE snapshot_id = #{snapshotId}"
                    + " AND attributes_json IS NOT NULL AND attributes_json <> '' AND attributes_json <> '{}'")
    List<String> selectAttributesJson(@Param("snapshotId") String snapshotId);

    /** 快照内出现过的模块路径（页面筛选下拉） */
    @Select(
            "SELECT DISTINCT module_path FROM external_object"
                    + " WHERE snapshot_id = #{snapshotId} ORDER BY module_path")
    List<String> selectModulePaths(@Param("snapshotId") String snapshotId);
}
