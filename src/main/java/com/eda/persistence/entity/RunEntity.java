package com.eda.persistence.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;

import lombok.Data;

import java.time.Instant;

/** extraction_run 表实体（领域 ExtractionRun 的持久化映射；字段名与表列一一对应，MP 默认驼峰↔下划线） */
@Data
@TableName("extraction_run")
public class RunEntity {

    /** 自增主键 */
    @TableId(type = IdType.AUTO)
    private Long id;

    /** 数据源实例标识 */
    private String dataSourceId;

    /** 范围键（模块路径） */
    private String scopeKey;

    /** FULL / INCREMENTAL（枚举 name()） */
    private String extractionType;

    /** MANUAL / SCHEDULED / RETRY */
    private String triggerType;

    /** 本次摄入快照 */
    private String snapshotId;

    /** diff 基准（上次成功快照） */
    private String previousSnapshotId;

    /** 开始时间（DB DEFAULT now()） */
    private Instant startedAt;

    /** 终态时间（SUCCEEDED/FAILED/CANCELLED 时置） */
    private Instant finishedAt;

    /** 状态（枚举 name()） */
    private String status;

    private Long recordsCreated;
    private Long recordsUpdated;
    private Long recordsDeleted;

    /** 失败原因 */
    private String errorMessage;
}
