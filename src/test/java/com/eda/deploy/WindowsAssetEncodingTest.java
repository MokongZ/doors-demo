package com.eda.deploy;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Windows 侧资产的<b>编码与行尾契约</b>。
 *
 * <p><b>为什么是测试，而不是只写在 README 里</b>：这套约定被违反时<b>不会报任何错</b> ——
 * 只表现为"DOORS 读不出模块"或"cmd 把标签解析错"。而它<b>已经真实发生过两次</b>：
 * 一次批量操作在一秒内把 60 个文件改成 UTF-8+LF，GBK 中文全变成 U+FFFD（有损、不可逆），
 * 直到跑被测代码才以 {@code MalformedInputException} 的形式暴露出来。
 * 放进 {@code mvn test} 之后，任何一次误保存都会在下一次构建时立刻被拦下。
 *
 * <p>规则（与 README「Windows 侧编码」、{@code scripts/check_win_assets.py} 同源）：
 *
 * <table border="1">
 *   <caption>按扩展名的约束</caption>
 *   <tr><th>扩展名</th><th>编码</th><th>行尾</th><th>原因</th></tr>
 *   <tr><td>{@code .bat}</td><td>纯 ASCII</td><td>CRLF</td><td>cmd.exe 会乱码非 ASCII 注释</td></tr>
 *   <tr><td>{@code .ps1}</td><td>UTF-8 <b>带 BOM</b></td><td>CRLF</td><td>PowerShell 5.1 无 BOM 会按 ANSI 读</td></tr>
 *   <tr><td>{@code .dxl}</td><td>GBK</td><td>CRLF</td><td>DOORS 9.6 按系统 ANSI(CP936) 读脚本</td></tr>
 *   <tr><td>{@code .txt}</td><td>GBK 或 ASCII</td><td>CRLF</td><td>DXL 产物 / 说明文档</td></tr>
 *   <tr><td>{@code .sh}</td><td>UTF-8</td><td><b>LF</b></td><td>CRLF 会让 shebang 变 bad interpreter</td></tr>
 * </table>
 *
 * <p>判"是否损坏"必须<b>先按扩展名解码</b>再找 U+FFFD —— 直接搜字节序列 {@code EF BF BD}
 * 在 GBK 文件里会误报（那可能是合法 GBK 字节的巧合）。
 */
class WindowsAssetEncodingTest {

    private static final Charset GBK = Charset.forName("GBK");
    private static final String REPLACEMENT = "\ufffd";

    /** 期望至少检查这么多文件：防止路径变了导致本测试"空跑通过" */
    private static final int MIN_EXPECTED_FILES = 55;

    @Test
    @DisplayName("Windows 侧资产：.bat 纯 ASCII+CRLF、.ps1 UTF-8 BOM+CRLF、.dxl GBK+CRLF、.sh 必须 LF")
    void testWindowsAssetsKeepTheirEncodingAndLineEndings() throws IOException {
        List<String> problems = new ArrayList<>();
        List<Path> assets = assets();

        for (Path path : assets) {
            String name = path.toString().replace('\\', '/');
            byte[] raw = Files.readAllBytes(path);

            int crlf = count(raw, "\r\n");
            int lf = count(raw, "\n") - crlf;
            String lower = name.toLowerCase();

            if (lower.endsWith(".sh")) {
                if (crlf > 0) {
                    problems.add(name + ": 含 " + crlf + " 个 CRLF（Unix 脚本必须 LF，否则 shebang 报 bad interpreter）");
                }
                continue;
            }

            if (lf > 0) {
                problems.add(name + ": 行尾含 " + lf + " 个裸 LF（Windows 侧资产必须 CRLF）");
            }

            if (lower.endsWith(".bat")) {
                if (!isAscii(raw)) {
                    problems.add(name + ": 含非 ASCII 字节（cmd.exe 会乱码注释，必须纯 ASCII）");
                }
            } else if (lower.endsWith(".ps1")) {
                if (!startsWithUtf8Bom(raw)) {
                    problems.add(name + ": 缺少 UTF-8 BOM（PowerShell 5.1 会按 ANSI 读，中文注释变乱码）");
                }
                String text = strictDecode(raw, 3, StandardCharsets.UTF_8);
                if (text == null) {
                    problems.add(name + ": 不是合法的 UTF-8");
                } else {
                    checkNoReplacementChar(problems, name, text);
                }
            } else if (lower.endsWith(".dxl")) {
                // DOORS 按系统 ANSI(CP936) 读脚本 —— 必须是 GBK
                String gbk = strictDecode(raw, 0, GBK);
                if (gbk == null) {
                    problems.add(name + ": 无法按 GBK 严格解码（DOORS 按 ANSI 读脚本，读不出会静默失败）");
                } else {
                    checkNoReplacementChar(problems, name, gbk);
                    // 已被另存为 UTF-8 的迹象：含非 ASCII，却能按 UTF-8 严格解出。
                    // 真正的 GBK 中文几乎不可能同时是合法 UTF-8（GBK 双字节的高位区间与
                    // UTF-8 的续字节区间不兼容），所以这条不会误伤。
                    if (!isAscii(raw) && strictDecode(raw, 0, StandardCharsets.UTF_8) != null) {
                        problems.add(name + ": 看起来被另存成了 UTF-8（.dxl 必须保持 GBK）");
                    }
                }
            } else if (lower.endsWith(".yml")) {
                // yml 是 UTF-8（本项目唯一来源），不要先按 GBK 试 —— 那会把合法 UTF-8 误判成损坏
                String text = strictDecode(raw, 0, StandardCharsets.UTF_8);
                if (text == null) {
                    problems.add(name + ": 不是合法的 UTF-8（.yml 必须是 UTF-8）");
                } else {
                    checkNoReplacementChar(problems, name, text);
                }
            } else if (lower.endsWith(".txt")) {
                // txt 允许 GBK 或 UTF-8（DXL 产物与部分说明是 GBK）：两种都解不出来才算损坏
                String gbk = strictDecode(raw, 0, GBK);
                String utf8 = strictDecode(raw, 0, StandardCharsets.UTF_8);
                boolean okGbk = gbk != null && !gbk.contains(REPLACEMENT);
                boolean okUtf8 = utf8 != null && !utf8.contains(REPLACEMENT);
                if (!okGbk && !okUtf8) {
                    problems.add(name + ": 既不是可用的 GBK 也不是可用的 UTF-8（编码已被有损破坏）");
                }
            }
        }

        assertTrue(
                assets.size() >= MIN_EXPECTED_FILES,
                "只检查到 " + assets.size() + " 个文件（预期 ≥ " + MIN_EXPECTED_FILES
                        + "）—— 路径可能变了，本测试正在空跑，必须修正");
        assertTrue(
                problems.isEmpty(),
                "Windows 侧资产的编码/行尾被改动了（这类损坏不会报错，只会让 DOORS 读不出脚本）：\n  - "
                        + String.join("\n  - ", problems)
                        + "\n修复：python3 scripts/check_win_assets.py --fix（行尾）；编码损坏不可逆，需从原始来源恢复");
    }

