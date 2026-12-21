package com.eda.persistence;

import com.eda.domain.model.ExternalChange;

import java.util.List;

/** 变更审计仓储（external_change 表） */
public interface ChangeRepository {

    /**
     * 批量保存一次 run 的全部变更行。
     *
     * @param sourceInstanceId 本次 run 的数据源实例（取自 run.dataSourceId，禁止写死常量：多数据源接入后会造成审计串源）
     */
    void saveAll(long runId, String sourceInstanceId, List<ExternalChange> changes);
}
