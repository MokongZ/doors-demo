package com.eda.persistence.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.eda.persistence.entity.ExternalViewEntity;

import org.apache.ibatis.annotations.Mapper;

/** external_view 表 Mapper */
@Mapper
public interface DoorsViewMapper extends BaseMapper<ExternalViewEntity> {}