    // ------------------------------------------------------------------

    private static List<Path> assets() throws IOException {
        try (Stream<Path> walk = Files.walk(Path.of("."))) {
            return walk.filter(Files::isRegularFile)
                    .filter(p -> !p.toString().contains("/target/"))
                    .filter(WindowsAssetEncodingTest::isWindowsAsset)
                    .sorted()
                    .toList();
        }
    }

    private static boolean isWindowsAsset(Path path) {
        String s = path.toString().replace('\\', '/');
        if (s.startsWith("./")) {
            s = s.substring(2);
        }
        String lower = s.toLowerCase();
        if (s.startsWith("src/main/resources/dxl/") || s.startsWith("deploy/")) {
            return endsWithAny(lower, ".dxl", ".bat", ".ps1", ".txt", ".yml", ".sh");
        }
        if (s.startsWith("src/test/resources/fixtures/doors/") || s.startsWith("samples/snapshot_synthetic/")) {
            return lower.endsWith(".txt");
        }
        return false;
    }

    private static boolean endsWithAny(String s, String... suffixes) {
        for (String suffix : suffixes) {
            if (s.endsWith(suffix)) {
                return true;
            }
        }
        return false;
    }

    private static void checkNoReplacementChar(List<String> problems, String name, String text) {
        if (text != null && text.contains(REPLACEMENT)) {
            problems.add(name + ": 含 " + count(text, REPLACEMENT) + " 个 U+FFFD（编码已被有损破坏，"
                    + "通常是编辑器把 GBK 文件按 UTF-8 另存了）");
        }
    }

    /**
     * 严格解码：遇到非法字节序列返回 {@code null}，而不是替换成 U+FFFD。
     *
     * <p>这是判"编码是否被破坏"的关键 —— 宽容解码（{@code new String(raw, cs)}）永远"成功"，
     * 只能事后数 U+FFFD 的个数；而严格解码能直接告诉我们"这份字节根本不是这个编码"。
     */
    private static String strictDecode(byte[] raw, int offset, Charset charset) {
        try {
            return charset.newDecoder()
                    .onMalformedInput(CodingErrorAction.REPORT)
                    .onUnmappableCharacter(CodingErrorAction.REPORT)
                    .decode(ByteBuffer.wrap(raw, offset, raw.length - offset))
                    .toString();
        } catch (CharacterCodingException e) {
            return null;
        }
    }

    private static boolean isAscii(byte[] raw) {
        for (byte b : raw) {
            if ((b & 0xFF) > 0x7F) {
                return false;
            }
        }
        return true;
    }

    private static boolean startsWithUtf8Bom(byte[] raw) {
        return raw.length >= 3 && (raw[0] & 0xFF) == 0xEF && (raw[1] & 0xFF) == 0xBB && (raw[2] & 0xFF) == 0xBF;
    }

    private static int count(byte[] raw, String needle) {
        byte[] n = needle.getBytes(StandardCharsets.UTF_8);
        int found = 0;
        outer:
        for (int i = 0; i + n.length <= raw.length; i++) {
            for (int j = 0; j < n.length; j++) {
                if (raw[i + j] != n[j]) {
                    continue outer;
                }
            }
            found++;
        }
        return found;
    }

    private static int count(String text, String needle) {
        int found = 0;
        int from = 0;
        while (true) {
            int at = text.indexOf(needle, from);
            if (at < 0) {
                return found;
            }
            found++;
            from = at + needle.length();
        }
    }
}
