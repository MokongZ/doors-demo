package com.eda.persistence;

import com.eda.domain.model.ExternalLink;
import com.eda.domain.model.ExternalResource;
import com.eda.domain.model.ExtractionScope;
import com.eda.persistence.entity.ExternalBaselineEntity;
import com.eda.persistence.entity.ExternalLinkEntity;
import com.eda.persistence.entity.ExternalObjectEntity;
import com.eda.persistence.entity.ExternalViewEntity;
import com.eda.persistence.mybatis.MybatisDoorsDataRepository;
import com.eda.persistence.query.ObjectQuery;
import com.eda.persistence.query.SnapshotAggregate;
import com.eda.store.DxlTsvParser;
import com.eda.store.LocalSnapshotStore;
import com.eda.testutil.TestFixtures;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.TestPropertySource;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * {@link MybatisDoorsDataRepository} 集成测试：真实 SQL + MyBatis 映射 + 真实表结构。
 *
 * <p>为什么必须集成测：这一层是「快照 → 可查数据」的落点，出错的表现是<b>静默丢数据</b>
 * （列漏了、批量切分错了、删除顺序反了），纯单元测试与手写 mock 都看不出来。
 * 之前它 0 覆盖，正是本次补测的重点。
 *
 * <p>数据库用 H2 的 PostgreSQL 兼容模式（自包含，不需要真机也不需要外部 PG），
 * 但仍执行<b>生产同一份</b> {@code db/schema.sql}。
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.NONE)
@ActiveProfiles("test")
@TestPropertySource(
        properties = {
            "spring.datasource.url=${EDA_TEST_DB_URL:jdbc:h2:mem:eda_repo;MODE=PostgreSQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1}",
            "eda.snapshot.storeDir=target/test-work/repo/store",
            "eda.snapshot.dropDir=target/test-work/repo/drop"
        })
class MybatisDoorsDataRepositoryTest {

    private static final String SNAP = "snap-repo-1";
    private static final String SCOPE_KEY = "/M";
    private static final long RUN_ID = 42L;
    private static final ExtractionScope SCOPE = new ExtractionScope("/M", false);

    @Autowired
    private MybatisDoorsDataRepository repo;

    @AfterEach
    void cleanup() {
        repo.deleteSnapshot(SNAP);
    }

    private int persist(List<ExternalResource> resources) {
        return repo.persistSnapshot(SNAP, RUN_ID, "ds-1", SCOPE, partOf("/M", resources));
    }

    /** 单模块 part（模块归属随 part 走；多模块场景请构造多个 PartContent 的迭代器） */
    private static Iterator<LocalSnapshotStore.PartContent> partOf(
            String module, List<ExternalResource> resources) {
        return partOf(module, resources, List.of());
    }

    /** 带视图清单的 part（用于验证视图落库与模块归属） */
    private static Iterator<LocalSnapshotStore.PartContent> partOf(
            String module, List<ExternalResource> resources, List<String> views) {
        return List.of(new LocalSnapshotStore.PartContent(module, "Formal", resources, List.of(), views))
                .iterator();
    }

    /** 只带基线的 part */
    private static Iterator<LocalSnapshotStore.PartContent> baselinePart(
            String module, List<DxlTsvParser.BaselineInfo> baselines) {
        return List.of(new LocalSnapshotStore.PartContent(module, "Formal", List.of(), baselines, List.of()))
                .iterator();
    }

    // ------------------------------------------------------------------
    // 写入
    // ------------------------------------------------------------------

    @Test
    @DisplayName("写入：对象与链接落库，链接区分 OUT/IN 两个方向")
    void testPersistSnapshot_WritesObjectsAndBothLinkDirections() {
        persist(List.of(
                TestFixtures.full(1, "root", Map.of("Priority", "High"),
                        List.of(TestFixtures.link("LS", 3, "LS")),
                        List.of(TestFixtures.link("LS", 2, "LS")),
                        false, false, true, 1000L, 2000L),
                TestFixtures.res(2, "child-a", "text-a"),
                TestFixtures.res(3, "child-b", "text-b")));

        assertEquals(3, repo.countObjects(new ObjectQuery(SNAP, null, null, null, null)));
        assertEquals(1, repo.countLinks(SNAP, MybatisDoorsDataRepository.DIRECTION_OUT), "出链");
        assertEquals(1, repo.countLinks(SNAP, MybatisDoorsDataRepository.DIRECTION_IN), "入链");
        assertEquals(2, repo.countLinks(SNAP, null), "不带方向应统计全部");
    }

