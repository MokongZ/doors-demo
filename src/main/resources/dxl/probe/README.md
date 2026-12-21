# DXL 能力探针（诊断阶梯）

每个 `.dxl` **只验证一个构造**，用 `run_probes.bat` 批量跑。

## 为什么必须"一文件一构造"

1. **DXL 先整体编译再执行** —— 一处语法错误 → 整份脚本什么都不做（不产生任何文件）。
2. **编译错误只弹在 DOORS GUI 窗口**，`doors.exe -b` 的 stdout/stderr 是空的，cmd 里看不到。

因此"一份大脚本里放多个待验证构造"会让失败完全无法定位。
拆成独立文件后，无输出 = 单个构造不合法，结论明确。

> **踩过的坑**：早期把多个语句挤在一行（DXL 要求**每个语句单独占一行**），
> 导致 7 个探针全灭，并据此得出"属性值不能赋给变量""入链不可用"等**错误结论**，
> 实际上那些能力都是可用的。探针本身写错比探针发现的问题更常见。

## 判据

| 现象 | 含义 |
|------|------|
| 无 `<name>.txt` | **编译失败**（语法/名称不合法） |
| `<name>.txt` 存在但为空 | 运行时崩溃（`write()` 有缓冲，仅 `close(out)` 落盘） |
| 有内容 | 成功 |

## 用法

```cmd
cd /d C:\eda\dxl
curl -s -O http://<mac>:8090/dxl/probe/run_probes.bat
run_probes.bat
```

`run_probes.bat` 依赖上一级的 `run.bat`（凭据与 doors.exe 路径在那里配）。

## 已验证结论（DOORS 9.6）

`p01` ~ `p11` 全部通过；`p90` ~ `p92` 是**已知不可用**的项，保留以便
换模块/升级版本时复测。

| 文件 | 验证内容 | 结果 |
|------|---------|------|
| p01 | 写文件 + close | ✅ |
| p02 | `read` + `entire(m)` + 遍历 + `identifier` / `level` | ✅ |
| p03 | `if` / `else` | ✅（`else` 另起一行） |
| p04 | `parent(o)` + `identifier(parent(o))` | ✅ |
| p05 | `for s in m` / `for s in o`（属性名清单） | ✅ 模块 26 / 对象 9 |
| p06 | `string v = o.s`（动态属性取值） | ✅ **关键能力** |
| p07 | `modified(o)` | ✅ |
| p08 | `o->"*"` + `targetAbsNo`（出链） | ✅ |
| p09 | `o <- "*"` + `sourceAbsNo`（入链） | ✅ |
| p10 | `views(m)` | ✅ |
| p11 | `m` / `entire(m)` / `all(m)` 范围对比 | ✅ |
| p90 | `for b in m`（基线迭代） | ✅ 可迭代，但取不到名字 |
| p91 | `string s = b`（基线名） | ❌ |
| p92 | `View v` + `for v in m`（视图列） | ❌ |

## 尚未解决

- **视图列**：`views(m)` 只给出视图名字符串；`view(m, name)` / `currentView(m)` /
  `View v` 迭代均编译失败 → **取不到列定义**（现场库里有 4 个视图的模块可做测试数据）。
- **字符串函数**：`length()` 等未找到可用形式，因此 DXL 侧无法做转义
  （TSV 契约靠"自由文本排末尾"来兜底，见主 README）。

## 已解决（曾以为不可用）

- **基线元数据**：`major(b)` / `minor(b)` / `suffix(b)` / `annotation(b)` / `user(b)` /
  `dateOf(b)` —— 关键是要用**函数形式**，`b.major` / `b.name` / `name(b)` 都不可用。
- **动态属性取值**：`string v = o.s`（不能写 `out << o.s`）。
- **入链**：`o <- "*"` + `sourceAbsNo(l)`。
- **`Last Modified On/By`**：可直接读取，不会弹窗。
- **`attrName` 是 DXL 保留字**：用作变量名会编译失败。

发现新构造时，按其写法新增一个探针文件加入本目录。
