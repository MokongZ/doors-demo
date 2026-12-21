package com.eda.web.debug;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.core.io.ClassPathResource;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.io.IOException;
import java.util.Set;

/**
 * DXL 脚本下发端点：把 jar 内 {@code classpath:dxl/**} 的脚本以二进制形式暴露为 HTTP 下载。
 *
 * <p>用于跨机形态：DOORS 机器用 {@code curl -O http://<host>:8090/dxl/<file>} 取到<b>与本服务同版本</b>
 * 的脚本（{@code sync_scripts.ps1} 据此比对 SHA256 保证对端最新）。
 *
 * <p><b>为什么从 classpath 而不是文件系统读</b>：脚本已随 jar 发布（见
 * {@link com.eda.dxl.DxlScriptInstaller}），classpath 才是唯一来源 ——
 * 若还从某个磁盘目录读，就会出现"jar 是新的、下发的是旧目录里的脚本"这种不一致。
 *
 * <p><b>一律按二进制下发</b>（不设 charset）：DXL 是 GBK、PS1 带 UTF-8 BOM，
 * 让容器做字符集猜测会把编码搞坏。
 *
 * <p>只允许下发脚本类扩展名，并拦截 {@code ..}，避免变成一个任意文件读取口。
 */
@DebugOnly(
        "跨机联调期用：把 DXL/PS 脚本下发给 DOORS 机器（sync_scripts.ps1 据此保证对端脚本最新）。同机部署后脚本直接在本机，无需下发，可删。")
@RestController
@RequestMapping("/dxl")
public class DxlDownloadController {

    private static final Logger log = LoggerFactory.getLogger(DxlDownloadController.class);

    /** jar 内脚本根目录 */
    private static final String CLASS_PATH_ROOT = "dxl/";

    /** 允许下发的扩展名（白名单；不给任意文件读取留口子） */
    private static final Set<String> ALLOWED_SUFFIXES = Set.of(".dxl", ".bat", ".ps1", ".txt", ".md");

    /** 下载脚本；支持子目录（如 {@code probe/run_probes.bat}） */
    @GetMapping("/{*path}")
    public ResponseEntity<byte[]> download(@PathVariable String path) throws IOException {
        String relative = path.startsWith("/") ? path.substring(1) : path;

        if (relative.isBlank() || relative.contains("..") || relative.contains("\\")) {
            log.warn("拒绝非法脚本路径: {}", relative);
            return ResponseEntity.badRequest().build();
        }
        String lower = relative.toLowerCase();
        if (ALLOWED_SUFFIXES.stream().noneMatch(lower::endsWith)) {
            log.warn("拒绝非脚本扩展名: {}", relative);
            return ResponseEntity.badRequest().build();
        }

        ClassPathResource resource = new ClassPathResource(CLASS_PATH_ROOT + relative);
        if (!resource.exists() || !resource.isReadable()) {
            log.warn("脚本不存在: {}", relative);
            return ResponseEntity.notFound().build();
        }

        byte[] body = resource.getInputStream().readAllBytes();
        log.info("下发脚本 {} ({} 字节)", relative, body.length);
        return ResponseEntity.ok()
                .contentType(MediaType.APPLICATION_OCTET_STREAM)
                .header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=\"" + resource.getFilename() + "\"")
                .body(body);
    }
}
