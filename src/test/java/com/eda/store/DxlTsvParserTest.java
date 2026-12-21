package com.eda.store;

import com.eda.domain.model.ExternalLink;
import com.eda.domain.model.ExternalResource;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.charset.Charset;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * {@link DxlTsvParser} 单元测试。
 *
 * <p>覆盖真机产物形状：中文、空字段、多行 Object Text 造成的续行、以及脏数据容错。
 * 产物编码为 GBK（DXL 的 write() 按系统 ANSI 落盘），测试同样以 GBK 写出以贴近真实场景。
 */
class DxlTsvParserTest {

    private static final Charset GBK = Charset.forName("GBK");

    private Path writeTsv(Path dir, String content) throws IOException {
        Path f = dir.resolve("part_0.txt");
        Files.writeString(f, content, GBK);
        return f;
    }

    @Test
    void testParse_LastModifiedOn_MissingColumnIsNullNotEmptyZero(@TempDir Path dir)
            throws IOException {
        // DXL 默认不导出 lastModifiedOn（读它会触发 DOORS 模态框导致批处理挂死）
        Path f = writeTsv(dir, String.join("\n",
                "#module\t/M",
                "#count\t1",
                "abs\tid\tlevel\tdeleted\theading\ttext\tcreatedOn",
                "1\t1\t1\tfalse\t甲\t\t10 September 2026",
                ""));

        DxlTsvParser.Parsed parsed = DxlTsvParser.parse(f);

        // 必须是 null（未知），不能是 0：0 是 1970-01-01，会被页面误显示成真实时间
        assertNull(parsed.resources().get(0).lastModifiedOn(),
                "无该列时 lastModifiedOn 应为 null（未知），不得用 0 冒充");
    }

    @Test
    void testParse_LastModifiedOn_PresentColumnIsParsed(@TempDir Path dir) throws IOException {
        Path f = writeTsv(dir, String.join("\n",
                "#module\t/M",
                "#count\t1",
                "abs\tid\tlevel\tdeleted\theading\ttext\tcreatedOn\tlastModifiedOn",
                "1\t1\t1\tfalse\t甲\t\t10 September 2026\t10 September 2026",
                ""));

        DxlTsvParser.Parsed parsed = DxlTsvParser.parse(f);

        assertEquals(parsed.resources().get(0).createdOn(),
                parsed.resources().get(0).lastModifiedOn(),
                "有该列时应正常解析（本用例两列同日，值应相等）");
    }

    @Test
    void testParse_TwoObjects_Success(@TempDir Path dir) throws IOException {
        Path f = writeTsv(dir, String.join("\n",
                "#module\t/testCases/module",
                "#type\tFormal",
                "#count\t2",
                "abs\tid\tlevel\tdeleted\theading\ttext\tcreatedOn",
                "1\t1\t1\tfalse\t你好\t\t10 September 2026",
                "2\t2\t1\tfalse\t这是一个需求\t\t11 September 2026",
                ""));

        DxlTsvParser.Parsed parsed = DxlTsvParser.parse(f);

        assertEquals("/testCases/module", parsed.modulePath());
        assertEquals("Formal", parsed.moduleType());
        assertEquals(2L, parsed.declaredCount());

        List<ExternalResource> resources = parsed.resources();
        assertEquals(2, resources.size());

        ExternalResource first = resources.get(0);
        assertEquals("1", first.externalId());
        assertEquals(1L, first.absoluteNumber());
        assertEquals(1, first.level());
        assertEquals("你好", first.heading());
        assertEquals("", first.text());
        assertFalse(first.deleted());
        // 10 September 2026 00:00 本地时区的 epoch 秒
        assertTrue(first.createdOn() > 0L, "createdOn 应解析为 epoch 秒");
        assertNull(first.parentExternalId());
        assertTrue(first.parentInScope());

        ExternalResource second = resources.get(1);
        assertEquals("这是一个需求", second.heading());
        assertEquals(2L, second.absoluteNumber());
    }

    @Test
    void testParse_MultilineText_MergedBack(@TempDir Path dir) throws IOException {
        // o."Object Text" 含换行时，DXL 直出会把一条记录拆成多行 → 解析器应合并回最后一段
        Path f = writeTsv(dir, String.join("\n",
                "#module\t/testCases/module",
                "#count\t1",
                "abs\tid\tlevel\tdeleted\theading\ttext\tcreatedOn",
                "1\t1\t1\tfalse\t标题\t第一行",
                "第二行",
                "第三行",
                ""));

        DxlTsvParser.Parsed parsed = DxlTsvParser.parse(f);

        assertEquals(1, parsed.resources().size());
        assertEquals("第一行\n第二行\n第三行", parsed.resources().get(0).text());
    }

