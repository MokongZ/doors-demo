package com.eda.diff;

import com.eda.domain.enums.ChangeType;
import com.eda.domain.model.ExternalChange;
import com.eda.domain.model.ExternalResource;
import com.eda.util.ContentHasher;

import java.util.Iterator;
import java.util.NoSuchElementException;
import java.util.Objects;
import java.util.function.Consumer;

/**
 * 流式 Snapshot Diff（V5 §8.2）：两个资源流按 absoluteNumber 升序归并。 前提：previous / current 均按 absoluteNumber
 * 升序（DXL 模块遍历天然有序；fixture 亦然）。 语义： only curr -> CREATE；only prev -> DELETE；both 且 hash 不同 ->
 * UPDATE；相同 -> SKIP
 */
public final class SnapshotDiffDetector implements ChangeDetector {

    @Override
    public Stats detect(
            Iterator<ExternalResource> previous,
            Iterator<ExternalResource> current,
            Consumer<ExternalChange> sink) {
        Objects.requireNonNull(sink);
        Peekable prev = new Peekable(previous);
        Peekable curr = new Peekable(current);

        long created = 0, updated = 0, deleted = 0;
        while (prev.hasNext() || curr.hasNext()) {
            ExternalResource p = prev.peek();
            ExternalResource c = curr.peek();
            if (p == null) {
                // 只剩 current：全部 CREATE
                created++;
                sink.accept(ExternalChange.of(ChangeType.CREATE, c, null, ContentHasher.hash(c)));
                curr.next();
            } else if (c == null) {
                // 只剩 previous：全部 DELETE（删除对象不在新快照）
                deleted++;
                sink.accept(ExternalChange.of(ChangeType.DELETE, p, ContentHasher.hash(p), null));
                prev.next();
            } else if (compareKey(p, c) < 0) {
                deleted++;
                sink.accept(ExternalChange.of(ChangeType.DELETE, p, ContentHasher.hash(p), null));
                prev.next();
            } else if (compareKey(p, c) > 0) {
                created++;
                sink.accept(ExternalChange.of(ChangeType.CREATE, c, null, ContentHasher.hash(c)));
                curr.next();
            } else {
                // 同一对象：比较内容哈希
                String ph = ContentHasher.hash(p);
                String ch = ContentHasher.hash(c);
                if (!ph.equals(ch)) {
                    updated++;
                    sink.accept(ExternalChange.of(ChangeType.UPDATE, c, ph, ch));
                }
                prev.next();
                curr.next();
            }
        }
        return new Stats(created, updated, deleted);
    }

    /** 双指针所需的 peek 包装 */
    /**
     * 资源身份键：{@code (modulePath, absoluteNumber)}。
     *
     * <p><b>为什么不能只用绝对号</b>：绝对号只在模块内唯一。整库/项目范围下一个快照含多个模块，
     * 各模块的绝对号都从 1 开始，仅按绝对号归并会把不同模块的对象错配 ——
     * 实测 278 对象 / 21 模块的整库快照只改 3 个对象，却报出 240 增 240 删。
     *
     * <p>modulePath 为 null（OSLC / JSON 通道）时退化为仅按绝对号，与单模块旧行为一致。
     * 传入的两个资源流必须已按本键升序，否则归并语义不成立（见
     * {@link com.eda.store.LocalSnapshotStore#resources}）。
     */
    static int compareKey(ExternalResource a, ExternalResource b) {
        int m = String.valueOf(a.modulePath()).compareTo(String.valueOf(b.modulePath()));
        if (m != 0) {
            return m;
        }
        return Long.compare(a.absoluteNumber(), b.absoluteNumber());
    }

    /** 供 Store / 测试复用的比较器（保证与 {@link #compareKey} 同一口径） */
    public static final java.util.Comparator<ExternalResource> IDENTITY_ORDER =
            SnapshotDiffDetector::compareKey;

    private static final class Peekable {
        private final Iterator<ExternalResource> delegate;
        private ExternalResource head;

        Peekable(Iterator<ExternalResource> delegate) {
            this.delegate = delegate;
        }

        boolean hasNext() {
            // 必须同时看已缓冲的 head：peek() 会从 delegate 取出元素放入 head，
            // 若只查 delegate，当 prev/curr 一侧的末元素被 peek 后另一侧被消费时会提前退出，静默丢失变更。
            return head != null || delegate.hasNext();
        }

        ExternalResource peek() {
            if (head == null && delegate.hasNext()) {
                head = delegate.next();
            }
            return head;
        }

        ExternalResource next() {
            if (head == null) {
                if (!delegate.hasNext()) {
                    throw new NoSuchElementException();
                }
                return delegate.next();
            }
            ExternalResource r = head;
            head = null;
            return r;
        }
    }
}
