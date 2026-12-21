package com.eda.persistence.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;

import lombok.Data;

import java.time.Instant;

/** extraction_checkpoint 表实体（推进基线；唯一键 dataSourceId+scopeKey+accessMode 见 schema） */
@Data
@TableName("extraction_checkpoint")
public class CheckpointEntity {

    @TableId(type = IdType.AUTO)
    private Long id;

    private String dataSourceId;
    private String scopeKey;
    private String accessMode;

    /** 推进方式：SNAPSHOT（枚举 name()） */
    private String checkpointType;

    /** 增量位置（预留） */
    private String position;

    /** 最近成功快照（diff 基准） */
    private String lastSuccessSnapshotId;

    /** 最近尝试快照 */
    private String lastAttemptedSnapshotId;

    private Long lastRunId;

    /** 乐观锁：IDLE / RUNNING */
    private String status;

    private String errorMessage;

    /** 更新时间（insert 走 DB DEFAULT now()） */
    private Instant updatedAt;
}
