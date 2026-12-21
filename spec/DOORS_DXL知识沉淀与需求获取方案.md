# DOORS DXL 知识沉淀与需求获取方案

> 基于 IBM Rational DOORS 9.2 **DXL Reference Manual**（892 页）的系统学习沉淀 + 需求获取/同步方案设计。
> 与《外部工程数据集成设计.md》《外部工程数据集成_架构白皮书.md》互补：本文聚焦 **DXL 官方 API 能力、如何从 DOORS 取数据**。

---

## 一、DXL 手册核心知识沉淀

### 1.1 运行机制

| 机制           | 说明                                               | DXL 函数                         |
|----------------|----------------------------------------------------|----------------------------------|
| **Batch 模式** | 无 GUI 自动执行脚本（`doors.exe -b <script.dxl>`） | `batchMode()` / `isBatch()` 判断 |
| **交互模式**   | DXL Interaction 窗口（Tools > Edit DXL）           | —                                |
| **运行限制**   | 脚本超时保护，可关闭                               | `pragma runLim, 0`（0=不限）     |
| **栈大小**     | 可调                                               | `pragma stack, N`                |

> Batch 模式是官方支持（手册确认 `isBatch()` 函数），适合无人值守集成。

### 1.2 数据结构（层级树）

```
Database（数据库，专有二进制存储）
  ├── Project（项目）/ Folder（文件夹，可递归）
  │    ├── Formal Module（正式模块）    ← 存需求对象 [类型 "F"]
  │    ├── Link Module（链接模块）      ← 存链接集 Linksets [类型 "L"]
  │    └── Descriptive Module（描述模块）[类型 "D"]
  └── ...

Formal Module 内部：
  ├─ 对象层级树（Object Hierarchy）
  │    ├─ 标题对象（有子对象，容器）
  │    └─ 叶子对象（leaf = 需求）
  ├─ 属性定义（Attribute Definitions，Module 级）
  ├─ 视图（Views）
  ├─ 基线（Baselines）
  └─ 历史记录（History）
```

### 1.3 关键 API 速查（手册验证过的官方函数）

#### 模块操作

| 功能             | DXL                                   | 说明                                                                                  |
|------------------|---------------------------------------|---------------------------------------------------------------------------------------|
| 打开模块（只读） | `Module m = read(path, false, false)` | 第2参 false=不弹窗；**第3参 false=不加载标准视图**（loadStandardView，9.6 Ch13 核实） |
| 模块类型         | `type(m)`                             | "F"/"L"/"D"                                                                           |
| 遍历模块         | `for o in m do`                       | 常规遍历                                                                              |
| 遍历含软删除     | `for o in entire m do`                | **全部对象含已删**                                                                    |
| 遍历可见对象     | `for o in all m do`                   | 尊重显示集                                                                            |

#### 对象操作

| 功能       | DXL             | 说明                                   |
|------------|-----------------|----------------------------------------|
| 层级       | `level(o)`      | **顶层=1**                             |
| 全局标识   | `identifier(o)` | **模块前缀+绝对号** 组合（跨模块唯一） |
| 层级号     | `number(o)`     | 如 "2.1.1-0.1"                         |
| 父对象     | `parent(o)`     | 垂直导航                               |
| 叶子判断   | `leaf(o)`       | 无子对象 = 需求候选                    |
| 软删除判断 | `isDeleted(o)`  | 已软删                                 |
| 基线后修改 | `modified(o)`   | 自上次 baseline 被修改                 |

#### 对象系统属性（`o."属性名"` 直接访问）

| 属性                                            | 类型        | 说明                   |
|-------------------------------------------------|-------------|------------------------|
| `o."Absolute Number"`                           | int         | 模块内绝对号           |
| `o."Object Heading"`                            | string      | 标题                   |
| `o."Object Text"`                               | string      | 正文                   |
| `o."Created On"` / `o."Created By"`             | Date/string | 创建                   |
| `o."Last Modified On"` / `o."Last Modified By"` | Date/string | 修改（**用户不可改**） |

