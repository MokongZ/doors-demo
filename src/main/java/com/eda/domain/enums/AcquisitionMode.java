package com.eda.domain.enums;

/**
 * 采集执行方式 —— 同一条触发路径在不同部署形态下的两种落地方式。
 *
 * <p>这两种形态不是设计冗余，而是被 DOORS 的硬约束逼出来的：
 * <b>DXL 必须与本机 doors.exe 同机</b>，所以服务与 DOORS 分处两台机器时，
 * 「让 DOORS 侧产生新快照」这件事只能靠推送任务过去完成。
 */
public enum AcquisitionMode {
    /** 跨机推送：把导出任务推给 DOORS 机器上的 agent，由对端导出并回推 zip（当前双机形态） */
    AGENT,
    /** 同机直连：直接提交提取，由本机 DXL 连接器拉起 doors.exe（目标形态） */
    LOCAL
}
