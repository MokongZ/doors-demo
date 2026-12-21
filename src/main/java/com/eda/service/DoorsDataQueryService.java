package com.eda.service;

import com.eda.persistence.DoorsDataRepository;
import com.eda.persistence.SnapshotCatalogRepository;
import com.eda.persistence.entity.ExternalLinkEntity;
import com.eda.persistence.entity.ExternalViewEntity;
import com.eda.persistence.entity.SnapshotEntity;
import com.eda.persistence.entity.ExternalObjectEntity;
import com.eda.persistence.query.ObjectQuery;
import com.eda.persistence.query.SnapshotAggregate;
import com.eda.dto.resp.BaselineResp;
import com.eda.dto.resp.LinkResp;
import com.eda.dto.resp.ObjectDetailResp;
import com.eda.dto.resp.ObjectSummaryResp;
import com.eda.dto.resp.PageResp;
import com.eda.dto.resp.SnapshotSummaryResp;
import com.eda.dto.resp.ViewResp;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** 落库数据查询（供查看页面 / 后续交付）：快照概况、对象分页、对象详情、统计。 */
@Service
public class DoorsDataQueryService {

    private static final Logger log = LoggerFactory.getLogger(DoorsDataQueryService.class);

    private static final int MAX_LIMIT = 500;
    private static final String DIRECTION_OUT = "OUT";

    private final DoorsDataRepository repo;
    private final SnapshotCatalogRepository snapshotCatalog;
    private final ObjectMapper json;

    public DoorsDataQueryService(
            DoorsDataRepository repo, SnapshotCatalogRepository snapshotCatalog, ObjectMapper json) {
        this.repo = repo;
        this.snapshotCatalog = snapshotCatalog;
        this.json = json;
    }

    /** 快照列表（含链接数），按生成时间倒序 */
    public List<SnapshotSummaryResp> snapshots(int limit) {
        List<SnapshotAggregate> aggregates = repo.snapshotAggregates(clamp(limit));
        // 编排元数据批量取（避免 N+1）；历史快照可能早于目录表启用，缺行时为 null
        Map<String, SnapshotEntity> catalog =
                snapshotCatalog.byIds(
                        aggregates.stream().map(SnapshotAggregate::getSnapshotId).toList());
        return aggregates.stream()
                .map(
                        agg ->
                                SnapshotSummaryResp.of(
                                        agg,
                                        catalog.get(agg.getSnapshotId()),
                                        repo.countLinks(agg.getSnapshotId(), null)))
                .toList();
    }

    /** 最新快照 id（页面未指定时默认展示） */
    public String latestSnapshotId() {
        List<SnapshotAggregate> aggregates = repo.snapshotAggregates(1);
        return aggregates.isEmpty() ? null : aggregates.get(0).getSnapshotId();
    }

    /**
     * 快照的模块基线清单。
     *
     * @param snapshotId 为空时取最新快照
     */
    public List<BaselineResp> baselines(String snapshotId) {
        String sid = resolveSnapshot(snapshotId);
        if (sid == null) {
            return List.of();
        }
        return repo.baselinesOf(sid).stream().map(BaselineResp::from).toList();
    }

    /** 对象分页（relativeNumber 升序；无快照时返回空页而非报错） */
    public PageResp<ObjectSummaryResp> objects(
            String snapshotId,
            String modulePath,
            String keyword,
            Boolean deleted,
            Boolean modified,
            int offset,
            int limit) {
        int lim = clamp(limit);
        int off = Math.max(0, offset);
        String sid = resolveSnapshot(snapshotId);
        if (sid == null) {
            return new PageResp<>(0, off, lim, List.of());
        }
        ObjectQuery query = new ObjectQuery(sid, modulePath, keyword, deleted, modified);
        long total = repo.countObjects(query);
        List<ObjectSummaryResp> items =
                repo.pageObjects(query, off, lim).stream().map(ObjectSummaryResp::from).toList();
        return new PageResp<>(total, off, lim, items);
    }

    /**
     * 对象详情（按数据库主键；页面列表使用）。
     *
     * @param snapshotId 可选：给定时校验该对象确属此快照，否则 404（修复「忽略 snapshotId」导致跨快照误命中）
     */
    public ObjectDetailResp detail(long id, String snapshotId) {
        ExternalObjectEntity e =
                repo.findObject(id)
                        .orElseThrow(
                                () ->
                                        new ResponseStatusException(
                                                HttpStatus.NOT_FOUND, "object not found: " + id));
        if (snapshotId != null && !snapshotId.isBlank() && !snapshotId.equals(e.getSnapshotId())) {
            throw new ResponseStatusException(
                    HttpStatus.NOT_FOUND,
                    "object " + id + " does not belong to snapshot " + snapshotId);
        }
        return toDetail(e);
    }

