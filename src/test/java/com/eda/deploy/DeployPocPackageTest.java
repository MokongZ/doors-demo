package com.eda.deploy;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * PoC 部署包的<b>布局契约</b>。用源码树就能回归，不需要 Windows / cmd / PowerShell。
 *
 * <p>固化两类真踩过的错：
 * <ol>
 *   <li><b>启动脚本"找包根"的层数算错</b>：{@code windows/tools/preflight.ps1} 只上了一层
 *       （实际离包根两层），于是永远找不到 {@code app/eda.jar}，
 *       报出一个**看起来像真缺文件**的 FAIL。脚本搬目录时最容易踩这个。</li>
 *   <li><b>包内清单缺项</b>：assembly 对 {@code <fileSet>} 指向的不存在目录是
 *       <b>静默跳过</b>的，路径写错照样 BUILD SUCCESS（真发生过：目录改名只改了一半，
 *       整组 Linux 脚本没进包）。</li>
 * </ol>
 *
 * <p>所以这里断言两件事：每个启动脚本的"找根"表达式与它<b>实际所在的层数</b>一致；
 * 且每个脚本都在 assembly 描述符里被显式列出。
 */
class DeployPocPackageTest {

    /** 包内容定义的根目录（相对模块根） */
    private static final Path PKG = Path.of("deploy", "poc");

    /**
     * 一个启动脚本及其"找包根"的写法。
     *
     * @param relativePath 相对 {@link #PKG} 的路径
     * @param rootExpr 脚本里必须出现的"找根"表达式片段
     * @param fromCaller true = 根由调用方传入（自己不解析），此时不校验层数
     */
    private record Launcher(String relativePath, String rootExpr, boolean fromCaller) {
        Launcher(String relativePath, String rootExpr) {
            this(relativePath, rootExpr, false);
        }
    }

    private static final List<Launcher> LAUNCHERS = List.of(
            // Windows：都在 windows\ 下，离包根一层
            new Launcher("windows/0-prepare-scripts.bat", "set ROOT=%~dp0.."),
            new Launcher("windows/1-start.bat", "set ROOT=%~dp0.."),
            new Launcher("windows/2-export.bat", "set ROOT=%~dp0.."),
            new Launcher("windows/3-report.bat", "set ROOT=%~dp0.."),
            // 这两个的根由上面的 bat 传进来，不自己解析
            new Launcher("windows/tools/read-config.bat", "%ROOT%", true),
            new Launcher("windows/tools/preflight.ps1", "[string]$Root", true),
            new Launcher("windows/tools/report.ps1", "param(", true),
            // Linux/macOS：linux\ 下离包根一层；tools\ 下两层
            new Launcher("linux/start.sh", "\")/..\""),
            // 这两个不解析包根，只引用同级的 tools/config.sh（它自己再上两层）
            new Launcher("linux/upload.sh", "/tools/config.sh", true),
            new Launcher("linux/report.sh", "/tools/config.sh", true),
            new Launcher("linux/tools/config.sh", "\")/../..\""),
            new Launcher("linux/tools/preflight.sh", "\")/../..\""));

    @Test
    @DisplayName("部署包：每个启动脚本都按其【实际层数】找包根（防止脚本搬目录后算错）")
    void testEveryLauncherResolvesPackageRootAtItsOwnDepth() throws IOException {
        for (Launcher launcher : LAUNCHERS) {
            Path script = PKG.resolve(launcher.relativePath());
            assertTrue(Files.isRegularFile(script), "启动脚本不存在: " + script);
            String text = Files.readString(script, StandardCharsets.UTF_8);

            assertTrue(
                    text.contains(launcher.rootExpr()),
                    launcher.relativePath()
                            + " 里找不到找根表达式 ["
                            + launcher.rootExpr()
                            + "] —— 搬目录后忘了跟着改，就是 preflight.ps1 那次假报"
                            + "\"缺少 app\\eda.jar\" 的原因");

            if (launcher.fromCaller()) {
                continue;
            }
            int actualDepth = launcher.relativePath().split("/").length - 1;
            int steps = text.contains("\")/../..\"") || text.contains("..\\..") ? 2 : 1;
            assertEquals(
                    actualDepth,
                    steps,
                    launcher.relativePath() + " 实际离包根 " + actualDepth + " 层，但只上了 " + steps + " 层");
        }
    }

    @Test
    @DisplayName("部署包：每个启动脚本都在 assembly 里被显式列出（防静默漏文件）")
    void testEveryLauncherIsListedInAssemblyDescriptor() throws IOException {
        Path assembly = Path.of("src", "assembly", "poc.xml");
        assertTrue(Files.isRegularFile(assembly), "assembly 描述符不存在: " + assembly);
        String xml = Files.readString(assembly, StandardCharsets.UTF_8);

        for (Launcher launcher : LAUNCHERS) {
            assertTrue(
                    xml.contains(launcher.relativePath()),
                    "assembly 描述符里没有列出 " + launcher.relativePath()
                            + " —— assembly 对不存在的目录会静默跳过，漏了也能 BUILD SUCCESS");
        }
    }

    @Test
    @DisplayName("部署包：配置模板与说明齐全，且两端都不重复放 DOORS 账号")
    void testSharedFilesAndNoDuplicatedDoorsCredentials() throws IOException {
        Path readme = PKG.resolve("README.txt");
        Path appYml = PKG.resolve("conf/application.yml");
        Path doorsEnv = PKG.resolve("conf/doors-env.bat");
        for (Path p : List.of(readme, appYml, doorsEnv)) {
            assertTrue(Files.isRegularFile(p), "缺少: " + p);
        }

        // DOORS 账号只应出现在 doors-env.bat（服务不读它：连接器在 PoC 里是关的）。
        // 两处都写一份，只会让人改错文件。
        String yml = Files.readString(appYml, StandardCharsets.UTF_8);
        String env = new String(Files.readAllBytes(doorsEnv), StandardCharsets.US_ASCII);
        assertTrue(env.contains("EDA_DOORS_USER"), "doors-env.bat 里应有 DOORS 账号");
        assertTrue(
                !yml.contains("user: CHANGE_ME"),
                "application.yml 里不应再写 DOORS 账号（与 doors-env.bat 重复，且服务读不到）");

        // 端口只有一个归属：application.yml。脚本自己解析它，不在别处再写一份。
        assertTrue(yml.contains("port:"), "application.yml 应有 server.port");
        assertTrue(
                !env.matches("(?s).*\\b\\d{4,5}\\b.*"),
                "doors-env.bat 里不应出现端口号 —— 端口唯一来源是 application.yml");
    }
}
