package com.eda.persistence.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.eda.persistence.entity.ChangeEntity;

import org.apache.ibatis.annotations.Mapper;

/** external_change Mapper */
@Mapper
public interface ChangeMapper extends BaseMapper<ChangeEntity> {}
