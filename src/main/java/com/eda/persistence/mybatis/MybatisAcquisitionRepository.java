package com.eda.persistence.mybatis;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.eda.domain.enums.AcquisitionMode;
import com.eda.domain.enums.AcquisitionOutcome;
import com.eda.domain.enums.TriggerType;
import com.eda.domain.model.AcquisitionRecord;
import com.eda.persistence.AcquisitionRepository;
import com.eda.persistence.entity.AcquisitionEntity;
import com.eda.persistence.mapper.AcquisitionMapper;

import org.springframework.stereotype.Repository;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

/** acquisition_request 仓储（MyBatis-Plus） */
@Repository
public class MybatisAcquisitionRepository implements AcquisitionRepository {

    private final AcquisitionMapper mapper;

    public MybatisAcquisitionRepository(AcquisitionMapper mapper) {
        this.mapper = mapper;
    }

    @Override
    public AcquisitionRecord save(AcquisitionRecord record) {
        AcquisitionEntity e = toEntity(record);
        mapper.insert(e);
        return toDomain(e);
    }

    @Override
    public List<AcquisitionRecord> recent(int limit) {
        int n = Math.max(1, Math.min(limit, 500));
        return mapper.selectList(
                        Wrappers.<AcquisitionEntity>lambdaQuery()
                                .orderByDesc(AcquisitionEntity::getId)
                                .last("limit " + n))
                .stream()
                .map(MybatisAcquisitionRepository::toDomain)
                .toList();
    }

    @Override
    public Optional<AcquisitionRecord> lastDispatched() {
        return mapper
                .selectList(
                        Wrappers.<AcquisitionEntity>lambdaQuery()
                                .eq(AcquisitionEntity::getOutcome, AcquisitionOutcome.DISPATCHED.name())
                                .orderByDesc(AcquisitionEntity::getId)
                                .last("limit 1"))
                .stream()
                .findFirst()
                .map(MybatisAcquisitionRepository::toDomain);
    }

    // ---------------- 转换 ----------------

    private static AcquisitionRecord toDomain(AcquisitionEntity e) {
        return new AcquisitionRecord(
                e.getId(),
                e.getDataSourceId(),
                e.getScopeKey(),
                TriggerType.valueOf(e.getTriggerType()),
                AcquisitionMode.valueOf(e.getMode()),
                AcquisitionOutcome.valueOf(e.getOutcome()),
                e.getRunId(),
                e.getMessage(),
                e.getRequestedAt());
    }

    private static AcquisitionEntity toEntity(AcquisitionRecord r) {
        AcquisitionEntity e = new AcquisitionEntity();
        e.setId(r.id());
        e.setDataSourceId(r.dataSourceId());
        e.setScopeKey(r.scopeKey());
        e.setTriggerType(r.triggerType().name());
        e.setMode(r.mode().name());
        e.setOutcome(r.outcome().name());
        e.setRunId(r.runId());
        e.setMessage(r.message());
        // 触发时刻由应用侧给定（不依赖 DB 默认值），保证同一轮测试与日志时间一致
        e.setRequestedAt(r.requestedAt() == null ? Instant.now() : r.requestedAt());
        return e;
    }
}
