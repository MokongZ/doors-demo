package com.eda.domain.enums;

/** 访问模式：DXL = 全量镜像兜底；OSLC = 日常增量主路径（同一 DOORS_CLASSIC 下） */
public enum AccessMode {
    /** DOORS 批处理（doors.exe -b 跑 DXL），每连接实例可切换的兜底全量导出 */
    DXL,
    /** OSLC REST 日常增量（M2）；MVP 未启用 */
    OSLC
}