#### 属性访问

| 功能         | DXL                         | 说明                         |
|--------------|-----------------------------|------------------------------|
| 动态属性读取 | `o.(attrName)`              | **官方语法**（变量属性名）   |
| 遍历属性定义 | `for ad in m do`            | `ad.object` 过滤对象属性     |
| 属性名/类型  | `ad.name` / `ad.type`       |                              |
| 多值枚举     | `ad.multi`                  | 多选属性                     |
| 枚举值       | `at.strings[i]` / `at.size` | 下拉选项                     |
| 属性类型名   | `at.name`                   | Integer/Real/Boolean/Date... |

#### 链接（关联关系）

| 功能         | DXL                   | 说明                                                                       |
|--------------|-----------------------|----------------------------------------------------------------------------|
| 出链遍历     | `for l in o->"*" do`  | `"*"`=任意 Link Module                                                     |
| 入链遍历     | `for lr in o<-"*" do` |                                                                            |
| 目标模块     | `target(l)`           | ModName_ 或 Object                                                         |
| 目标绝对号   | `targetAbsNo(l)`      | int                                                                        |
| 源模块       | `source(lr)`          |                                                                            |
| 源绝对号     | `sourceAbsNo(lr)`     |                                                                            |
| 链接所在模块 | `module(l)`           | **仅 Link 支持**（9.6 书 400）；LinkRef 无此函数，入链 relationType 需另法 |

#### 软删除与历史

| 功能       | DXL             | 说明                          |
|------------|-----------------|-------------------------------|
| 软删除标记 | `softDelete(o)` |                               |
| 软删除恢复 | `undelete(o)`   |                               |
| 历史记录   | history record  | date/author/newValue/oldValue |

### 1.4 ⚠️ 版本兼容注意（9.2 vs 9.7）

| 项                         | 9.2 官方   | doors-client(9.7) 用法     | 结论                           |
|----------------------------|------------|----------------------------|--------------------------------|
| `probeAttr_`               | **不存在** | 用 `probeAttr_(o, name)`   | 非官方，用 `o.(attrName)` 替代 |
| `"Object Identifier"` 属性 | **不存在** | 用 `o."Object Identifier"` | 用 `identifier(o)` 替代        |
| `"Object Level"` 属性      | **不存在** | 用 `o."Object Level"`      | 用 `level(o)` 替代（顶层=1）   |

---

## 二、如何获取所有需求

### 2.1 识别需求（Module 里不止需求）

DOORS Module 包含：标题对象（容器）、需求（叶子）、表格等。识别策略：

| 策略           | DXL                                           | 可靠度                    |
|----------------|-----------------------------------------------|---------------------------|
| **① 叶子对象** | `if (!leaf(o)) continue`                      | ⭐⭐⭐ 通用               |
| ② 属性过滤     | `if (o."Requirement Type" != "REQ") continue` | ⭐⭐⭐⭐ 客户有类型属性时 |
| ③ 排除软删除   | `if (isDeleted(o)) continue`                  | 配合 ①                    |

> PoC 建议：先用 ①（leaf）跑通，再按客户模块实际结构加 ②。

### 2.2 完整获取流程（六步）

```
① 打开模块（只读）   read(path, false, false)   （第3参 false=不加载标准视图，9.6 已核实）
② 遍历全部对象       for o in entire m do   （含软删除）
③ 完整树输出         不再 leaf 过滤：全对象 + deleted 标记（V5 完整数据要求）
④ 提取字段           官方 API（identifier/level/unicodeString/o.(attrName)）
⑤ 流式分片写文件     Buffer+Stream+setempty，每 N 个对象切片
⑥ 写 metadata + manifest（原子就绪信号，最后写）
```

> **9.6 版本（M0 主脚本）：`eda/dxl/export_all.dxl`** —— 四数据（需求/关联/基线/视图）全量导出，取代旧
> `export.dxl`（仅需求、leaf 过滤、9.2 基准）。

