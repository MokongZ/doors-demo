package com.eda.diff;

import static com.eda.testutil.TestFixtures.res;
import static com.eda.testutil.TestFixtures.resWithHeading;
import static org.assertj.core.api.Assertions.assertThat;

import com.eda.domain.model.ExternalChange;
import com.eda.domain.model.ExternalResource;
import com.eda.util.ContentHasher;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * SnapshotDiffDetector：流式归并语义 + 边界 + fuzz。
 *
 * <p>重点回归 review #23（P0）：双指针的 Peekable 必须在 hasNext() 中考虑已缓冲的 head，否则一侧末元素被 peek
 * 后另一侧被消费时会提前退出，静默丢失变更（fuzz 曾暴露 25.6% 用例错误）。
 */
class SnapshotDiffDetectorTest {

    private final SnapshotDiffDetector detector = new SnapshotDiffDetector();

    @Test
    @DisplayName("多模块：绝对号跨模块重复，必须按 (模块, 绝对号) 归并，不能串号")
    void testDetect_MultiModule_CollidingAbsoluteNumbers() {
        // 真实整库快照的形状：每个模块的绝对号都从 1 开始
        List<ExternalResource> prev = List.of(
                res("/M/A", 1, "A1"), res("/M/A", 2, "A2"),
                res("/M/B", 1, "B1"), res("/M/B", 2, "B2"));
        // 只改了 B 模块的 1 号对象
        List<ExternalResource> curr = List.of(
                res("/M/A", 1, "A1"), res("/M/A", 2, "A2"),
                res("/M/B", 1, "B1-已改"), res("/M/B", 2, "B2"));

        List<ExternalChange> changes = new ArrayList<>();
        ChangeDetector.Stats stats =
                detector.detect(prev.iterator(), curr.iterator(), changes::add);

        // 回归：仅按绝对号归并时这里会报出大量错误的 CREATE/DELETE
        assertThat(stats.created()).isZero();
        assertThat(stats.updated()).isEqualTo(1);
        assertThat(stats.deleted()).isZero();
        assertThat(changes).hasSize(1);
        assertThat(changes.get(0).resource().modulePath()).isEqualTo("/M/B");
        assertThat(changes.get(0).resource().absoluteNumber()).isEqualTo(1L);
        assertThat(changes.get(0).resource().heading()).isEqualTo("B1-已改");
    }

    @Test
    @DisplayName("prev 为空：全部 CREATE")
    void testDetect_AllCreated_WhenPrevEmpty() {
        List<ExternalChange> changes = detect(List.of(), List.of(r(1), r(2)));

        assertThat(types(changes)).containsExactly("CREATE", "CREATE");
        assertThat(absNos(changes)).containsExactly(1L, 2L);
    }

    @Test
    @DisplayName("curr 为空：全部 DELETE")
    void testDetect_AllDeleted_WhenCurrEmpty() {
        List<ExternalChange> changes = detect(List.of(r(1), r(2)), List.of());

        assertThat(types(changes)).containsExactly("DELETE", "DELETE");
        assertThat(absNos(changes)).containsExactly(1L, 2L);
    }

    @Test
    @DisplayName("同对象内容未变：不产生变更（SKIP）")
    void testDetect_Skip_WhenContentUnchanged() {
        List<ExternalChange> changes = detect(List.of(r(1), r(2)), List.of(r(1), r(2)));

        assertThat(changes).isEmpty();
        assertThat(detector.detect(iter(List.of(r(1), r(2))), iter(List.of(r(1), r(2))), c -> {}))
                .isEqualTo(new ChangeDetector.Stats(0, 0, 0));
    }

    @Test
    @DisplayName("同对象内容变化：UPDATE 且携带 before/after 哈希")
    void testDetect_Update_WhenContentChanged() {
        List<ExternalChange> changes = detect(List.of(r(1)), List.of(resWithHeading(1, "changed")));

        assertThat(types(changes)).containsExactly("UPDATE");
        assertThat(changes.get(0).beforeHash()).isNotBlank().isNotEqualTo(changes.get(0).afterHash());
    }

    @Test
    @DisplayName("P0 回归：prev 末元素被 peek 后不得丢失（prev=[1,3] curr=[2]）")
    void testDetect_DoesNotLoseTrailingElement_WhenPeekedThenOtherSideAdvanced() {
        List<ExternalChange> changes = detect(List.of(r(1), r(3)), List.of(r(2)));

        assertThat(absNos(changes)).containsExactly(1L, 2L, 3L);
        assertThat(types(changes)).containsExactly("DELETE", "CREATE", "DELETE");
    }

    @Test
    @DisplayName("P0 回归：prev 尾部多元素残留（prev=[5,7,9] curr=[6]）")
    void testDetect_KeepsAllPrevTailElements() {
        List<ExternalChange> changes = detect(List.of(r(5), r(7), r(9)), List.of(r(6)));

        assertThat(absNos(changes)).containsExactly(5L, 6L, 7L, 9L);
        assertThat(types(changes)).containsExactly("DELETE", "CREATE", "DELETE", "DELETE");
    }

    @Test
    @DisplayName("P0 回归：curr 尾部多元素残留（prev=[6] curr=[5,7,9]）")
    void testDetect_KeepsAllCurrTailElements() {
        List<ExternalChange> changes = detect(List.of(r(6)), List.of(r(5), r(7), r(9)));

        assertThat(absNos(changes)).containsExactly(5L, 6L, 7L, 9L);
        assertThat(types(changes)).containsExactly("CREATE", "DELETE", "CREATE", "CREATE");
    }

