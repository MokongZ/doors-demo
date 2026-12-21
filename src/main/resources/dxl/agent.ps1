# ============================================================================
# agent.ps1 - EDA 反向轮询代理（在 DOORS 机器上运行）
# ----------------------------------------------------------------------------
# 作用：让 Mac 侧能自动在 DOORS 机器上执行命令，无需安装 sshd。
#
#   1) 每 N 秒向 Mac 拉一次任务      GET  /api/agent/task
#   2) 有任务则写临时 bat 并执行     cmd /c call <temp>.bat
#   3) 把 stdout/stderr 回传给 Mac   POST /api/agent/output
#
# 用法（在 C:\eda\dxl 下双击或命令行运行；Ctrl+C 停止）：
#   powershell -NoProfile -ExecutionPolicy Bypass -File .\agent.ps1
#   powershell -NoProfile -ExecutionPolicy Bypass -File .\agent.ps1 -MacHost 127.0.0.1 -IntervalSeconds 2
#
# 修订记录（2026-09，三个真机缺陷）：
#   1. 任务正文只有 LF 时 cmd 会错位吞字符  -> Normalize-Crlf
#   2. 子进程中文输出变成 ????????          -> GBK 显式解码 + 子脚本设 Console 编码
#   3. stderr 被 PowerShell 包成 NativeCommandError 刷屏，且真实错误被掩盖
#                                            -> ProcessStartInfo 分流捕获，标 ###STDERR###
#   另：任务超时保护、TEMP 目录不存在时回退、显式工作目录
# ============================================================================
param(
    [string]$MacHost = "127.0.0.1",
    [int]$MacPort = 8090,
    [int]$IntervalSeconds = 3,
    [int]$TaskTimeoutSeconds = 1800
)

$ErrorActionPreference = "Continue"
$base = "http://${MacHost}:${MacPort}/api/agent"

# 显式设置控制台编码：任务 bat 里会 `chcp 936`，DOORS/脚本会输出中文；
# 不设置时 PowerShell 用 OEM 代码页解释子进程输出，中文会丢成 `?`（实测发生过）。
try { [Console]::OutputEncoding = [System.Text.Encoding]::GetEncoding(936) } catch { }
try { $OutputEncoding = [System.Text.Encoding]::GetEncoding(936) } catch { }

$workDir = if ($PSScriptRoot) { $PSScriptRoot } else { (Get-Location).Path }

# 临时文件目录：TEMP 可能不存在或被清掉，逐级回退；
# 否则 cmd 会立刻报"系统找不到指定的路径。"，而错误位置指向本脚本，很难定位。
function Resolve-TempDir {
    foreach ($d in @($env:TEMP, $env:TMP, $workDir)) {
        if ($d -and (Test-Path -LiteralPath $d -PathType Container)) { return $d }
    }
    return $workDir
}
$tempDir = Resolve-TempDir
$tmpBat = Join-Path $tempDir "eda_agent_task.bat"

<#
    把任务正文的行尾统一成 CRLF —— 这是本脚本最关键的修复。

    为什么必须做：cmd.exe 解析 .bat 时按【字节偏移】读取行。正文只有 LF 时
    （HTTP 对端用 \n 分隔非常常见）它会错位跳过下一行的行首若干字符，实测：

        我发的                cmd 实际执行              后果
        ------------------    ----------------------    -------------------------
        cd /d C:\eda\dxl      C:\eda\dxl                不是内部或外部命令
        rmdir /s /q X         /s /q X                   目录没删掉
        md snapshot_db        被吃掉                    snapshot_db 没建出来
        copy /y a snapshot_db\                         系统找不到指定的路径。
        echo 中文测试ABC      形牟馐訟BC                 中文变乱码

    危害不止于报错：清理语句("del part_*.txt")被吃掉时，上一轮的 part 会残留在
    产物目录里。快照指纹把目录内【所有】文件都算进去，于是内容没变也会被判成
    新快照 —— 幂等性被破坏，且可能把旧 part 混进新快照。
#>
function Normalize-Crlf {
    param([string]$Text)
    if ($null -eq $Text) { return "" }
    $t = $Text -replace "`r`n", "`n"
    $t = $t -replace "`r", "`n"
    return ($t -replace "`n", "`r`n")
}

<#
    执行临时 bat。用 .NET Process 而不是 PowerShell 管道，理由：
      - 显式指定 GBK 解码，中文输出不再变成 `?`
      - stdout/stderr 分开捕获，stderr 不再被包成 NativeCommandError 刷屏，
        真实错误以 ###STDERR### 段落原样回传（此前正是它掩盖了问题）
      - 显式工作目录：继承到已删除的 CWD 时 cmd 会直接报"系统找不到指定的路径。"
      - 带超时：任务卡死不会让代理永久阻塞
