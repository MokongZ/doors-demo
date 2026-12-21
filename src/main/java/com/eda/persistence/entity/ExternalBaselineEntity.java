package com.eda.persistence.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.time.Instant;

/** 模块基线（对应表 {@code external_baseline}）。 */
@Data
@TableName("external_baseline")
public class ExternalBaselineEntity {
    @TableId(type = IdType.AUTO)
    private Long id;
    private String snapshotId;
    private Long runId;
    private String modulePath;
    private String major;
    private String minor;
    private String suffix;
    private String label;
    private String annotation;
    private String createdBy;
    private String baselineDate;
    private Instant createdAt;
}
