package com.eda.persistence.mybatis;

import com.eda.domain.model.ExternalChange;
import com.eda.persistence.ChangeRepository;
import com.eda.persistence.constant.EdaTableConstants;
import com.eda.persistence.entity.ChangeEntity;
import com.eda.persistence.mapper.ChangeMapper;

import org.springframework.stereotype.Repository;

import java.util.List;

/** external_change 仓储（MyBatis-Plus；MVP 逐行 insert，变更量大时可换批量） */
@Repository
public class MybatisChangeRepository implements ChangeRepository {

    private final ChangeMapper mapper;

    public MybatisChangeRepository(ChangeMapper mapper) {
        this.mapper = mapper;
    }

    @Override
    public void saveAll(long runId, String sourceInstanceId, List<ExternalChange> changes) {
        for (ExternalChange ch : changes) {
            mapper.insert(toEntity(runId, sourceInstanceId, ch));
        }
    }

    private ChangeEntity toEntity(long runId, String sourceInstanceId, ExternalChange ch) {
        ChangeEntity e = new ChangeEntity();
        e.setRunId(runId);
        e.setSubjectType(ch.subjectType().name());
        e.setChangeType(ch.type().name());
        e.setSourceSystem(EdaTableConstants.SOURCE_SYSTEM_DOORS);
        e.setSourceInstanceId(sourceInstanceId);
        e.setResourceType(EdaTableConstants.RESOURCE_TYPE_REQUIREMENT);
        e.setModulePath(ch.resource().modulePath());
        e.setExternalId(ch.resource().externalId());
        e.setBeforeHash(ch.beforeHash());
        e.setAfterHash(ch.afterHash());
        return e;
    }
}
