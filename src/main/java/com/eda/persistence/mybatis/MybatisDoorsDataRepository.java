package com.eda.persistence.mybatis;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.eda.domain.model.ExternalLink;
import com.eda.domain.model.ExternalResource;
import com.eda.domain.model.ExtractionScope;
import com.eda.exception.EdaException;
import com.eda.persistence.DoorsDataRepository;
import com.eda.persistence.entity.ExternalBaselineEntity;
import com.eda.persistence.entity.ExternalLinkEntity;
import com.eda.persistence.entity.ExternalObjectEntity;
import com.eda.persistence.entity.ExternalViewEntity;
import com.eda.persistence.mapper.DoorsBaselineMapper;
import com.eda.persistence.mapper.DoorsLinkMapper;
import com.eda.persistence.mapper.DoorsObjectMapper;
import com.eda.persistence.mapper.DoorsViewMapper;
import com.eda.persistence.query.ObjectQuery;
import com.eda.persistence.query.SnapshotAggregate;
import com.eda.store.DxlTsvParser;
import com.eda.store.LocalSnapshotStore;
import com.eda.util.ContentHasher;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;

import org.springframework.stereotype.Repository;

import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/** external_object / external_link / external_baseline 仓储（MyBatis-Plus；多值 INSERT 批量写入，200 条/批） */
@Repository
public class MybatisDoorsDataRepository implements DoorsDataRepository {

    /** 批量大小（对象正文可能较大，避免单条 INSERT 语句过长） */
    private static final int BATCH = 200;

    /** 链接方向常量 */
    public static final String DIRECTION_OUT = "OUT";
    public static final String DIRECTION_IN = "IN";

    private final DoorsObjectMapper objectMapper;
    private final DoorsViewMapper viewMapper;
    private final DoorsLinkMapper linkMapper;
    private final DoorsBaselineMapper baselineMapper;
    private final ObjectMapper json;

    public MybatisDoorsDataRepository(
            DoorsObjectMapper objectMapper, DoorsLinkMapper linkMapper, DoorsBaselineMapper baselineMapper,
            DoorsViewMapper viewMapper, ObjectMapper json) {
        this.objectMapper = objectMapper;
        this.linkMapper = linkMapper;
        this.baselineMapper = baselineMapper;
        this.viewMapper = viewMapper;
        this.json = json;
    }

    @Override
    public int persistViews(
            String snapshotId, long runId, ExtractionScope scope, Iterator<LocalSnapshotStore.PartContent> parts) {
        // 幂等：先删后插
        viewMapper.delete(
                Wrappers.<ExternalViewEntity>lambdaQuery()
                        .eq(ExternalViewEntity::getSnapshotId, snapshotId));
        List<ExternalViewEntity> rows = new ArrayList<>();
        // 视图是模块级元数据：整库范围下每个 part 有各自的视图，module_path 必须按 part 归属写
        while (parts.hasNext()) {
            LocalSnapshotStore.PartContent part = parts.next();
            String modulePath = modulePathOf(part, scope);
            for (String viewName : part.views()) {
                if (viewName == null || viewName.isBlank()) {
                    continue;
                }
                ExternalViewEntity e = new ExternalViewEntity();
                e.setSnapshotId(snapshotId);
                e.setRunId(runId);
                e.setModulePath(modulePath);
                e.setViewName(viewName);
                rows.add(e);
            }
        }
        for (ExternalViewEntity e : rows) {
            viewMapper.insert(e);
        }
        return rows.size();
    }

    @Override
    public List<ExternalViewEntity> viewsOf(String snapshotId) {
        return viewMapper.selectList(
                Wrappers.<ExternalViewEntity>lambdaQuery()
                        .eq(ExternalViewEntity::getSnapshotId, snapshotId)
                        .orderByAsc(ExternalViewEntity::getModulePath)
                        .orderByAsc(ExternalViewEntity::getViewName));
    }

