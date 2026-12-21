package com.eda.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * DXL 脚本安装配置（对应 {@code eda.dxl.*}）。
 *
 * <p>脚本模板打进 jar（{@code classpath:dxl/**}），启动时由
 * {@link com.eda.dxl.DxlScriptInstaller} 提取并渲染到 {@link #dir()}。
 * 之所以要"提取出来"，是因为 {@code doors.exe} 只能执行磁盘上的文件，
 * 而 DXL 没有字符串函数，输出目录在脚本里只能是字面量。
 *
 * @param dir 脚本安装目录（同时是 DXL 的产物输出目录）；留空则不提取
 */
@ConfigurationProperties(prefix = "eda.dxl")
public record DxlProperties(String dir) {
}