### 2.3 可运行脚本

> **`eda/dxl/export.dxl`** — 旧版（9.2 基准，仅需求 leaf 导出）；已被 9.6 主脚本 `export_all.dxl` 取代，保留仅存档。

**占位符（触发脚本替换）：**

| 占位符              | 含义                       |
|---------------------|----------------------------|
| `%MODULE_PATH%`     | DOORS 模块绝对路径         |
| `%OUTPUT_DIR%`      | 输出目录                   |
| `%BATCH_ID%`        | 批次号（如 20260827_1400） |
| `%INCLUDE_DELETED%` | true/false                 |
| `%SOURCE_SYSTEM%`   | DOORS_CLASSIC              |
| `%CHUNK_SIZE%`      | 每分片对象数（如 5000）    |

**核心字段（官方 API）：**

```dxl
string externalId = identifier(o)          // 全局标识（模块前缀+绝对号）
string absNo      = o."Absolute Number"
string heading    = o."Object Heading"
string text       = o."Object Text"
int    lvl        = level(o)               // 顶层=1
string createdOn  = o."Created On"         // 增量比对用
string modOn      = o."Last Modified On"
string parentId   = identifier(parent(o))  // 层级
string val        = o.(attrName)           // 动态属性（官方语法）
```

### 2.4 分片产物结构（完整）

```
{OUTPUT_DIR}/
├── snapshot_{BATCH_ID}/
│   ├── metadata.json      ← recordCount + partCount（校验）
│   ├── part_0.json        ← 每片 CHUNK_SIZE 个需求
│   ├── part_1.json
│   └── ...
└── export_{BATCH_ID}.manifest   ← 完成信号（最后写，原子）
```

**单个需求对象 JSON：**

```json
{
  "externalId": "SYS-1024",
  "absoluteNumber": 1024,
  "heading": "1.1",
  "level": 1,
  "parentExternalId": "SYS-100",
  "text": "...",
  "createdOn": "...",
  "lastModifiedOn": "...",
  "deleted": false,
  "attributes": {
    "Status": "Approved"
  },
  "outLinks": [
    {
      "targetModule": "...",
      "targetAbsNo": 100,
      "relationType": "..."
    }
  ],
  "inLinks": []
}
```

### 2.5 大数据量手段

| 手段                             | 解决            |
|----------------------------------|-----------------|
| 流式写（Buffer+Stream+setempty） | 内存爆炸        |
| 分片（每 N 对象切文件）          | 单文件过大/传输 |
| 只读打开（read 第3参 true）      | 不锁库          |
| `entire` 遍历                    | 一次含软删除    |
| `pragma runLim, 0`               | 长任务不中断    |
| 批次超时（Java 侧）              | 进程卡死防护    |

### 2.6 Java/agent 侧配套流程

```java
// ① 预创建目录
Files.createDirectories(Paths.get(outputDir, "snapshot_"+batchId));

// ② 渲染占位符 → 写临时 dxl
String dxl = renderTemplate("export.dxl", params);
Path tmpDxl = writeTemp(dxl);

// ③ 调 doors.exe batch（占 1 license，设超时）
Process p = new ProcessBuilder(doorsExe, "-u", user, "-P", password,
        "-b", tmpDxl.toString()).start();
if(!p.

waitFor(60,TimeUnit.MINUTES)){p.

destroyForcibly(); throw timeout; }

// ④ stdout 含 "ERROR:" 则失败；含 "OK: exported N" 则成功
// ⑤ 按 0..partCount-1 顺序读分片（不依赖文件名排序）
// ⑥ 删除临时 dxl
```

### 2.7 待 PoC 验证点

