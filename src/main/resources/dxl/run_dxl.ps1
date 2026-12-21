# ============================================================================
# run_dxl.ps1 - 无人值守执行 DXL 脚本 (v2)
# ----------------------------------------------------------------------------
# 背景（9.6 实测）：
#   doors.exe 以批处理模式（-b）跑完脚本后【不会自己退出】，窗口留存等人工关闭。
#   无人值守场景下会永久挂死 —— 必须由运行器主动关闭。
#
# v3 修正的问题（9.6 真机实测）：
#   - 模态弹框检测【无效】：DOORS 编译出错时并不弹 #32770 对话框，
#     实测其唯一的可见顶层窗口是 ConsoleWindowClass（控制台）。已降级为辅助手段。
#   - close(m) 【无用】：脚本末尾 close(Module) 并不会让 doors.exe 退出（A/B 对照实测）。
#   - 真正可靠的无产物判定是 CPU 空闲（默认 20s 宽限 + 10s 窗口），
#     失败脚本约 30s 内收敛，不再让窗口杵着等人点回车。
#
# v4 修正的问题（多模块整库导出实测）：
#   - 【CPU 空闲】判据对多模块导出【不可用】：DXL 绝大部分时间在 I/O 上，CPU 长期接近 0，
#     实测整库导出（22 模块）在第 18 个模块处被误判"空闲"并杀掉，产物只写了一半。
#   - 改为【产物活跃度】判据：监视 -WatchDir（默认脚本所在目录）下所有文件的
#     数量与最大修改时间，只要还在写文件就视为活着。
#   - 最终判空闲 = 产物无变化 【且】 CPU 无变化（两者都成立才收尾），最保守。
#
# 调参：正常不需要动。若某模块单次读取超过了 -IdleGraceSeconds（默认 20s）
#       且期间完全不落盘，才会进入空闲计时；仍可调大该值以更保守。
#
# 收尾策略：先 CloseMainWindow()（等同点右上角 X），15s 未退再 Kill()。
# 只关闭【我们自己启动的那一个 PID】，绝不按映像名批量杀，避免误杀他人 DOORS 会话。
#
# 退出码：0=拿到产物；2=无产物（编译错/超时，已关闭）；1=启动失败
# ============================================================================
param(
    [Parameter(Mandatory = $true)][string]$DoorsExe,
    [Parameter(Mandatory = $true)][string]$User,
    [Parameter(Mandatory = $true)][string]$Password,
    [Parameter(Mandatory = $true)][string]$Script,
    [Parameter(Mandatory = $true)][string]$Artifact1,   # 完成信号 1
    [string]$Artifact2 = "",                            # 完成信号 2
    [int]$TimeoutSeconds = 900,                         # 硬超时
    [int]$SettleSeconds = 2,                            # 产物出现后静置
    [int]$IdleGraceSeconds = 20,                        # 多久之后才开始判空闲
    [int]$IdleSeconds = 10,                             # 产物与 CPU 都不动多久算空闲
    [string]$WatchDir = "",                             # 活跃度监视目录（默认 = 脚本所在目录）
    [switch]$KeepDoorsOpen                              # 诊断用：不关闭，观察是否自行退出
)

<#
    统一日志出口：显式用 GBK 写【进程原始标准输出句柄】。

    为什么不用 Write-Host：它的编码取决于宿主/控制台代码页。真机实测：当输出被
    重定向到文件时（任务脚本里 `call run.bat ... > exp_log.txt`），中文会退化成
    `????`（[RUN] ????????: C:\eda\dxl），日志直接不可读。
    OpenStandardOutput() 拿的是原始句柄，与是否有控制台、是否重定向无关；
    配 StreamWriter 显式指定 GBK，管道与文件两种场景都稳定。

    注意：param() 必须是脚本的第一条语句，所以本块只能放在它之后。
#>
$script:LogOut = New-Object System.IO.StreamWriter(
    [Console]::OpenStandardOutput(), [System.Text.Encoding]::GetEncoding(936))
