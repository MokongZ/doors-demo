package com.eda.connector.doors.oslc;

import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 一个 OSLC 资源（RDF/XML 里的一个顶层节点）。
 *
 * <p>为降低对 DOORS 具体属性名的依赖，这里<b>不做领域映射</b>，只把 RDF 图原样拆成两层：
 *
 * <ul>
 *   <li>{@code literals}：字面量属性（文本值），键 = 属性 localName，如 {@code title}、{@code identifier}
 *   <li>{@code references}：对象属性（{@code rdf:resource} 指向的 URI），键 = 属性 localName，如 {@code service}、
 *       {@code queryBase}、{@code type}
 * </ul>
 *
 * 具体字段映射交给 {@link OslcResourceMapper}（配置驱动），现场可用 probe 端点先看清属性名再改配置。
 */
public record OslcResource(
        /** rdf:about（资源 URI）；内联空节点时为 nodeID 或空串 */
        String about,
        /** 节点元素 localName（通常为 Description；类型化节点为 Requirement / ServiceProvider 等） */
        String nodeType,
        /** 字面量属性：localName → 值列表 */
        Map<String, List<String>> literals,
        /** 对象属性引用：localName → URI 列表（含 rdf:type 的类型短名别名） */
        Map<String, List<String>> references,
        /** 属性 localName → 完整命名空间 URI|localName（probe 展示用） */
        Map<String, String> propertyUris) {

    /** 字面量首值 */
    public String literal(String key) {
        List<String> v = literals.get(key);
        return v == null || v.isEmpty() ? null : v.get(0);
    }

    /** 引用首值（URI） */
    public String reference(String key) {
        List<String> v = references.get(key);
        return v == null || v.isEmpty() ? null : v.get(0);
    }

    /** 引用全量（URI 列表） */
    public List<String> references(String key) {
        return references.getOrDefault(key, List.of());
    }

    /** 是否具备某类型：比较 rdf:type 值的 URI 尾段（如 .../rm#Requirement → Requirement） */
    public boolean isType(String... typeNames) {
        Set<String> types = new java.util.HashSet<>();
        for (String uri : references("type")) {
            types.add(RdfXml.tail(uri));
        }
        for (String t : typeNames) {
            if (types.contains(t)) {
                return true;
            }
        }
        return false;
    }

    /** 本条记录里出现过的所有属性 localName（字面量 + 引用；probe 展示用） */
    public Set<String> allKeys() {
        Set<String> keys = new java.util.TreeSet<>();
        keys.addAll(literals.keySet());
        keys.addAll(references.keySet());
        return keys;
    }
}
