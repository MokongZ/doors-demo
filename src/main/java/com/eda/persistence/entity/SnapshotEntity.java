package com.eda.persistence.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;

import lombok.Data;

import java.time.Instant;

/**
 * snapshot 表实体（执行编排层的快照目录）。
 *
 * <p>与 DOORS 数据层（external_object / external_link / external_baseline）的分工：
 * <ul>
 *   <li>本表 = 编排元数据：属于哪个 run / 数据源 / scope、状态、存储位置、内容校验和、条数
 *   <li>事实表 = 数据本体：对象/链接/基线内容
 * </ul>
 *
 * <p>修复前本表<b>零行</b>：{@code LocalSnapshotStore.ingest} 已返回完整的 {@code SnapshotMeta}，但没有任何
 * 代码把它写进来，导致「快照目录」只存在于文件系统，「某快照是哪个 run 产出的、是否完整」无从查询。
 */
@Data
@TableName("snapshot")
public class SnapshotEntity {

    /** 快照 id（内容寻址派生，外部指定，非自增） */
    @TableId(value = "snapshot_id", type = IdType.INPUT)
    private String snapshotId;

    /** 产出该快照的 run */
    private Long runId;

    /** 数据源实例 */
    private String dataSourceId;

    /** 提取范围键（modulePath 或 modulePath#viewName；整库为 DATABASE） */
    private String scopeKey;

    /** CREATING / READY / RETENTION / DELETED */
    private String status;

    /** 快照目录绝对路径 */
    private String storageLocation;

    /** 内容 SHA-256（64 位十六进制，与 store 的内容指纹一致） */
    private String checksum;

    /** 对象条数 */
    private Long resourceCount;

    /** 链接条数 */
    private Long relationCount;

    /** 源端版本（DOORS 基线/视图，M0 为 null） */
    private String sourceVersion;

    private Instant createdAt;

    private Instant completedAt;
}