    @Test
    void testParse_MissingCountAndUnknownMeta_Tolerant(@TempDir Path dir) throws IOException {
        Path f = writeTsv(dir, String.join("\n",
                "#module\t/testCases/module",
                "#unknownMeta\twhatever",
                "abs\tid\theading",
                "7\t7\t仅三个字段",
                ""));

        DxlTsvParser.Parsed parsed = DxlTsvParser.parse(f);

        // 未声明的 count 返回 -1，未知元数据被忽略
        assertEquals(-1L, parsed.declaredCount());
        assertEquals(1, parsed.resources().size());
        ExternalResource r = parsed.resources().get(0);
        assertEquals(7L, r.absoluteNumber());
        assertEquals("仅三个字段", r.heading());
        // 表头未包含的列取默认值
        assertEquals(0, r.level());
        assertEquals(0L, r.createdOn());
    }

    @Test
    void testParse_UnparsableDate_FallsBackToZero(@TempDir Path dir) throws IOException {
        Path f = writeTsv(dir, String.join("\n",
                "#module\t/testCases/module",
                "abs\tid\theading\tcreatedOn",
                "1\t1\t标题\tnot-a-date",
                ""));

        DxlTsvParser.Parsed parsed = DxlTsvParser.parse(f);

        // 脏数据不应导致整批失败，仅该字段回退为 0
        assertEquals(0L, parsed.resources().get(0).createdOn());
    }

    @Test
    void testParse_HierarchyDerivedFromLevel_Success(@TempDir Path dir) throws IOException {
        // 无 parentAbs 列时，按 level + 文档顺序重建大纲：
        //   1 (L1)
        //     2 (L2)
        //       3 (L3)
        //     4 (L2)   ← 应重新挂回 1，而不是 3
        Path f = writeTsv(dir, String.join("\n",
                "#module\t/testCases/module",
                "#count\t4",
                "abs\tid\tlevel\tdeleted\theading\ttext\tcreatedOn",
                "1\t1\t1\tfalse\t根\t\t1 January 2026",
                "2\t2\t2\tfalse\t子甲\t\t1 January 2026",
                "3\t3\t3\tfalse\t孙\t\t1 January 2026",
                "4\t4\t2\tfalse\t子乙\t\t1 January 2026",
                ""));

        List<ExternalResource> rs = DxlTsvParser.parse(f).resources();

        assertEquals(4, rs.size());
        assertNull(rs.get(0).parentExternalId(), "顶层无父对象");
        assertTrue(rs.get(0).parentInScope());
        assertEquals("1", rs.get(1).parentExternalId());
        assertEquals("2", rs.get(2).parentExternalId(), "三级应挂在二级下");
        assertEquals("1", rs.get(3).parentExternalId(), "同级回退到正确的父对象");
        assertTrue(rs.get(3).parentInScope());
    }

    @Test
    void testParse_ExplicitParentAbsColumn_Wins(@TempDir Path dir) throws IOException {
        // 显式给出 parentAbs 时应直接采用；父对象不在范围内则 parentInScope=false 但保留真实父号
        Path f = writeTsv(dir, String.join("\n",
                "#module\t/testCases/module",
                "#count\t3",
                "abs\tid\tlevel\tdeleted\theading\ttext\tcreatedOn\tparentAbs",
                "1\t1\t1\tfalse\t根\t\t1 January 2026\t",
                "2\t2\t2\tfalse\t子\t\t1 January 2026\t1",
                "9\t9\t2\tfalse\t被视图选中的孤儿\t\t1 January 2026\t99",
                ""));

        List<ExternalResource> rs = DxlTsvParser.parse(f).resources();

        assertNull(rs.get(0).parentExternalId());
        assertEquals("1", rs.get(1).parentExternalId());
        assertTrue(rs.get(1).parentInScope());
        assertEquals("99", rs.get(2).parentExternalId());
        assertFalse(rs.get(2).parentInScope(), "父对象不在导出范围内");
    }

