package com.eda.util;

import static com.eda.testutil.TestFixtures.full;
import static com.eda.testutil.TestFixtures.link;
import static com.eda.testutil.TestFixtures.res;
import static org.assertj.core.api.Assertions.assertThat;

import com.eda.domain.model.ExternalLink;
import com.eda.domain.model.ExternalResource;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** ContentHasher：canonical 字段的敏感性与免疫性（含 review #24/#25 回归）。 */
class ContentHasherTest {

    @Test
    @DisplayName("属性键顺序不影响哈希（TreeMap 规范化）")
    void testHash_Stable_WhenAttributeOrderDiffers() {
        Map<String, String> a = new LinkedHashMap<>();
        a.put("b", "2");
        a.put("a", "1");
        Map<String, String> b = new LinkedHashMap<>();
        b.put("a", "1");
        b.put("b", "2");

        assertThat(ContentHasher.hash(content(a, List.of(), List.of())))
                .isEqualTo(ContentHasher.hash(content(b, List.of(), List.of())));
    }

    @Test
    @DisplayName("链接顺序不影响哈希（review #25：避免顺序抖动引发伪 UPDATE）")
    void testHash_Stable_WhenLinkOrderDiffers() {
        List<ExternalLink> outForward = List.of(link("L", 1, "derives"), link("L", 2, "satisfies"));
        List<ExternalLink> outReversed = List.of(link("L", 2, "satisfies"), link("L", 1, "derives"));
        List<ExternalLink> inForward = List.of(link("S", 9, null), link("S", 3, "verified by"));
        List<ExternalLink> inReversed = List.of(link("S", 3, "verified by"), link("S", 9, null));

        assertThat(ContentHasher.hash(content(Map.of(), outForward, inForward)))
                .isEqualTo(ContentHasher.hash(content(Map.of(), outReversed, inReversed)));
    }

    @Test
    @DisplayName("deleted 参与哈希（review #24：软删/恢复必须可检测）")
    void testHash_Changes_WhenDeletedFlagChanges() {
        ExternalResource alive =
                full(1, "h", Map.of(), List.of(), List.of(), false, false, true, 0L, 0L);
        ExternalResource deleted =
                full(1, "h", Map.of(), List.of(), List.of(), true, false, true, 0L, 0L);

        assertThat(ContentHasher.hash(deleted)).isNotEqualTo(ContentHasher.hash(alive));
    }

    @Test
    @DisplayName("时间戳与派生元数据不参与哈希（createdOn/lastModifiedOn/parentInScope/modified）")
    void testHash_Ignores_TimestampsAndDerivedFlags() {
        ExternalResource base =
                full(1, "h", Map.of(), List.of(), List.of(), false, false, true, 0L, 0L);
        ExternalResource touched =
                full(
                        1,
                        "h",
                        Map.of(),
                        List.of(),
                        List.of(),
                        false,
                        true,
                        false,
                        1_700_000_000L,
                        1_700_000_111L);

        assertThat(ContentHasher.hash(touched)).isEqualTo(ContentHasher.hash(base));
    }

    @Test
    @DisplayName("内容字段变化均改变哈希（heading/text/level/parent/attributes/links）")
    void testHash_Changes_WhenContentFieldsChange() {
        ExternalResource base = res(1, "h", "t");
        String baseHash = ContentHasher.hash(base);

        assertThat(ContentHasher.hash(res(1, "h2", "t"))).isNotEqualTo(baseHash);
        assertThat(ContentHasher.hash(res(1, "h", "t2"))).isNotEqualTo(baseHash);
        assertThat(ContentHasher.hash(content(Map.of("k", "1"), List.of(), List.of())))
                .isNotEqualTo(baseHash);
        assertThat(
                        ContentHasher.hash(
                                content(Map.of(), List.of(link("L", 1, "derives")), List.of())))
                .isNotEqualTo(baseHash);
        assertThat(ContentHasher.hash(withLevel(base, 2))).isNotEqualTo(baseHash);
        assertThat(ContentHasher.hash(withParent(base, "MOD-9"))).isNotEqualTo(baseHash);
    }

    @Test
    @DisplayName("输出为 64 位十六进制 SHA-256")
    void testHash_Format_IsSha256Hex() {
        assertThat(ContentHasher.hash(res(1, "h", "t"))).matches("[0-9a-f]{64}");
    }

    // ---- 小工具 ----

    private static ExternalResource content(
            Map<String, String> attributes, List<ExternalLink> out, List<ExternalLink> in) {
        return full(1, "h", attributes, out, in, false, false, true, 0L, 0L);
    }

    private static ExternalResource withLevel(ExternalResource r, int level) {
        return new ExternalResource(
                null,
                r.externalId(),
                r.absoluteNumber(),
                r.heading(),
                level,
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

    private static ExternalResource withParent(ExternalResource r, String parentId) {
        return new ExternalResource(
                null,
                r.externalId(),
                r.absoluteNumber(),
                r.heading(),
                r.level(),
                parentId,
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
}
