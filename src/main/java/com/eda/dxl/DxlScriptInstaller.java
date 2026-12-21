package com.eda.dxl;

import com.eda.config.DxlProperties;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.core.io.Resource;
import org.springframework.core.io.support.PathMatchingResourcePatternResolver;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.nio.charset.Charset;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/**
 * 把打进 jar 的 DXL/批处理脚本<b>提取并渲染</b>到工作目录。
 *
 * <h2>为什么脚本要打进 jar，又要提取出来</h2>
 * 打进 jar 是为了让脚本与服务<b>同版本、不可遗漏</b>（换台机器不用再拷一堆脚本，也不会出现
 * "jar 是新的、脚本是旧的"）。但 {@code doors.exe} 只能执行<b>磁盘上的文件</b>，
 * 而 DXL 没有字符串函数 —— 输出目录在脚本里只能写成字面量。所以启动时把模板渲染成
 * 本机实际路径的脚本落到工作目录，供 {@code run.bat} 直接调用。
 *
 * <h2>为什么由代码写盘，而不是让用户改脚本</h2>
 * DOORS 9.6 按系统 ANSI（GBK/CP936）读 DXL 脚本。用记事本编辑 {@code .dxl} 会另存为 UTF-8，
 * 中文属性名与路径随即损坏，而且 DOORS 不报错、只表现为"读不出模块"。
 * 把渲染放在代码里（显式 GBK 写盘），这条坑从流程上消失：<b>用户永远不需要碰 .dxl</b>。
 *
 * <h2>占位符</h2>
 * <ul>
 *   <li>{@code __OUTPUT_DIR__} —— 安装目标目录。{@code .dxl} 用正斜杠（DXL 字符串里反斜杠要转义），
 *       {@code .bat}/{@code .txt} 用反斜杠（cmd 习惯）
 *   <li>{@code __BATCH_ID__} / {@code __SCOPE_NAME__} / {@code __MODULE_CALLS__} —— 由
 *       {@code gen_export_scope.ps1} 在<b>每次导出时</b>注入，本安装器不处理
 * </ul>
 *
 * <p>每次启动都重写（这些是生成物，不是用户资产）；同内容则不落盘，避免刷 mtime。
 */
@Component
public class DxlScriptInstaller implements ApplicationRunner {

    private static final Logger log = LoggerFactory.getLogger(DxlScriptInstaller.class);

    /** DXL 脚本编码：中文 Windows 上 DOORS 按 ANSI/CP936 读 */
    private static final Charset DXL_CHARSET = Charset.forName("GBK");

    /** jar 内脚本根目录 */
    private static final String RESOURCE_ROOT = "classpath*:dxl/**/*";

    /** 需要渲染的模板子目录名（仅作分类标记，运行时会被展平） */
    private static final String TEMPLATE_DIR = "templates";

    /** 需要按行尾规范化的文本扩展名（二进制/未知扩展名一律逐字节复制） */
    private static final List<String> TEXT_SUFFIXES = List.of(".dxl", ".bat", ".ps1", ".txt", ".md");

    private final DxlProperties props;

    public DxlScriptInstaller(DxlProperties props) {
        this.props = props;
    }

    @Override
    public void run(ApplicationArguments args) throws IOException {
        String configured = props.dir();
        if (configured == null || configured.isBlank()) {
            log.info("[dxl] eda.dxl.dir 未配置，跳过脚本提取");
            return;
        }
        // 提取失败【不能拦住服务启动】：
        //   1) 这些脚本只服务于"在 Windows 上整库导出"那一侧；服务的本职（摄入/解析/查询）不需要它们；
        //   2) Linux 上安装目录常常不可写（非 root 安装、只读挂载），为此让整个服务起不来是错的。
        //   3) 与 windows/linux 启动脚本里的"前置检查只建议、不硬阻断"同一套原则。
        // 但不能静默：WARN 要写清后果（导出那步会找不到脚本）。
        Path target;
        try {
            target = Path.of(configured).toAbsolutePath().normalize();
            Files.createDirectories(target);
            InstallResult result = install(target);
            log.info(
                    "[dxl] 脚本已就绪: {} (更新 {} / 未变 {} / 共 {})",
                    target,
                    result.written().size(),
                    result.unchanged(),
                    result.total());
            if (log.isDebugEnabled()) {
                result.written().stream().sorted().forEach(p -> log.debug("[dxl]   {}", p.getFileName()));
            }
        } catch (IOException e) {
            log.warn(
                    "[dxl] 脚本提取失败（不影响服务启动，但 Windows 侧的整库导出将找不到脚本）: "
                            + "dir={}, 原因={}",
                    configured,
                    e.getMessage());
        }
    }

