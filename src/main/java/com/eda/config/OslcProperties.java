package com.eda.config;

/**
 * DOORS OSLC 连接配置（application.yml 的 eda.doors.oslc.*）。
 *
 * <p>DOORS 9.6 的 OSLC 提供方由 DOORS Web Access (DWA) 暴露，服务根通常是
 * {@code http://<dwa-host>:<port>/dwa/rm}；其余端点（catalog / serviceProvider / queryBase）由
 * rootservices 文档按 OSLC 标准自动发现，不需要在配置里写死。
 *
 * <p>属性名映射（identifier/title/text/...）刻意做成配置：DOORS 各版本/补丁暴露的属性名可能不同，
 * 现场先用 {@code GET /api/doors/oslc/probe} 看清真实属性名，再改配置，不需要改代码。
 */
public record OslcProperties(
        /** OSLC 服务根 URL，如 http://doors-server:8080/dwa/rm（留空则 OSLC connector 启动即报错） */
        String baseUrl,
        /** rootservices 相对路径（相对 baseUrl） */
        String rootservicesPath,
        /** 选择哪个 ServiceProvider（按 URI 或标题包含匹配；空 = 取第一个） */
        String serviceProviderFilter,
        /** 目标 Module 资源 URI（可选）：DOORS 里 Module 是一个可查询资源 */
        String moduleUri,
        /** 附加 oslc.where 表达式（可选，直接透传到查询串） */
        String where,
        /** oslc.select 选择器（默认 * = 全部属性） */
        String select,
        /** oslc.pageSize（服务端可能截断，按 nextPage 继续翻页） */
        int pageSize,
        /** TCP 连接超时（秒） */
        int connectTimeoutSeconds,
        /** 单次请求超时（秒） */
        int requestTimeoutSeconds,
        /** 代理策略：NONE（默认直连，避免被本机系统代理劫持）/ SYSTEM（用 JVM 默认代理）/ host:port（指定 HTTP 代理） */
        String proxy,
        /** 忽略自签证书与主机名校验（仅内网调试；生产应导入正式证书） */
        boolean insecureTls,
        /** 对象标识属性（DOORS OSLC 常用 dcterms:identifier） */
        String identifierProperty,
        /** 标题属性 */
        String titleProperty,
        /** 正文属性（DOORS 的 Object Text 常落在 dcterms:description） */
        String textProperty,
        /** 父对象属性（层级；无则 parentExternalId 为空） */
        String parentProperty,
        /** 层级属性（无则按 0 处理） */
        String levelProperty,
        /** 链接类型过滤：仅把关联到的模块 URI 中含该片段的引用当作业务链接（空 = 全部引用都算链接） */
        String linkUriFilter) {

    public OslcProperties {
        if (rootservicesPath == null || rootservicesPath.isBlank()) {
            rootservicesPath = "rootservices";
        }
        if (select == null || select.isBlank()) {
            select = "*";
        }
        if (pageSize <= 0) {
            pageSize = 200;
        }
        if (connectTimeoutSeconds <= 0) {
            connectTimeoutSeconds = 10;
        }
        if (requestTimeoutSeconds <= 0) {
            requestTimeoutSeconds = 120;
        }
        if (proxy == null || proxy.isBlank()) {
            proxy = "NONE";
        }
        if (identifierProperty == null || identifierProperty.isBlank()) {
            identifierProperty = "identifier";
        }
        if (titleProperty == null || titleProperty.isBlank()) {
            titleProperty = "title";
        }
        if (textProperty == null || textProperty.isBlank()) {
            textProperty = "description";
        }
        if (parentProperty == null || parentProperty.isBlank()) {
            parentProperty = "parent";
        }
        if (levelProperty == null || levelProperty.isBlank()) {
            levelProperty = "level";
        }
    }

    /** 全默认实例（yml 未配置 eda.doors.oslc 时兜底；baseUrl 为空 → OSLC 提取时给出明确报错） */
    public static OslcProperties defaults() {
        return new OslcProperties(
                null, null, null, null, null, null, 0, 0, 0, null, false, null, null, null, null, null, null);
    }
}
