<#
    sync_scripts.ps1 - Windows 侧脚本同步器（每次任务先跑它，保证用的永远是最新版）

    为什么需要它：
      - 任务脚本此前用 `curl -s -O` 下载，`-s` 会隐藏失败 —— Mac 服务不可达时
        Windows 会**静默继续用旧脚本**，产出无从追溯（正好违背"每次都更新"的意图）。
      - 本脚本用 `Invoke-WebRequest` 显式处理错误：任一文件下载失败即 exit 1，
        任务侧据此 ABORT，绝不拿旧脚本跑出一份说不清来源的数据。
      - 同时打印全部脚本的 SHA256，便于与 Mac 侧逐字节核对。

    自更新：脚本会被先整体读入内存再执行，因此运行中替换自身文件是安全的。
#>
param(
    [string]$MacHost = "127.0.0.1",
    [int]$Port = 8090,
    [string]$WorkDir = "C:\eda\dxl"
)

$ErrorActionPreference = "Stop"
$ProgressPreference = "SilentlyContinue"

# agent.ps1 也同步一份到本地（供下次启动用；正在运行的实例不会自替换）
$files = @(
    "run.bat",
    "run_dxl.ps1",
    "export_scope.dxl",
    "gen_export_scope.ps1",
    "enumerate_scope.dxl",
    "agent.ps1",
    "sync_scripts.ps1"
)

$failed = @()
foreach ($f in $files) {
    $url = "http://${MacHost}:${Port}/dxl/$f"
    $new = Join-Path $WorkDir "$f.new"
    $cur = Join-Path $WorkDir $f
    try {
        Invoke-WebRequest -Uri $url -OutFile $new -UseBasicParsing -TimeoutSec 20
    }
    catch {
        Write-Host "SCRIPT_DL_FAIL $f : $($_.Exception.Message)"
        $failed += $f
        continue
    }
    if ((Test-Path $cur) -and
        ((Get-FileHash $cur -Algorithm SHA256).Hash -eq (Get-FileHash $new -Algorithm SHA256).Hash)) {
        Remove-Item $new -Force
        Write-Host "SCRIPT_UNCHANGED $f"
    }
    else {
        Move-Item $new $cur -Force
        Write-Host "SCRIPT_UPDATED $f"
    }
}

Write-Host "###SCRIPT_HASHES###"
foreach ($f in $files) {
    $cur = Join-Path $WorkDir $f
    if (Test-Path $cur) {
        Write-Host ("SCRIPT_HASH {0} {1}" -f $f, (Get-FileHash $cur -Algorithm SHA256).Hash)
    }
    else {
        Write-Host "SCRIPT_HASH $f MISSING"
    }
}

<#
    语法预检：.ps1 同步后立刻解析一遍。
    真机教训：某次给 run_dxl.ps1 加了一行编码设置，插到了 param() 之前 ——
    PowerShell 要求 param() 是第一条语句，于是整个 param 块被当成命令调用解析，
    脚本在第 43 行报 InvalidLeftHandSide。同步阶段完全看不出来，直到导出时才炸，
    还额外写出一个 .FAILED.txt 标记。有了这道预检，坏脚本根本进不到执行阶段。
#>
$syntaxBad = @()
foreach ($f in $files) {
    if (-not $f.ToLower().EndsWith(".ps1")) { continue }
    $cur = Join-Path $WorkDir $f
    if (-not (Test-Path $cur)) { continue }
    $errs = $null
    [void][System.Management.Automation.Language.Parser]::ParseFile($cur, [ref]$null, [ref]$errs)
    if ($errs -and $errs.Count -gt 0) {
        foreach ($e in $errs) {
            Write-Host ("SCRIPT_SYNTAX_ERROR {0} : {1} (line {2})" -f $f, $e.Message, $e.Extent.StartLineNumber)
        }
        $syntaxBad += $f
    }
}
if ($syntaxBad.Count -gt 0) {
    Write-Host "###SCRIPT_SYNTAX_FAILED### $($syntaxBad -join ',')"
    exit 1
}
Write-Host "###SCRIPT_SYNTAX_OK###"

if ($failed.Count -gt 0) {
    Write-Host "###SCRIPT_SYNC_FAILED### $($failed -join ',')"
    exit 1
}
Write-Host "###SCRIPT_SYNC_OK###"
exit 0