    @Override
    public int persistBaselines(
            String snapshotId, long runId, ExtractionScope scope, Iterator<LocalSnapshotStore.PartContent> parts) {
        // 幂等：先删后插
        baselineMapper.delete(
                Wrappers.<ExternalBaselineEntity>lambdaQuery()
                        .eq(ExternalBaselineEntity::getSnapshotId, snapshotId));
        List<ExternalBaselineEntity> rows = new ArrayList<>();
        // 基线是模块级元数据：整库/项目范围下每个 part 各有自己的基线，
        // module_path 必须按 part 归属写，否则所有模块的基线会被归到同一个模块名下。
        while (parts.hasNext()) {
            LocalSnapshotStore.PartContent part = parts.next();
            String modulePath = modulePathOf(part, scope);
            for (DxlTsvParser.BaselineInfo b : part.baselines()) {
                ExternalBaselineEntity e = new ExternalBaselineEntity();
                e.setSnapshotId(snapshotId);
                e.setRunId(runId);
                e.setModulePath(modulePath);
                e.setMajor(b.major());
                e.setMinor(b.minor());
                e.setSuffix(b.suffix());
                // label 是 major.minor[.suffix] 的可读形式，便于展示与排序
                e.setLabel(b.label());
                e.setAnnotation(b.annotation());
                e.setCreatedBy(b.user());
                e.setBaselineDate(b.date());
                rows.add(e);
            }
        }
        if (rows.isEmpty()) {
            return 0;
        }
        baselineMapper.insertBatch(rows);
        return rows.size();
    }

    /** part 自带模块时用它，否则回退到 scope 的模块路径（JSON 通道 / 单模块场景） */
    private static String modulePathOf(LocalSnapshotStore.PartContent part, ExtractionScope scope) {
        String mp = part.modulePath();
        if (mp != null && !mp.isBlank()) {
            return mp;
        }
        return scope == null ? null : scope.modulePath();
    }

    @Override
    public List<ExternalBaselineEntity> baselinesOf(String snapshotId) {
        return baselineMapper.selectList(
                Wrappers.<ExternalBaselineEntity>lambdaQuery()
                        .eq(ExternalBaselineEntity::getSnapshotId, snapshotId)
                        .orderByAsc(ExternalBaselineEntity::getMajor)
                        .orderByAsc(ExternalBaselineEntity::getMinor));
    }

    @Override
    public int deleteSnapshot(String snapshotId) {
        // 先删从表（链接/基线/视图），再删主表（对象），避免悬挂引用
        linkMapper.delete(
                Wrappers.<ExternalLinkEntity>lambdaQuery()
                        .eq(ExternalLinkEntity::getSnapshotId, snapshotId));
        baselineMapper.delete(
                Wrappers.<ExternalBaselineEntity>lambdaQuery()
                        .eq(ExternalBaselineEntity::getSnapshotId, snapshotId));
        viewMapper.delete(
                Wrappers.<ExternalViewEntity>lambdaQuery()
                        .eq(ExternalViewEntity::getSnapshotId, snapshotId));
        return objectMapper.delete(
                Wrappers.<ExternalObjectEntity>lambdaQuery()
                        .eq(ExternalObjectEntity::getSnapshotId, snapshotId));
    }

    // ------------------------------------------------------------------
    // 写入
    // ------------------------------------------------------------------

    @Override
    public int persistSnapshot(
            String snapshotId,
            long runId,
            String dataSourceId,
            ExtractionScope scope,
            Iterator<LocalSnapshotStore.PartContent> parts) {

        // 幂等：清空该快照旧数据（replay 重放 / 重复 ingest 不会产生重复行）
        objectMapper.delete(
                Wrappers.<ExternalObjectEntity>lambdaQuery()
                        .eq(ExternalObjectEntity::getSnapshotId, snapshotId));
        linkMapper.delete(
                Wrappers.<ExternalLinkEntity>lambdaQuery()
                        .eq(ExternalLinkEntity::getSnapshotId, snapshotId));

        List<ExternalObjectEntity> objects = new ArrayList<>(BATCH);
        List<ExternalLinkEntity> links = new ArrayList<>(BATCH);
        int count = 0;
        while (parts.hasNext()) {
            LocalSnapshotStore.PartContent part = parts.next();
            // 模块归属按 part 走：整库快照里每个 part 就是自己那个模块
            String modulePath = modulePathOf(part, scope);
            for (ExternalResource r : part.resources()) {
                objects.add(toObject(snapshotId, runId, dataSourceId, scope, modulePath, r));
                appendLinks(links, snapshotId, runId, r);
                if (objects.size() >= BATCH) {
                    objectMapper.insertBatch(objects);
                    objects.clear();
                }
                if (links.size() >= BATCH) {
                    linkMapper.insertBatch(links);
                    links.clear();
                }
                count++;
            }
        }
        if (!objects.isEmpty()) {
            objectMapper.insertBatch(objects);
        }
        if (!links.isEmpty()) {
            linkMapper.insertBatch(links);
        }
        return count;
    }

