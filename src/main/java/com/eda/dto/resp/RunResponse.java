package com.eda.dto.resp;

import com.eda.domain.enums.ExtractionStatus;
import com.eda.domain.enums.ExtractionType;
import com.eda.domain.enums.TriggerType;
import com.eda.domain.model.ExtractionRun;

import java.time.Instant;
import java.util.List;

/** run 状态响应（GET /api/extractions/{id} / replay / 列表） */
public record RunResponse(
        Long id,
        String dataSourceId,
        String scopeKey,
        /** 主状态机当前状态 */
        ExtractionStatus status,
        String snapshotId,
        String previousSnapshotId,
        /**
         * 实际执行的提取类型（不是请求的类型）：INCREMENTAL 在无成功基线时会降级为 FULL，
         * 见 {@link ExtractionType} 的语义说明。
         */
        ExtractionType extractionType,
        /**
         * 触发来源：MANUAL（REST 提交）/ DROP（DOORS 机器投递快照后自动发起）/
         * SCHEDULED（预留）/ RETRY（重放）。用于区分「人点了一下」与「投递自动跑」。
         */
        TriggerType triggerType,
        /** 变更统计（供监控/对账） */
        long recordsCreated,
        long recordsUpdated,
        long recordsDeleted,
        Instant startedAt,
        Instant finishedAt,
        String errorMessage) {
    /** 单 run → 响应（null 安全） */
    public static RunResponse from(ExtractionRun r) {
        if (r == null) {
            return null;
        }
        return new RunResponse(
                r.id(),
                r.dataSourceId(),
                r.scopeKey(),
                r.status(),
                r.snapshotId(),
                r.previousSnapshotId(),
                r.type(),
                r.triggerType(),
                r.recordsCreated(),
                r.recordsUpdated(),
                r.recordsDeleted(),
                r.startedAt(),
                r.finishedAt(),
                r.errorMessage());
    }

    public static List<RunResponse> from(List<ExtractionRun> runs) {
        return runs.stream().map(RunResponse::from).toList();
    }
}
