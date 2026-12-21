package com.eda.persistence.constant;

/** 持久化层常量（external_change 平铺定位列） */
public final class EdaTableConstants {

    private EdaTableConstants() {}

    /** 变更来源系统（与 SourceSystemType.DOORS_CLASSIC 对齐） */
    public static final String SOURCE_SYSTEM_DOORS = "DOORS_CLASSIC";

    /** 资源类型（MVP 仅需求对象） */
    public static final String RESOURCE_TYPE_REQUIREMENT = "REQUIREMENT";
}
