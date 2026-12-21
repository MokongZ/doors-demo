package com.eda.persistence.mybatis;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.eda.domain.enums.AccessMode;
import com.eda.domain.enums.CheckpointType;
import com.eda.domain.model.ExtractionCheckpoint;
import com.eda.persistence.CheckpointRepository;
import com.eda.persistence.entity.CheckpointEntity;
import com.eda.persistence.mapper.CheckpointMapper;

import org.springframework.stereotype.Repository;

import java.time.Instant;
import java.util.Optional;

/** extraction_checkpoint 仓储（MyBatis-Plus；select→update/insert 实现 upsert） */
@Repository
public class MybatisCheckpointRepository implements CheckpointRepository {

    private final CheckpointMapper mapper;

    public MybatisCheckpointRepository(CheckpointMapper mapper) {
        this.mapper = mapper;
    }

    @Override
    public Optional<ExtractionCheckpoint> findBy(
            String dataSourceId, String scopeKey, AccessMode accessMode) {
        CheckpointEntity entity = selectEntity(dataSourceId, scopeKey, accessMode);
        return entity == null ? Optional.empty() : Optional.of(toDomain(entity));
    }

    @Override
    public ExtractionCheckpoint save(ExtractionCheckpoint cp) {
        CheckpointEntity entity = toEntity(cp);
        CheckpointEntity existing = selectEntity(cp.dataSourceId(), cp.scopeKey(), cp.accessMode());
        if (existing != null) {
            entity.setId(existing.getId());
            entity.setUpdatedAt(Instant.now());
            mapper.updateById(entity);
        } else {
            entity.setUpdatedAt(null); // 走 DB default now()
            mapper.insert(entity);
        }
        return cp;
    }

    @Override
    public int clearSnapshotReferences(String snapshotId) {
        if (snapshotId == null || snapshotId.isBlank()) {
            return 0;
        }
        // 两个快照列都重置为 null：下一次运行为全新基线（FULL 语义），而不是卡在已删快照上
        return mapper.update(
                null,
                Wrappers.<CheckpointEntity>lambdaUpdate()
                        .set(CheckpointEntity::getLastSuccessSnapshotId, null)
                        .set(CheckpointEntity::getLastAttemptedSnapshotId, null)
                        .set(CheckpointEntity::getUpdatedAt, Instant.now())
                        .and(w -> w.eq(CheckpointEntity::getLastSuccessSnapshotId, snapshotId)
                                .or()
                                .eq(CheckpointEntity::getLastAttemptedSnapshotId, snapshotId)));
    }

    private CheckpointEntity selectEntity(
            String dataSourceId, String scopeKey, AccessMode accessMode) {
        return mapper.selectOne(
                Wrappers.<CheckpointEntity>lambdaQuery()
                        .eq(CheckpointEntity::getDataSourceId, dataSourceId)
                        .eq(CheckpointEntity::getScopeKey, scopeKey)
                        .eq(CheckpointEntity::getAccessMode, accessMode.name()));
    }

    // ---------------- 转换 ----------------

    private ExtractionCheckpoint toDomain(CheckpointEntity e) {
        ExtractionCheckpoint cp =
                new ExtractionCheckpoint(
                        e.getDataSourceId(),
                        e.getScopeKey(),
                        AccessMode.valueOf(e.getAccessMode()));
        cp.type(CheckpointType.valueOf(e.getCheckpointType()));
        cp.position(e.getPosition());
        cp.lastSuccessSnapshotId(e.getLastSuccessSnapshotId());
        cp.lastAttemptedSnapshotId(e.getLastAttemptedSnapshotId());
        cp.lastRunId(e.getLastRunId());
        cp.status(e.getStatus());
        cp.errorMessage(e.getErrorMessage());
        return cp;
    }

    private CheckpointEntity toEntity(ExtractionCheckpoint cp) {
        CheckpointEntity e = new CheckpointEntity();
        e.setDataSourceId(cp.dataSourceId());
        e.setScopeKey(cp.scopeKey());
        e.setAccessMode(cp.accessMode().name());
        e.setCheckpointType(cp.type().name());
        e.setPosition(cp.position());
        e.setLastSuccessSnapshotId(cp.lastSuccessSnapshotId());
        e.setLastAttemptedSnapshotId(cp.lastAttemptedSnapshotId());
        e.setLastRunId(cp.lastRunId());
        e.setStatus(cp.status());
        e.setErrorMessage(cp.errorMessage());
        return e;
    }
}
