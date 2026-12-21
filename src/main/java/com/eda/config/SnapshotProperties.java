package com.eda.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

/** Snapshot Store 配置（application.yml eda.snapshot.*） */
@ConfigurationProperties(prefix = "eda.snapshot")
public record SnapshotProperties(
        /** 不可变快照存放根目录 */
        String storeDir,
        /** 成功快照保留天数（失败快照保留至人工确认） */
        int retentionDays,
        /** 快照投递目录：跨机 DXL 拓扑下 DOORS 机器上传的快照落在这里（见 SnapshotDropController / LocalDropConnector） */
        String dropDir) {

    public SnapshotProperties {
        if (dropDir == null || dropDir.isBlank()) {
            dropDir = "drop";
        }
    }
}
