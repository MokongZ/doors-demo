package com.eda.persistence.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;

import lombok.Data;

import java.time.Instant;

/** external_link 表实体：链接事实（owner = 当前对象，direction 区分出链/入链） */
@Data
@TableName("external_link")
public class ExternalLinkEntity {

    @TableId(type = IdType.AUTO)
    private Long id;

    private String snapshotId;

    private Long runId;

    /** 当前对象（链接的持有者） */
    private String ownerExternalId;

    private Long ownerAbsNo;

    /** OUT=本对象为源；IN=本对象为目标 */
    private String direction;

    /** OUT：链接所在模块（linkset 名）；IN 无值（DXL LinkRef 无 module 句柄） */
    private String linkModule;

    /** OUT=目标模块；IN=源模块 */
    private String otherModule;

    private Long otherAbsNo;

    /** OUT 到基线的版本化目标（current 目标为 null） */
    private String otherVersion;

    private String relationType;

    private Instant createdAt;
}
