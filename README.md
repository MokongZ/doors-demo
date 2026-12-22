# DOORS 9.6 对接 Demo（doors-demo）

一个独立可运行的 Spring Boot 工程，用于演示和验证 **IBM Rational DOORS Classic 9.6** 的工程数据抽取、快照解析、变更比对（Diff）、持久化落库以及数据可视化查询。

> **开箱即用**：默认使用内嵌 **H2（PostgreSQL 兼容模式）**，克隆后直接 `mvn spring-boot:run` 即可启动，无需预先安装数据库；现场 PoC 或生产验证可通过环境变量一键切换至 PostgreSQL。

---

## 一、这个项目的作用是什么？

在航空航天、汽车电子、轨交等复杂装备研发中，大量系统需求长期沉淀在 **IBM Rational DOORS Classic 9.6**（老旧桌面客户端/闭源专有库）中。外部研发平台、知识库或数据中台想要接入 DOORS 数据，往往面临三大痛点：

1. **没有通用数据库直连**：DOORS 9.6 底层是专有文件库，外部系统无法直连 SQL 取数。
2. **脚本与编码坑极多**：DXL 9.6 语法受限（无字符串转义函数、不支持构造复杂 JSON、强依赖 Windows 系统 ANSI/GBK 编码）、批处理模式 `doors.exe -b` 跑完不会自动退出、Link 模块混入遍历会直接中断脚本。
3. **无原生增量接口**：无法直接问 DOORS「上次同步后改了哪几条」，只能全量拉取后再自行比对变更。

**本 Demo 的核心作用**就是把这套对接链路跑通并沉淀为可直接复用的参考实现与现场验证工具（PoC）：

- **现场连通性与取数验证**：打包成自包含的 `eda-poc.zip`，拷到客户 DOORS 机器上几分钟即可跑出整库数据，证明「数据拿得到、拿得全」。
- **完整抽取 1 类核心实体 + 5 类配套数据**：需求对象（`Object`）及其自定义属性（`Attribute`）、父子层级（`Hierarchy`）、出/入链接（`Link`）、基线清单（`Baseline`）、视图清单（`View`）。
- **内置不可变快照 + 变更检测（Snapshot Diff）**：每次抽取落盘为内容寻址的不可变快照，并与上次成功快照按 `(modulePath, absoluteNumber)` 归并比对，自动识别 `CREATE / UPDATE / DELETE`。
- **内置 Web 查看页与 REST API**：启动后访问 `http://localhost:8090` 即可按快照、模块、关键字、软删/修改标记浏览抽取出来的 DOORS 数据，便于非技术人员直观验收。

---

## 二、通过什么方式对接 DOORS？

本项目完整实现了 **三种对接方式**，覆盖「同机直连」「跨机 PoC」「标准 OSLC 协议」三种常见现场拓扑。**无论走哪种方式，最终都归一为同一份快照目录契约**，下游解析、Diff、落库与页面查询完全复用同一套代码。

### 方式对比

| 对接方式 | 底层协议 / 工具 | 部署要求 | 适用场景 |
|---------|----------------|---------|---------|
| **1. 本机 DXL 批处理直连**（主力） | 拉起本机 `doors.exe -b` 执行 `.dxl` | 服务必须与 DOORS 9.6 客户端**同机（Windows）** | 正式单机部署、无 DWA 环境（绝大多数现场） |
| **2. 跨机 DXL 导出 + Zip 投递** | Windows 端跑 DXL → 打包 zip → `POST /api/drop` | DOORS 客户端在 Windows，本服务可跑在任意 Linux/macOS/Windows | 服务无法装到 DOORS 机器上的双机联调 / 现场 PoC |
| **3. OSLC / DWA HTTP 对接** | HTTP + OSLC RM + RDF/XML | 跨机可用，但 DOORS 侧必须已部署 **DWA（DOORS Web Access）** | 已建设 DWA 服务的标准化内网环境 |

---

### 方式 1：本机 DXL 批处理直连（`DoorsDxlConnector`）