| # | 点                                                      | 风险                     |
|---|---------------------------------------------------------|--------------------------|
| 1 | `string createdOn = o."Created On"` 的 Date→string 格式 | import 端解析需灵活      |
| 2 | `leaf(o)` 可能把表格 cell 当需求                        | 客户模块含表格时需加排除 |
| 3 | `o.(attrName)` 空值属性返回                             | 应为空串，实测确认       |
| 4 | `doors.exe -b` 的退出语义                       | ✅ **已实测（9.6）：跑完脚本后 doors.exe 不会自行退出**，窗口留存等待人工关闭 → 必须由运行器主动关闭（见下方"无人值守"） |
| 5 | 100 万对象一次导出耗时/license 占用                     | 评估频率                 |
| 6 | `load(m, view)` 在 batch 模式下可用性（无 GUI）          | VIEW 模式取数前提（失败则回退 MODULE 模式） |
| 7 | `for o in all(m)` 受 filter / level setting / descendants 的实际影响面 | 决定 VIEW 模式可见集口径 |
| 8 | 视图列 `attrName(c)` 对主文本列/DXL 计算列返回 null 的行为 | viewColumns.json 以 main/hasDxl 区分 |
| 9 | 无基线模块上 `modified(o)` 的返回值                      | 对象级基线状态语义       |
| 10 | `load(m, baseline, false)` 后再遍历对象的开销             | 决定是否支持逐基线导出 |

---

## 三、需求与别的对象的关联关系

### 3.1 两类关系（必须区分）

```
① 层级关系（Module 内部）：
   Formal Module
     ├─ 标题对象「1.0 概述」（有子）
     │    └─ 需求「1.1 登录」（leaf）      ← parent 指向标题对象
     └─ 需求「1.2 登出」（leaf）

② 链接关系（跨 Module，存 Link Module）：
   「系统需求」Module 中的需求 ──satisfies──▶ 「测试需求」Module 中的需求
   （源对象在正式模块，关系存在独立的 Link Module 里）
```

### 3.2 两种关系的 DXL 获取

| 关系             | DXL                                                 | 映射到我们模型                                            |
|------------------|-----------------------------------------------------|-----------------------------------------------------------|
| **层级（父子）** | `parent(o)` → 父对象 `identifier(parent(o))`        | `ExternalResource.parentExternalId`                       |
| **出链**         | `for l in o->"*"` → `target(l)`+`targetAbsNo(l)`    | `ExternalRelation`（source=当前, target=目标模块+绝对号） |
| **入链**         | `for lr in o<-"*"` → `source(lr)`+`sourceAbsNo(lr)` | `ExternalRelation`（反向）                                |
| **属性**         | `o.(attrName)` + `for ad in m`                      | `ExternalResource.attributes`                             |

### 3.3 链接 ID 的唯一性注意

- `targetAbsNo(l)` 是 **模块内**绝对号，跨模块会重复
- 必须用 `target模块 + targetAbsNo` **组合**唯一标识目标（或 import 时解析成全局 `identifier`）
- DOORS 链接不直接给你目标的全局 identifier——要拿需打开目标模块（重），所以 **先存 `模块+绝对号`，import 时建映射解析**

### 3.4 链接的完整画像（导出示例）

```json
{
  "externalId": "SYS-1024",
  "outLinks": [
    {
      "targetModule": "/项目/测试需求",
      "targetAbsNo": 100,
      "relationType": "需求追溯"
    },
    {
      "targetModule": "/项目/系统需求",
      "targetAbsNo": 200,
      "relationType": "需求追溯"
    }
  ]
}
```

---

## 四、同步方式

### 4.1 残酷事实：DOORS 无原生增量 API

必须二选一： **全量拉取 + 本地比对** 或 **基线对比**。

### 4.2 全量同步（首次/重建）

```
Sync 触发 → batch 全量导出（流式分片）→ 分片 Import AirEdge
```

### 4.3 增量同步（三个选项）

| 选项                   | 做法                                               | 适用           | 评价                        |
|------------------------|----------------------------------------------------|----------------|-----------------------------|
| **A. 全量+时间戳比对** | 全量导出（带 createdOn/lastModifiedOn）→ 本地 diff | 默认定期       | ⭐⭐⭐⭐ 最稳，不依赖 DOORS |
| **B. 基线 Diff**       | 对比两个 DOORS baseline 差异                       | 客户按基线更新 | ⭐⭐⭐⭐ 增量小，最省       |
| **C. History 查询**    | 遍历对象历史过滤 date>水位                         | 需实时         | ⭐⭐ 性能风险，不首版       |

