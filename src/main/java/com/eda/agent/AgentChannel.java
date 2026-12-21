package com.eda.agent;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.Charset;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicReference;

/**
 * Windows 侧「反向轮询」通道的<b>状态</b>（与 REST 层分离，便于调度器等非 HTTP 调用方复用）。
 *
 * <p>为什么需要它：定时调度要往这条通道投任务，但通道是<b>单槽位</b>的
 * （新任务覆盖旧任务）。调度器如果直接覆盖，就可能把一条尚未被取走的任务冲掉 ——
 * 表现为"调度看起来在跑，但 DOORS 侧什么都没发生"。因此把"是否空闲"的判断
 * 放在通道自己身上（{@link #publishIfIdle}，CAS 原子），而不是让调用方各自猜。
 *
 * <p><b>投递即记录"谁投的、搁了多久"</b>：单槽位 + 对端可能掉线，意味着通道会
 * <b>静默卡死</b> —— 真机联调时出现过一次卡了 16 小时的情况（agent 没开，
 * 通道里有个没人取走的任务，调度器每轮只留下一行 SKIPPED）。所以待执行任务必须自带
 * {@code origin} 与 {@code publishedAt}，让"该等对端起来"还是"该覆盖掉它"一眼可判。
 *
 * <p>保留单槽位语义是刻意的：M0/M1 是单机单用户取数，队列只会带来"任务越积越多、
 * 却不知道执行的是哪一轮"的困扰。真要并发取数时应换成带 taskId 的队列，而不是在这里堆语义。
 */
@Component
public class AgentChannel {

    private static final Logger log = LoggerFactory.getLogger(AgentChannel.class);

    /** 搁置超过这个时长就认为"卡住了"（对端多半没在跑），调用方应提级提示 */
    public static final Duration STUCK_THRESHOLD = Duration.ofMinutes(10);

    /** 待执行任务（单槽位）；null = 无任务 */
    private final AtomicReference<PendingTask> pendingTask = new AtomicReference<>();

    /** 最近一次回传的输出（单槽位）；被读取后清空 */
    private final AtomicReference<Map<String, Object>> lastOutput = new AtomicReference<>();

    /**
     * 通道里的待执行任务。
     *
     * @param command 待执行命令原文
     * @param publishedAt 投递时刻（判断"卡了多久"的唯一依据）
     * @param origin 来源标签（{@code TriggerType} 名，如 {@code SCHEDULED} / {@code MANUAL} / {@code DROP}）
     */
    public record PendingTask(String command, Instant publishedAt, String origin) {

        /** 已搁置秒数 */
        public long ageSeconds() {
            return Math.max(0, Duration.between(publishedAt, Instant.now()).toSeconds());
        }

        /** 人类可读的搁置时长，如 {@code 16h35m} / {@code 3m12s} */
        public String ageText() {
            long total = ageSeconds();
            long hours = total / 3600;
            long minutes = (total % 3600) / 60;
            if (hours > 0) {
                return hours + "h" + minutes + "m";
            }
            if (minutes > 0) {
                return minutes + "m" + (total % 60) + "s";
            }
            return total + "s";
        }

        /** 是否已搁置到需要提示的程度 */
        public boolean isStuck() {
            return ageSeconds() >= STUCK_THRESHOLD.toSeconds();
        }

        /** 现场快照（供 409 响应 / 日志 / ping 展示；只给命令长度与预览，不给全文） */
        public Map<String, Object> describe() {
            Map<String, Object> info = new LinkedHashMap<>();
            info.put("origin", origin);
            info.put("publishedAt", publishedAt.toString());
            info.put("ageSeconds", ageSeconds());
            info.put("age", ageText());
            info.put("stuck", isStuck());
            info.put("commandLength", command.length());
            info.put("commandPreview", abbreviate(command));
            return info;
        }
    }

    /** 通道里是否有尚未被取走的任务 */
    public boolean hasPendingTask() {
        return pendingTask.get() != null;
    }

    /** 当前待执行任务的现场快照（无任务时为空） */
    public Optional<PendingTask> pending() {
        return Optional.ofNullable(pendingTask.get());
    }

