package com.eda.domain.enums;

/** 触发类型 */
public enum TriggerType {
    /** 定时调度（MVP 未接调度器，预留） */
    SCHEDULED,
    /** 手动（REST 提交，默认） */
    MANUAL,
    /** 投递事件触发（DOORS 机器上传快照后由服务自动发起，见 DropAutoExtractService） */
    DROP,
    /** 失败/取消后重放 */
    RETRY
}