$script:LogOut.AutoFlush = $true

function Write-RunLog {
    param([string]$Message)
    $script:LogOut.WriteLine($Message)
}

$ErrorActionPreference = "Continue"

# ---- Win32：枚举某进程的可见模态对话框（#32770）----
Add-Type @"
using System;
using System.Text;
using System.Runtime.InteropServices;
public class Win32Probe {
    public delegate bool EnumWindowsProc(IntPtr hWnd, IntPtr lParam);
    [DllImport("user32.dll")] public static extern bool EnumWindows(EnumWindowsProc cb, IntPtr lParam);
    [DllImport("user32.dll")] public static extern uint GetWindowThreadProcessId(IntPtr hWnd, out uint pid);
    [DllImport("user32.dll", CharSet=CharSet.Auto)] public static extern int GetClassName(IntPtr hWnd, StringBuilder sb, int max);
    [DllImport("user32.dll")] public static extern bool IsWindowVisible(IntPtr hWnd);
    public static int CountDialogs(uint targetPid) {
        int count = 0;
        EnumWindows(delegate(IntPtr h, IntPtr l) {
            uint pid;
            GetWindowThreadProcessId(h, out pid);
            if (pid == targetPid && IsWindowVisible(h)) {
                StringBuilder sb = new StringBuilder(256);
                GetClassName(h, sb, 256);
                if (sb.ToString() == "#32770") count++;
            }
            return true;
        }, IntPtr.Zero);
        return count;
    }
}
"@ | Out-Null

function Test-Artifact {
    param([string]$Path)
    return ($Path -ne "" -and (Test-Path -LiteralPath $Path))
}

# 活跃度指纹：目录内普通文件的数量 + 最大修改时间。
# 只要脚本还在写产物（part_N.txt / scope_result.txt ...），指纹就会变。
function Get-ActivityStamp {
    param([string]$Dir)
    if ($Dir -eq "" -or -not (Test-Path -LiteralPath $Dir)) { return "none" }
    try {
        $files = Get-ChildItem -LiteralPath $Dir -File -Force -ErrorAction SilentlyContinue
        if (-not $files) { return "0:0" }
        $max = ($files | Measure-Object -Property LastWriteTimeUtc -Maximum).Maximum
        return ("{0}:{1}" -f $files.Count, $max.Ticks)
    } catch {
        return "err"
    }
}

if ($WatchDir -eq "") {
    try { $WatchDir = Split-Path -Parent $Script } catch { $WatchDir = "" }
}

$existing = Get-Process -Name "doors" -ErrorAction SilentlyContinue
if ($existing) {
    Write-RunLog "[RUN] 注意：已有 $($existing.Count) 个 doors.exe 在运行（可能是他人的 DOORS 会话）"
}

Write-RunLog "[RUN] 启动 doors.exe（分离模式）..."
Write-RunLog "[RUN]   script : $Script"
$doorArgs = @("-u", $User, "-P", $Password, "-b", $Script)
$proc = $null
try {
    $proc = Start-Process -FilePath $DoorsExe -ArgumentList $doorArgs -PassThru -WindowStyle Minimized
} catch {
    Write-RunLog "[RUN] 启动失败: $($_.Exception.Message)"
    exit 1
}
Write-RunLog "[RUN]   pid    : $($proc.Id)"

# ---- 轮询：产物 / 自行退出 / 弹框 / CPU 空闲 / 硬超时 ----
$start = Get-Date
$deadline = $start.AddSeconds($TimeoutSeconds)
$found = ""
$reason = ""
$lastCpu = -1.0
$idleSince = $null
$lastStamp = Get-ActivityStamp $WatchDir
Write-RunLog "[RUN]   活跃度监视: $WatchDir"

