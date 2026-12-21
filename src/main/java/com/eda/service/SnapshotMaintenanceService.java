package com.eda.service;

import com.eda.domain.model.ExtractionScope;
import com.eda.persistence.CheckpointRepository;
import com.eda.persistence.DoorsDataRepository;
import com.eda.persistence.SnapshotCatalogRepository;
import com.eda.persistence.entity.SnapshotEntity;
import com.eda.exception.EdaException;
import com.eda.store.SnapshotStore;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 快照运维（删除/清理）。
 *
 * <p><b>为什么需要它</b>：不可变快照的语义是"写入后不再变"，但没有删除能力就会导致
 * 两类问题：① 早期 fixture/联调产生的假数据永远留在库里（污染查询与页面）；
 * ② V5 设计的 {@code retentionDays} 保留策略无从落地。
 *
 * <p>删除同时清理两处：数据库行（对象/链接/基线）与快照目录。顺序为"先库后盘"，
 * 若中途失败则留下可重试的孤儿目录，比留下查不到数据的库行更安全。
 */
@Service
public class SnapshotMaintenanceService {

    private static final Logger log = LoggerFactory.getLogger(SnapshotMaintenanceService.class);

    private final DoorsDataRepository repo;
    private final SnapshotCatalogRepository snapshotCatalog;
    private final CheckpointRepository checkpoints;
    private final SnapshotStore store;

    public SnapshotMaintenanceService(
            DoorsDataRepository repo,
            SnapshotCatalogRepository snapshotCatalog,
            CheckpointRepository checkpoints,
            SnapshotStore store) {
        this.repo = repo;
        this.snapshotCatalog = snapshotCatalog;
        this.checkpoints = checkpoints;
        this.store = store;
    }

    /**
     * 按当前代码的落库契约，把一个【已落库】的快照重新写一遍（先删后插，幂等）。
     *
     * <p><b>为什么需要</b>：提取流程里有「该快照已落库则跳过」的优化（避免每次 run 重写全量行）。
     * 但这意味着<b>落库契约新增了内容后，历史快照不会自动补齐</b> —— 例如本次新增的视图清单，
     * 快照本身（磁盘上的 part 文件）里早就有视图数据，但库里一条都没有。
     * 重新执行一次提取是没用的（会被跳过），所以提供这个显式补写入口。
     *
     * <p>不触碰 checkpoint：基线不动，变更流不会因此产生任何变更。
     */
    public Map<String, Object> repersist(String snapshotId) {
        SnapshotEntity meta =
                snapshotCatalog
                        .findById(snapshotId)
                        .orElseThrow(
                                () -> new EdaException("snapshot not in catalog: " + snapshotId + "（无法推断 run/scope，无法补写）"));
        if (!store.exists(snapshotId)) {
            throw new EdaException("snapshot dir missing on disk: " + snapshotId);
        }
        ExtractionScope scope = ExtractionScope.fromScopeKey(meta.getScopeKey());
        int objects =
                repo.persistSnapshot(
                        snapshotId, meta.getRunId(), meta.getDataSourceId(), scope, store.parts(snapshotId));
        int baselines =
                repo.persistBaselines(snapshotId, meta.getRunId(), scope, store.parts(snapshotId));
        int views = repo.persistViews(snapshotId, meta.getRunId(), scope, store.parts(snapshotId));
        log.info(
                "[snapshot] repersisted {}: {} objects, {} baselines, {} views",
                snapshotId, objects, baselines, views);
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("snapshotId", snapshotId);
        out.put("objects", objects);
        out.put("baselines", baselines);
        out.put("views", views);
        return out;
    }

    /**
     * 删除指定快照（库行 + 目录）。
     *
     * @return 删除结果（对象行数、目录是否删除）
     */
    public Map<String, Object> delete(String snapshotId) {
        int objects = repo.deleteSnapshot(snapshotId);
        // 目录行也要删，否则 snapshot 表会留下指向已删目录的孤儿行
        snapshotCatalog.deleteById(snapshotId);
        // 推进基线也要解绑：否则该 scope 下次运行会去读已删快照而永久失败
        int checkpointsReset = checkpoints.clearSnapshotReferences(snapshotId);
        boolean dirRemoved = store.delete(snapshotId);
        log.info(
                "[snapshot] deleted {}: {} object rows, {} checkpoint(s) reset, dirRemoved={}",
                snapshotId,
                objects,
                checkpointsReset,
                dirRemoved);
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("snapshotId", snapshotId);
        out.put("deletedObjectRows", objects);
        out.put("resetCheckpoints", checkpointsReset);
        out.put("snapshotDirRemoved", dirRemoved);
        return out;
    }
}
