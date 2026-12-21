package com.eda.domain.enums;

/** 变更主体类型：资源 / 关系（关系首期为 DOORS 出/入链，diff 键见 V5 §8.3） */
public enum ChangeSubjectType {
    /** 对象资源（需求/树节点） */
    RESOURCE,
    /** 关联关系（出/入链） */
    RELATION
}
