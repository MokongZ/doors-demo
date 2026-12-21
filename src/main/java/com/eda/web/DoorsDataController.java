package com.eda.web;

import com.eda.service.DoorsDataQueryService;
import com.eda.dto.resp.BaselineResp;
import com.eda.dto.resp.ObjectDetailResp;
import com.eda.dto.resp.ObjectSummaryResp;
import com.eda.dto.resp.PageResp;
import com.eda.dto.resp.SnapshotSummaryResp;
import com.eda.dto.resp.ViewResp;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.Map;

/**
 * DOORS 落库数据查询（查看页面后端）。 snapshotId 缺省时使用最新快照；无数据时返回空结果而非报错。
 */
@RestController
@RequestMapping("/api/doors")
public class DoorsDataController {

    private final DoorsDataQueryService service;

    public DoorsDataController(DoorsDataQueryService service) {
        this.service = service;
    }

    /** 快照列表（含对象/软删/修改/链接计数） */
    @GetMapping("/snapshots")
    public List<SnapshotSummaryResp> snapshots(@RequestParam(defaultValue = "20") int limit) {
        return service.snapshots(limit);
    }

    /** 对象分页查询 */
    @GetMapping("/objects")
    public PageResp<ObjectSummaryResp> objects(
            @RequestParam(required = false) String snapshotId,
            @RequestParam(required = false) String module,
            @RequestParam(required = false) String keyword,
            @RequestParam(required = false) Boolean deleted,
            @RequestParam(required = false) Boolean modified,
            @RequestParam(defaultValue = "0") int offset,
            @RequestParam(defaultValue = "50") int limit) {
        return service.objects(snapshotId, module, keyword, deleted, modified, offset, limit);
    }

    /** 对象详情（正文 + 属性 + 出/入链）；按数据库主键，供页面列表使用 */
    @GetMapping("/objects/{id}")
    public ObjectDetailResp detail(
            @PathVariable long id, @RequestParam(required = false) String snapshotId) {
        return service.detail(id, snapshotId);
    }

    /**
     * 对象详情（稳定寻址：快照 + 模块 + 绝对号）。
     *
     * <p>外部系统 / 存档链接应使用本入口：主键会在快照重导后变化，而 (快照,模块,绝对号) 不变。
     * 路径为字面量 {@code by-abs}，优先于 {@code /objects/{id}} 的路径变量匹配。
     */
    @GetMapping("/objects/by-abs")
    public ObjectDetailResp detailByAbsolute(
            @RequestParam(required = false) String snapshotId,
            @RequestParam(required = false) String module,
            @RequestParam long absNo) {
        return service.detailByAbsolute(snapshotId, module, absNo);
    }

    /** 快照统计 */
    @GetMapping("/stats")
    public Map<String, Object> stats(@RequestParam(required = false) String snapshotId) {
        return service.stats(snapshotId);
    }

    /** 快照内模块路径列表 */
    @GetMapping("/baselines")
    public List<BaselineResp> baselines(@RequestParam(required = false) String snapshotId) {
        return service.baselines(snapshotId);
    }

    /** 模块视图清单（只含视图名，列定义 DXL 取不到） */
    @GetMapping("/views")
    public List<ViewResp> views(
            @RequestParam(required = false) String snapshotId,
            @RequestParam(required = false) String module) {
        return service.views(snapshotId, module);
    }

    @GetMapping("/modules")
    public List<String> modules(@RequestParam(required = false) String snapshotId) {
        return service.modules(snapshotId);
    }
}
