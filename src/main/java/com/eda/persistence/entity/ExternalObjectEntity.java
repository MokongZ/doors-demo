package com.eda.persistence.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;

import lombok.Data;

import java.time.Instant;

/** external_object 表实体：快照对象事实（一次快照一行，snapshot_id 隔离） */
@Data
@TableName("external_object")
public class ExternalObjectEntity {

    @TableId(type = IdType.AUTO)
    private Long id;

    /** 所属快照 */
    private String snapshotId;

    /** 产出该快照的 run */
    private Long runId;

    private String dataSourceId;

    /** 范围键（modulePath 或 modulePath#view） */
    private String scopeKey;

    /** DOORS 模块全路径 */
    private String modulePath;

    /** 视图名（MODULE 模式为 null） */
    private String viewName;

    /** DOORS 对象标识（模块前缀+绝对号） */
    private String externalId;

    /** 模块内绝对号（diff 排序键） */
    private Long absoluteNumber;

    private String heading;

    /** 对象正文（TEXT，可能较长） */
    private String objectText;

    private Integer objectLevel;

    private String parentExternalId;

    /** 父对象是否也在范围内（false = 被视图过滤，parentExternalId 仍为真实父） */
    private Boolean parentInScope;

    private Boolean deleted;

    /** 自最近基线是否被修改 */
    private Boolean modified;

    private Long createdOn;

    private Long lastModifiedOn;

    /** 自定义属性（JSON 对象字符串：{"name":"value"}） */
    private String attributesJson;

    /** 内容哈希（与 diff 的 UPDATE 判定一致） */
    private String contentHash;

    private Instant createdAt;
}