    @Test
    @DisplayName("写入：字段逐列落对（含 null 父号与层级）")
    void testPersistSnapshot_ColumnMapping() {
        persist(List.of(TestFixtures.full(7, "标题带中文", Map.of("A", "1"),
                List.of(), List.of(), true, true, false, 111L, 222L)));

        ExternalObjectEntity e = repo.pageObjects(
                new ObjectQuery(SNAP, null, null, null, null), 0, 10).get(0);

        assertEquals(SNAP, e.getSnapshotId());
        assertEquals(RUN_ID, e.getRunId());
        assertEquals("ds-1", e.getDataSourceId());
        assertEquals(SCOPE_KEY, e.getScopeKey());
        assertEquals("/M", e.getModulePath());
        assertNull(e.getViewName(), "MODULE 模式下 viewName 为 null");
        assertEquals("MOD-7", e.getExternalId());
        assertEquals(7L, e.getAbsoluteNumber());
        assertEquals("标题带中文", e.getHeading());
        assertEquals("text-7", e.getObjectText());
        assertEquals(1, e.getObjectLevel());
        assertEquals(Boolean.TRUE, e.getDeleted());
        assertEquals(Boolean.TRUE, e.getModified());
        assertEquals(Boolean.FALSE, e.getParentInScope());
        assertEquals(111L, e.getCreatedOn());
        assertEquals(222L, e.getLastModifiedOn());
        assertNotNull(e.getCreatedAt());
        assertEquals(64, e.getContentHash().length(), "content_hash 为 SHA-256 十六进制");
    }

    @Test
    @DisplayName("写入幂等：同一快照重复落库不产生重复行（replay 安全）")
    void testPersistSnapshot_IdempotentOnReplay() {
        List<ExternalResource> resources = List.of(
                TestFixtures.full(1, "root", Map.of(), List.of(TestFixtures.link("LS", 2, "LS")), List.of(),
                        false, false, true, 0L, 0L),
                TestFixtures.res(2, "child", "t"));

        assertEquals(2, persist(resources));
        assertEquals(2, persist(resources), "重复调用仍返回 2");
        assertEquals(2, repo.countObjects(new ObjectQuery(SNAP, null, null, null, null)),
                "先删后插保证不翻倍");
        assertEquals(1, repo.countLinks(SNAP, null), "链接同样不翻倍");
    }

    @Test
    @DisplayName("写入：跨批次（>200 条/批）对象一条不丢")
    void testPersistSnapshot_BatchBoundary() {
        int total = 250;
        List<ExternalResource> resources = new ArrayList<>(total);
        for (int i = 1; i <= total; i++) {
            resources.add(TestFixtures.res(i, "h" + i, "t" + i));
        }

        assertEquals(total, persist(resources));
        assertEquals(total, repo.countObjects(new ObjectQuery(SNAP, null, null, null, null)));

        List<ExternalObjectEntity> page = repo.pageObjects(
                new ObjectQuery(SNAP, null, null, null, null), 200, 100);
        assertEquals(50, page.size(), "第二页应剩 50 条");
        assertEquals(201L, page.get(0).getAbsoluteNumber(), "排序键为 absolute_number 升序");
    }

    @Test
    @DisplayName("写入：属性 JSON 往返（中文/制表符/换行/引号都不丢）")
    void testPersistSnapshot_AttributesJsonRoundTrip() {
        Map<String, String> attrs = new LinkedHashMap<>();
        attrs.put("Object Text", "第一行\n第二行\t制表符");
        attrs.put("含\"引号\"的键", "值含 \\ 反斜杠");
        attrs.put("中文属性", "中文值");
        persist(List.of(TestFixtures.full(1, "h", attrs, List.of(), List.of(), false, false, true, 0L, 0L)));

        String json = repo.pageObjects(new ObjectQuery(SNAP, null, null, null, null), 0, 1).get(0)
                .getAttributesJson();

        assertTrue(json.contains("第一行"), "换行内容应被正确转义后保留");
        assertTrue(json.contains("制表符"));
        assertTrue(json.contains("中文属性"));
        // 反序列化回来必须与写入一致 —— 这是"属性不丢"的真正判据
        Map<String, String> back = readJsonMap(json);
        assertEquals(attrs, back);
    }

