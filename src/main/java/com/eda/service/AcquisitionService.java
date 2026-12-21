package com.eda.service;

import com.eda.agent.AgentChannel;
import com.eda.config.DoorsProperties;
import com.eda.config.DropProperties;
import com.eda.config.ScheduleProperties;
import com.eda.domain.enums.AcquisitionMode;
import com.eda.domain.enums.AcquisitionOutcome;
import com.eda.domain.enums.ExtractionType;
import com.eda.domain.enums.TriggerType;
import com.eda.domain.model.AcquisitionRecord;
import com.eda.domain.model.ExtractionRequest;
import com.eda.domain.model.ExtractionScope;
import com.eda.exception.EdaException;
import com.eda.persistence.AcquisitionRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;

/**
 * 采集触发（「让 DOORS 侧产生一份新快照，并让它被摄入」）。
 *
 * <p><b>为什么要有这一层</b>：M0 做完了"拿到数据→落库"，但触发这件事一直靠人手工 curl。
 * 要无人值守就必须有调度；而调度需要触发的东西在两种部署形态下并不一样，
 * 所以把"触发一次采集"抽成一条<b>唯一</b>的代码路径，由定时调度和手动端点共同调用 ——
 * 这样"手动跑一次"与"定时跑一次"的行为必然一致，不会出现只有定时才会踩的坑。
 *
 * <table border="1">
 *   <caption>两种形态</caption>
 *   <tr><th>mode</th><th>做了什么</th><th>run 何时产生</th></tr>
 *   <tr><td>{@code AGENT}</td>
 *       <td>把导出任务推进 agent 通道，DOORS 机器取走后在本机导出并回推 zip</td>
 *       <td>对端回推、{@code /api/drop} 自动触发摄入时才产生（trigger=DROP）</td></tr>
 *   <tr><td>{@code LOCAL}</td>
 *       <td>直接提交提取，本机 DXL 连接器拉起 doors.exe</td>
 *       <td>立即产生（trigger=SCHEDULED/MANUAL）</td></tr>
 * </table>
 *
 * <p><b>本类不抛异常给调用方</b>：无论成功、跳过还是失败，都会落一条
 * {@link AcquisitionRecord} 并返回。理由 —— 定时任务里抛异常只会得到一行日志，
 * 而"这次采集没成"是需要被查询到的事实（见 {@code GET /api/acquisitions}）。
 */
@Service
public class AcquisitionService {

    private static final Logger log = LoggerFactory.getLogger(AcquisitionService.class);

    private final ScheduleProperties schedule;
    private final DropProperties drop;
    private final DoorsProperties doors;
    private final AcquisitionRepository repository;
    private final ExtractionService extractionService;
    private final AgentChannel agentChannel;

    public AcquisitionService(
            ScheduleProperties schedule,
            DropProperties drop,
            DoorsProperties doors,
            AcquisitionRepository repository,
            ExtractionService extractionService,
            AgentChannel agentChannel) {
        this.schedule = schedule;
        this.drop = drop;
        this.doors = doors;
        this.repository = repository;
        this.extractionService = extractionService;
        this.agentChannel = agentChannel;
    }

    /** 按配置触发一次采集（定时调度与手动端点都从这里进） */
    public AcquisitionRecord acquire(TriggerType triggerType) {
        return acquire(triggerType, schedule.mode(), schedule.scope());
    }

    /**
     * 按指定方式/范围触发一次采集。
     *
     * @param triggerType 触发来源（SCHEDULED = 调度器，MANUAL = 手动端点）
     * @param mode        执行方式；null 取配置
     * @param scopeKey    范围；null/空取配置
     */
    public AcquisitionRecord acquire(TriggerType triggerType, AcquisitionMode mode, String scopeKey) {
        AcquisitionMode m = mode == null ? schedule.mode() : mode;
        String scope = (scopeKey == null || scopeKey.isBlank()) ? schedule.scope() : scopeKey;
        // 数据源随形态走，不让调用方（更不让配置）有机会配错：
        // 跨机推送对应的永远是投递通道，同机直连对应的永远是 DOORS 连接器
        String dataSourceId =
                m == AcquisitionMode.AGENT ? drop.dataSourceId() : doors.dataSourceId();

        AcquisitionOutcome outcome;
        Long runId = null;
        String message;
        try {
            if (m == AcquisitionMode.AGENT) {
                message = dispatchToAgent(triggerType);
                outcome = message == null ? AcquisitionOutcome.DISPATCHED : AcquisitionOutcome.SKIPPED;
            } else {
                var submitted = extractionService.submitIfIdle(
                        new ExtractionRequest(
                                dataSourceId,
                                new ExtractionScope(scope, false),
                                ExtractionType.INCREMENTAL,
                                triggerType));
                if (submitted.isPresent()) {
                    runId = submitted.get();
                    outcome = AcquisitionOutcome.DISPATCHED;
                    message = "extraction submitted, runId=" + runId;
                } else {
                    outcome = AcquisitionOutcome.SKIPPED;
                    message = "another run for scope " + scope + " is in progress";
                }
            }
        } catch (EdaException | IOException e) {
            outcome = AcquisitionOutcome.FAILED;
            message = e.getMessage();
            log.warn("[acquisition] 触发失败 (mode={}, scope={}): {}", m, scope, message);
        }

        AcquisitionRecord record = new AcquisitionRecord(
                null, dataSourceId, scope, triggerType, m, outcome, runId, message, Instant.now());
        AcquisitionRecord saved = repository.save(record);
        if (outcome == AcquisitionOutcome.DISPATCHED) {
            log.info("[acquisition] {} 已下发 (mode={}, scope={}, runId={})", triggerType, m, scope, runId);
        } else {
            log.info("[acquisition] {} {} (mode={}, scope={}): {}", triggerType, outcome, m, scope, message);
        }
        return saved;
    }

