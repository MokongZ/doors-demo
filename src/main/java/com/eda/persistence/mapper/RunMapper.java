package com.eda.persistence.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.eda.persistence.entity.RunEntity;

import org.apache.ibatis.annotations.Mapper;

/** extraction_run Mapper */
@Mapper
public interface RunMapper extends BaseMapper<RunEntity> {}
