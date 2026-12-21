package com.eda.persistence.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.eda.persistence.entity.ExternalBaselineEntity;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

import java.util.List;

/** 基线表 Mapper（批量插入，风格与 {@link DoorsLinkMapper} 一致）。 */
@Mapper
public interface DoorsBaselineMapper extends BaseMapper<ExternalBaselineEntity> {

    @Insert(
            "<script>"
                    + "INSERT INTO external_baseline (snapshot_id, run_id, module_path, major, minor, suffix,"
                    + " label, annotation, created_by, baseline_date) VALUES "
                    + "<foreach collection='list' item='e' separator=','>"
                    + "(#{e.snapshotId}, #{e.runId}, #{e.modulePath}, #{e.major}, #{e.minor}, #{e.suffix},"
                    + " #{e.label}, #{e.annotation}, #{e.createdBy}, #{e.baselineDate})"
                    + "</foreach>"
                    + "</script>")
    int insertBatch(@Param("list") List<ExternalBaselineEntity> list);
}