    /** 一行描述待执行任务（用于跳过原因与日志）；无任务返回 {@code (无)} */
    public String describePending() {
        PendingTask task = pendingTask.get();
        return task == null ? "(无)" : "(origin=" + task.origin() + ", age=" + task.ageText() + ")";
    }

    /**
     * 投递任务；<b>通道已有任务时返回 false 且不覆盖</b>。
     *
     * @param origin 来源标签（{@code TriggerType} 名），用于卡住时判断"该等"还是"该覆盖"
     * @return true = 已入通道；false = 通道忙（调用方应记为"跳过"而不是"已下发"）
     */
    public boolean publishIfIdle(String command, String origin) {
        PendingTask task = new PendingTask(command, Instant.now(), origin);
        boolean published = pendingTask.compareAndSet(null, task);
        if (published) {
            log.info("[agent] 投递任务 (origin={}): {}", origin, abbreviate(command));
        } else {
            // 跳过本身不危险，但要能看出"是刚撞上、还是已经卡了很久"
            log.warn("[agent] 拒绝投递（不覆盖）：通道里已有待执行任务 {}", describePending());
        }
        return published;
    }

    /**
     * 强制投递（<b>会丢弃</b>尚未被取走的上一条任务）。
     *
     * <p>只应由"明确知道自己在丢弃什么"的调用方使用（如调试期手工投递带 {@code ?overwrite=true}）。
     *
     * @return true = 覆盖掉了一条待执行任务（上一条已被丢弃）
     */
    public boolean publish(String command, String origin) {
        PendingTask discarded = pendingTask.getAndSet(new PendingTask(command, Instant.now(), origin));
        if (discarded == null) {
            log.info("[agent] 投递任务 (origin={}): {}", origin, abbreviate(command));
        } else {
            log.warn(
                    "[agent] 强制覆盖投递 (origin={})，丢弃未取走的任务 (origin={}, age={})",
                    origin,
                    discarded.origin(),
                    discarded.ageText());
        }
        return discarded != null;
    }

    /** 取任务（Windows 侧轮询）；无任务返回哨兵值 NONE */
    public String take() {
        PendingTask task = pendingTask.getAndSet(null);
        if (task == null) {
            return "NONE";
        }
        log.info("[agent] 任务已被 DOORS 机器取走 (origin={}, 搁置 {})", task.origin(), task.ageText());
        return task.command();
    }

    /** 回传执行输出（Windows 侧调用） */
    public void collect(Integer exitCode, String host, byte[] raw) {
        String output = decodeLenient(raw);
        Map<String, Object> record = new LinkedHashMap<>();
        record.put("at", Instant.now().toString());
        record.put("exitCode", exitCode);
        record.put("host", host);
        record.put("output", output);
        lastOutput.set(record);
        log.info("[agent] 收到 DOORS 机器回传 (host={}, exitCode={}, {} 字符)", host, exitCode, output.length());
    }

    /** 读取并清空最近一次回传 */
    public Object fetch() {
        Map<String, Object> record = lastOutput.getAndSet(null);
        if (record != null) {
            return record;
        }
        // 注意：不能用 Map.of(...)，它不允许 null 值（会抛 NPE）
        Map<String, Object> empty = new LinkedHashMap<>();
        empty.put("output", null);
        empty.put("note", "暂无回传");
        return empty;
    }

    /** 宽容解码：先按 UTF-8 严格解码，失败则回退 GBK（DOORS 机器中文输出） */
    private static String decodeLenient(byte[] raw) {
        try {
            return StandardCharsets.UTF_8
                    .newDecoder()
                    .onMalformedInput(CodingErrorAction.REPORT)
                    .onUnmappableCharacter(CodingErrorAction.REPORT)
                    .decode(ByteBuffer.wrap(raw))
                    .toString();
        } catch (CharacterCodingException e) {
            return new String(raw, Charset.forName("GBK"));
        }
    }

    private static String abbreviate(String s) {
        return s.length() > 200 ? s.substring(0, 200) + "..." : s;
    }
}
