package com.eda.domain.enums;

/** 一次采集触发的结果 */
public enum AcquisitionOutcome {
    /** 已下发（AGENT：任务已入通道；LOCAL：提取已提交，见 runId） */
    DISPATCHED,
    /** 已跳过（上一次还没跑完 / 通道里已有待执行任务）—— 不算失败，但必须能看见 */
    SKIPPED,
    /** 下发失败（配置错误、通道不可用、任务文件读不到等） */
    FAILED
}
