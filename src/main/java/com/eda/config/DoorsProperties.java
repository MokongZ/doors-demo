package com.eda.config;

import com.eda.domain.enums.AccessMode;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * DOORS 运行环境配置（V5 §14.3；对应 application.yml eda.doors.*）。
 *
 * <p>两种访问模式共用同一套实例配置：{@code accessMode=OSLC}（默认）走 HTTP，适合服务与 DOORS 分机部署；
 * {@code accessMode=DXL} 走本机 doors.exe 批处理，作为全量镜像兜底。切换模式只需改一个配置项。
 */
@ConfigurationProperties(prefix = "eda.doors")
public record DoorsProperties(
        /** 数据源实例标识（注册到连接器注册表，缺省 doors-plant-a） */
        String dataSourceId,
        /** 访问模式：OSLC（默认，跨机 HTTP）/ DXL（同机批处理） */
        AccessMode accessMode,
        /** DOORS 9.6 doors.exe 绝对路径（仅 DXL 模式使用；引擎须跑在 DOORS 客户端机） */
        String doorsExe,
        /** 批处理/OSLC 统一账号 */
        String user,
        /** 密码（DXL 为批处理密码；OSLC 为 HTTP Basic 密码） */
        String password,
        /** DXL 导出脚本路径（默认 dxl/export_snapshot.dxl；产物为 TSV，见 DxlTsvParser） */
        String exportScript,
        /** DOORS 产物暂存目录 */
        String workDir,
        /** 每分片对象数 */
        int chunkSize,
        /** 提取轮询超时（分钟） */
        int timeoutMinutes,
        /** 是否启用 DOORS Connector（false = registry 空，本机无 DOORS 时） */
        boolean enabled,
        /** OSLC 连接配置（accessMode=OSLC 时生效） */
        OslcProperties oslc) {

    public DoorsProperties {
        if (dataSourceId == null || dataSourceId.isBlank()) {
            dataSourceId = "doors-plant-a";
        }
        if (accessMode == null) {
            accessMode = AccessMode.OSLC;
        }
        if (oslc == null) {
            oslc = OslcProperties.defaults();
        }
    }
}
