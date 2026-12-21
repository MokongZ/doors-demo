package com.eda.testutil;

import com.eda.domain.model.ExternalLink;
import com.eda.domain.model.ExternalResource;

import java.util.List;
import java.util.Map;

/** 测试夹具：构造快照资源（默认值集中在此，用例只覆写关心的字段）。 */
public final class TestFixtures {

    private TestFixtures() {}

    /** 带模块归属的最小资源（整库/多模块场景：绝对号只在模块内唯一） */
    public static ExternalResource res(String modulePath, long absNo, String heading) {
        ExternalResource r = res(absNo, heading, "t");
        return new ExternalResource(
                modulePath,
                r.externalId(),
                r.absoluteNumber(),
                r.heading(),
                r.level(),
                r.parentExternalId(),
                r.parentInScope(),
                r.text(),
                r.createdOn(),
                r.lastModifiedOn(),
                r.deleted(),
                r.modified(),
                r.attributes(),
                r.outLinks(),
                r.inLinks());
    }

    /** 最小资源：absNo/heading/text 有意义，其余取稳定默认值（未删除、未修改、父在范围内、时间戳 0） */
    public static ExternalResource res(long absNo, String heading, String text) {
        return new ExternalResource(
                null,
                "MOD-" + absNo,
                absNo,
                heading,
                1,
                "",
                true,
                text,
                0L,
                0L,
                false,
                false,
                Map.of(),
                List.of(),
                List.of());
    }

    /** 同 absNo、仅 heading 不同：用于 UPDATE 判定 */
    public static ExternalResource resWithHeading(long absNo, String heading) {
        return res(absNo, heading, "text-" + absNo);
    }

    /** 全参构造：用于验证哈希对单字段的敏感/免疫 */
    public static ExternalResource full(
            long absNo,
            String heading,
            Map<String, String> attributes,
            List<ExternalLink> outLinks,
            List<ExternalLink> inLinks,
            boolean deleted,
            boolean modified,
            boolean parentInScope,
            long createdOn,
            Long lastModifiedOn) {
        return new ExternalResource(
                null,
                "MOD-" + absNo,
                absNo,
                heading,
                1,
                "",
                parentInScope,
                "text-" + absNo,
                createdOn,
                lastModifiedOn,
                deleted,
                modified,
                attributes,
                outLinks,
                inLinks);
    }

    public static ExternalLink link(String module, long absNo, String relationType) {
        return new ExternalLink(module, absNo, relationType);
    }
}
