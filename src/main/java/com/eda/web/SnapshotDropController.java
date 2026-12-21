package com.eda.web;

import com.eda.config.SnapshotProperties;
import com.eda.exception.EdaException;
import com.eda.service.DropAutoExtractService;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

import java.io.BufferedInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

/**
 * 快照投递端点：接收 DOORS 机器上传的快照 zip（跨机 DXL 拓扑）。
 *
 * <pre>
 *   Windows:  compressing snapshot_xxx → curl -F "file=@snapshot_xxx.zip" http://&lt;mac&gt;:8090/api/drop
 *   然后触发: POST /api/extractions  {"dataSourceId":"doors-dxl-drop","modulePath":"/Demo/需求模块"}
 * </pre>
 *
 * <p><b>上传后会自动发起提取</b>（{@code eda.drop.auto-extract}，默认开）：范围取自快照自己声明的
 * {@code metadata.module}，类型固定 INCREMENTAL（无基线时降级 FULL）。响应体里的 {@code autoExtract}
 * 会说明结果（runId / skipped+原因 / error）。需要手工接管的场景（如联调、成对跑用例）可关掉它。
 *
 * <p>解压做了 zip-slip 防护（条目路径必须落在投递目录内）。
 */
@RestController
@RequestMapping("/api/drop")
public class SnapshotDropController {

    private static final Logger log = LoggerFactory.getLogger(SnapshotDropController.class);

    private final SnapshotProperties props;
    private final DropAutoExtractService autoExtract;

    public SnapshotDropController(SnapshotProperties props, DropAutoExtractService autoExtract) {
        this.props = props;
        this.autoExtract = autoExtract;
    }

    /** 上传快照 zip 并解压到投递目录；zip 内应保留 snapshot_&lt;批次&gt;/ 顶层目录 */
    @PostMapping(consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public Map<String, Object> upload(@RequestParam("file") MultipartFile file) {
        Path dropDir = Path.of(props.dropDir()).toAbsolutePath();
        try {
            Files.createDirectories(dropDir);
        } catch (IOException e) {
            throw new EdaException("cannot create drop dir " + dropDir, e);
        }
        List<String> extracted = new ArrayList<>();
        int count = 0;
        try (InputStream in = new BufferedInputStream(file.getInputStream());
                ZipInputStream zip = new ZipInputStream(in)) {
            ZipEntry entry;
            while ((entry = zip.getNextEntry()) != null) {
                // Windows 的 Compress-Archive 用反斜杠作分隔符，须先归一化为正斜杠，否则会被当成文件名一部分
                String name = entry.getName().replace('\\', '/');
                if (name.startsWith("/") || name.contains("..")) {
                    throw new EdaException("illegal zip entry (path traversal): " + name);
                }
                Path target = dropDir.resolve(name).normalize();
                if (!target.startsWith(dropDir)) {
                    throw new EdaException("illegal zip entry (outside drop dir): " + name);
                }
                if (entry.isDirectory()) {
                    Files.createDirectories(target);
                } else {
                    Files.createDirectories(target.getParent());
                    Files.copy(zip, target, StandardCopyOption.REPLACE_EXISTING);
                    extracted.add(name);
                    count++;
                }
            }
        } catch (IOException e) {
            throw new EdaException("cannot extract uploaded snapshot: " + e.getMessage(), e);
        }
        log.info("[drop] uploaded {} ({} files) -> {}", file.getOriginalFilename(), count, dropDir);
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("ok", true);
        out.put("files", count);
        out.put("dropDir", dropDir.toString());
        out.put("entries", extracted);
        // 上传成功后自动补上「发起提取」这一跳；失败只记进 autoExtract，不影响上传结果本身
        out.put("autoExtract", autoExtract.triggerFor(dropDir, extracted));
        return out;
    }

    /** 查看投递目录里待导入的快照（诊断用） */
    @GetMapping
    public Map<String, Object> list() {
        Path dropDir = Path.of(props.dropDir()).toAbsolutePath();
        List<String> snapshots = new ArrayList<>();
        if (Files.isDirectory(dropDir)) {
            try (var stream = Files.list(dropDir)) {
                stream.filter(Files::isDirectory)
                        .filter(p -> p.getFileName().toString().startsWith("snapshot_"))
                        .sorted()
                        .forEach(p -> snapshots.add(p.getFileName().toString()));
            } catch (IOException e) {
                throw new EdaException("cannot list drop dir " + dropDir, e);
            }
        }
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("dropDir", dropDir.toString());
        out.put("snapshots", snapshots);
        return out;
    }
}