while ((Get-Date) -lt $deadline) {
    if (Test-Artifact $Artifact1) { $found = $Artifact1; $reason = "artifact"; break }
    if (Test-Artifact $Artifact2) { $found = $Artifact2; $reason = "artifact"; break }
    if ($proc.HasExited) { $reason = "self-exit"; break }

    $elapsed = ((Get-Date) - $start).TotalSeconds

    try {
        $dlg = [Win32Probe]::CountDialogs([uint32]$proc.Id)
    } catch {
        $dlg = 0
    }
    if ($dlg -gt 0) {
        $reason = "modal-dialog"
        Write-RunLog "[RUN] 检测到模态弹框（$dlg 个），进程正在等人工确认 → 立即收尾"
        break
    }

    # 产物活跃度：只要还在写文件，就重置空闲计时（多模块导出靠这个活下来）
    $stamp = Get-ActivityStamp $WatchDir
    $activityChanged = ($stamp -ne $lastStamp)
    $lastStamp = $stamp

    try {
        $proc.Refresh()
        $cpu = $proc.TotalProcessorTime.TotalSeconds
    } catch {
        $cpu = $lastCpu
    }
    $cpuIdle = ([math]::Abs($cpu - $lastCpu) -lt 0.01)
    $lastCpu = $cpu

    # 有任一动静（产物在长 / CPU 在动）=> 重置空闲计时
    if ($activityChanged -or -not $cpuIdle) {
        $idleSince = $null
    } elseif ($elapsed -gt $IdleGraceSeconds) {
        # 产物与 CPU 都不动，且已过宽限期 => 开始累计
        if ($null -eq $idleSince) {
            $idleSince = Get-Date
        } elseif (((Get-Date) - $idleSince).TotalSeconds -ge $IdleSeconds) {
            $reason = "no-activity"
            Write-RunLog "[RUN] 产物与 CPU 均已静止 ${IdleSeconds}s（已跑完 / 编译错 / 卡死）→ 收尾"
            break
        }
    }

    Start-Sleep -Seconds 1
}
if ($reason -eq "") { $reason = "hard-timeout" }

$elapsedTotal = [math]::Round(((Get-Date) - $start).TotalSeconds, 1)
switch ($reason) {
    "artifact"      { Write-RunLog "[RUN] 完成信号: $found  (耗时 ${elapsedTotal}s)" }
    "self-exit"     { Write-RunLog "[RUN] doors.exe 已自行退出（无完成信号，耗时 ${elapsedTotal}s）" }
    "modal-dialog"  { Write-RunLog "[RUN] 因模态弹框收尾（无产物，耗时 ${elapsedTotal}s）" }
    "no-activity"   { Write-RunLog "[RUN] 因产物与 CPU 均静止收尾（无产物，耗时 ${elapsedTotal}s）" }
    "hard-timeout"  { Write-RunLog "[RUN] 硬超时 ${TimeoutSeconds}s（无产物）" }
}

if ($reason -eq "artifact") { Start-Sleep -Seconds $SettleSeconds }

$rc = 0
if ($found -eq "") { $rc = 2 }

if ($KeepDoorsOpen) {
    if ($proc -and -not $proc.HasExited) {
        Write-RunLog "[RUN] DIAG selfExit=False  doors.exe 仍在运行（需主动关闭）"
    } else {
        Write-RunLog "[RUN] DIAG selfExit=True   doors.exe 已自行退出"
    }
    exit $rc
}

if ($proc -and -not $proc.HasExited) {
    Write-RunLog "[RUN] 关闭 doors.exe pid=$($proc.Id) ..."
    $signalled = $false
    try { $signalled = $proc.CloseMainWindow() } catch { $signalled = $false }
    if ($signalled) { $proc.WaitForExit(15000) | Out-Null }
    if (-not $proc.HasExited) {
        Write-RunLog "[RUN] 优雅关闭未生效 → 强制结束该 pid"
        try { $proc.Kill(); $proc.WaitForExit(15000) | Out-Null } catch { }
    }
    Write-RunLog "[RUN] doors.exe 已关闭: $($proc.HasExited)"
} elseif ($proc) {
    Write-RunLog "[RUN] doors.exe 先前已退出"
}

exit $rc

# 刷新日志缓冲，避免最后几行随进程退出丢失
$script:LogOut.Flush()
