package com.eda.persistence.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;

import lombok.Data;

import java.time.Instant;

/** acquisition_request 表实体（MP 默认驼峰↔下划线） */
@Data
@TableName("acquisition_request")
public class AcquisitionEntity {

    /** 自增主键 */
    @TableId(type = IdType.AUTO)
    private Long id;

    private String dataSourceId;
    private String scopeKey;

    /** SCHEDULED / MANUAL（枚举 name()） */
    private String triggerType;

    /** AGENT / LOCAL（枚举 name()） */
    private String mode;

    /** DISPATCHED / SKIPPED / FAILED（枚举 name()） */
    private String outcome;

    /** LOCAL 方式下的下游 run；AGENT 方式为 null */
    private Long runId;

    private String message;

    /** 触发时刻 */
    private Instant requestedAt;
}
