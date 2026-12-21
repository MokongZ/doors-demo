package com.eda.store;

import com.eda.domain.model.ExternalLink;
import com.eda.domain.model.ExternalResource;

import java.io.IOException;
import java.nio.charset.Charset;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * DXL 快照 TSV 解析器（DOORS 9.6 通道）。
 *
 * <p><b>为什么是 TSV 而不是 JSON</b>：9.6 真机验证表明，DXL 无法把属性值赋给字符串变量
 * （{@code string s = o."Object Heading"} 直接编译失败，{@code Date d = o."Created On"} 亦然），
 * 因而无法在脚本内做 JSON 转义与拼接，{@code unicodeString()} 也不可用。
 * 唯一可行的输出方式是"属性值直出"：{@code out << o."Object Heading"}。
 * 故 DXL 通道的产物为纯文本 TSV，由本类在 Java 侧解析。
 *
 * <p><b>文件契约</b>：{@code #} 前缀行为元数据（键值以 TAB 分隔），{@code #section} 开启一个分区；
 * 每个分区首条非 {@code #} 行是表头，其后为数据行。
 *
 * <pre>
 * #module  /testCases/module
 * #type    Formal
 * #count   2
 * #section objects                      ← 可省略；省略时首个表即 objects（兼容早期产物）
 * abs  id  level  deleted  heading  text  createdOn  parentAbs  modified
 * 1    1   1      false    你好              10 September 2026
 * #section attributes
 * abs  name            value
 * 1    Object Heading  你好
 * #section links
 * ownerAbs  otherAbs  direction  relationType  otherModule
 * #section baselines
 * major  minor  suffix  annotation  user  date
 * #section views
 * name
 * </pre>
 *
 * <p><b>列集合由表头决定，不写死</b>：{@code parentAbs} / {@code modified} 等列缺失时按默认值处理。
 *
 * <p><b>层级（Hierarchy）的两条路径</b>：
 * <ol>
 *   <li><b>显式</b>：表头含 {@code parentAbs} 时直接采用（可正确处理视图过滤）；</li>
 *   <li><b>推导</b>：无该列时按 DOORS 大纲的天然结构，用 {@code level} + 文档顺序栈式重建。</li>
 * </ol>
 * 推导路径在"整模块导出"下与真实层级一致；若层级跳变（父子层级差 &gt; 1），说明中间层级
 * 的父对象不在范围内，此时保留 {@code parentInScope=false} 且不臆造父号。
 *
 * <p><b>编码</b>：DXL 的 {@code write()} 按系统 ANSI 落盘（中文 Windows = GBK），故以 GBK 读取。
 *
 * <p><b>换行容错</b>：任意分区的字段值都可能含换行（典型是 {@code Object Text}），
 * 导致一条记录被拆成多行。解析时若某行字段数少于表头列数，则视为上一条记录最后一列的续行并合并回去。
 */
public final class DxlTsvParser {

    /** DXL 产物编码：中文 Windows 上 DOORS 的 write() 以系统 ANSI（GBK/CP936）落盘 */
    static final Charset DXL_CHARSET = Charset.forName("GBK");

    private static final String TAB = "\t";

    private static final String SECTION_OBJECTS = "objects";
    private static final String SECTION_ATTRIBUTES = "attributes";
    private static final String SECTION_LINKS = "links";
    private static final String SECTION_BASELINES = "baselines";
    private static final String SECTION_VIEWS = "views";

    /** 列名：父对象绝对号（可选，缺失时由 level 推导） */
    private static final String COL_PARENT = "parentAbs";

    /** 列名：模块基线状态（可选） */
    private static final String COL_MODIFIED = "modified";

    /** 最后修改时间列（可选：DXL 默认不导出，见 ExternalResource#lastModifiedOn） */
    private static final String COL_LAST_MODIFIED = "lastModifiedOn";

    /** DOORS 的日期文本格式，例如 {@code 10 September 2026} */
    private static final DateTimeFormatter DOORS_DATE =
            DateTimeFormatter.ofPattern("d MMMM yyyy", Locale.ENGLISH);

    private DxlTsvParser() {
    }

    /**
     * 模块基线条目。
     *
     * <p>DOORS 的基线身份是 {@code major.minor.suffix}（如 {@code 0.1}），另有标注、创建人与日期。
     * 这些值在 DXL 侧只能通过 <b>函数形式</b> 取得（{@code major(b)} 等）；
     * {@code b.major} / {@code b.name} / {@code name(b)} 均不可用。
     */
    public record BaselineInfo(
            String major, String minor, String suffix, String annotation, String user, String date) {

        /** 人类可读标签，如 {@code 0.1} / {@code 0.1.2} */
        public String label() {
            StringBuilder sb = new StringBuilder(major.isEmpty() ? "?" : major);
            if (!minor.isEmpty()) {
                sb.append('.').append(minor);
            }
            if (!suffix.isEmpty()) {
                sb.append('.').append(suffix);
            }
            return sb.toString();
        }
    }

    /**
     * 解析结果：模块元数据 + 对象记录 + 附加清单。
     *
     * <p>{@code baselines} / {@code views} 属于模块级清单，经 {@code PartContent} 带出并落库
     * （{@code external_baseline} / {@code external_view}）。
     *
     * <p>关于 views：<b>只能取到视图名</b> —— DXL 侧列定义接口不可用（探针 p93~p96 穷举确认），
     * 因此只同步清单，不复现列。
     */
    public record Parsed(
            String modulePath,
            String moduleType,
            long declaredCount,
            List<ExternalResource> resources,
            List<BaselineInfo> baselines,
            List<String> views) {}

    /** 一个分区（表）：名称 + 表头 + 数据行 */
    private static final class Block {
        private final String name;
        private String[] header;
        private final List<String[]> rows = new ArrayList<>();
        /** 上一条尚未收尾的记录（用于合并跨行字段） */
        private String[] carry;

        private Block(String name) {
            this.name = name;
        }

        private void add(String line) {
            String[] cells = line.split(TAB, -1);
            if (header == null) {
                header = cells;
                return;
            }
            if (cells.length < header.length) {
                if (carry == null) {
                    // 首条记录即被跨行字段截断：作为新记录的起点
                    carry = cells;
                } else {
                    int last = carry.length - 1;
                    carry[last] = carry[last] + "\n" + line;
                }
                return;
            }
            if (carry != null) {
                rows.add(carry);
            }
            carry = cells;
        }

        private void finish() {
            if (carry != null) {
                rows.add(carry);
                carry = null;
            }
        }
    }

    /**
     * 解析 DXL 直出的 TSV 文件。
     *
     * @param file DXL 产物路径（GBK 编码）
     * @return 模块元数据、对象记录（按 DOORS 大纲顺序）与模块级清单
     */
    public static Parsed parse(Path file) throws IOException {
        List<String> lines = Files.readAllLines(file, DXL_CHARSET);

        String modulePath = null;
        String moduleType = null;
        long declaredCount = -1L;
        List<Block> blocks = new ArrayList<>();
        Block current = null;

        for (String line : lines) {
            if (line.startsWith("#")) {
                String[] kv = line.substring(1).split(TAB, -1);
                String key = kv.length > 0 ? kv[0] : "";
                String value = kv.length > 1 ? kv[1] : "";
                if ("section".equals(key)) {
                    current = new Block(value.trim());
                    blocks.add(current);
                    continue;
                }
                switch (key) {
                    case "module" -> modulePath = value;
                    case "type" -> moduleType = value;
                    case "count" -> declaredCount = parseLong(value, -1L);
                    default -> {
                        // 其余元数据暂未使用，忽略以保持兼容
                    }
                }
                continue;
            }
            if (line.isEmpty()) {
                continue;
            }
            if (current == null) {
                // 早期产物没有 #section：首个表即对象表
                current = new Block(SECTION_OBJECTS);
                blocks.add(current);
            }
            current.add(line);
        }
        blocks.forEach(Block::finish);

        Block objects = findBlock(blocks, SECTION_OBJECTS);
        if (objects == null && !blocks.isEmpty()) {
            objects = blocks.get(0);
        }

        Map<Long, Map<String, String>> attributes = readAttributes(findBlock(blocks, SECTION_ATTRIBUTES));
        LinkTables links = readLinks(findBlock(blocks, SECTION_LINKS));

        List<ExternalResource> resources = buildResources(objects, attributes, links, modulePath);
        return new Parsed(modulePath, moduleType, declaredCount, resources,
                readBaselines(findBlock(blocks, SECTION_BASELINES)),
                readViews(findBlock(blocks, SECTION_VIEWS)));
    }

    private static Block findBlock(List<Block> blocks, String name) {
        for (Block b : blocks) {
            if (name.equals(b.name)) {
                return b;
            }
        }
        return null;
    }

    /** 读取 {@code abs / name / value} 形式的对象属性 */
    private static Map<Long, Map<String, String>> readAttributes(Block block) {
        Map<Long, Map<String, String>> result = new HashMap<>();
        if (block == null || block.header == null) {
            return result;
        }
        for (String[] cells : block.rows) {
            long abs = parseLong(cell(block.header, cells, "abs"), 0L);
            String name = cell(block.header, cells, "name");
            if (abs <= 0 || name.isEmpty()) {
                continue;
            }
            result.computeIfAbsent(abs, k -> new LinkedHashMap<>()).put(name, cell(block.header, cells, "value"));
        }
        return result;
    }

    /** 链接表（按所属对象分别归入出链/入链） */
    private static final class LinkTables {
        private final Map<Long, List<ExternalLink>> out = new HashMap<>();
        private final Map<Long, List<ExternalLink>> in = new HashMap<>();
    }

    /**
     * 读取链接分区。
     *
     * <p>契约：第一列是<b>所属对象</b>（{@code ownerAbs}），第二列是<b>对端对象</b>（{@code otherAbs}），
     * 第三列 {@code direction} 决定归入出链还是入链 —— DXL 侧
     * {@code o->"*"} 取 {@code targetAbsNo}（本对象为源，故 OUT），
     * {@code o <- "*"} 取 {@code sourceAbsNo}（本对象为目标，故 IN）。
     *
     * <p>为兼容早期探针产物，列名同时接受 {@code srcAbs}/{@code tgtAbs}；
     * 缺 {@code direction} 列时按 OUT 处理。
     */
    private static LinkTables readLinks(Block block) {
        LinkTables tables = new LinkTables();
        if (block == null || block.header == null) {
            return tables;
        }
        for (String[] cells : block.rows) {
            long owner = firstPositive(cell(block.header, cells, "ownerAbs"),
                    cell(block.header, cells, "srcAbs"));
            if (owner <= 0) {
                continue;
            }
            long other = firstPositive(cell(block.header, cells, "otherAbs"),
                    cell(block.header, cells, "tgtAbs"));
            String direction = cell(block.header, cells, "direction");
            ExternalLink link = new ExternalLink(
                    cell(block.header, cells, "otherModule"),
                    other,
                    cell(block.header, cells, "relationType"));
            boolean inbound = "IN".equalsIgnoreCase(direction);
            Map<Long, List<ExternalLink>> target = inbound ? tables.in : tables.out;
            target.computeIfAbsent(owner, k -> new ArrayList<>()).add(link);
        }
        return tables;
    }

    /** 取第一个能解析为正数的列值（用于兼容多种列名） */
    private static long firstPositive(String... candidates) {
        for (String c : candidates) {
            long v = parseLong(c, 0L);
            if (v > 0) {
                return v;
            }
        }
        return 0L;
    }

    /** 读取 {@code major / minor / suffix / annotation / user / date} 形式的基线清单 */
    private static List<BaselineInfo> readBaselines(Block block) {
        List<BaselineInfo> result = new ArrayList<>();
        if (block == null || block.header == null) {
            return result;
        }
        for (String[] cells : block.rows) {
            result.add(new BaselineInfo(
                    cell(block.header, cells, "major"),
                    cell(block.header, cells, "minor"),
                    cell(block.header, cells, "suffix"),
                    cell(block.header, cells, "annotation"),
                    cell(block.header, cells, "user"),
                    cell(block.header, cells, "date")));
        }
        return result;
    }

    private static List<String> readViews(Block block) {
        List<String> result = new ArrayList<>();
        if (block == null || block.header == null) {
            return result;
        }
        for (String[] cells : block.rows) {
            String name = cell(block.header, cells, "name");
            if (name.isBlank() && cells.length > 0) {
                name = cells[0];
            }
            if (!name.isBlank()) {
                result.add(name);
            }
        }
        return result;
    }

    /**
     * 把对象表映射为资源列表，并解析层级、挂载属性与出链。
     *
     * <p>先收集范围内的绝对号集合，用于判定 {@code parentInScope}；再按行顺序处理，
     * 保证推导路径（栈式大纲重建）能得到正确结果。
     */
    private static List<ExternalResource> buildResources(Block objects,
            Map<Long, Map<String, String>> attributes, LinkTables links, String modulePath) {
        if (objects == null || objects.header == null) {
            return List.of();
        }
        String[] header = objects.header;
        boolean hasParentColumn = indexOf(header, COL_PARENT) >= 0;

        Set<Long> inScopeAbs = new HashSet<>();
        for (String[] cells : objects.rows) {
            long abs = parseLong(cell(header, cells, "abs"), 0L);
            if (abs > 0) {
                inScopeAbs.add(abs);
            }
        }

        List<ExternalResource> resources = new ArrayList<>(objects.rows.size());
        // 推导路径的大纲栈：保存 (level, abs)
        Deque<long[]> outline = new ArrayDeque<>();
        for (String[] cells : objects.rows) {
            long abs = parseLong(cell(header, cells, "abs"), 0L);
            int level = (int) parseLong(cell(header, cells, "level"), 0L);
            String externalId = cell(header, cells, "id");
            if (externalId.isEmpty()) {
                externalId = String.valueOf(abs);
            }

            Long parentAbs = null;
            boolean parentInScope;
            if (hasParentColumn) {
                // 路径 1：显式父号
                String raw = cell(header, cells, COL_PARENT).trim();
                long parsed = parseLong(raw, 0L);
                if (parsed > 0) {
                    parentAbs = parsed;
                }
                parentInScope = parentAbs == null || inScopeAbs.contains(parentAbs);
            } else {
                // 路径 2：由 level + 文档顺序重建大纲
                while (!outline.isEmpty() && outline.peek()[0] >= level) {
                    outline.pop();
                }
                if (level > 1 && !outline.isEmpty() && outline.peek()[0] == level - 1) {
                    parentAbs = outline.peek()[1];
                    parentInScope = true;
                } else if (level <= 1) {
                    parentInScope = true;
                } else {
                    // 层级跳变：中间层级的父对象不在导出范围内，不臆造父号
                    parentInScope = false;
                }
                outline.push(new long[] {level, abs});
            }

            resources.add(new ExternalResource(
                    modulePath,
                    externalId,
                    abs,
                    cell(header, cells, "heading"),
                    level,
                    parentAbs == null ? null : String.valueOf(parentAbs),
                    parentInScope,
                    cell(header, cells, "text"),
                    parseDoorsDate(cell(header, cells, "createdOn")),
                    // "Last Modified On" 依赖模块变更历史，未启用时 DOORS 会弹窗致批处理挂死
                    // → DXL 默认不导出该列；必须给 null（未知），不能给 0（会被当成 1970-01-01）
                    indexOf(header, COL_LAST_MODIFIED) >= 0
                            ? parseDoorsDate(cell(header, cells, COL_LAST_MODIFIED))
                            : null,
                    Boolean.parseBoolean(cell(header, cells, "deleted")),
                    Boolean.parseBoolean(cell(header, cells, COL_MODIFIED)),
                    attributes.getOrDefault(abs, Map.of()),
                    links.out.getOrDefault(abs, List.of()),
                    links.in.getOrDefault(abs, List.of())));
        }
        return resources;
    }

    /**
     * 取某行的某列值（表头无该列时返回空串）。
     *
     * <p><b>最后一列特殊处理</b>：DXL 直出的值可能自身包含 TAB（如 Object Text 含表格），
     * 会把一个单元格拆成多个。由于最后一列之后再无其他列，可安全地把剩余单元格用 TAB 拼回，
     * 避免取值被截断。（非末列无法这样处理，只能靠调用方把易含 TAB 的值排到最后一列。）
     */
    private static String cell(String[] header, String[] cells, String name) {
        int idx = indexOf(header, name);
        if (idx < 0 || idx >= cells.length) {
            return "";
        }
        if (idx == header.length - 1) {
            return String.join(TAB, java.util.Arrays.copyOfRange(cells, idx, cells.length));
        }
        return cells[idx];
    }

    private static int indexOf(String[] header, String name) {
        for (int i = 0; i < header.length; i++) {
            if (name.equals(header[i])) {
                return i;
            }
        }
        return -1;
    }

    /** 解析 DOORS 日期文本为 epoch 秒；无法解析时返回 0，避免单条脏数据导致整批导入失败 */
    private static long parseDoorsDate(String text) {
        if (text == null || text.isBlank()) {
            return 0L;
        }
        try {
            LocalDate date = LocalDate.parse(text.trim(), DOORS_DATE);
            return date.atStartOfDay(ZoneId.systemDefault()).toEpochSecond();
        } catch (DateTimeParseException e) {
            return 0L;
        }
    }

    private static long parseLong(String text, long fallback) {
        if (text == null || text.isBlank()) {
            return fallback;
        }
        try {
            return Long.parseLong(text.trim());
        } catch (NumberFormatException e) {
            return fallback;
        }
    }
}