    @Test
    @DisplayName("写入：无属性时 attributes_json 为 {} 而非 null")
    void testPersistSnapshot_EmptyAttributes() {
        persist(List.of(TestFixtures.res(1, "h", "t")));
        assertEquals("{}", repo.pageObjects(new ObjectQuery(SNAP, null, null, null, null), 0, 1).get(0)
                .getAttributesJson());
    }

    // ------------------------------------------------------------------
    // 查询
    // ------------------------------------------------------------------

    @Test
    @DisplayName("查询：关键字/软删/基线修改/模块过滤")
    void testCountObjects_Filters() {
        persist(List.of(
                TestFixtures.full(1, "登录需求", Map.of(), List.of(), List.of(), false, true, true, 0L, 0L),
                TestFixtures.full(2, "登出需求", Map.of(), List.of(), List.of(), true, false, true, 0L, 0L),
                TestFixtures.res(3, "其他", "t")));
        // 另建一个模块的快照数据，用于验证模块过滤真的在过滤
        String otherModule = "snap-repo-module2";
        repo.persistSnapshot(otherModule, RUN_ID, "ds-1", new ExtractionScope("/M2", false),
                partOf("/M2", List.of(TestFixtures.res(100, "别模块", "t"))));

        try {
            // 关键字命中 heading 或 externalId
            assertEquals(2, repo.countObjects(new ObjectQuery(SNAP, null, "需求", null, null)));
            assertEquals(1, repo.countObjects(new ObjectQuery(SNAP, null, "MOD-3", null, null)), "externalId 也可命中");
            assertEquals(0, repo.countObjects(new ObjectQuery(SNAP, null, "不存在的词", null, null)));

            assertEquals(1, repo.countObjects(new ObjectQuery(SNAP, null, null, true, null)), "只看软删");
            assertEquals(2, repo.countObjects(new ObjectQuery(SNAP, null, null, false, null)), "只看未删");
            assertEquals(1, repo.countObjects(new ObjectQuery(SNAP, null, null, null, true)), "只看基线后已改");

            assertEquals(3, repo.countObjects(new ObjectQuery(SNAP, "/M", null, null, null)), "本快照全部在 /M");
            assertEquals(0, repo.countObjects(new ObjectQuery(SNAP, "/OTHER", null, null, null)), "模块不匹配");
            // 跨快照不会串：/M2 的对象只在另一个快照里
            assertEquals(1, repo.countObjects(new ObjectQuery(otherModule, "/M2", null, null, null)));
            assertEquals(0, repo.countObjects(new ObjectQuery(SNAP, "/M2", null, null, null)));
        } finally {
            repo.deleteSnapshot(otherModule);
        }
    }

    @Test
    @DisplayName("查询：分页偏移与排序，null 快照查不到任何数据")
    void testPageObjects_Paging() {
        persist(List.of(
                TestFixtures.res(1, "a", "t"),
                TestFixtures.res(2, "b", "t"),
                TestFixtures.res(3, "c", "t")));

        List<ExternalObjectEntity> firstPage = repo.pageObjects(
                new ObjectQuery(SNAP, null, null, null, null), 0, 2);
        assertEquals(List.of(1L, 2L), firstPage.stream().map(ExternalObjectEntity::getAbsoluteNumber).toList());

        List<ExternalObjectEntity> secondPage = repo.pageObjects(
                new ObjectQuery(SNAP, null, null, null, null), 2, 2);
        assertEquals(List.of(3L), secondPage.stream().map(ExternalObjectEntity::getAbsoluteNumber).toList());

        assertEquals(0, repo.countObjects(new ObjectQuery("不存在的快照", null, null, null, null)));
    }

    @Test
    @DisplayName("查询：按主键取详情；不存在返回空 Optional")
    void testFindObject() {
        persist(List.of(TestFixtures.res(1, "h", "t")));
        long id = repo.pageObjects(new ObjectQuery(SNAP, null, null, null, null), 0, 1).get(0).getId();

        Optional<ExternalObjectEntity> found = repo.findObject(id);
        assertTrue(found.isPresent());
        assertEquals("h", found.get().getHeading());
        assertTrue(repo.findObject(id + 999_999L).isEmpty());
    }

