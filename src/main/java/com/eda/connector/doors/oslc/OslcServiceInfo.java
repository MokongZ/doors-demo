package com.eda.connector.doors.oslc;

import java.util.List;

/** OSLC 服务发现结果（rootservices → catalog → ServiceProvider → queryBase）。 */
public record OslcServiceInfo(
        /** rootservices 文档地址（发现入口） */
        String rootservicesUri,
        /** ServiceProviderCatalog 地址 */
        String catalogUri,
        /** catalog 里看到的全部 ServiceProvider 标题（多库/多项目时用于选目标） */
        List<String> providerTitles,
        /** 选中的 ServiceProvider URI */
        String serviceProviderUri,
        /** 选中的 ServiceProvider 标题 */
        String serviceProviderTitle,
        /** 查询能力基地址（oslc:queryBase），对象分页查询的起点 */
        String queryBaseUri) {}
