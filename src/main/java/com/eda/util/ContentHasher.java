package com.eda.util;

import com.eda.domain.model.ExternalLink;
import com.eda.domain.model.ExternalResource;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Comparator;
import java.util.HexFormat;
import java.util.TreeMap;

/**
 * 资源内容哈希（Snapshot Diff 的 UPDATE 判定）。
 *
 * <p>canonical 字段：heading/text/level/parent/deleted/attributes(按键排序)/outLinks+inLinks(按 模块+绝对号+关系类型 排序)。
 * 显式**排除** createdOn/lastModifiedOn（时间戳仅诊断，不作为内容变更信号）；
 * 另排除 parentInScope（随视图范围变化）与 modified（随基线推进变化）——二者为范围/基线元数据，
 * 纳入会因视图切换或基线创建引发无意义的全量 UPDATE。
 *
 * <p>deleted 纳入哈希：includeDeleted=true 时软删/恢复是真实状态变化，必须可检测。
 * links 排序后拼接：避免 DXL 输出顺序抖动（如 linkset 顺序变化）引发无意义 UPDATE。
 */
public final class ContentHasher {

    /** 链接排序键（模块, 绝对号, 关系类型）；null 归一为空串，保证 hashCode/equals 稳定 */
    private static final Comparator<ExternalLink> LINK_ORDER =
            Comparator.comparing((ExternalLink l) -> l.module() == null ? "" : l.module())
                    .thenComparingLong(ExternalLink::absNo)
                    .thenComparing(l -> l.relationType() == null ? "" : l.relationType());

    private ContentHasher() {}

    public static String hash(ExternalResource r) {
        StringBuilder sb = new StringBuilder(512);
        sb.append(r.heading() == null ? "" : r.heading()).append('\u0001');
        sb.append(r.text() == null ? "" : r.text()).append('\u0001');
        sb.append(r.level()).append('\u0001');
        sb.append(r.parentExternalId() == null ? "" : r.parentExternalId()).append('\u0001');
        // 软删/恢复是真实状态变化（includeDeleted=true 时对象仍在快照中，不会以“消失”形式体现）
        sb.append(r.deleted()).append('\u0001');
        // attributes 按键排序，保证稳定哈希
        if (r.attributes() != null) {
            new TreeMap<>(r.attributes())
                    .forEach(
                            (k, v) ->
                                    sb.append(k)
                                            .append('=')
                                            .append(v == null ? "" : v)
                                            .append('\u0001'));
        }
        if (r.outLinks() != null) {
            r.outLinks().stream()
                    .sorted(LINK_ORDER)
                    .forEach(
                            l ->
                                    sb.append("o:")
                                            .append(l.module())
                                            .append(':')
                                            .append(l.absNo())
                                            .append(':')
                                            .append(l.relationType())
                                            .append('\u0001'));
        }
        if (r.inLinks() != null) {
            r.inLinks().stream()
                    .sorted(LINK_ORDER)
                    .forEach(
                            l ->
                                    sb.append("i:")
                                            .append(l.module())
                                            .append(':')
                                            .append(l.absNo())
                                            .append(':')
                                            .append(l.relationType())
                                            .append('\u0001'));
        }
        return sha256Hex(sb.toString());
    }

    private static String sha256Hex(String s) {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            byte[] d = md.digest(s.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(d);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 not available", e);
        }
    }
}
