# macOS 常驻部署（launchd）

把 eda 以 launchd **LaunchAgent** 方式常驻运行（开机自启、进程挂掉自动拉起）。

> **当前位置**：本目录下的 plist 是**从 `~/Library/LaunchAgents/` 撤下来的备份** ——
> 这台 Mac 上已卸载，不会自启。需要常驻时按下面装回去。

## 为什么用 LaunchAgent 而不是 `launchctl submit` / 后台 `&`

- `nohup java -jar ... &`：**终端一关就死**，且没有"挂掉自动回来"，跑不了无人值守。
- `launchctl submit`：一次性提交，重启后消失，配置也不能版本化。
- **LaunchAgent plist**：配置即文件（可检入仓库、可 diff、可回滚），`RunAtLoad` + `KeepAlive`
  天然满足"开机就起 + 挂了就回来"。

## 安装 / 停止 / 重启

```bash
cd <repo>/eda      # 目录请按本机实际路径调整

# 安装（首次或恢复）
cp deploy/macos/com.eda.service.plist ~/Library/LaunchAgents/
launchctl bootstrap gui/$(id -u) ~/Library/LaunchAgents/com.eda.service.plist

# 停止（临时：到下次登录前不再启动）
launchctl bootout gui/$(id -u)/com.eda.service

# 彻底不再自启
launchctl bootout gui/$(id -u)/com.eda.service
rm ~/Library/LaunchAgents/com.eda.service.plist

# 重启（改代码后重新打包再用它拉起）
launchctl kickstart -k gui/$(id -u)/com.eda.service

# 查看状态 / 端口
launchctl list | grep eda
lsof -nP -iTCP:8090 -sTCP:LISTEN
tail -f /tmp/eda-service.log
```

## ⚠️ 两个反直觉的坑

### 1. `RunAtLoad` + `KeepAlive` 一起用，**"退出"是无效操作**

`KeepAlive=true` 意味着进程一退出，launchd 立刻再拉一个。真机上的实际表现：在活动监视器里
连续"强制退出" 4 次，日志里就留下 4 条启动记录，进程始终在跑；`launchctl list` 里
`LastExitStatus = 9`（SIGKILL）、且**日志里一条优雅关闭记录都没有** —— 这正是"被外力强杀"的特征。

**要真正停掉必须 `launchctl bootout`（从 launchd 卸载），不是 kill。**
`KeepAlive` 本身是为了无人值守（进程意外挂掉要能自己回来），保留它是刻意的。

### 2. `KeepAlive` 会在 jar 不存在时 **crash-loop**

plist 跑的是 `target/` 里的 jar。执行 `mvn clean` 会把 jar 删掉 → launchd 每 10 秒重试一次 →
`/tmp/eda-service.log` 被 `Unable to access jarfile` 刷满。

**规则：`mvn clean` 之后必须重新 `mvn -o -q package -DskipTests`，否则服务起不来。**

## ⚠️ 与跨机形态绑定的安全说明

plist 里**没有**设置 `server.address`，所以服务监听在 `*:8090`（所有网卡，含局域网）。这是跨机形态的
**硬要求** —— Windows 侧的 `agent.ps1` 与 `sync_scripts.ps1` 需要反向访问 Mac 的 8090。

但它同时意味着：**同网段任何人都能通过本服务在 DOORS 机器上执行任意命令**（`/api/agent/**` 按设计如此）。

| 想法 | 能不能做 |
|------|----------|
| 绑到 `127.0.0.1` | ❌ 一绑就断整条跨机链路 |
| 只关 `eda.debug-endpoints.enabled` | ❌ `/api/agent/**` 与 `/dxl/**` 都在里面，关掉跨机形态即废 |
| **不用时卸载** | ✅ 就是本文档的用法 |
| **切到同机形态后整包删掉调试端点** | ✅ 见 `docs/architecture-and-modules.md` §12 |

**这个敞口是跨机形态自带的，而跨机形态本身是临时手段** —— 所以正解不是"加一层鉴权"，
而是**让服务只在该在的时候运行**，或推进到同机形态后整包删除调试端点。

## 相关

- 应用配置与触发方式：`README.md`「无人值守」章节
- 调试端点的删除路径：`docs/architecture-and-modules.md` §12
- 观察日志：`/tmp/eda-service.log`（`launchctl` 的 stdout/stderr 都指向它）