### 4.4 增量 diff 规则（选项 A）

```
比对 checkpoint.lastSyncTime：
   createdOn      > 水位 → 新增
   lastModifiedOn > 水位 → 修改
   isDeleted=true        → 删除（entire 遍历带出）
```

### 4.5 推荐组合

| 场景                | 策略                                  |
|---------------------|---------------------------------------|
| 首次                | 全量                                  |
| 定期（A Part 同步） | 全量 + 时间戳 diff（低频：每天/半天） |
| 按基线更新          | 基线 Diff（增量小）                   |

**决策树：**

```
同步触发（Sync 主动）
   ├─ 首次 → 全量导出（分片）→ 全量 Import
   ├─ 按基线 → DXL 基线 Diff → 增量 Import
   └─ 定期 → 全量导出（带时间戳）→ 本地 diff → 增量 Import
```

### 4.6 checkpoint 记什么

| 字段           | 用途                                           |
|----------------|------------------------------------------------|
| `lastBatchId`  | 批次号，不重不漏                               |
| `lastSyncTime` | 时间戳 diff 基准                               |
| `lastBaseline` | 基线 diff 基准                                 |
| 水位推进       | **全部 Import 成功才推进**（失败重试不重不丢） |

---

## 五、落位架构

```
ExtractionContract（DataSourceConnector）
   ├─ startExtraction(Full)          → 分片全量
   ├─ startExtraction(BaselineDiff)  → 基线增量
   └─ startExtraction(Delta)         → 全量+时间戳

Snapshot 存储：snapshot/{part_*.json, metadata.json, checksum}
```

---

## 附：9.6 主脚本 review 记录（对照 9.6 手册逐项核实）

> ⚠️ **历史记录说明**：本节以下内容成文于脚本演进过程中，提到的 `export_view.dxl` / `export_all.dxl` / `export.dxl`
> 均已删除。**当前唯一主脚本是 `dxl/export_snapshot.dxl`**（v7，Module 范围 + 对象/属性/层级/链接/基线/视图清单）。
> 保留下方逐项核对结论，是因为其中关于 **DXL API 能力边界**的判断（哪些构造可用/不可用）至今有效。
> 下表 #1–13 为 export_all.dxl 时期核对；#14–18 为 export_view.dxl 新增能力核对。

