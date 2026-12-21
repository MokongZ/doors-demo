package com.eda.domain.model;

import com.eda.domain.enums.AcquisitionMode;
import com.eda.domain.enums.AcquisitionOutcome;
import com.eda.domain.enums.TriggerType;

import java.time.Instant;

/**
 * 一次「采集触发」的留痕（调度自动触发或人工手动触发）。
 *
 * <p><b>为什么单独记一张表</b>：无人值守最怕的不是失败，而是<b>失败了没人知道</b>。
 * 提取运行（{@code extraction_run}）记的是"摄入"这件事；而在跨机形态下，
 * "让 DOORS 产生新快照"是另一件事（推送任务给 agent），它不产生 run，
 * 若只写日志，就只能靠人去看日志文件。本记录让"调度到底有没有在跑、跑成没跑成"
 * 变成一个可查询的事实。
 *
 * @param id           自增主键
 * @param dataSourceId 数据源实例
 * @param scopeKey     范围键
 * @param triggerType  触发来源（SCHEDULED / MANUAL）
 * @param mode         执行方式
 * @param outcome      结果
 * @param runId        LOCAL 方式下提交出的 run；AGENT 方式为 null（run 要等对端回推后才产生）
 * @param message      说明（跳过/失败原因，或关联信息）
 * @param requestedAt  触发时刻
 */
public record AcquisitionRecord(
        Long id,
        String dataSourceId,
        String scopeKey,
        TriggerType triggerType,
        AcquisitionMode mode,
        AcquisitionOutcome outcome,
        Long runId,
        String message,
        Instant requestedAt) {}