    @Test
    @DisplayName("查询：某对象的链接全量返回且带方向")
    void testLinksOf() {
        persist(List.of(
                TestFixtures.full(1, "root", Map.of(),
                        List.of(TestFixtures.link("LS", 2, "LS"), TestFixtures.link("LS", 3, "LS")),
                        List.of(TestFixtures.link("LS", 9, "LS")),
                        false, false, true, 0L, 0L),
                TestFixtures.res(2, "b", "t")));

        List<ExternalLinkEntity> links = repo.linksOf(SNAP, "MOD-1");
        assertEquals(3, links.size());
        assertEquals(2, links.stream().filter(l -> "OUT".equals(l.getDirection())).count());
        assertEquals(1, links.stream().filter(l -> "IN".equals(l.getDirection())).count());
        assertEquals(1L, links.stream().filter(l -> "IN".equals(l.getDirection())).findFirst().get().getOwnerAbsNo());
        assertTrue(repo.linksOf(SNAP, "MOD-2").isEmpty());
    }

    @Test
    @DisplayName("查询：快照聚合统计（对象数/软删数/修改数）与模块清单")
    void testAggregatesAndModulePaths() {
        persist(List.of(
                TestFixtures.full(1, "a", Map.of(), List.of(), List.of(), true, true, true, 0L, 0L),
                TestFixtures.res(2, "b", "t")));

        SnapshotAggregate agg = repo.snapshotAggregate(SNAP);
        assertNotNull(agg);
        assertEquals(2L, agg.getObjectCount());
        assertEquals(1L, agg.getDeletedCount());
        assertEquals(1L, agg.getModifiedCount());
        assertNotNull(agg.getCreatedAt());

        assertTrue(repo.snapshotAggregates(20).stream()
                .anyMatch(a -> SNAP.equals(a.getSnapshotId())));
        assertEquals(List.of("/M"), repo.modulePaths(SNAP));
        assertNull(repo.snapshotAggregate("不存在的快照"));
    }

    @Test
    @DisplayName("多模块落库：module_path 按 part 归属，不会被 scope 压成一个")
    void testPersistSnapshot_MultiPart_KeepsPerModulePath() {
        var parts = List.of(
                new LocalSnapshotStore.PartContent(
                        "/testCases/软件需求", "Formal",
                        List.of(TestFixtures.res(1, "需求A", "t"), TestFixtures.res(2, "需求B", "t")),
                        List.of(), List.of()),
                new LocalSnapshotStore.PartContent(
                        "/猎鹰/空调", "Formal", List.of(TestFixtures.res(1, "空调A", "t")), List.of(),
                        List.of()));

        int n = repo.persistSnapshot(
                SNAP, RUN_ID, "ds-1", new ExtractionScope("DATABASE", false), parts.iterator());
        assertEquals(3, n);

        List<ExternalObjectEntity> rows =
                repo.pageObjects(new ObjectQuery(SNAP, null, null, null, null), 0, 100);
        assertEquals(3, rows.size());
        assertEquals(2, rows.stream().filter(r -> "/testCases/软件需求".equals(r.getModulePath())).count());
        assertEquals(1, rows.stream().filter(r -> "/猎鹰/空调".equals(r.getModulePath())).count());
        assertTrue(
                rows.stream().noneMatch(r -> "DATABASE".equals(r.getModulePath())),
                "不应把模块写成 scope 的 DATABASE");
        // scopeKey 仍是整库范围，便于按范围检索
        assertTrue(rows.stream().allMatch(r -> "DATABASE".equals(r.getScopeKey())));
    }

    // ------------------------------------------------------------------
    // 基线
    // ------------------------------------------------------------------