    @Test
    void testParse_ViewFilteredLevelJump_NoParentGuess(@TempDir Path dir) throws IOException {
        // 视图过滤后层级从 1 直接跳到 3：中间层级的父对象不在范围内，不应臆造父号
        Path f = writeTsv(dir, String.join("\n",
                "#module\t/testCases/module",
                "#count\t2",
                "abs\tid\tlevel\tdeleted\theading\ttext\tcreatedOn",
                "1\t1\t1\tfalse\t顶层\t\t1 January 2026",
                "5\t5\t3\tfalse\t深层\t\t1 January 2026",
                ""));

        List<ExternalResource> rs = DxlTsvParser.parse(f).resources();

        assertEquals(2, rs.size());
        assertNull(rs.get(1).parentExternalId(), "层级跳变时不臆造父对象");
        assertFalse(rs.get(1).parentInScope());
    }

    @Test
    void testParse_ModifiedColumn_Read(@TempDir Path dir) throws IOException {
        Path f = writeTsv(dir, String.join("\n",
                "#module\t/testCases/module",
                "#count\t2",
                "abs\tid\tlevel\tdeleted\theading\ttext\tcreatedOn\tmodified",
                "1\t1\t1\tfalse\t改过的\t\t1 January 2026\ttrue",
                "2\t2\t1\tfalse\t没改的\t\t1 January 2026\tfalse",
                ""));

        List<ExternalResource> rs = DxlTsvParser.parse(f).resources();

        assertTrue(rs.get(0).modified(), "modified 列应被读取");
        assertFalse(rs.get(1).modified());
    }

    @Test
    void testParse_AttributesSection_AttachedToObject(@TempDir Path dir) throws IOException {
        Path f = writeTsv(dir, String.join("\n",
                "#module\t/testCases/module",
                "#count\t1",
                "#section\tobjects",
                "abs\tid\tlevel\tdeleted\theading\ttext\tcreatedOn",
                "1\t1\t1\tfalse\t你好\t\t1 January 2026",
                "#section\tattributes",
                "abs\tname\tvalue",
                "1\tObject Heading\t你好",
                "1\tObject Text\t这是一个需求",
                "1\tPriority\tHigh",
                ""));

        List<ExternalResource> rs = DxlTsvParser.parse(f).resources();

        assertEquals(1, rs.size());
        Map<String, String> attrs = rs.get(0).attributes();
        assertEquals(3, attrs.size());
        assertEquals("你好", attrs.get("Object Heading"));
        assertEquals("High", attrs.get("Priority"));
    }

    @Test
    void testParse_MultilineAttributeValue_MergedBack(@TempDir Path dir) throws IOException {
        // 属性值含换行时与对象表同样处理：并入上一条的最后一列
        Path f = writeTsv(dir, String.join("\n",
                "#module\t/testCases/module",
                "#section\tobjects",
                "abs\tid\theading",
                "1\t1\t标题",
                "#section\tattributes",
                "abs\tname\tvalue",
                "1\tObject Text\t第一行",
                "第二行",
                ""));

        List<ExternalResource> rs = DxlTsvParser.parse(f).resources();

        assertEquals("第一行\n第二行", rs.get(0).attributes().get("Object Text"));
    }

    @Test
    void testParse_LinksSection_SplitsByDirection(@TempDir Path dir) throws IOException {
        Path f = writeTsv(dir, String.join("\n",
                "#module\t/testCases/module",
                "#section\tobjects",
                "abs\tid\tlevel\theading",
                "1\t1\t1\t源对象",
                "2\t2\t1\t另一个",
                "#section\tlinks",
                "ownerAbs\totherAbs\tdirection\totherModule\trelationType",
                "1\t7\tOUT\t/testCases/other\tSatisfies",
                "1\t8\tOUT\t\t",
                "1\t9\tIN\t\t",
                ""));

        List<ExternalResource> rs = DxlTsvParser.parse(f).resources();

        assertEquals(2, rs.size());
        // 方向必须分开：OUT 入 outLinks，IN 入 inLinks
        assertEquals(2, rs.get(0).outLinks().size(), "两条 OUT 链接");
        assertEquals(1, rs.get(0).inLinks().size(), "一条 IN 链接");
        ExternalLink first = rs.get(0).outLinks().get(0);
        assertEquals("/testCases/other", first.module());
        assertEquals(7L, first.absNo());
        assertEquals("Satisfies", first.relationType());
        assertEquals(9L, rs.get(0).inLinks().get(0).absNo());
        // 没有链接的对象仍为空列表（不是 null）
        assertTrue(rs.get(1).outLinks().isEmpty());
        assertTrue(rs.get(1).inLinks().isEmpty());
    }

