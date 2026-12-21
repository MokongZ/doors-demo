package com.eda.service;

import com.eda.config.DropProperties;
import com.eda.connector.drop.LocalDropConnector;
import com.eda.domain.enums.ExtractionType;
import com.eda.domain.enums.TriggerType;
import com.eda.domain.model.ExtractionRequest;
import com.eda.domain.model.ExtractionScope;
import com.eda.exception.EdaException;
import com.fasterxml.jackson.databind.ObjectMapper;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * 投递后自动触发提取（把「上传快照」与「发起提取」两跳合成一跳）。
 *
 * <p><b>为什么需要它</b>：投递通道原先只存文件，必须再手工 {@code POST /api/extractions} ——
 * 整条链路（导出→投递→摄入→落库）就差这一跳才算无人值守。本类在 {@code POST /api/drop}
 * 成功后自动补上这一跳。
 *
 * <p><b>范围从哪来</b>：只认快照自己声明的 {@code metadata.module}（DXL 写 {@code module}、
 * Java 写 {@code modulePath}）。**不猜、不问、不默认** —— 声明缺失就跳过并说明原因。
 * 这与 {@code LocalDropConnector} 的严格匹配口径一致：无法证明范围时宁可不动，也不能把
 * 单模块快照当成整库摄入（那会让其余模块全被判为 DELETE）。
 *
 * <p><b>提取类型固定用 INCREMENTAL</b>：有成功基线时按增量比对；没有基线时
 * {@link ExtractionService#resolveEffectiveType} 会降级为 FULL。于是"首次投递"与"后续投递"
 * 用同一段代码就对，调用方不必判断。
 *
 * <p><b>并发</b>：同一 scope 已有 run 在跑时直接跳过（不制造注定失败的 run）。
 * 真正的兜底仍是 checkpoint 乐观锁。
 */
@Service
public class DropAutoExtractService {

    private static final Logger log = LoggerFactory.getLogger(DropAutoExtractService.class);

    private final DropProperties props;
    private final ExtractionService extractionService;
    private final ObjectMapper json = new ObjectMapper();

    public DropAutoExtractService(DropProperties props, ExtractionService extractionService) {
        this.props = props;
        this.extractionService = extractionService;
    }

    /**
     * 对本次投递解出来的快照目录逐个尝试自动触发。
     *
     * @param dropDir  投递根目录
     * @param entries  zip 内文件条目（形如 {@code snapshot_xxx/part_0.txt}）
     * @return 结果说明（放进 {@code POST /api/drop} 的响应体，便于现场看到到底有没有触发）
     */
    public Map<String, Object> triggerFor(Path dropDir, List<String> entries) {
        Map<String, Object> out = new LinkedHashMap<>();
        if (!Boolean.TRUE.equals(props.autoExtract())) {
            out.put("skipped", "auto-extract disabled (eda.drop.auto-extract=false)");
            return out;
        }

        List<String> snapshotDirs = topLevelSnapshotDirs(entries);
        if (snapshotDirs.isEmpty()) {
            out.put("skipped", "no snapshot_* directory in uploaded zip");
            return out;
        }

        List<Map<String, Object>> results = new ArrayList<>();
        for (String name : snapshotDirs) {
            results.add(triggerOne(dropDir.resolve(name)));
        }
        out.put("results", results);
        return out;
    }

    private Map<String, Object> triggerOne(Path snapshotDir) {
        Map<String, Object> r = new LinkedHashMap<>();
        r.put("snapshotDir", snapshotDir.getFileName().toString());

        if (!Files.isDirectory(snapshotDir)) {
            r.put("skipped", "directory not found on disk");
            return r;
        }
        String module = LocalDropConnector.readModuleOf(snapshotDir, json);
        if (module == null || module.isBlank()) {
            // 不猜范围：推断错了会把别的模块判成消失
            r.put("skipped", "metadata declares no module key; cannot infer scope"
                    + " (refusing to guess — a wrong scope would report other modules as DELETED)");
            log.warn("[drop] auto-extract skipped for {}: metadata declares no module key", snapshotDir);
            return r;
        }
        r.put("module", module);

        ExtractionRequest request =
                new ExtractionRequest(
                        props.dataSourceId(),
                        new ExtractionScope(module, false),
                        ExtractionType.INCREMENTAL,
                        TriggerType.DROP);
        try {
            Optional<Long> runId = extractionService.submitIfIdle(request);
            if (runId.isPresent()) {
                r.put("runId", runId.get());
                log.info("[drop] auto-extract triggered: scope={} run={}", module, runId.get());
            } else {
                r.put("skipped", "another run for scope " + module + " is in progress");
                log.info("[drop] auto-extract skipped: scope {} already running", module);
            }
        } catch (EdaException e) {
            // 投递本身已成功，触发失败不该让上传失败；把原因原样报给现场
            r.put("error", e.getMessage());
            log.warn("[drop] auto-extract failed for scope {}: {}", module, e.getMessage());
        }
        return r;
    }

    /** 从 zip 条目里取顶层目录名（且必须形如 {@code snapshot_*}） */
    private static List<String> topLevelSnapshotDirs(List<String> entries) {
        List<String> dirs = new ArrayList<>();
        for (String e : entries) {
            int slash = e.indexOf('/');
            if (slash <= 0) {
                continue;
            }
            String top = e.substring(0, slash);
            if (top.startsWith("snapshot_") && !dirs.contains(top)) {
                dirs.add(top);
            }
        }
        return dirs;
    }
}
