package com.eda.persistence.mybatis;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.eda.domain.enums.ExtractionStatus;
import com.eda.domain.enums.ExtractionType;
import com.eda.domain.enums.TriggerType;
import com.eda.domain.model.ExtractionRun;
import com.eda.persistence.RunRepository;
import com.eda.persistence.entity.RunEntity;
import com.eda.persistence.mapper.RunMapper;

import org.springframework.stereotype.Repository;

import java.util.List;
import java.util.Optional;

/** extraction_run 仓储（MyBatis-Plus） */
@Repository
public class MybatisRunRepository implements RunRepository {

    private final RunMapper mapper;

    public MybatisRunRepository(RunMapper mapper) {
        this.mapper = mapper;
    }

    @Override
    public ExtractionRun insert(ExtractionRun run) {
        RunEntity entity = toEntity(run);
        mapper.insert(entity); // IdType.AUTO → 回填 id
        run.assignId(entity.getId());
        return run;
    }

    @Override
    public ExtractionRun update(ExtractionRun run) {
        mapper.updateById(toEntity(run));
        return run;
    }

    @Override
    public Optional<ExtractionRun> findById(long id) {
        RunEntity entity = mapper.selectById(id);
        return entity == null ? Optional.empty() : Optional.of(toDomain(entity));
    }

    @Override
    public List<ExtractionRun> recent(int limit) {
        return mapper
                .selectList(
                        Wrappers.<RunEntity>lambdaQuery()
                                .orderByDesc(RunEntity::getId)
                                .last("LIMIT " + limit))
                .stream()
                .map(this::toDomain)
                .toList();
    }

    // ---------------- 转换 ----------------

    private ExtractionRun toDomain(RunEntity e) {
        ExtractionRun run =
                new ExtractionRun(
                        e.getDataSourceId(),
                        e.getScopeKey(),
                        ExtractionType.valueOf(e.getExtractionType()),
                        TriggerType.valueOf(e.getTriggerType()));
        run.assignId(e.getId());
        run.restore(ExtractionStatus.valueOf(e.getStatus()), e.getFinishedAt());
        // 必须恢复真实开始时间：构造器把它置成了 now()，不恢复会让读接口的时长失真（甚至为负），
        // 后续 update() 还会把库里的 started_at 覆盖掉。
        run.restoreStartedAt(e.getStartedAt());
        run.snapshotId(e.getSnapshotId());
        run.previousSnapshotId(e.getPreviousSnapshotId());
        run.addStats(
                nz(e.getRecordsCreated()), nz(e.getRecordsUpdated()), nz(e.getRecordsDeleted()));
        run.errorMessage(e.getErrorMessage());
        return run;
    }

    private RunEntity toEntity(ExtractionRun r) {
        RunEntity e = new RunEntity();
        e.setId(r.id());
        e.setDataSourceId(r.dataSourceId());
        e.setScopeKey(r.scopeKey());
        e.setExtractionType(r.type().name());
        e.setTriggerType(r.triggerType().name());
        e.setSnapshotId(r.snapshotId());
        e.setPreviousSnapshotId(r.previousSnapshotId());
        e.setStartedAt(r.startedAt());
        e.setFinishedAt(r.finishedAt());
        e.setStatus(r.status().name());
        e.setRecordsCreated(r.recordsCreated());
        e.setRecordsUpdated(r.recordsUpdated());
        e.setRecordsDeleted(r.recordsDeleted());
        e.setErrorMessage(r.errorMessage());
        return e;
    }

    private static long nz(Long v) {
        return v == null ? 0L : v;
    }
}
