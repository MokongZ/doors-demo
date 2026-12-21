package com.eda.persistence;

import com.eda.domain.model.AcquisitionRecord;

import java.util.List;

/** 采集触发留痕仓储 */
public interface AcquisitionRepository {

    /** 追加一条触发记录 */
    AcquisitionRecord save(AcquisitionRecord record);

    /**
     * 最近若干条（新→旧）。
     *
     * @param limit 上限，调用方负责给合理值（内部会夹到 1..500）
     */
    List<AcquisitionRecord> recent(int limit);

    /** 最近一次成功下发的时刻；从未下发过则空 */
    java.util.Optional<AcquisitionRecord> lastDispatched();
}