    private ExternalObjectEntity toObject(
            String snapshotId,
            long runId,
            String dataSourceId,
            ExtractionScope scope,
            String modulePath,
            ExternalResource r) {
        ExternalObjectEntity e = new ExternalObjectEntity();
        e.setSnapshotId(snapshotId);
        e.setRunId(runId);
        e.setDataSourceId(dataSourceId);
        e.setScopeKey(scope.scopeKey());
        // 模块归属来自 part（多模块快照里每个 part 一个模块），而不是 scope
        e.setModulePath(modulePath);
        e.setViewName(scope.viewName());
        e.setExternalId(r.externalId());
        e.setAbsoluteNumber(r.absoluteNumber());
        e.setHeading(r.heading());
        e.setObjectText(r.text());
        e.setObjectLevel(r.level());
        e.setParentExternalId(r.parentExternalId());
        e.setParentInScope(r.parentInScope());
        e.setDeleted(r.deleted());
        e.setModified(r.modified());
        e.setCreatedOn(r.createdOn());
        e.setLastModifiedOn(r.lastModifiedOn());
        e.setAttributesJson(writeAttributes(r.attributes()));
        e.setContentHash(ContentHasher.hash(r));
        return e;
    }

    /**
     * 内联链接展开为行：OUT = 本对象为源（part 内联 outLinks）；IN = 本对象为目标（inLinks）。
     *
     * <p>注意：part 内联的 relationType 实际是 DXL 的 linkset 模块短名（DOORS 中 linkset 名即链接类型），
     * 故 relationType 取该值；linkModule 与 otherVersion 在 part 层面无独立来源，留 null。
     */
    private void appendLinks(
            List<ExternalLinkEntity> sink, String snapshotId, long runId, ExternalResource r) {
        if (r.outLinks() != null) {
            for (ExternalLink l : r.outLinks()) {
                sink.add(
                        link(
                                snapshotId,
                                runId,
                                r,
                                DIRECTION_OUT,
                                l.module(),
                                l.absNo(),
                                l.relationType()));
            }
        }
        if (r.inLinks() != null) {
            for (ExternalLink l : r.inLinks()) {
                sink.add(
                        link(
                                snapshotId,
                                runId,
                                r,
                                DIRECTION_IN,
                                l.module(),
                                l.absNo(),
                                l.relationType()));
            }
        }
    }

    private ExternalLinkEntity link(
            String snapshotId,
            long runId,
            ExternalResource r,
            String direction,
            String otherModule,
            long otherAbsNo,
            String relationType) {
        ExternalLinkEntity e = new ExternalLinkEntity();
        e.setSnapshotId(snapshotId);
        e.setRunId(runId);
        e.setOwnerExternalId(r.externalId());
        e.setOwnerAbsNo(r.absoluteNumber());
        e.setDirection(direction);
        e.setLinkModule(null);
        e.setOtherModule(otherModule);
        e.setOtherAbsNo(otherAbsNo);
        e.setOtherVersion(null);
        e.setRelationType(relationType);
        return e;
    }

    private String writeAttributes(Map<String, String> attributes) {
        if (attributes == null || attributes.isEmpty()) {
            return "{}";
        }
        try {
            return json.writeValueAsString(attributes);
        } catch (JsonProcessingException e) {
            throw new EdaException("cannot serialize object attributes", e);
        }
    }