    /** 最近若干次采集触发（新→旧） */
    public java.util.List<AcquisitionRecord> recent(int limit) {
        return repository.recent(limit);
    }

    /**
     * 跨机形态：把导出任务投给 agent 通道。
     *
     * @return null = 已投递；非 null = 跳过原因（带通道现场：谁投的、搁了多久）
     */
    private String dispatchToAgent(TriggerType triggerType) throws IOException {
        if (agentChannel.hasPendingTask()) {
            // 通道是单槽位，硬投会冲掉尚未被取走的任务；而对端一旦取走就会真的执行导出，
            // 所以"跳过"是这里唯一安全的选择。
            // 但跳过不能只记一句"忙"：对端掉线时通道会静默卡死（真机联调时卡过 16 小时），
            // 所以卡到阈值要提级到 WARN，让"agent 没在跑"这件事在日志里自己冒出来。
            if (agentChannel.pending().filter(AgentChannel.PendingTask::isStuck).isPresent()) {
                log.warn(
                        "[acquisition] agent 通道已占用 {}：对端可能没在跑（agent 是否已启动？）",
                        agentChannel.describePending());
            }
            return skipMessage();
        }
        String task = renderTask();
        if (!agentChannel.publishIfIdle(task, triggerType.name())) {
            return skipMessage(); // CAS 失败（并发投递）
        }
        return null;
    }

    /**
     * 跳过原因：必须带上通道现场。
     *
     * <p>以前只写 {@code agent channel already has a pending task} —— 这句话在留痕里
     * 无法区分"刚撞上"与"已经卡了十几小时"，而后者才是需要人介入的情形。
     */
    private String skipMessage() {
        return "agent channel already has a pending task " + agentChannel.describePending();
    }

    /**
     * 读任务脚本并替换服务地址占位符。
     *
     * <p>任务脚本里<b>不写死本服务 IP</b>（换机 / 换网段时写死的就是个定时炸弹：
     * 表现为对端 curl 静默失败，而无人值守时没人会去看它的输出）。
     * 若脚本里含 {@code __EDA_BASE_URL__} 却未配置 {@code eda.schedule.base-url}，直接判失败而不投递 ——
     * 投一个必然失败的任务比不投更糟。
     */
    private String renderTask() throws IOException {
        Path file = Path.of(schedule.taskFile());
        if (!Files.isRegularFile(file)) {
            throw new EdaException("采集任务脚本不存在: " + file);
        }
        String text = Files.readString(file, StandardCharsets.UTF_8);
        if (!text.contains(ScheduleProperties.BASE_URL_PLACEHOLDER)) {
            return text;
        }
        String baseUrl = normalizeBaseUrl(schedule.baseUrl());
        String rendered = text.replace(ScheduleProperties.BASE_URL_PLACEHOLDER, baseUrl);
        if (rendered.contains(ScheduleProperties.BASE_URL_PLACEHOLDER)) {
            throw new EdaException("任务脚本仍残留占位符，拒绝投递");
        }
        return rendered;
    }

    /**
     * 规范化服务地址：去掉结尾斜杠、校验协议。
     *
     * <p>校验本身就是防错：地址配成裸主机（缺 {@code http://}）时，对端 curl 会给出
     * {@code Could not resolve host} 这种指向不明的原因；在这里直接判失败，理由更清楚。
     */
    private static String normalizeBaseUrl(String raw) {
        String url = raw == null ? "" : raw.trim();
        if (url.isEmpty()) {
            throw new EdaException("任务脚本含 " + ScheduleProperties.BASE_URL_PLACEHOLDER
                    + " 但未配置 eda.schedule.base-url，拒绝投递（投出去必然失败）");
        }
        if (!url.startsWith("http://") && !url.startsWith("https://")) {
            throw new EdaException("eda.schedule.base-url 必须以 http:// 或 https:// 开头，当前: " + url);
        }
        while (url.endsWith("/")) {
            url = url.substring(0, url.length() - 1);
        }
        return url;
    }
}
