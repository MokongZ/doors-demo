package com.eda.web.debug;

import com.eda.service.SnapshotMaintenanceService;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;

/**
 * 快照运维端点（与只读查询端点分离，避免读接口被写操作污染）。
 *
 * <p>典型用途：清理联调/夹具产生的假数据；后续保留策略（retention）也走这里。
 */
@DebugOnly(
        "快照运维/补数工具：DELETE 清库重来、repersist 按新契约补写历史快照，都是联调期排障手段。不属于产品能力，正式部署应移除。")
@RestController
@RequestMapping("/api/snapshots")
public class SnapshotAdminController {

    private final SnapshotMaintenanceService maintenance;

    public SnapshotAdminController(SnapshotMaintenanceService maintenance) {
        this.maintenance = maintenance;
    }

    /** 删除指定快照的库行与快照目录 */
    /**
     * 按当前落库契约重新写一遍该快照（先删后插）。
     *
     * <p>用途：落库契约新增内容后，给历史快照补齐（重新提取会被"已落库则跳过"挡住）。不动 checkpoint。
     */
    @org.springframework.web.bind.annotation.PostMapping("/{snapshotId}/repersist")
    public Map<String, Object> repersist(
            @PathVariable String snapshotId) {
        return maintenance.repersist(snapshotId);
    }

    @DeleteMapping("/{snapshotId}")
    public Map<String, Object> delete(@PathVariable String snapshotId) {
        return maintenance.delete(snapshotId);
    }
}