    // ------------------------------------------------------------------
    // 查询
    // ------------------------------------------------------------------

    @Override
    public long countObjects(ObjectQuery query) {
        return objectMapper.selectCount(objectWrapper(query));
    }

    @Override
    public List<ExternalObjectEntity> pageObjects(ObjectQuery query, int offset, int limit) {
        return objectMapper.selectList(
                objectWrapper(query)
                        .orderByAsc(ExternalObjectEntity::getAbsoluteNumber)
                        .last("LIMIT " + limit + " OFFSET " + offset));
    }

    @Override
    public Optional<ExternalObjectEntity> findObject(long id) {
        return Optional.ofNullable(objectMapper.selectById(id));
    }

    @Override
    public List<ExternalObjectEntity> findObjectsByAbs(
            String snapshotId, String modulePath, long absoluteNumber) {
        LambdaQueryWrapper<ExternalObjectEntity> w =
                Wrappers.<ExternalObjectEntity>lambdaQuery()
                        .eq(ExternalObjectEntity::getSnapshotId, snapshotId)
                        .eq(ExternalObjectEntity::getAbsoluteNumber, absoluteNumber);
        if (modulePath != null && !modulePath.isBlank()) {
            w.eq(ExternalObjectEntity::getModulePath, modulePath);
        }
        return objectMapper.selectList(w.orderByAsc(ExternalObjectEntity::getModulePath));
    }

    @Override
    public List<ExternalLinkEntity> linksOf(String snapshotId, String ownerExternalId) {
        return linkMapper.selectList(
                Wrappers.<ExternalLinkEntity>lambdaQuery()
                        .eq(ExternalLinkEntity::getSnapshotId, snapshotId)
                        .eq(ExternalLinkEntity::getOwnerExternalId, ownerExternalId)
                        .orderByAsc(ExternalLinkEntity::getDirection)
                        .orderByAsc(ExternalLinkEntity::getId));
    }

    @Override
    public long countLinks(String snapshotId, String direction) {
        LambdaQueryWrapper<ExternalLinkEntity> w =
                Wrappers.<ExternalLinkEntity>lambdaQuery()
                        .eq(ExternalLinkEntity::getSnapshotId, snapshotId);
        if (direction != null) {
            w.eq(ExternalLinkEntity::getDirection, direction);
        }
        return linkMapper.selectCount(w);
    }

    @Override
    public List<SnapshotAggregate> snapshotAggregates(int limit) {
        return objectMapper.selectSnapshotAggregates(limit);
    }

    @Override
    public SnapshotAggregate snapshotAggregate(String snapshotId) {
        return objectMapper.selectSnapshotAggregate(snapshotId);
    }

    @Override
    public List<String> modulePaths(String snapshotId) {
        return objectMapper.selectModulePaths(snapshotId);
    }

    @Override
    public long countObjectsWithParent(String snapshotId) {
        return objectMapper.countObjectsWithParent(snapshotId);
    }

    @Override
    public List<String> attributesJsonOf(String snapshotId) {
        return objectMapper.selectAttributesJson(snapshotId);
    }

    private LambdaQueryWrapper<ExternalObjectEntity> objectWrapper(ObjectQuery q) {
        LambdaQueryWrapper<ExternalObjectEntity> w =
                Wrappers.<ExternalObjectEntity>lambdaQuery()
                        .eq(ExternalObjectEntity::getSnapshotId, q.snapshotId());
        if (q.modulePath() != null && !q.modulePath().isBlank()) {
            w.eq(ExternalObjectEntity::getModulePath, q.modulePath());
        }
        if (q.deleted() != null) {
            w.eq(ExternalObjectEntity::getDeleted, q.deleted());
        }
        if (q.modified() != null) {
            w.eq(ExternalObjectEntity::getModified, q.modified());
        }
        if (q.keyword() != null && !q.keyword().isBlank()) {
            String kw = q.keyword().trim();
            w.and(
                    x ->
                            x.like(ExternalObjectEntity::getHeading, kw)
                                    .or()
                                    .like(ExternalObjectEntity::getExternalId, kw));
        }
        return w;
    }
}