| #  | 事项                               | 结论（9.6 手册页码）                                                                                                                    |
|----|------------------------------------|-----------------------------------------------------------------------------------------------------------------------------------------|
| 1  | `read(path,false,true)` 旧误解     | 第3参 = loadStandardView（**非只读开关**）；read 本身即只读（书 292）                                                                   |
| 2  | `Buffer += int`                    | **非法**：Buffer `+=` 仅接受 string/char/Buffer（书 169）；int 须 `""` 后缀转 string                                                    |
| 3  | `name(Module)` / `module(LinkRef)` | **不存在**；Module→ModName_ 用 `module(Module)`；LinkRef 无 module 句柄（书 400/414）                                                   |
| 4  | 版本化链接                         | 出链到基线的链接须 `for l in all (o) -> "*"`（书 407 Versioned links）                                                                  |
| 5  | 软删除/基线入链                    | `for lr in each (o) <- "*"` 才含基线/软删来源（书 405）                                                                                 |
| 6  | `entire` 语义                      | 无视显示集与过滤、含软删对象（书 366）——软删除正确采集                                                                                  |
| 7  | 视图名枚举                         | `for v in views(m)`（书 662）；列 `for c in m` + `attrName/title(c)`（书 685）                                                          |
| 8  | 基线元数据                         | `for b in m` + major/minor/suffix/annotation/user/dateOf（书 300）；annotation 等须在 for-baseline-in-module 循环内                     |
| 9  | Date 越界                          | `intOf(Date)` epoch 秒；<1970/>2037 返回 -1（书 141）                                                                                   |
| 10 | 富文本                             | `unicodeString(attrRef)` 转纯文本（书 425），heading/text 用其读取                                                                      |
| 11 | 对象属性名遍历                     | `for an in m`（对象属性）/ `for an in attributes(m)`（模块属性）（书 424）                                                              |
| 12 | attrRef 传参                       | **attrRef 不能直接作 string 形参/变量**：手册仅定义 bool/int/real 赋值 + 空串串联转 string（书 420）；统一用 `attrRef ""` 强制转 string |
| 13 | 未赋值属性读取                     | Date 型属性无值时 Date 赋值行为跨版本不稳 → export_all 一律字符串化，不按类型分支读取                                                   |
| 14 | `for o in all(m)` 语义             | **尊重当前显示集**（filter/level/descendants）；`isVisible(o)` 报告对象是否在显示集（书 365 / 378）——VIEW 模式取数基础                              |
| 15 | 视图加载                           | `View view([Item,] string)`（书 654）+ `bool load([Module,] View)`（书 656）；`for s in views(m)`（书 661）、`currentView(m)`（书 653）              |
| 16 | 视图列                             | `for c in m` 遍历**当前视图**的列（书 684）；`attrName(c)` 主文本列/DXL 列返回 null（书 677）、`title(c)`（书 683）、`main(c)`（书 681）、`dxl(c)`（书 678） |
| 17 | 对象级基线状态                     | `bool modified(Object o)` = 自模块最近基线以来是否被修改（书 378）→ part 内 modified 字段；不保存每基线完整对象快照                                    |
| 18 | 同步范围口径                       | 范围 = Module[+View]；核心 = Object + `Attribute`/`Hierarchy`/`Link`/`Baseline` + View Metadata；不含 Project / Baseline Set（待客户确认）           |
| 19 | `view()` 有副作用                    | 名字不存在时**新建视图**并返回非 null（书 654）→ export_view.dxl 先 `for vn in views(m)` 校验存在性再 view()，否则静默导出错误范围 |
| 20 | 成功标记约定                         | Java 侧判定 `out.contains("OK: exported")`（源自旧 export.dxl）→ export_view/export_all 末尾 print 统一以 `OK: exported` 开头（此前为 `OK: objects=`，会导致全部误判 FAILED） |
| 21 | `Stream x = null`                    | DXL 句柄不预赋 null → `Stream linksStream`（与既有 `Stream partOut` 风格一致） |
| 22 | `dxl(c)` 对非 DXL 列                 | 可能返回 null 或空串 → viewColumns.hasDxl 判定用 `null d \|\| d == ""` |
| 23 | diff 归并漏元素（P0）                | `Peekable.hasNext()` 只查 delegate 未查已缓冲 head → 一侧末元素被 peek 后另一侧被消费即提前退出。fuzz 3000 组随机用例 **768 组（25.6%）结果错误**；修复为 `head != null \|\| delegate.hasNext()` 后 0 组错误 |
| 24 | 软删状态不可检测                     | ContentHasher 排除 `deleted` → includeDeleted=true 时软删/恢复无变更产生（对象仍在快照中，不会以“消失”体现）→ 纳入哈希 |
| 25 | 链接顺序抖动                         | outLinks/inLinks 按 DXL 输出原顺序拼接 → linkset 顺序变化引发无意义 UPDATE → 改为按（模块, 绝对号, 关系类型）排序后拼接 |
| 26 | ingest 幂等性                        | `copyDir` 无 `REPLACE_EXISTING` → 目标已存在即抛 FileAlreadyExistsException → 补 `StandardCopyOption.REPLACE_EXISTING` |
| 27 | JUnit 5 测试未被执行                 | 未声明 surefire 插件版本 → Maven 绑定 2.12.4（不识别 JUnit Platform，`Tests run: 0`）→ 声明 `maven-surefire-plugin 3.2.5` + 显式 `junit-platform-launcher`（否则 provider 自带旧 1.9.3） |
| 28 | 核心算法无回归保护                   | `src/test` 缺失 → 补 22 用例（diff 归并 fuzz / 哈希敏感–免疫字段 / scopeKey 往返）；变异验证：回滚 P0 修复后 2 用例立即失败 |