    /** 提取结果统计 */
    private record InstallResult(List<Path> written, int unchanged, int total) {
    }

    private InstallResult install(Path target) throws IOException {
        List<Path> written = new ArrayList<>();
        int unchanged = 0;
        List<Resource> resources = discover();
        for (Resource resource : resources) {
            String relative = relativeNameOf(resource);
            if (relative == null) {
                continue;
            }
            Path dest = target.resolve(relative).normalize();
            if (!dest.startsWith(target)) {
                log.warn("[dxl] 跳过越界脚本: {}", relative);
                continue;
            }
            byte[] rendered = render(relative, resource, target);
            if (Files.isRegularFile(dest) && java.util.Arrays.equals(Files.readAllBytes(dest), rendered)) {
                unchanged++;
                continue;
            }
            Files.createDirectories(dest.getParent());
            Files.write(dest, rendered);
            written.add(dest);
        }
        return new InstallResult(written, unchanged, resources.size());
    }

    /** 发现 jar（或 IDE 的 target/classes）里的全部脚本资源 */
    private List<Resource> discover() throws IOException {
        Resource[] found = new PathMatchingResourcePatternResolver().getResources(RESOURCE_ROOT);
        List<Resource> resources = new ArrayList<>();
        for (Resource r : found) {
            // 目录入口不可读，直接排除
            if (r.getFilename() == null || !r.isReadable()) {
                continue;
            }
            resources.add(r);
        }
        resources.sort(Comparator.comparing(Resource::getFilename));
        return resources;
    }

    /**
     * 由资源 URL 反推 {@code dxl/} 下的相对路径。
     *
     * <p>同一个 jar 里读出来的 URL 形如
     * {@code jar:file:/app.jar!/BOOT-INF/classes!/dxl/templates/ping.dxl}，
     * 而 IDE 里是 {@code file:/.../target/classes/dxl/templates/ping.dxl}。
     * 两者统一用「最后一个 {@code /dxl/} 之后的部分」即可，不必区分容器。
     */
    private static String relativeNameOf(Resource resource) throws IOException {
        String url = resource.getURL().toString();
        int i = url.lastIndexOf("/dxl/");
        if (i < 0) {
            return null;
        }
        String rel = url.substring(i + "/dxl/".length());
        // templates/ 只是"需要渲染"的标记，不能带进运行时布局：
        // run.bat 用 %~dp0 找同级脚本，渲染后的 dxl 必须与它平级。
        if (rel.startsWith(TEMPLATE_DIR + "/")) {
            rel = rel.substring(TEMPLATE_DIR.length() + 1);
        }
        return rel;
    }

    /** 渲染单个脚本：占位符替换 + 行尾规范化；无法识别为文本的按原字节输出 */
    private byte[] render(String relative, Resource resource, Path targetDir) throws IOException {
        byte[] raw = resource.getInputStream().readAllBytes();
        String lower = relative.toLowerCase();
        boolean isText = TEXT_SUFFIXES.stream().anyMatch(lower::endsWith);
        if (!isText) {
            return raw;
        }

        Charset charset = lower.endsWith(".dxl") ? DXL_CHARSET : Charset.forName("UTF-8");
        int bom = hasUtf8Bom(raw) ? 3 : 0;
        String text = new String(raw, bom, raw.length - bom, charset);

        if (text.contains("__OUTPUT_DIR__")) {
            // DXL 的字符串里反斜杠要转义，且实测正斜杠可用；cmd 侧则保持 Windows 习惯
            String dir = lower.endsWith(".dxl")
                    ? targetDir.toString().replace('\\', '/')
                    : targetDir.toString();
            text = text.replace("__OUTPUT_DIR__", dir);
        }

        // 行尾统一 CRLF：cmd/PowerShell/DOORS 都按 CRLF 预期（仓库里已由 .gitattributes 锁定）
        text = text.replace("\r\n", "\n").replace("\n", "\r\n");

        byte[] body = text.getBytes(charset);
        if (bom > 0) {
            byte[] withBom = new byte[body.length + 3];
            withBom[0] = (byte) 0xEF;
            withBom[1] = (byte) 0xBB;
            withBom[2] = (byte) 0xBF;
            System.arraycopy(body, 0, withBom, 3, body.length);
            return withBom;
        }
        return body;
    }

    private static boolean hasUtf8Bom(byte[] raw) {
        return raw.length >= 3 && (raw[0] & 0xFF) == 0xEF && (raw[1] & 0xFF) == 0xBB && (raw[2] & 0xFF) == 0xBF;
    }
}