#>
function Invoke-TaskBat {
    param([string]$BatPath)

    $psi = New-Object System.Diagnostics.ProcessStartInfo
    $psi.FileName = if ($env:ComSpec) { $env:ComSpec } else { "cmd.exe" }
    # 用 call + 引号：路径含空格时 cmd /c "path" 的引号剥离规则会误判
    $psi.Arguments = '/c call "' + $BatPath + '"'
    $psi.UseShellExecute = $false
    $psi.RedirectStandardOutput = $true
    $psi.RedirectStandardError = $true
    $psi.CreateNoWindow = $true
    $psi.WorkingDirectory = $workDir
    $gbk = [System.Text.Encoding]::GetEncoding(936)
    $psi.StandardOutputEncoding = $gbk
    $psi.StandardErrorEncoding = $gbk

    $proc = [System.Diagnostics.Process]::Start($psi)
    # 异步读，避免管道缓冲区写满导致子进程阻塞（大输出时曾会挂死）
    $outAsync = $proc.StandardOutput.ReadToEndAsync()
    $errAsync = $proc.StandardError.ReadToEndAsync()

    $timedOut = -not $proc.WaitForExit($TaskTimeoutSeconds * 1000)
    if ($timedOut) {
        try { $proc.Kill() } catch { }
        Start-Sleep -Milliseconds 500
    }
    $code = if ($timedOut) { -999 } else { $proc.ExitCode }
    return [pscustomobject]@{
        Stdout   = $outAsync.Result
        Stderr   = $errAsync.Result
        ExitCode = $code
        TimedOut = $timedOut
    }
}

Write-Host ""
Write-Host "[EDA-AGENT] ============================================"
Write-Host "[EDA-AGENT] 反向轮询已启动"
Write-Host "[EDA-AGENT]   目标 : $base"
Write-Host "[EDA-AGENT]   间隔 : ${IntervalSeconds}s"
Write-Host "[EDA-AGENT]   工作目录 : $workDir"
Write-Host "[EDA-AGENT]   临时 bat : $tmpBat"
Write-Host "[EDA-AGENT]   任务超时 : ${TaskTimeoutSeconds}s"
Write-Host "[EDA-AGENT]   主机 : $env:COMPUTERNAME"
Write-Host "[EDA-AGENT]   Ctrl+C 停止"
Write-Host "[EDA-AGENT] ============================================"
Write-Host ""

while ($true) {
    try {
        $resp = Invoke-WebRequest -Uri "$base/task" -Method Get -TimeoutSec 10 -UseBasicParsing
        $task = $resp.Content
        if ($task) { $task = $task.Trim() }

        if ($task -and $task -ne "NONE") {
            Write-Host "[EDA-AGENT] ---- 收到任务 ----"
            Write-Host $task
            Write-Host "[EDA-AGENT] ---- 开始执行 ----"

            # 写成 bat：多行命令 + GBK 编码（中文路径/中文输出不炸）+ CRLF（见 Normalize-Crlf 说明）
            $normalized = Normalize-Crlf $task
            $batBody = "@echo off`r`nchcp 936 > nul`r`n" + $normalized + "`r`n"
            [System.IO.File]::WriteAllText($tmpBat, $batBody, [System.Text.Encoding]::GetEncoding(936))

            $r = Invoke-TaskBat -BatPath $tmpBat

            $out = $r.Stdout
            if ($r.Stderr -and $r.Stderr.Trim().Length -gt 0) {
                $out += "`r`n###STDERR###`r`n" + $r.Stderr
            }
            if ($r.TimedOut) {
                $out += "`r`n###TASK_TIMEOUT### 超过 ${TaskTimeoutSeconds}s，已终止子进程"
            }

            Write-Host $out
            Write-Host "[EDA-AGENT] ---- 执行结束 (exit=$($r.ExitCode)) ----"

            $body = [System.Text.Encoding]::UTF8.GetBytes($out)
            Invoke-WebRequest -Uri "$base/output?exitCode=$($r.ExitCode)&host=$env:COMPUTERNAME" `
                -Method Post -Body $body -ContentType "text/plain; charset=utf-8" `
                -TimeoutSec 30 -UseBasicParsing | Out-Null
            Write-Host "[EDA-AGENT] 已回传结果"
        }
    }
    catch {
        Write-Host "[EDA-AGENT] 轮询异常: $($_.Exception.Message)"
    }
    Start-Sleep -Seconds $IntervalSeconds
}
