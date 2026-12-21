package com.eda.persistence.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.eda.persistence.entity.ExternalLinkEntity;

import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

import java.util.List;

/** external_link Mapper（批量写入） */
@Mapper
public interface DoorsLinkMapper extends BaseMapper<ExternalLinkEntity> {

    @Insert(
            "<script>"
                    + "INSERT INTO external_link (snapshot_id, run_id, owner_external_id, owner_abs_no, direction,"
                    + " link_module, other_module, other_abs_no, other_version, relation_type) VALUES "
                    + "<foreach collection='list' item='e' separator=','>"
                    + "(#{e.snapshotId}, #{e.runId}, #{e.ownerExternalId}, #{e.ownerAbsNo}, #{e.direction},"
                    + " #{e.linkModule}, #{e.otherModule}, #{e.otherAbsNo}, #{e.otherVersion}, #{e.relationType})"
                    + "</foreach>"
                    + "</script>")
    int insertBatch(@Param("list") List<ExternalLinkEntity> list);
}
