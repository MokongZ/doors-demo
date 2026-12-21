package com.eda.web.debug;

import com.eda.agent.AgentChannel;
import com.eda.domain.enums.TriggerType;

import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Windows 侧「反向轮询」任务通道的 REST 入口（状态与逻辑在 {@link AgentChannel}）。
 *
 * <p><b>为什么需要它</b>：DOORS 机器装不了 sshd（Windows 可选功能无安装源、需管理员），
 * 但从 Windows 反向访问本机 8090 是通的。于是把控制方向反过来，实现同等的自动化：
 *
 * <pre>
 *   Mac（控制侧）                 Windows（agent.ps1）
 *   ─────────────                ───────────────────
 *   POST /api/agent/task  ──►     GET  /api/agent/task       （取命令）
 *   入队一条命令                  执行 cmd
 *   GET  /api/agent/output ◄──    POST /api/agent/output     （回传 stdout/stderr）
 * </pre>
 *
 * <p>通道是<b>单槽位</b>的，所以投递默认<b>不覆盖</b>（见 {@link #publish}）。
 */
@DebugOnly(
        "跨机联调期的临时通道（替代装不上的 sshd）。目标架构是服务与 DOORS 同机，"
                + "那时由本机 DXL 连接器直接拉起 doors.exe，整条通道连同 agent.ps1 一起删除。"
                + "注意：本端点允许在 DOORS 机器上执行任意命令，属于调试期特有敞口。")
@RestController
@RequestMapping("/api/agent")
public class AgentController {

    private final AgentChannel channel;

    public AgentController(AgentChannel channel) {
        this.channel = channel;
    }

    /**
     * 投递任务（控制侧调用；定时/手动采集走的是 {@code AcquisitionService} → 通道，不经过本端点）。
     *
     * <p><b>默认不覆盖</b>：通道里已有尚未被取走的任务时返回 <b>409</b>，并附上该任务的现场快照
     * （来源 / 搁置时长 / 命令预览）。以前这里是硬覆盖 —— 于是 agent 掉线时，手投一条诊断命令就
     * 会<b>静默销毁</b>待执行的采集任务，两边都看不出异常。
     *
     * <p>确需覆盖时显式加 {@code ?overwrite=true}，它会在日志里 WARN 记下丢弃了什么。
     */
    @PostMapping("/task")
    public ResponseEntity<Map<String, Object>> publish(
            @RequestBody String command,
            @RequestParam(value = "overwrite", defaultValue = "false") boolean overwrite) {
        if (overwrite) {
            boolean discarded = channel.publish(command, TriggerType.MANUAL.name());
            Map<String, Object> body = new LinkedHashMap<>();
            body.put("accepted", true);
            body.put("overwritten", discarded);
            body.put("commandLength", command.length());
            return ResponseEntity.ok(body);
        }

        if (!channel.publishIfIdle(command, TriggerType.MANUAL.name())) {
            Map<String, Object> body = new LinkedHashMap<>();
            body.put("accepted", false);
            body.put("reason", "通道里已有尚未被 DOORS 机器取走的任务，拒绝覆盖");
            body.put("pending", channel.pending().map(AgentChannel.PendingTask::describe).orElse(null));
            body.put("hint", "确需覆盖请重投并加 ?overwrite=true —— 会丢弃上面这条任务");
            return ResponseEntity.status(HttpStatus.CONFLICT).body(body);
        }

        return ResponseEntity.ok(Map.of("accepted", true, "commandLength", command.length()));
    }

    /** 取任务（Windows 侧轮询）；无任务返回哨兵值 NONE */
    @GetMapping("/task")
    public String take() {
        return channel.take();
    }

    /**
     * 回传执行输出（Windows 侧调用）。
     *
     * <p>用 byte[] 而非 String 接收：DOORS 机器的控制台输出是 <b>GBK</b>（`chcp 936`），
     * 交给 Spring 按 UTF-8 解码会抛异常（表现为 500）。通道内部自行做宽容解码。
     */
    @PostMapping("/output")
    public Map<String, Object> collect(
            @RequestParam(value = "exitCode", required = false) Integer exitCode,
            @RequestParam(value = "host", required = false) String host,
            @RequestBody byte[] raw) {
        channel.collect(exitCode, host, raw);
        return Map.of("received", true);
    }

    /** 读取并清空最近一次回传（控制侧调用） */
    @GetMapping("/output")
    public Object fetch() {
        return channel.fetch();
    }

    /**
     * 通道健康检查：确认 agent 端可访问。
     *
     * <p>带上待执行任务的现场（来源 / 搁置时长）—— 「卡了 16 小时」这件事必须能一眼查到，
     * 否则单槽位通道的卡死是完全静默的。
     */
    @GetMapping("/ping")
    public Map<String, Object> ping() {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("ok", true);
        body.put("hasPendingTask", channel.hasPendingTask());
        body.put("pending", channel.pending().map(AgentChannel.PendingTask::describe).orElse(null));
        body.put("at", Instant.now().toString());
        return body;
    }
}
