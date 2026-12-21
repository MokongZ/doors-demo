package com.eda.domain.model;

import java.util.List;
import java.util.Map;

/**
 * 快照中的外部资源记录。
 *
 * <p>来源有两类：OSLC/drop 通道的 JSON，以及 DXL 通道的 TSV（见 {@link com.eda.store.DxlTsvParser}；
 * 9.6 上 DXL 无法把属性值赋给变量，故无法构造 JSON，只能直出为 TSV）。
 *
 * <p>字段与 DXL 输出一一对应；absoluteNumber 模块内唯一、数值升序（diff merge 排序键）。
 * 旧快照无 parentInScope/modified 字段时 Jackson 缺失原始 boolean → false，向后兼容。
 */
public record ExternalResource(
        /**
         * 所属 DOORS 模块绝对路径。
         *
         * <p><b>身份键的一半</b>：绝对号只在模块内唯一，整库/项目范围下多个模块的绝对号会重复，
         * 因此 diff 归并必须按 {@code (modulePath, absoluteNumber)} 复合键。
         * null 表示该来源未提供模块信息（OSLC/JSON 通道或单模块场景），此时退化为仅按绝对号归并。
         */
        String modulePath,
        String externalId,
        long absoluteNumber,
        String heading,
        int level,
        String parentExternalId,
        /** VIEW 模式：父对象是否也在视图可见集内（false = 父被视图过滤，仍保留真实 parentExternalId，不打破层级） */
        boolean parentInScope,
        String text,
        long createdOn,
          /**
           * 源端最后修改时间（epoch 毫秒）。<b>null = 未知</b>：DOORS 读取 "Last Modified On" 依赖模块变更历史，
           * 未启用时 DOORS 会弹模态框导致批处理挂死，故 DXL 默认不导出该列。
           * 不要再用 0 表示未知 —— 0 是 1970-01-01，会被误读成真实时间。
           */
          Long lastModifiedOn,
        boolean deleted,
        /** 自模块最近基线以来是否被修改（DOORS modified(o)）——对象级基线状态；模块基线清单见 baselines.json */
        boolean modified,
        Map<String, String> attributes,
        List<ExternalLink> outLinks,
        List<ExternalLink> inLinks) {}
