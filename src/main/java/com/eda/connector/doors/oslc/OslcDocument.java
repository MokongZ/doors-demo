package com.eda.connector.doors.oslc;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * 一次 OSLC GET 的解析结果（RDF/XML 文档 = 若干资源）。
 *
 * <p>OSLC 的 rootservices / catalog / query 响应都是"平坦的资源列表"，这里只做统一承载 + 查找辅助。
 */
public record OslcDocument(
        /** 请求 URL（解析失败时用于报错定位） */
        String requestUri,
        /** 文档中的顶层资源 */
        List<OslcResource> resources) {

    /** 按节点类型过滤（nodeType 或 rdf:type 短名） */
    public List<OslcResource> byType(String... typeNames) {
        List<OslcResource> out = new ArrayList<>();
        for (OslcResource r : resources) {
            for (String t : typeNames) {
                if (t.equals(r.nodeType()) || r.isType(t)) {
                    out.add(r);
                    break;
                }
            }
        }
        return out;
    }

    /** 全文档范围内某个属性键的所有引用值（去重保序）——用于不依赖层次结构的鲁棒发现 */
    public List<String> allReferences(String key) {
        Set<String> out = new LinkedHashSet<>();
        for (OslcResource r : resources) {
            out.addAll(r.references(key));
        }
        return List.copyOf(out);
    }

    /** 全文档范围内某个属性键的所有字面量值（去重保序） */
    public List<String> allLiterals(String key) {
        Set<String> out = new LinkedHashSet<>();
        for (OslcResource r : resources) {
            List<String> v = r.literals().get(key);
            if (v != null) {
                out.addAll(v);
            }
        }
        return List.copyOf(out);
    }
}
