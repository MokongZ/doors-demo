package com.eda.web;

import com.eda.service.ExtractionService;
import com.eda.dto.req.RunRequest;
import com.eda.dto.resp.RunResponse;

import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.Map;

/**
 * 提取触发（V5 §2 Trigger 职责：SCHEDULED / MANUAL / RETRY 同一入口在 biz/服务层）。 MVP 提供 MANUAL 提交 +
 * 状态查询；调度（定时）留未来。
 */
@RestController
@RequestMapping("/api/extractions")
public class ExtractionController {

    private final ExtractionService service;

    public ExtractionController(ExtractionService service) {
        this.service = service;
    }

    @PostMapping
    @ResponseStatus(HttpStatus.ACCEPTED)
    public Map<String, Long> submit(@RequestBody RunRequest req) {
        long runId = service.submit(req.toDomain());
        return Map.of("runId", runId);
    }

    /** 未知 run id 返回 404（原来 null 透传构造响应会 NPE → 500） */
    @GetMapping("/{id}")
    public RunResponse get(@PathVariable long id) {
        var run = service.getRun(id);
        if (run == null) {
            throw new org.springframework.web.server.ResponseStatusException(
                    HttpStatus.NOT_FOUND, "run not found: " + id);
        }
        return RunResponse.from(run);
    }

    @PostMapping("/{id}/replay")
    public RunResponse replay(@PathVariable long id) {
        return RunResponse.from(service.replay(id));
    }

    @GetMapping
    public List<RunResponse> recent(@RequestParam(defaultValue = "20") int limit) {
        return RunResponse.from(service.recent(limit));
    }
}