- **对接原理**：
  1. 服务启动时，`DxlScriptInstaller` 自动将打进 jar 包的 `.dxl` 模板和执行脚本提取到工作目录（`work/dxl/`），并由代码显式以 **GBK + CRLF** 渲染本机输出路径（避免人工用记事本编辑破坏编码）。
  2. 触发抽取时，`DoorsDxlConnector` 调用 `run_dxl.ps1` / `run.bat` 启动本机 `doors.exe -b` 执行 DXL 脚本。
  3. 整库导出先运行 `enumerate_scope.dxl` 递归扫描项目树（自动区分 `Formal` 模块与 `Link` 模块，避免遍历 Link 模块导致脚本崩溃），再由 `gen_export_scope.ps1` 按稳定顺序生成 `export_generated.dxl` 逐模块导出。
  4. 每个模块输出一个 `part_{n}.txt`（GBK 编码、按 `#section` 分区的 TSV 格式），全部完成后写入 `metadata.json` 作为就绪信号。
  5. `run_dxl.ps1` 通过**产物活跃度 + CPU 静止判据**判定导出完成，并主动结束自己拉起的 `doors.exe` PID（解决 DOORS 9.6 `-b` 模式不会自行退出的问题）。
- **为什么产物用 TSV 而不是 JSON**：DOORS 9.6 的 DXL 无法把动态属性值赋给字符串变量，也没有字符串转义函数，无法安全拼装 JSON；采用「TSV + 自由文本放每行最后一列 + 续行合并」的契约，由 `DxlTsvParser` 无损还原。

---

### 方式 2：跨机 DXL 导出 + Zip 投递（`LocalDropConnector` + `/api/drop`）

当本服务部署在 Linux / macOS 服务器、而 DOORS 9.6 客户端只能在 Windows 机器上运行时使用：

```text
[Windows DOORS 机器]                                   [本服务 Linux/macOS/Windows]
  1. 执行 DXL 脚本导出 snapshot_xxx/
  2. 打包为 snapshot_xxx.zip
  3. curl -F "file=@snapshot_xxx.zip" ───────────────▶ POST /api/drop（含 zip-slip 防护）
                                                         ├─ 解压到 drop/ 目录
                                                         ├─ 按 metadata.module 严格校验范围
                                                         └─ 自动触发摄入 → 解析 → Diff → 落库
```

- **可选反向轮询（`AgentChannel` + `agent.ps1`）**：如果还想从服务端远程定时/手动触发 Windows 端导出，可在 Windows 端运行 `agent.ps1` 轮询 `/api/agent/*` 拉取任务并自动回推 zip（该通道属于联调期能力，默认可通过 `eda.debug-endpoints.enabled=false` 关闭）。

---

### 方式 3：OSLC / DWA HTTP 对接（`DoorsOslcConnector`）

如果现场已部署 IBM DOORS Web Access（DWA），可不依赖本地 `doors.exe`，直接跨机通过 HTTP 拉取：

- **对接原理**：
  1. 配置 `eda.doors.enabled=true`、`eda.doors.accessMode=OSLC` 及 `eda.doors.oslc.baseUrl`。
  2. `OslcDiscovery` 访问 DWA 的 `rootservices` 自动发现 ServiceProvider 和 `queryBase`。
  3. `OslcClient` 分页请求并由 `RdfXml` 解析 RDF/XML 响应，`OslcResourceMapper` 映射为标准资源后写出快照。
- **无 DWA 本地仿真**：项目内置了 [scripts/fake_dwa.py](scripts/fake_dwa.py)，可在本地模拟 DWA OSLC 端点进行联调，并提供 `/api/doors/oslc/probe` 探针接口查看真实属性名。

---

## 三、抽取的数据范围与已知限制

| 类别 | 落库表 | 内容说明 |
|------|--------|---------|
| **Object（核心）** | `external_object` | 绝对号 `abs`、层级 `level`、软删 `deleted`、基线后修改 `modified`、创建时间/创建人、标题 `heading`、正文 `text` |
| **Attribute** | `external_object.attributes_json` | 对象全部自定义属性（动态属性名 + 取值） |
| **Hierarchy** | `external_object.parent_external_id` | 父对象绝对号及视图范围标记 `parent_in_scope` |
| **Link** | `external_link` | 出链（`OUT`）与入链（`IN`），含对方模块路径、对方绝对号、链接模块与关系类型 |
| **Baseline** | `external_baseline` | 模块基线清单（`major.minor.suffix`、说明、创建人、日期） |
| **View** | `external_view` | 模块视图名称清单 |

