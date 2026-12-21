package com.eda.web.debug;

import com.eda.config.DoorsProperties;
import com.eda.config.OslcProperties;
import com.eda.connector.doors.oslc.OslcClient;
import com.eda.connector.doors.oslc.OslcDiscovery;
import com.eda.connector.doors.oslc.OslcDocument;
import com.eda.connector.doors.oslc.OslcResource;
import com.eda.connector.doors.oslc.OslcServiceInfo;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * OSLC 现场诊断端点。
 *
 * <p>服务与 DOORS 分机部署时，配置对不对只能靠现场核对；这里把「发现链 + 首页响应 + 样例对象的真实属性名」
 * 一次性打出来，避免反复改代码试错：
 *
 * <pre>
 *   GET /api/doors/oslc/probe?limit=5
 * </pre>
 *
 * 返回体（成功）：config / discovery / firstPageUrl / sampleObjects（每条的 nodeType、literals、references、属性和 URI）。
 * 失败时返回 {@code {"error": "..."}}（HTTP 200），方便直接看原因而不是 500 堆栈。
 */
@DebugOnly(
        "OSLC 通路可行性探针：用于确认/排除跨机 OSLC（DWA）是否可用。方案已定走 DXL，本探针只在需要重新评估 OSLC 时才用，可删。")
@RestController
@RequestMapping("/api/doors/oslc")
public class OslcProbeController {

    /** 样例对象里返回的属性值最大长度（防止大文本刷屏） */
    private static final int VALUE_LIMIT = 300;

    private final DoorsProperties props;

    public OslcProbeController(DoorsProperties props) {
        this.props = props;
    }

    /** 探测 OSLC 服务发现与样例对象属性（只读，不落库、不建快照） */
    @GetMapping("/probe")
    public Map<String, Object> probe(@RequestParam(defaultValue = "5") int limit) {
        Map<String, Object> out = new LinkedHashMap<>();
        OslcProperties oslc = props.oslc();
        out.put(
                "config",
                Map.of(
                        "baseUrl", nullToEmpty(oslc.baseUrl()),
                        "rootservicesPath", oslc.rootservicesPath(),
                        "serviceProviderFilter", nullToEmpty(oslc.serviceProviderFilter()),
                        "pageSize", oslc.pageSize(),
                        "select", oslc.select(),
                        "where", nullToEmpty(oslc.where()),
                        "proxy", oslc.proxy(),
                        "insecureTls", oslc.insecureTls(),
                        "user", nullToEmpty(props.user())));
        try {
            OslcClient client = new OslcClient(props.user(), props.password(), oslc);
            OslcServiceInfo service = new OslcDiscovery(client).discover(oslc.baseUrl(), oslc.serviceProviderFilter());
            out.put("discovery", service);

            String queryBase =
                    oslc.moduleUri() == null || oslc.moduleUri().isBlank()
                            ? service.queryBaseUri()
                            : oslc.moduleUri();
            String firstPage =
                    queryBase
                            + (queryBase.contains("?") ? "&" : "?")
                            + "oslc.pageSize="
                            + oslc.pageSize()
                            + "&oslc.select=*";
            out.put("firstPageUrl", firstPage);

            OslcDocument doc = client.getRdf(firstPage);
            List<Map<String, Object>> samples = new ArrayList<>();
            for (OslcResource r : doc.resources()) {
                if (samples.size() >= limit) {
                    break;
                }
                samples.add(describe(r));
            }
            out.put("resourceCount", doc.resources().size());
            out.put("sampleObjects", samples);
            out.put("nextPage", doc.allReferences("nextPage"));
        } catch (Exception e) {
            out.put("error", e.getMessage());
        }
        return out;
    }

    // ------------------------------------------------------------------

    private static Map<String, Object> describe(OslcResource r) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("about", r.about());
        m.put("nodeType", r.nodeType());
        m.put("types", r.references("type"));
        m.put("literals", truncate(r.literals()));
        m.put("references", r.references());
        m.put("propertyUris", r.propertyUris());
        return m;
    }

    private static Map<String, Object> truncate(Map<String, List<String>> values) {
        Map<String, Object> out = new LinkedHashMap<>();
        values.forEach(
                (k, v) -> {
                    List<String> trimmed = new ArrayList<>();
                    for (String s : v) {
                        trimmed.add(s.length() > VALUE_LIMIT ? s.substring(0, VALUE_LIMIT) + "..." : s);
                    }
                    out.put(k, trimmed.size() == 1 ? trimmed.get(0) : trimmed);
                });
        return out;
    }

    private static String nullToEmpty(String s) {
        return s == null ? "" : s;
    }
}
