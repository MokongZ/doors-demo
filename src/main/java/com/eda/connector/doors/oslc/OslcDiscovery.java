package com.eda.connector.doors.oslc;

import com.eda.config.OslcProperties;
import com.eda.exception.EdaException;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.ArrayList;
import java.util.List;

/**
 * OSLC 服务发现（标准流程，不写死 DOORS 端点）：
 *
 * <pre>
 *   GET {base}/rootservices            → 取 oslc_rm:serviceProviderCatalog
 *   GET {catalog}                      → 取 ServiceProvider（可能内联，也可能是引用）
 *   （ServiceProvider 内联 Service → QueryCapability → queryBase；若分开则再 GET Service）
 * </pre>
 *
 * <p>DOORS 9.6 的服务根（base）一般是 {@code http://<dwa-host>:<port>/dwa/rm}；具体路径随版本/补丁不同，
 * 所以这里全部通过文档发现，配置只需给 base URL。
 */
public class OslcDiscovery {

    private static final Logger log = LoggerFactory.getLogger(OslcDiscovery.class);

    private final OslcClient client;

    public OslcDiscovery(OslcClient client) {
        this.client = client;
    }

    /** 执行发现；spFilter 非空时按 URI/标题包含匹配选择 ServiceProvider */
    public OslcServiceInfo discover(String baseUrl, String spFilter) {
        String rootsUri = join(baseUrl, client.properties().rootservicesPath());
        OslcDocument roots = client.getRdf(rootsUri);
        String catalogUri = first(roots.allReferences("serviceProviderCatalog"));
        if (catalogUri == null) {
            catalogUri = first(roots.allReferences("serviceProvider"));
        }
        if (catalogUri == null) {
            throw new EdaException(
                    "no oslc_rm:serviceProviderCatalog found in rootservices ("
                            + rootsUri
                            + "); check eda.doors.oslc.base-url or inspect the document manually");
        }

        OslcDocument catalog = client.getRdf(catalogUri);
        List<OslcResource> providers = catalog.byType("ServiceProvider");
        if (providers.isEmpty()) {
            // catalog 只给了 ServiceProvider 引用：逐个取回
            for (String spUri : catalog.allReferences("serviceProvider")) {
                providers.addAll(client.getRdf(spUri).byType("ServiceProvider"));
            }
        }
        if (providers.isEmpty()) {
            throw new EdaException(
                    "no oslc:ServiceProvider found in catalog " + catalogUri + "; run the probe endpoint to inspect");
        }

        List<String> titles = new ArrayList<>();
        for (OslcResource p : providers) {
            titles.add(titleOf(p));
        }

        OslcResource chosen = choose(providers, spFilter);
        String queryBase = chosen.reference("queryBase");
        if (queryBase == null) {
            // Service 与 ServiceProvider 分离：再取一次 Service 文档
            String serviceUri = chosen.reference("service");
            if (serviceUri != null) {
                queryBase = first(client.getRdf(serviceUri).allReferences("queryBase"));
            }
        }
        if (queryBase == null) {
            throw new EdaException(
                    "no oslc:queryBase found for ServiceProvider "
                            + titleOf(chosen)
                            + "; run the probe endpoint to inspect the service document");
        }
        OslcServiceInfo info =
                new OslcServiceInfo(
                        rootsUri,
                        catalogUri,
                        List.copyOf(titles),
                        chosen.about(),
                        titleOf(chosen),
                        queryBase);
        log.info(
                "[oslc] discovery ok: catalog={} provider='{}' queryBase={}",
                catalogUri,
                info.serviceProviderTitle(),
                queryBase);
        return info;
    }

    /** 选择 ServiceProvider：filter 为空取第一个，否则按 URI/标题包含（忽略大小写）匹配 */
    private static OslcResource choose(List<OslcResource> providers, String filter) {
        if (filter == null || filter.isBlank()) {
            return providers.get(0);
        }
        String needle = filter.trim().toLowerCase();
        for (OslcResource p : providers) {
            String about = p.about() == null ? "" : p.about().toLowerCase();
            String title = titleOf(p).toLowerCase();
            if (about.contains(needle) || title.contains(needle)) {
                return p;
            }
        }
        throw new EdaException(
                "no ServiceProvider matched filter '"
                        + filter
                        + "'; available: "
                        + providers.stream().map(OslcDiscovery::titleOf).toList());
    }

    private static String titleOf(OslcResource r) {
        String t = r.literal("title");
        return t != null ? t : (r.about() == null ? "(untitled)" : r.about());
    }

    private static String join(String base, String path) {
        String b = base.endsWith("/") ? base.substring(0, base.length() - 1) : base;
        String p = path.startsWith("/") ? path.substring(1) : path;
        return b + "/" + p;
    }

    private static String first(List<String> values) {
        return values == null || values.isEmpty() ? null : values.get(0);
    }
}
