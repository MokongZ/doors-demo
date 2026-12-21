<#
.SYNOPSIS
    把 DOORS 机器上导出的快照目录推送到 Mac 的投递端点（跨机 DXL 拓扑第二步）。

.DESCRIPTION
    打包 snapshot_<批次> 目录为 zip → POST http://<mac>:8090/api/drop → 在 Mac 侧触发导入：
      POST /api/extractions  {"dataSourceId":"doors-dxl-drop","modulePath":"<模块>"}

.EXAMPLE
    powershell -NoProfile -ExecutionPolicy Bypass -File .\push_to_mac.ps1 `
      -SnapDir C:\temp\eda-out\snapshot_manual_20260911_160000 `
      -MacHost 127.0.0.1 -ModulePath "/Demo/需求模块"
#>
param(
    [Parameter(Mandatory = $true)][string]$SnapDir,
    [string]$MacHost = "127.0.0.1",
    [int]$MacPort = 8090,
    [string]$ModulePath = ""
)

$ErrorActionPreference = "Stop"

if (-not (Test-Path $SnapDir)) { throw "找不到快照目录: $SnapDir" }
if (-not (Test-Path (Join-Path $SnapDir "metadata.json"))) {
    throw "该目录不是合法快照（缺少 metadata.json）: $SnapDir"
}

$url = "http://${MacHost}:${MacPort}/api/drop"
$zip = "$SnapDir.zip"

if (Test-Path $zip) { Remove-Item $zip -Force }
Write-Host "[EDA] 打包 : $zip"
Compress-Archive -Path $SnapDir -DestinationPath $zip -Force

Write-Host "[EDA] 推送 : $url"
$resp = & curl.exe -sS -X POST -F "file=@$zip" $url
Write-Host $resp

Write-Host ""
Write-Host "[EDA] 下一步（在 Mac 上触发导入）:"
$mp = if ($ModulePath) { $ModulePath } else { "<模块路径>" }
Write-Host "  curl -X POST http://127.0.0.1:${MacPort}/api/extractions -H 'Content-Type: application/json' ``"
Write-Host "       -d '{\"dataSourceId\":\"doors-dxl-drop\",\"modulePath\":\"$mp\"}'"
