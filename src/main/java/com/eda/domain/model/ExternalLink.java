package com.eda.domain.model;

/**
 * 快照中的外部链接引用（DXL export outLinks/inLinks 项）。 目标/源以「模块 + 模块内绝对号」定位；全局 identifier 解析在 import
 * 侧建映射（知识沉淀 §3.3）。
 */
public record ExternalLink(String module, long absNo, String relationType) {}
