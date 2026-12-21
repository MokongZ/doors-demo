package com.eda.domain.model;

import java.util.HashMap;
import java.util.Map;
import java.util.Objects;

/**
 * 抽取范围（V5 §4 ExtractionScope）。同步范围口径：以 Module / View 确定边界，Object 为核心实体。
 *
 * <p>scopeKey 编码：整模块 = {@code modulePath}；视图范围 = {@code modulePath#viewName}。
 * checkpoint / run 以 scopeKey 作为唯一键，因此不同视图各自持有独立的推进基线与并发锁。
 */
public final class ExtractionScope {

    /** scopeKey 中 modulePath 与 viewName 的分隔符（DOORS 模块路径形如 /Project/Folder/Module，不含 #） */
    private static final String VIEW_SEPARATOR = "#";

    /** DOORS 模块绝对路径（必填） */
    private final String modulePath;

    /** 视图名；null = 整模块（MODULE 模式），非空 = 该视图可见对象（VIEW 模式） */
    private final String viewName;

    /** 是否纳入软删除对象（导出侧 %INCLUDE_DELETED%） */
    private final boolean includeDeleted;

    public ExtractionScope(String modulePath, boolean includeDeleted) {
        this(modulePath, null, includeDeleted);
    }

    public ExtractionScope(String modulePath, String viewName, boolean includeDeleted) {
        this.modulePath = Objects.requireNonNull(modulePath);
        this.viewName = (viewName == null || viewName.isBlank()) ? null : viewName;
        this.includeDeleted = includeDeleted;
    }

    /** 整模块范围（MODULE 模式） */
    public static ExtractionScope doorsModule(String modulePath) {
        return new ExtractionScope(modulePath, null, false);
    }

    /** 视图范围（VIEW 模式）：仅导出该视图可见对象 */
    public static ExtractionScope doorsModuleView(String modulePath, String viewName) {
        return new ExtractionScope(modulePath, viewName, false);
    }

    /**
     * 从持久化的 scopeKey 还原范围（replay 路径使用：run/checkpoint 只存 scopeKey 字符串）。
     * 以第一个 {@code #} 切分，其余部分整体作为视图名（容忍视图名内含 #）。
     */
    public static ExtractionScope fromScopeKey(String scopeKey) {
        return fromScopeKey(scopeKey, false);
    }

    public static ExtractionScope fromScopeKey(String scopeKey, boolean includeDeleted) {
        int i = scopeKey.indexOf(VIEW_SEPARATOR);
        if (i < 0) {
            return new ExtractionScope(scopeKey, null, includeDeleted);
        }
        return new ExtractionScope(scopeKey.substring(0, i), scopeKey.substring(i + 1), includeDeleted);
    }

    public String modulePath() {
        return modulePath;
    }

    public String viewName() {
        return viewName;
    }

    /** 是否视图范围（VIEW 模式） */
    public boolean hasView() {
        return viewName != null;
    }

    public boolean includeDeleted() {
        return includeDeleted;
    }

    /** checkpoint / run 的 scope 键：modulePath 或 modulePath#viewName */
    public String scopeKey() {
        return viewName == null ? modulePath : modulePath + VIEW_SEPARATOR + viewName;
    }

    public Map<String, Object> attributes() {
        Map<String, Object> m = new HashMap<>();
        m.put("modulePath", modulePath);
        m.put("viewName", viewName);
        m.put("includeDeleted", includeDeleted);
        return m;
    }
}