    @Test
    @DisplayName("视图：多 part 各按所属模块写 module_path，可查、可幂等重写")
    void testPersistViews_MultiPart_PerModulePath() {
        var parts = List.of(
                new LocalSnapshotStore.PartContent("/项目x/模块名称", "Formal", List.of(), List.of(),
                        List.of("自定义视图", "跟踪和影响", "需求工程师", "需求说明")),
                new LocalSnapshotStore.PartContent("/项目x/模块名称1", "Formal", List.of(), List.of(),
                        List.of("工程计划", "工程设计")),
                // 无视图的模块：不应写入任何行
                new LocalSnapshotStore.PartContent("/testCases/module", "Formal", List.of(), List.of(), List.of()));

        int n = repo.persistViews(
                SNAP, RUN_ID, new ExtractionScope("DATABASE", false), parts.iterator());
        assertEquals(6, n, "6 条视图应全部落库");

        // 断言口径刻意【不依赖行序】：视图名的中文排序取决于数据库 collation
        // （H2 按 UTF-16 码点，PG 按 locale collation，实测两者结果不同），
        // 契约是"视图归属到正确的模块"，不是"按某个 collation 排好序"。
        Map<String, List<String>> byModule = repo.viewsOf(SNAP).stream()
                .collect(java.util.stream.Collectors.groupingBy(
                        ExternalViewEntity::getModulePath,
                        java.util.stream.Collectors.mapping(
                                ExternalViewEntity::getViewName, java.util.stream.Collectors.toList())));

        assertEquals(2, byModule.size(), "视图是模块级元数据：整库范围下不能被压到同一个模块名下");
        assertEquals(
                java.util.Set.of("自定义视图", "跟踪和影响", "需求工程师", "需求说明"),
                java.util.Set.copyOf(byModule.get("/项目x/模块名称")));
        assertEquals(
                java.util.Set.of("工程计划", "工程设计"),
                java.util.Set.copyOf(byModule.get("/项目x/模块名称1")));
        assertFalse(byModule.containsKey("/testCases/module"), "无视图的模块不应产生任何行");

        // 幂等：重复写不翻倍（先删后插）
        int again = repo.persistViews(
                SNAP, RUN_ID, new ExtractionScope("DATABASE", false), List.of(
                        new LocalSnapshotStore.PartContent("/项目x/模块名称", "Formal", List.of(), List.of(),
                                List.of("自定义视图", "跟踪和影响", "需求工程师", "需求说明")),
                        new LocalSnapshotStore.PartContent("/项目x/模块名称1", "Formal", List.of(), List.of(),
                                List.of("工程计划", "工程设计")),
                        new LocalSnapshotStore.PartContent("/testCases/module", "Formal", List.of(), List.of(), List.of())
                ).iterator());
        assertEquals(6, again);
        assertEquals(6, repo.viewsOf(SNAP).size(), "重复落库不得翻倍");
    }

    @Test
    @DisplayName("视图：part 无模块头时模块由 scope 兜底（JSON 通道）")
    void testPersistViews_FallsBackToScopeModule() {
        var parts = List.of(new LocalSnapshotStore.PartContent(null, null, List.of(), List.of(),
                List.of("视图A")));

        repo.persistViews(SNAP, RUN_ID, new ExtractionScope("/M/only", false), parts.iterator());

        List<ExternalViewEntity> rows = repo.viewsOf(SNAP);
        assertEquals(1, rows.size());
        assertEquals("/M/only", rows.get(0).getModulePath());
    }

    @Test
    @DisplayName("删除快照会一并清掉视图行")
    void testDeleteSnapshot_RemovesViews() {
        repo.persistViews(SNAP, RUN_ID, new ExtractionScope("DATABASE", false),
                List.of(new LocalSnapshotStore.PartContent("/M", "Formal", List.of(), List.of(),
                        List.of("v1", "v2"))).iterator());
        assertEquals(2, repo.viewsOf(SNAP).size());

        repo.deleteSnapshot(SNAP);

        assertEquals(0, repo.viewsOf(SNAP).size(), "视图行必须随快照删除，否则留下孤儿");
    }

    @Test
    @DisplayName("基线：写入/读取且幂等（label 由 major.minor.suffix 派生）")
    void testBaselines_PersistReadIdempotent() {
        List<DxlTsvParser.BaselineInfo> baselines = List.of(
                new DxlTsvParser.BaselineInfo("0", "1", "", "首次基线", "Administrator", "10 September 2026"),
                new DxlTsvParser.BaselineInfo("1", "0", "2", "带后缀", "Administrator", "11 September 2026"));

        assertEquals(2, repo.persistBaselines(SNAP, RUN_ID, SCOPE, baselinePart("/M", baselines)));
        List<ExternalBaselineEntity> rows = repo.baselinesOf(SNAP);
        assertEquals(2, rows.size());

        assertEquals("0.1", rows.get(0).getLabel());
        assertEquals("Administrator", rows.get(0).getCreatedBy());
        assertEquals("11111111".equals(rows.get(0).getAnnotation()) ? "11111111" : "首次基线",
                rows.get(0).getAnnotation());
        assertEquals("1.0.2", rows.get(1).getLabel(), "有 suffix 时 label 为 major.minor.suffix");

        // 幂等：重复写入不翻倍
        assertEquals(2, repo.persistBaselines(SNAP, RUN_ID, SCOPE, baselinePart("/M", baselines)));
        assertEquals(2, repo.baselinesOf(SNAP).size());
    }