    @Test
    @DisplayName("fuzz：随机有序输入与理想归并完全一致（变更序列 + 统计）")
    void testDetect_Fuzz_MatchesIdealMerge() {
        Random rnd = new Random(20260906L);
        for (int round = 0; round < 1000; round++) {
            List<ExternalResource> prev = randomSide(rnd);
            List<ExternalResource> curr = randomSideSharingContent(rnd, prev);

            List<ExternalChange> changes = detect(prev, curr);
            List<String> expected = ideal(prev, curr);

            assertThat(describe(changes))
                    .as("round=%d prev=%s curr=%s", round, absNosOf(prev), absNosOf(curr))
                    .isEqualTo(expected);
        }
    }

    @Test
    @DisplayName("fuzz：统计数与变更序列一致")
    void testDetect_Fuzz_StatsMatchChanges() {
        Random rnd = new Random(42L);
        for (int round = 0; round < 300; round++) {
            List<ExternalResource> prev = randomSide(rnd);
            List<ExternalResource> curr = randomSideSharingContent(rnd, prev);
            List<ExternalChange> changes = detect(prev, curr);

            ChangeDetector.Stats stats =
                    detector.detect(iter(prev), iter(curr), c -> {});
            assertThat(stats.created()).isEqualTo(count(changes, "CREATE"));
            assertThat(stats.updated()).isEqualTo(count(changes, "UPDATE"));
            assertThat(stats.deleted()).isEqualTo(count(changes, "DELETE"));
        }
    }

    // ---- 工具 ----

    private static ExternalResource r(long absNo) {
        return res(absNo, "h" + absNo, "t" + absNo);
    }

    private List<ExternalChange> detect(
            List<ExternalResource> prev, List<ExternalResource> curr) {
        List<ExternalChange> out = new ArrayList<>();
        detector.detect(iter(prev), iter(curr), out::add);
        return out;
    }

    private static Iterator<ExternalResource> iter(List<ExternalResource> list) {
        return list.iterator();
    }

    private static List<String> types(List<ExternalChange> changes) {
        return changes.stream().map(c -> c.type().name()).collect(Collectors.toList());
    }

    private static List<Long> absNos(List<ExternalChange> changes) {
        return changes.stream().map(c -> c.resource().absoluteNumber()).collect(Collectors.toList());
    }

    private static List<String> describe(List<ExternalChange> changes) {
        return changes.stream()
                .map(c -> c.type().name() + ":" + c.resource().absoluteNumber())
                .collect(Collectors.toList());
    }

    private static List<Long> absNosOf(List<ExternalResource> list) {
        return list.stream().map(ExternalResource::absoluteNumber).collect(Collectors.toList());
    }

    private static long count(List<ExternalChange> changes, String type) {
        return changes.stream().filter(c -> c.type().name().equals(type)).count();
    }

    private static List<ExternalResource> randomSide(Random rnd) {
        int n = rnd.nextInt(9);
        List<Long> picks = new ArrayList<>();
        for (int i = 0; i < n; i++) {
            picks.add((long) (1 + rnd.nextInt(12)));
        }
        return picks.stream().distinct().sorted().map(SnapshotDiffDetectorTest::r).toList();
    }

    /** 生成 curr：同 absNo 有 50% 概率内容变化（UPDATE），否则与 prev 内容一致（SKIP） */
    private static List<ExternalResource> randomSideSharingContent(
            Random rnd, List<ExternalResource> prev) {
        Map<Long, ExternalResource> prevByAbs =
                prev.stream()
                        .collect(
                                Collectors.toMap(
                                        ExternalResource::absoluteNumber,
                                        Function.identity(),
                                        (a, b) -> a));
        List<ExternalResource> out = new ArrayList<>();
        for (ExternalResource candidate : randomSide(rnd)) {
            long absNo = candidate.absoluteNumber();
            if (prevByAbs.containsKey(absNo) && rnd.nextBoolean()) {
                out.add(resWithHeading(absNo, "changed-" + absNo));
            } else {
                out.add(r(absNo));
            }
        }
        out.sort(Comparator.comparingLong(ExternalResource::absoluteNumber));
        return out;
    }

    /** 理想归并（独立于被测实现的朴素双指针），输出 "TYPE:absNo" 序列（SKIP 不产出事件） */
    private static List<String> ideal(
            List<ExternalResource> prev, List<ExternalResource> curr) {
        List<String> out = new ArrayList<>();
        int i = 0;
        int j = 0;
        while (i < prev.size() || j < curr.size()) {
            if (i == prev.size()) {
                out.add("CREATE:" + curr.get(j).absoluteNumber());
                j++;
            } else if (j == curr.size()) {
                out.add("DELETE:" + prev.get(i).absoluteNumber());
                i++;
            } else {
                long p = prev.get(i).absoluteNumber();
                long c = curr.get(j).absoluteNumber();
                if (p < c) {
                    out.add("DELETE:" + p);
                    i++;
                } else if (p > c) {
                    out.add("CREATE:" + c);
                    j++;
                } else {
                    if (!ContentHasher.hash(prev.get(i)).equals(ContentHasher.hash(curr.get(j)))) {
                        out.add("UPDATE:" + p);
                    }
                    i++;
                    j++;
                }
            }
        }
        return out;
    }
}
