package com.eda.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * 投递通道配置（application.yml {@code eda.drop.*}）。
 *
 * @param autoExtract  快照上传后是否自动发起提取（默认 **true**：这条通道就是为了无人值守）
 * @param dataSourceId 投递通道对应的数据源实例（必须与 LocalDropConnector 注册的 id 一致）
 */
@ConfigurationProperties(prefix = "eda.drop")
public record DropProperties(Boolean autoExtract, String dataSourceId) {

    public DropProperties {
        if (autoExtract == null) {
            autoExtract = Boolean.TRUE;
        }
        if (dataSourceId == null || dataSourceId.isBlank()) {
            dataSourceId = "doors-dxl-drop";
        }
    }
}
