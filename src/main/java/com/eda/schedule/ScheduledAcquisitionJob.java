package com.eda.schedule;

import com.eda.domain.enums.TriggerType;
import com.eda.domain.model.AcquisitionRecord;
import com.eda.service.AcquisitionService;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

/**
 * 定时采集：按固定间隔触发一次采集。
 *
 * <p>用<b>固定间隔</b>（上一轮结束→本轮开始）而非"到点就发"：一轮采集必须等对端把 zip
 * 推回来才算走完，耗时随 DOORS 侧数据量增长。固定间隔天然不堆叠，再加一层
 * "忙则跳过"（见 {@code AcquisitionService}）双保险。
 *
 * <p>{@link #runOnce()} 是调度器调用的唯一入口；测试里也可以直接调用它，
 * 不必真的等一个调度周期。
 */
@Component
public class ScheduledAcquisitionJob {

    private static final Logger log = LoggerFactory.getLogger(ScheduledAcquisitionJob.class);

    private final AcquisitionService acquisitionService;

    public ScheduledAcquisitionJob(AcquisitionService acquisitionService) {
        this.acquisitionService = acquisitionService;
    }

    /** 执行一次采集。调度周期由 {@link SchedulingConfig} 编程式注册（避免 @Scheduled 的时间字符串解析歧义）。 */
    public void runOnce() {
        AcquisitionRecord record = acquisitionService.acquire(TriggerType.SCHEDULED);
        log.info(
                "[schedule] 定时采集结束: outcome={} mode={} scope={} runId={} message={}",
                record.outcome(),
                record.mode(),
                record.scopeKey(),
                record.runId(),
                record.message());
    }
}
