package com.eda.domain.enums;

/**
 * 提取类型。
 *
 * <p><b>DOORS 的现实约束</b>：DOORS Classic 的 DXL 没有源端增量读取能力（{@code Last Modified On} 取不到，
 * 见 {@code ExternalResource#lastModifiedOn}），因此<b>两种类型都必须全量读取快照</b>，
 * 真正的「增量」由本服务侧的 Snapshot Diff（内容哈希比对）产生。
 *
 * <p>差异只在语义与前置条件，见 {@code ExtractionService#resolveEffectiveType}：
 *
 * <ul>
 *   <li>{@link #FULL}：把本次导出当作新基线，允许无历史基线时运行
 *   <li>{@link #INCREMENTAL}：声明「相对上次成功基线做增量」；<b>若该 scope 尚无成功基线则降级为 FULL</b>
 *       （否则一次「增量」会把范围内所有对象报成 CREATE，易被误读为大量新增）
 * </ul>
 *
 * <p>落库的 {@code extraction_run.extraction_type} 记录的是<b>实际执行的类型</b>，而非请求的类型。
 */
public enum ExtractionType {
    /** 完整快照基线 */
    FULL,
    /** 相对上次成功基线的增量（无基线时降级为 FULL） */
    INCREMENTAL
}