## 附：DXL 手册定位参考

| 主题                                | 手册页码                |
|-------------------------------------|-------------------------|
| Batch 模式                          | 39（batchMode/isBatch） |
| 遍历循环（all/entire/document/top） | 336-337                 |
| 对象导航（parent/first/last）       | 341-343                 |
| 对象信息（level/identifier/number） | 349-350                 |
| 对象状态（leaf/isDeleted/modified） | 348-349                 |
| 系统属性                            | 387/396                 |
| 动态属性访问 `(Object o).(string)`  | 385                     |
| 属性定义/类型                       | 371-398                 |
| 链接（target/source/targetAbsNo）   | 370-371                 |
| 链接模块/Linksets                   | 357-360                 |
| 历史记录                            | 298                     |
| RIF（9.2 的 ReqIF 名称）            | 61-82                   |

## 无人值守执行 DXL（9.6 实测结论）

### 问题

`doors.exe -b script.dxl` **跑完后不会自行退出**。实测：

```
[FOUND] artifact after 1 polls (~2s)     ← 脚本 2 秒内就跑完、产物已落盘
doors.exe STILL RUNNING                  ← 但进程仍在，窗口等人关闭
```

后果：任何无人值守/定时任务都会**永久挂住**，必须有人点一下窗口。

### 排除掉的三个方案（都做过真机对照实测）

| 方案 | 实测结论 |
|------|---------|
| 脚本末尾 `close(m)` 关闭模块 | ❌ **无效**。带/不带 `close(m)` 两份对照脚本跑完都残留 |
| 检测模态对话框（`#32770`）后关闭 | ❌ **无效**。DOORS 编译出错时**不弹对话框**；枚举该进程全部顶层窗口，唯一可见的是 `ConsoleWindowClass`（控制台） |
| 硬超时兜底 | ⚠️ 能用但太慢。编译失败的脚本**永远不会有产物**，若超时设 600s，5 个失败探针就要白等 50 分钟 |

> 附带发现：`count(m)` **不是合法 DXL**（脚本会整体编译失败、毫无产物）。统计对象数必须用
> `int n = 0` + `for o in m do { n++ }` 迭代。这个坑正是"无产物"的典型成因。

### 最终方案（`dxl/run_dxl.ps1` + `dxl/run.bat`）

1. **分离启动** `doors.exe`，拿它自己的 PID（`Start-Process -PassThru`）；
2. **轮询完成信号** —— 脚本**最后**才写的那个产物。因此 `export_snapshot.dxl` 把
   `metadata.json` 挪到最后写（早期版本先写 metadata，会让"产物已存在"被误判为已结束）；
3. **产物永远不出现时**，用 **CPU 空闲**判定：宽限 20s 之后若连续 10s CPU 时间不增长，
   即认为"已跑完或在等待"→ 收尾（约 30s 收敛，而不是干等硬超时）；
4. 关闭**我们启动的那一个进程**：先 `CloseMainWindow()`（等同点右上角 X），15s 未退再 `Kill()`。
   **绝不按映像名批量杀**，否则误杀他人 DOORS 会话。

### 效果

| 指标 | 结果 |
|------|------|
| 24 个探针总耗时 | **3 分 48 秒**（其中 5 个失败探针各约 31s，其余各约 1s） |
| 自动关闭成功率 | **24 / 24** |
| 残留 doors.exe | **无** |
| 需要人工按回车 | **0 次** |

> 超长导出（大模块）应调大 `-IdleGraceSeconds`（如 600），避免把正在等数据库 I/O 的
> 进程误判为空闲。
