package com.eda.persistence.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;

import lombok.Data;

import java.time.Instant;

/**
 * external_view 表实体：模块内的视图清单。
 *
 * <p>只存<b>视图名</b>：DXL 侧取不到列定义（探针 p93~p96 穷举确认），所以这里不是"视图定义"，
 * 而是"该模块存在哪些视图"。列定义若将来可用，另开表，不要往这里塞。
 */
@Data
@TableName("external_view")
public class ExternalViewEntity {

    @TableId(type = IdType.AUTO)
    private Long id;

    private String snapshotId;

    private Long runId;

    /** 视图所属模块绝对路径（整库范围下必须按 part 归属写，不能统一用 scope） */
    private String modulePath;

    /** 视图名 */
    private String viewName;

    private Instant createdAt;
}