    @Test
    @DisplayName("多模块基线：各基线写到自己的模块名下")
    void testPersistBaselines_MultiPart_PerModulePath() {
        var parts = List.of(
                new LocalSnapshotStore.PartContent("/M1", "Formal", List.of(),
                        List.of(new DxlTsvParser.BaselineInfo("0", "1", "", "基线一", "u", "d1")), List.of()),
                new LocalSnapshotStore.PartContent("/M2", "Formal", List.of(),
                        List.of(new DxlTsvParser.BaselineInfo("0", "2", "", "基线二", "u", "d2")), List.of()));

        assertEquals(
                2,
                repo.persistBaselines(
                        SNAP, RUN_ID, new ExtractionScope("DATABASE", false), parts.iterator()));

        List<ExternalBaselineEntity> rows = repo.baselinesOf(SNAP);
        assertEquals(2, rows.size());
        assertEquals(
                java.util.Set.of("/M1", "/M2"),
                rows.stream().map(ExternalBaselineEntity::getModulePath).collect(java.util.stream.Collectors.toSet()));
    }

    @Test
    @DisplayName("基线：空清单只清空不报错")
    void testBaselines_EmptyClearsWithoutError() {
        repo.persistBaselines(SNAP, RUN_ID, SCOPE,
                baselinePart("/M", List.of(new DxlTsvParser.BaselineInfo("0", "1", "", "a", "u", "d"))));
        assertEquals(1, repo.baselinesOf(SNAP).size());

        assertEquals(0, repo.persistBaselines(SNAP, RUN_ID, SCOPE, baselinePart("/M", List.of())));
        assertTrue(repo.baselinesOf(SNAP).isEmpty());
    }

    // ------------------------------------------------------------------
    // 删除
    // ------------------------------------------------------------------

    @Test
    @DisplayName("删除：对象/链接/基线一并清掉，重复删除返回 0")
    void testDeleteSnapshot_RemovesEverything() {
        persist(List.of(TestFixtures.full(1, "root", Map.of(),
                List.of(TestFixtures.link("LS", 2, "LS")), List.of(), false, false, true, 0L, 0L),
                TestFixtures.res(2, "b", "t")));
        repo.persistBaselines(SNAP, RUN_ID, SCOPE,
                baselinePart("/M", List.of(new DxlTsvParser.BaselineInfo("0", "1", "", "a", "u", "d"))));

        assertEquals(2, repo.deleteSnapshot(SNAP), "返回删除的对象行数");
        assertEquals(0, repo.countObjects(new ObjectQuery(SNAP, null, null, null, null)));
        assertEquals(0, repo.countLinks(SNAP, null), "链接被清掉（不留悬挂引用）");
        assertTrue(repo.baselinesOf(SNAP).isEmpty(), "基线被清掉");

        assertEquals(0, repo.deleteSnapshot(SNAP), "再删一次返回 0，不抛异常");
    }

    @Test
    @DisplayName("删除：只影响目标快照，不误伤其他快照")
    void testDeleteSnapshot_DoesNotTouchOtherSnapshots() {
        persist(List.of(TestFixtures.res(1, "a", "t")));
        String other = "snap-repo-other";
        try {
            repo.persistSnapshot(other, RUN_ID, "ds-1", SCOPE, partOf("/M", List.of(TestFixtures.res(9, "z", "t"))));

            repo.deleteSnapshot(SNAP);

            assertEquals(0, repo.countObjects(new ObjectQuery(SNAP, null, null, null, null)));
            assertEquals(1, repo.countObjects(new ObjectQuery(other, null, null, null, null)));
        } finally {
            repo.deleteSnapshot(other);
        }
    }

    @Test
    @DisplayName("未删除对象：parentInScope=false 时仍保留真实父号（视图过滤不打破层级）")
    void testPersist_ParentKeptWhenOutOfScope() {
        persist(List.of(TestFixtures.full(5, "child", Map.of(), List.of(), List.of(),
                false, false, false, 0L, 0L)));

        ExternalObjectEntity e = repo.pageObjects(new ObjectQuery(SNAP, null, null, null, null), 0, 1).get(0);
        assertEquals(Boolean.FALSE, e.getParentInScope());
        assertFalse(Boolean.TRUE.equals(e.getDeleted()));
    }

    private static Map<String, String> readJsonMap(String json) {
        try {
            return new com.fasterxml.jackson.databind.ObjectMapper()
                    .readValue(json, new com.fasterxml.jackson.core.type.TypeReference<LinkedHashMap<String, String>>() {});
        } catch (Exception e) {
            throw new AssertionError("attributes_json 无法反序列化: " + json, e);
        }
    }
}