    /**
     * 对象详情（按 {@code (快照, 模块, 绝对号)} 稳定寻址）。
     *
     * <p>主键在快照删除重导后会变，外部系统/存档链接必须用本入口。绝对号跨模块会重复，
     * 未指定模块且命中多条时返回 409 并列出候选模块，而不是随便挑一条。
     */
    public ObjectDetailResp detailByAbsolute(String snapshotId, String modulePath, long absoluteNumber) {
        String sid = resolveSnapshot(snapshotId);
        if (sid == null) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "no snapshot available");
        }
        List<ExternalObjectEntity> hits = repo.findObjectsByAbs(sid, modulePath, absoluteNumber);
        if (hits.isEmpty()) {
            throw new ResponseStatusException(
                    HttpStatus.NOT_FOUND,
                    "absolute number "
                            + absoluteNumber
                            + " not found in snapshot "
                            + sid
                            + (modulePath == null || modulePath.isBlank() ? "" : " module " + modulePath));
        }
        if (hits.size() > 1) {
            throw new ResponseStatusException(
                    HttpStatus.CONFLICT,
                    "absolute number "
                            + absoluteNumber
                            + " is ambiguous in snapshot "
                            + sid
                            + " (present in modules "
                            + hits.stream().map(ExternalObjectEntity::getModulePath).distinct().toList()
                            + "); specify module");
        }
        return toDetail(hits.get(0));
    }

    /** 实体 → 详情响应（含属性与出/入链） */
    private ObjectDetailResp toDetail(ExternalObjectEntity e) {
        List<LinkResp> links =
                repo.linksOf(e.getSnapshotId(), e.getExternalId()).stream()
                        .map(LinkResp::from)
                        .toList();
        List<LinkResp> outLinks =
                links.stream().filter(l -> DIRECTION_OUT.equals(l.direction())).toList();
        List<LinkResp> inLinks =
                links.stream().filter(l -> !DIRECTION_OUT.equals(l.direction())).toList();
        return new ObjectDetailResp(
                nz(e.getId()),
                e.getSnapshotId(),
                e.getModulePath(),
                e.getViewName(),
                e.getExternalId(),
                nz(e.getAbsoluteNumber()),
                e.getHeading(),
                e.getObjectText(),
                e.getObjectLevel() == null ? 0 : e.getObjectLevel(),
                e.getParentExternalId(),
                !Boolean.FALSE.equals(e.getParentInScope()),
                Boolean.TRUE.equals(e.getDeleted()),
                Boolean.TRUE.equals(e.getModified()),
                nz(e.getCreatedOn()),
                e.getLastModifiedOn(),
                readAttributes(e.getAttributesJson()),
                outLinks,
                inLinks);
    }

    /** 快照统计（页面概览卡片） */
    public Map<String, Object> stats(String snapshotId) {
        String sid = resolveSnapshot(snapshotId);
        Map<String, Object> stats = new LinkedHashMap<>();
        stats.put("snapshotId", sid);
        if (sid == null) {
            stats.put("objects", 0L);
            stats.put("deleted", 0L);
            stats.put("modified", 0L);
            stats.put("outLinks", 0L);
            stats.put("inLinks", 0L);
            stats.put("modules", 0);
            stats.put("attributes", 0L);
            stats.put("objectsWithAttributes", 0L);
            stats.put("objectsWithParent", 0L);
            stats.put("baselines", 0);
            stats.put("views", 0);
            return stats;
        }
        SnapshotAggregate agg = repo.snapshotAggregate(sid);
        stats.put("objects", agg == null ? 0L : nz(agg.getObjectCount()));
        stats.put("deleted", agg == null ? 0L : nz(agg.getDeletedCount()));
        stats.put("modified", agg == null ? 0L : nz(agg.getModifiedCount()));
        stats.put("outLinks", repo.countLinks(sid, DIRECTION_OUT));
        stats.put("inLinks", repo.countLinks(sid, "IN"));
        stats.put("modules", repo.modulePaths(sid).size());
        stats.put("views", repo.viewsOf(sid).size());
        // 五类数据的覆盖度：
        //   Attribute -> attributes（键值对总数）+ objectsWithAttributes
        //   Hierarchy -> objectsWithParent
        //   Link      -> outLinks / inLinks
        //   Baseline  -> baselines
        //   View      -> views
        // 把这些一次性报全，是为了让「数据到底拿到没拿到」能从 API 一眼看出来 ——
        // 用内嵌库（H2）部署时现场没有 psql，只能靠 API 核对。
        List<String> attrJson = repo.attributesJsonOf(sid);
        long attributeCount = 0;
        for (String one : attrJson) {
            attributeCount += readAttributes(one).size();
        }
        stats.put("attributes", attributeCount);
        stats.put("objectsWithAttributes", (long) attrJson.size());
        stats.put("objectsWithParent", repo.countObjectsWithParent(sid));
        stats.put("baselines", repo.baselinesOf(sid).size());
        return stats;
    }

    /**
     * 快照内的视图清单（可按模块过滤）。
     *
     * <p>只有名字：DXL 侧列定义接口不可用（探针穷举确认），所以这里给的是"该模块存在哪些视图"。
     */
    public List<ViewResp> views(String snapshotId, String modulePath) {
        String sid = resolveSnapshot(snapshotId);
        if (sid == null) {
            return List.of();
        }
        return repo.viewsOf(sid).stream()
                .filter(v -> modulePath == null || modulePath.isBlank()
                        || modulePath.equals(v.getModulePath()))
                .map(ViewResp::from)
                .toList();
    }

    /** 快照内的模块路径（页面筛选下拉） */
    public List<String> modules(String snapshotId) {
        String sid = resolveSnapshot(snapshotId);
        return sid == null ? List.of() : repo.modulePaths(sid);
    }

    // ------------------------------------------------------------------

    private String resolveSnapshot(String snapshotId) {
        return snapshotId == null || snapshotId.isBlank() ? latestSnapshotId() : snapshotId;
    }

    private int clamp(int limit) {
        if (limit <= 0) {
            return 50;
        }
        return Math.min(limit, MAX_LIMIT);
    }

    /** 属性 JSON 反序列化（容错：损坏/空值返回空 Map，不阻断详情展示） */
    private Map<String, String> readAttributes(String attributesJson) {
        if (attributesJson == null || attributesJson.isBlank()) {
            return Map.of();
        }
        try {
            return json.readValue(attributesJson, new TypeReference<Map<String, String>>() {});
        } catch (Exception e) {
            log.warn("cannot parse attributes_json, returning empty: {}", e.getMessage());
            return Map.of();
        }
    }

    private static long nz(Long v) {
        return v == null ? 0L : v;
    }
}
