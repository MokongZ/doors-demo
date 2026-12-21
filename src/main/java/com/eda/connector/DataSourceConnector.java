package com.eda.connector;

import com.eda.domain.model.ExtractionRequest;
import com.eda.domain.model.ExtractionTask;

import java.nio.file.Path;

/** 数据源连接器 —— 异步提取生命周期契约（V5 §6.1）。 Connector 只负责「产出 Snapshot 原始目录」，不做 diff / 不做业务字段映射。 */
public interface DataSourceConnector {

    /** 注册标识（对应 application 中 data source id，如 doors-plant-a） */
    String dataSourceId();

    /** 发起一次提取，返回任务（立即返回；实际提取异步推进） */
    ExtractionTask startExtraction(ExtractionRequest request, long runId);

    /** 查询任务状态（引擎轮询直至 SNAPSHOT_READY / FAILED） */
    ExtractionTask getStatus(ExtractionTask task);

    /** 任务就绪后取回原始导出目录（Snapshot 布局，见 V5 §9.2 / export.dxl 契约） */
    Path retrieve(ExtractionTask task);

    /** 取消（释放 DXL license slot 等资源） */
    void cancel(ExtractionTask task);
}
