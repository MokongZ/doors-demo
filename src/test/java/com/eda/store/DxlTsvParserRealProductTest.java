package com.eda.store;

import com.eda.domain.model.ExternalLink;
import com.eda.domain.model.ExternalResource;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.net.URISyntaxException;
import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 用【真机产物】当夹具解析：{@code fixtures/doors/*.txt} 是 DOORS 9.6 实机导出后原样检入的。
 *
 * <p><b>为什么需要这组测试</b>：手写 TSV 只能验证「我以为的产物形状」。真机产物才会暴露
 * 真实的列序、真实空值、GBK 编码、CRLF 行尾等细节 —— 之前「`count(m)` 是非法 DXL 导致整份脚本
 * 编译失败、连产物都没有」那类问题，正是手写用例永远测不出来的。
 *
 * <p>夹具检入后，这组回归测试<b>不再需要 DOORS 机器</b>。
 */
class DxlTsvParserRealProductTest {

    private static final String V7 = "real_module_part0.txt";
    private static final String LEGACY_V5 = "legacy_v5_module_part0.txt";

    private static Path fixture(String name) {
        try {
            return Path.of(DxlTsvParserRealProductTest.class.getResource("/fixtures/doors/" + name).toURI());
        } catch (URISyntaxException e) {
            throw new IllegalStateException("fixture not found: " + name, e);
        }
    }

    // ------------------------------------------------------------------
    // 真机产物（当前 v7 脚本形状）
    // ------------------------------------------------------------------

    @Test
    @DisplayName("真机产物：模块元数据与对象计数")
    void testParseRealProduct_ModuleHeader() throws Exception {
        DxlTsvParser.Parsed parsed = DxlTsvParser.parse(fixture(V7));

        assertEquals("/testCases/module", parsed.modulePath());
        assertEquals("Formal", parsed.moduleType());
        assertEquals(2L, parsed.declaredCount(), "#count 声明数与真机一致");
        assertEquals(2, parsed.resources().size(), "实际解析出的对象数应与 #count 一致");
    }

    @Test
    @DisplayName("真机产物：中文标题原样还原（GBK 读对了）")
    void testParseRealProduct_ChineseHeadingSurvives() throws Exception {
        List<ExternalResource> resources = DxlTsvParser.parse(fixture(V7)).resources();

        assertEquals("你好", resources.get(0).heading());
        assertEquals("这是一个需求", resources.get(1).heading());
    }

    @Test
    @DisplayName("真机产物：对象核心字段")
    void testParseRealProduct_ObjectFields() throws Exception {
        List<ExternalResource> resources = DxlTsvParser.parse(fixture(V7)).resources();

        ExternalResource first = resources.get(0);
        assertEquals(1L, first.absoluteNumber());
        assertEquals("1", first.externalId(), "externalId 取 id 列");
        assertEquals(1, first.level());
        assertFalse(first.deleted(), "真机对象未删除");
        assertTrue(first.modified(), "真机对象 modified=true（自最近基线以来被改过）");
        assertTrue(first.createdOn() > 0, "Created On 应解析为有效 epoch");
        assertNull(first.parentExternalId(), "顶层对象无父");
        assertTrue(first.parentInScope(), "无父视为 in-scope");

        // 真机脚本故意不导出 Last Modified On：该属性依赖模块变更历史，未启用时 DOORS 会弹窗致批处理挂死
        assertNull(
                first.lastModifiedOn(),
                "null = 未知（DXL 不导出该列），不能是 0（会被读成 1970-01-01）");
    }

    @Test
    @DisplayName("真机产物：9 个属性全部挂到对象上（含空值属性）")
    void testParseRealProduct_Attributes() throws Exception {
        List<ExternalResource> resources = DxlTsvParser.parse(fixture(V7)).resources();

        for (ExternalResource r : resources) {
            assertEquals(9, r.attributes().size(), "abs=" + r.absoluteNumber() + " 的属性数");
        }
        ExternalResource first = resources.get(0);
        assertEquals("Administrator", first.attributes().get("Created By"));
        assertEquals("Manual Input", first.attributes().get("Created Thru"));
        assertEquals("你好", first.attributes().get("Object Heading"));
        // 空值属性必须仍以"键存在、值为空串"的形式保留，否则前端无法区分"无此属性"与"属性为空"
        assertTrue(first.attributes().containsKey("Object Short Text"));
        assertEquals("", first.attributes().get("Object Short Text"));
        assertEquals("", first.attributes().get("Object Text"));
    }

    @Test
    @DisplayName("真机产物：基线清单（major/minor/suffix + 函数式取值）")
    void testParseRealProduct_Baselines() throws Exception {
        List<DxlTsvParser.BaselineInfo> baselines = DxlTsvParser.parse(fixture(V7)).baselines();

        assertEquals(1, baselines.size());
        DxlTsvParser.BaselineInfo b = baselines.get(0);
        assertEquals("0", b.major());
        assertEquals("1", b.minor());
        assertEquals("", b.suffix(), "真机基线无 suffix");
        assertEquals("0.1", b.label(), "label = major.minor（suffix 为空时不拼）");
        assertEquals("Administrator", b.user());
        assertEquals("10 September 2026", b.date());
        assertEquals("11111111", b.annotation(), "annotation 是自由文本，排在分区最后一列");
    }

    @Test
    @DisplayName("真机产物：该模块无链接、无视图（探针扫描的结论一致）")
    void testParseRealProduct_NoLinksNoViews() throws Exception {
        DxlTsvParser.Parsed parsed = DxlTsvParser.parse(fixture(V7));

        assertTrue(parsed.views().isEmpty());
        for (ExternalResource r : parsed.resources()) {
            assertTrue(r.outLinks().isEmpty(), "abs=" + r.absoluteNumber() + " 无出链");
            assertTrue(r.inLinks().isEmpty(), "abs=" + r.absoluteNumber() + " 无入链");
        }
    }

    // ------------------------------------------------------------------
    // 早期真机产物（v5 脚本：链接列名为 srcAbs/otherAbs）
    // ------------------------------------------------------------------

    @Test
    @DisplayName("早期真机产物：旧列名 srcAbs 仍可解析，且对象/属性/基线与新产物完全一致")
    void testParseLegacyProduct_SameResultAsCurrent() throws Exception {
        DxlTsvParser.Parsed v7 = DxlTsvParser.parse(fixture(V7));
        DxlTsvParser.Parsed legacy = DxlTsvParser.parse(fixture(LEGACY_V5));

        assertEquals(v7.modulePath(), legacy.modulePath());
        assertEquals(v7.declaredCount(), legacy.declaredCount());
        assertEquals(v7.resources(), legacy.resources(),
                "同一模块两次真机导出（脚本列名演进前后）解析结果必须一致");
        assertEquals(v7.baselines(), legacy.baselines());
    }

    // ------------------------------------------------------------------
    // 链接方向：真机模块没有链接数据，这里用带链接的合成分区补上
    // ------------------------------------------------------------------

    @Test
    @DisplayName("链接方向：ownerAbs/otherAbs + direction 决定 OUT/IN（真机库无链接数据，用合成分区验证）")
    void testParseLinks_DirectionIsHonored() throws Exception {
        Path tmp = java.nio.file.Files.createTempFile("eda-links", ".txt");
        try {
            String tsv = String.join("\n",
                    "#module\t/M",
                    "#count\t3",
                    "#section\tobjects",
                    "abs\tid\tlevel\tdeleted\tmodified\tcreatedOn\tcreatedBy\tparentAbs\theading\ttext",
                    "1\t1\t1\tfalse\tfalse\t10 September 2026\tA\t\troot\t",
                    "2\t2\t1\tfalse\tfalse\t10 September 2026\tA\t\tleaf\t",
                    "3\t3\t1\tfalse\tfalse\t10 September 2026\tA\t\tother\t",
                    "#section\tlinks",
                    "ownerAbs\totherAbs\tdirection",
                    "1\t2\tOUT",
                    "1\t3\tIN",
                    "#section\tattributes",
                    "abs\tname\tvalue",
                    "");
            java.nio.file.Files.writeString(tmp, tsv, java.nio.charset.Charset.forName("GBK"));

            List<ExternalResource> resources = DxlTsvParser.parse(tmp).resources();
            ExternalResource root = resources.get(0);

            assertEquals(1, root.outLinks().size(), "OUT 链只有 1 条");
            assertEquals(1, root.inLinks().size(), "IN 链只有 1 条");

            ExternalLink out = root.outLinks().get(0);
            assertEquals(2L, out.absNo(), "OUT 链的对端是 ownerAbs=1 行的 otherAbs=2");
            ExternalLink in = root.inLinks().get(0);
            assertEquals(3L, in.absNo(), "IN 链的对端是 ownerAbs=1 行的 otherAbs=3");

            // 关键回归：早期实现忽略 direction 且读错列名（tgtAbs），会把入链当成出链、目标号恒为 0
            assertTrue(resources.get(1).outLinks().isEmpty(), "abs=2 不应凭空获得链");
            assertTrue(resources.get(2).outLinks().isEmpty(), "abs=3 不应凭空获得链");
        } finally {
            java.nio.file.Files.deleteIfExists(tmp);
        }
    }
}
