package com.eda.diff;

import com.eda.domain.model.ExternalChange;
import com.eda.domain.model.ExternalResource;

import java.util.Iterator;
import java.util.function.Consumer;

/**
 * 变更检测器（V5 §8.2 Snapshot Diff）。 输入两个 Snapshot 资源流（均按 absoluteNumber 升序），流式 merge diff， 产出
 * ExternalChange 回调（内存 O(1)）；返回统计。
 */
public interface ChangeDetector {

    Stats detect(
            Iterator<ExternalResource> previous,
            Iterator<ExternalResource> current,
            Consumer<ExternalChange> sink);

    /** 变更统计（进 extraction_run） */
    record Stats(long created, long updated, long deleted) {}
}
