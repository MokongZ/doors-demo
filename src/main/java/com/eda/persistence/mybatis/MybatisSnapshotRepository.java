package com.eda.persistence.mybatis;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.eda.domain.model.SnapshotMeta;
import com.eda.persistence.SnapshotCatalogRepository;
import com.eda.persistence.entity.SnapshotEntity;
import com.eda.persistence.mapper.SnapshotMapper;

import org.springframework.stereotype.Repository;

import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/** snapshot 目录仓储的 MyBatis-Plus 实现 */
@Repository
public class MybatisSnapshotRepository implements SnapshotCatalogRepository {

    private final SnapshotMapper mapper;

    public MybatisSnapshotRepository(SnapshotMapper mapper) {
        this.mapper = mapper;
    }

    @Override
    public boolean saveIfAbsent(SnapshotMeta meta) {
        if (mapper.selectById(meta.snapshotId()) != null) {
            return false;
        }
        SnapshotEntity e = new SnapshotEntity();
        e.setSnapshotId(meta.snapshotId());
        e.setRunId(meta.runId());
        e.setDataSourceId(meta.dataSourceId());
        e.setScopeKey(meta.scopeKey());
        e.setStatus(meta.status());
        e.setStorageLocation(meta.storageLocation());
        e.setChecksum(meta.checksum());
        e.setResourceCount(meta.resourceCount());
        e.setRelationCount(meta.relationCount());
        e.setSourceVersion(meta.sourceVersion());
        e.setCreatedAt(meta.createdAt());
        e.setCompletedAt(meta.completedAt());
        mapper.insert(e);
        return true;
    }

    @Override
    public Optional<SnapshotEntity> findById(String snapshotId) {
        return Optional.ofNullable(mapper.selectById(snapshotId));
    }

    @Override
    public Map<String, SnapshotEntity> byIds(Collection<String> snapshotIds) {
        Map<String, SnapshotEntity> out = new LinkedHashMap<>();
        if (snapshotIds == null || snapshotIds.isEmpty()) {
            return out;
        }
        List<SnapshotEntity> rows =
                mapper.selectList(
                        Wrappers.<SnapshotEntity>lambdaQuery()
                                .in(SnapshotEntity::getSnapshotId, snapshotIds));
        for (SnapshotEntity e : rows) {
            out.put(e.getSnapshotId(), e);
        }
        return out;
    }

    @Override
    public List<SnapshotEntity> recent(int limit) {
        return mapper.selectList(
                Wrappers.<SnapshotEntity>lambdaQuery()
                        .orderByDesc(SnapshotEntity::getCreatedAt)
                        .last("LIMIT " + Math.max(1, limit)));
    }

    @Override
    public void deleteById(String snapshotId) {
        mapper.deleteById(snapshotId);
    }
}
