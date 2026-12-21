package com.eda.web;

import com.eda.domain.enums.AcquisitionMode;
import com.eda.domain.enums.TriggerType;
import com.eda.domain.model.AcquisitionRecord;
import com.eda.service.AcquisitionService;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/**
 * 采集触发：<b>手动触发的口子</b>（正式 API，保留）。
 *
 * <p>与定时调度共用 {@link AcquisitionService} 的同一段逻辑，参数缺省时取
 * {@code eda.schedule.*} 的配置 —— 也就是说"手动按一下"等价于"现在到点了"。
 * 调度器出问题、或者临时想立刻取一次数时，用这里，不必去改配置或重启。
 *
 * <p>{@code GET} 返回最近的触发留痕：无人值守时"调度到底有没有在跑、有没有被跳过"
 * 就靠它回答（只写日志的话，就得有人去翻日志文件）。
 */
@RestController
@RequestMapping("/api/acquisitions")
public class AcquisitionController {

    private final AcquisitionService acquisitionService;

    public AcquisitionController(AcquisitionService acquisitionService) {
        this.acquisitionService = acquisitionService;
    }

    /**
     * 手动触发一次采集。
     *
     * @param mode  可选：AGENT（推给 DOORS 机器）/ LOCAL（本机直连）；缺省取配置
     * @param scope 可选：范围；缺省取配置（默认 DATABASE = 整库）
     */
    @PostMapping
    public AcquisitionRecord trigger(
            @RequestParam(required = false) AcquisitionMode mode,
            @RequestParam(required = false) String scope) {
        return acquisitionService.acquire(TriggerType.MANUAL, mode, scope);
    }

    /** 最近若干次采集触发（新→旧） */
    @GetMapping
    public List<AcquisitionRecord> recent(@RequestParam(defaultValue = "20") int limit) {
        return acquisitionService.recent(limit);
    }
}