    @Test
    void testParse_LinksSection_LegacyColumnNames_DirectionDefaultsToOut(@TempDir Path dir)
            throws IOException {
        // 早期探针产物用 srcAbs/tgtAbs 且无 direction 列：应仍能解析，默认归入 OUT
        Path f = writeTsv(dir, String.join("\n",
                "#module\t/testCases/module",
                "#section\tobjects",
                "abs\tid\theading",
                "1\t1\t对象",
                "#section\tlinks",
                "srcAbs\ttgtAbs",
                "1\t42",
                ""));

        List<ExternalResource> rs = DxlTsvParser.parse(f).resources();

        assertEquals(1, rs.get(0).outLinks().size());
        assertEquals(42L, rs.get(0).outLinks().get(0).absNo());
        assertTrue(rs.get(0).inLinks().isEmpty());
    }

    @Test
    void testParse_BaselinesAndViewsSections_Read(@TempDir Path dir) throws IOException {
        Path f = writeTsv(dir, String.join("\n",
                "#module\t/testCases/module",
                "#section\tobjects",
                "abs\tid\tlevel\theading",
                "1\t1\t1\t对象",
                "#section\tbaselines",
                "major\tminor\tsuffix\tannotation\tuser\tdate",
                "0\t1\t\t标注一\tAdministrator\t1 January 2026",
                "1\t2\t3\t\tAdministrator\t2 February 2026",
                "#section\tviews",
                "name",
                "Standard view",
                "System Requirements",
                ""));

        DxlTsvParser.Parsed parsed = DxlTsvParser.parse(f);

        assertEquals(2, parsed.baselines().size());
        assertEquals("0.1", parsed.baselines().get(0).label());
        assertEquals("标注一", parsed.baselines().get(0).annotation());
        assertEquals("Administrator", parsed.baselines().get(0).user());
        // 带 suffix 时标签为 major.minor.suffix
        assertEquals("1.2.3", parsed.baselines().get(1).label());
        assertEquals(List.of("Standard view", "System Requirements"), parsed.views());
        assertEquals(1, parsed.resources().size(), "分区不影响对象解析");
    }

    @Test
    void testParse_BackwardCompatible_NoSectionMarkers(@TempDir Path dir) throws IOException {
        // 早期产物无 #section：首个表应被当作对象表，且不因缺少分区而报错
        Path f = writeTsv(dir, String.join("\n",
                "#module\t/testCases/module",
                "#count\t1",
                "abs\tid\tlevel\theading",
                "1\t1\t1\t旧格式",
                ""));

        DxlTsvParser.Parsed parsed = DxlTsvParser.parse(f);

        assertEquals(1, parsed.resources().size());
        assertEquals("旧格式", parsed.resources().get(0).heading());
        assertTrue(parsed.baselines().isEmpty());
        assertTrue(parsed.views().isEmpty());
    }

    @Test
    void testParse_TabInsideLastColumn_Preserved(@TempDir Path dir) throws IOException {
        // Object Text 含 TAB 时会把一个单元格拆成多个；末列应拼回而不截断
        Path f = writeTsv(dir, String.join("\n",
                "#module\t/testCases/module",
                "#count\t1",
                "#section\tobjects",
                "abs\tid\tlevel\tdeleted\theading\ttext",
                "1\t1\t1\tfalse\t标题\t第一列\t第二列\t第三列",
                "#section\tattributes",
                "abs\tname\tvalue",
                "1\t表格\t单元格一\t单元格二",
                ""));

        List<ExternalResource> rs = DxlTsvParser.parse(f).resources();

        assertEquals("第一列\t第二列\t第三列", rs.get(0).text(), "末列含 TAB 应完整保留");
        assertEquals("单元格一\t单元格二", rs.get(0).attributes().get("表格"));
    }

    @Test
    void testParse_TabInMiddleColumn_ShiftsFollowing(@TempDir Path dir) throws IOException {
        // 非末列含 TAB 无法自动恢复（文档化行为）：值会被后面的列“挤走”
        Path f = writeTsv(dir, String.join("\n",
                "#module\t/testCases/module",
                "abs\tid\theading\tlevel\ttext",
                "5\t5\t标题\t1\t正文",
                ""));

        List<ExternalResource> rs = DxlTsvParser.parse(f).resources();

        // 因此 DXL 侧约定：易含 TAB 的自由文本一律排到最后一列
        assertEquals("正文", rs.get(0).text());
    }
}
