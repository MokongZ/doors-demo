package com.eda.connector.doors.oslc;

import com.eda.config.OslcProperties;
import com.eda.domain.model.ExternalLink;
import com.eda.domain.model.ExternalResource;

import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicLong;

/**
 * OSLC 资源 → {@link ExternalResource} 映射（配置驱动）。
 *
 * <p>DOORS 各版本/补丁暴露的属性名不完全一致，所以 identifier/title/text/parent/level 都取自
 * {@link OslcProperties}；映射不到的字段给出保守默认值（不臆造数据）。现场先跑
 * {@code GET /api/doors/oslc/probe} 看真实属性名，再调配置。
 *
 * <p>约定：
 *
 * <ul>
 *   <li>{@code absoluteNumber}：优先用 identifier 里的数字（DOORS 绝对号）；非数字时退化为发现顺序序号，保证
 *       diff 的排序键稳定可用
 *   <li>{@code attributes}：除已用作主字段外的全部字面量属性原样保留
 *   <li>{@code outLinks}：所有对象属性（{@code rdf:resource} 引用）视为出链，relationType 取属性 localName
 * </ul>
 */
public class OslcResourceMapper {

    /** 已用作主字段、不再重复进 attributes 的属性键 */
    private static final Set<String> RESERVED =
            Set.of("identifier", "title", "description", "created", "modified", "type");

    /** 不作为业务链接的引用键（OSLC 记账属性） */
    private static final Set<String> NON_LINK_KEYS =
            Set.of("type", "service", "queryCapability", "queryBase", "domain", "nextPage", "usage", "creationFactory");

    private final OslcProperties props;
    private final AtomicLong sequence = new AtomicLong();

    public OslcResourceMapper(OslcProperties props) {
        this.props = props;
    }

    public ExternalResource map(OslcResource r) {
        String externalId = firstNonBlank(r.literal(props.identifierProperty()), RdfXml.tail(r.about()));
        long absoluteNumber = parseLong(externalId);
        if (absoluteNumber <= 0) {
            absoluteNumber = sequence.incrementAndGet();
        }

        String heading = r.literal(props.titleProperty());
        String text = r.literal(props.textProperty());
        String parentExternalId =
                firstNonBlank(
                        r.literal(props.parentProperty()), r.reference(props.parentProperty()));
        int level = (int) parseLong(r.literal(props.levelProperty()));

        Map<String, String> attributes = new LinkedHashMap<>();
        for (Map.Entry<String, List<String>> e : r.literals().entrySet()) {
            if (RESERVED.contains(e.getKey()) || e.getKey().equals(props.identifierProperty())
                    || e.getKey().equals(props.titleProperty())
                    || e.getKey().equals(props.textProperty())) {
                continue;
            }
            List<String> values = e.getValue();
            if (values != null && !values.isEmpty()) {
                attributes.put(e.getKey(), String.join("; ", values));
            }
        }

        List<ExternalLink> outLinks = new ArrayList<>();
        for (Map.Entry<String, List<String>> e : r.references().entrySet()) {
            if (NON_LINK_KEYS.contains(e.getKey())) {
                continue;
            }
            for (String uri : e.getValue()) {
                if (uri == null || uri.equals(r.about())) {
                    continue;
                }
                if (props.linkUriFilter() != null
                        && !props.linkUriFilter().isBlank()
                        && !uri.contains(props.linkUriFilter())) {
                    continue;
                }
                outLinks.add(new ExternalLink(moduleOf(uri), parseLong(RdfXml.tail(uri)), e.getKey()));
            }
        }

        return new ExternalResource(
                null,
                externalId,
                absoluteNumber,
                heading,
                level,
                parentExternalId == null ? "" : parentExternalId,
                true,
                text,
                parseInstant(r.literal("created")),
                parseInstant(r.literal("modified")),
                false,
                false,
                attributes,
                outLinks,
                // OSLC 查询默认只返回出链方向；入链由后续交付侧按 outLinks 反查重建
                List.of());
    }

    /** 链接目标模块：取 URI 里 object 之前的模块片段（尽力而为，probe 可核对） */
    private static String moduleOf(String uri) {
        int idx = uri.lastIndexOf("/object");
        return idx > 0 ? uri.substring(0, idx) : uri;
    }

    private static String firstNonBlank(String a, String b) {
        if (a != null && !a.isBlank()) {
            return a;
        }
        return b == null || b.isBlank() ? null : b;
    }

    private static long parseLong(String s) {
        if (s == null) {
            return 0L;
        }
        String digits = s.replaceAll("[^0-9]", "");
        if (digits.isEmpty()) {
            return 0L;
        }
        try {
            return Long.parseLong(digits.length() > 18 ? digits.substring(0, 18) : digits);
        } catch (NumberFormatException e) {
            return 0L;
        }
    }

    /** ISO-8601 → epoch 秒；解析失败返回 0（快照契约里 0 = 未知） */
    private static long parseInstant(String s) {
        if (s == null || s.isBlank()) {
            return 0L;
        }
        try {
            return OffsetDateTime.parse(s).toEpochSecond();
        } catch (Exception e) {
            return 0L;
        }
    }
}