> **已知限制（经 24 项 DXL 探针实机验证确认）**：
> - DOORS 9.6 的 DXL 只能拿到**视图名称**（`for s in views(m)`），无法读取视图列定义。
> - DXL 读取 `Last Modified On` 在未启用历史记录的模块上会弹出模态框导致批处理挂死，因此默认不导出该列（落库为 `null`）。
> - `Project` 与 `Baseline Set` 暂未纳入同步范围。

---

## 四、快速开始

### 前置条件
- Java 17+
- Maven 3.8+
- *(可选)* Windows 机器上的 IBM Rational DOORS 9.6 客户端（仅真实导出时需要）

### 1. 本机零配置启动（默认内嵌 H2）

```bash
mvn spring-boot:run
```

启动后浏览器打开 **[http://localhost:8090](http://localhost:8090)** 即可进入内置 DOORS 数据查看页面。

### 2. 切换 PostgreSQL 运行

```bash
EDA_DB_URL="jdbc:postgresql://127.0.0.1:5432/doors_demo" \
EDA_DB_DRIVER=org.postgresql.Driver \
EDA_DB_USER=postgres \
EDA_DB_PASSWORD=your_password \
  mvn spring-boot:run
```

首次启动会自动执行 `src/main/resources/db/schema.sql`（幂等建表）。

### 3. 运行自包含测试（无需 DOORS、无需外部数据库）

```bash
mvn test
```

内置 **197 个自动化测试**（运行在 H2 PostgreSQL 兼容模式上，包含从 DOORS 9.6 实机导出后原样检入的产物夹具 `src/test/resources/fixtures/doors/`，以及 Windows 脚本编码契约校验）。

如需在真实 PostgreSQL 上复跑同一套测试：

```bash
EDA_TEST_DB_URL="jdbc:postgresql://127.0.0.1:5432/doors_demo_test" \
EDA_TEST_DB_DRIVER=org.postgresql.Driver \
EDA_TEST_DB_USER=postgres \
EDA_TEST_DB_PASSWORD=your_password \
  mvn test
```

### 4. 打包现场验证部署包（PoC）

```bash
mvn package
# 产出 target/doors-demo-0.1.0-SNAPSHOT.jar 与 target/eda-poc.zip
```

`target/eda-poc.zip` 包含可执行 fat jar、配置模板以及 Windows / Linux 启动、导出、报表与前置检查脚本，解压后按包内 `README.txt` 操作即可。

---

## 五、常用 REST 接口

| 方法 | 路径 | 说明 |
|------|------|------|
| `POST` | `/api/drop` | 上传快照 `.zip`（含 zip-slip 防护，上传后自动触发解析与入库） |
| `POST` | `/api/extractions` | 手动提交一次提取任务（异步返回 `runId`） |
| `GET` | `/api/extractions/{id}` | 查询提取状态与 Diff 统计（`created / updated / deleted`） |
| `POST` | `/api/extractions/{id}/replay` | 失败重放（已有快照时跳过 DOORS，直接从快照续跑） |
| `GET` | `/api/doors/snapshots` | 查询已落库的快照清单 |
| `GET` | `/api/doors/objects` | 对象分页检索（支持 `snapshotId / module / keyword / deleted / modified`） |
| `GET` | `/api/doors/objects/by-abs` | 按稳定键定位对象（`snapshotId` + `module` + `absNo`） |
| `GET` | `/api/doors/modules` · `/baselines` · `/views` · `/stats` | 查询模块清单、基线、视图及统计汇总 |
| `POST` | `/api/acquisitions` | 手动触发采集（支持 `LOCAL` / `AGENT`） |

---

## 六、项目目录结构

```text
├── src/main/java/com/eda/            # Spring Boot 服务、DXL/OSLC/Drop 连接器、TSV 解析、Diff、REST API
├── src/main/resources/dxl/           # DXL 导出模板、PowerShell/bat 无人值守执行器、24 项 DXL 能力探针
├── src/main/resources/static/        # 内置 DOORS 数据查看前端页（index.html）
├── src/main/resources/db/schema.sql  # 9 张表幂等建表脚本（兼容 PG 15 与 H2）
├── src/test/resources/fixtures/doors/# DOORS 9.6 真机导出产物夹具
├── deploy/poc/                       # Windows & Linux 现场验证启动脚本与配置模板
├── samples/                          # 合成快照样例（可直接用于本地测试）
├── scripts/                          # fake_dwa.py（OSLC 本地模拟）与 Windows 资产编码检查脚本
└── spec/                             # DOORS 数据模型与 DXL 工程实践知识沉淀
```
