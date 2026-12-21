package com.eda.persistence.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;

import lombok.Data;

/** external_change 表实体（扁平化变更审计行：RESOURCE 用 external_id 列，RELATION 用 target/relation 列） */
@Data
@TableName("external_change")
public class ChangeEntity {

    @TableId(type = IdType.AUTO)
    private Long id;

    /** 归属 run（外键，级联删除） */
    private Long runId;

    /** RESOURCE / RELATION */
    private String subjectType;

    /** CREATE / UPDATE / DELETE */
    private String changeType;

    /** 源系统（DOORS_CLASSIC） */
    private String sourceSystem;

    /** 源实例 id（doors-plant-a） */
    private String sourceInstanceId;

    /** 资源类型（REQUIREMENT） */
    private String resourceType;

    /** RESOURCE 主体所属 DOORS 模块绝对路径（整库范围下定位对象的一半，见 schema.sql 注释） */
    private String modulePath;

    /** RESOURCE 主体 external id（仅模块内唯一） */
    private String externalId;

    /** RELATION 侧：目标资源类型 */
    private String targetResourceType;

    /** RELATION 侧：目标 external id */
    private String targetExternalId;

    /** RELATION 侧：关系类型（linkModule） */
    private String relationType;

    /** 变更前内容哈希（审计） */
    private String beforeHash;

    /** 变更后内容哈希 */
    private String afterHash;

    /** 原始内容引用（快照 part / 行号，预留） */
    private String payloadRef;
}
