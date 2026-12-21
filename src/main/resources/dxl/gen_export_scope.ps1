# ============================================================================
# gen_export_scope.ps1 - generate export_generated.dxl from scope_list.txt
# ----------------------------------------------------------------------------
# Why: DXL on 9.6 cannot reliably do number->string conversion for "part_<n>.txt",
#      and LocalSnapshotStore requires part indices to be contiguous
#      (part_0..part_{partCount-1}). So numbering is fixed here, at generation time.
# In : C:\eda\dxl\scope_list.txt   (TYPE<TAB>path<TAB>count, from enumerate_scope.dxl)
#      C:\eda\dxl\export_scope.dxl  (template with __SCOPE_NAME__ / __MODULE_CALLS__)
# Out: C:\eda\dxl\export_generated.dxl  (GBK + CRLF)
# Sort: ordinal, so part ordering is stable -> content fingerprint is stable.
# ============================================================================
param(
    # 全部必填：这三个值都随部署环境变，给默认值只会把错误藏起来
    [Parameter(Mandatory = $true)][string]$OutDir,
    [string]$ScopeName = "DATABASE",
    [string]$BatchId   = "manual"
)

$ErrorActionPreference = "Stop"
$enc = [System.Text.Encoding]::GetEncoding(936)

$listPath = Join-Path $OutDir "scope_list.txt"
if (-not (Test-Path $listPath)) {
    Write-Host "ERROR: not found: $listPath"
    exit 2
}

$lines = [System.IO.File]::ReadAllLines($listPath, $enc)

$seen = New-Object 'System.Collections.Generic.HashSet[string]'
$modules = New-Object 'System.Collections.Generic.List[string]'
$projects = 0
$folders = 0

foreach ($ln in $lines) {
    if ([string]::IsNullOrEmpty($ln)) { continue }
    if ($ln.StartsWith("#")) { continue }
    $parts = $ln.Split("`t")
    if ($parts.Count -lt 2) { continue }
    $kind = $parts[0]
    $path = $parts[1]
    if ($kind -eq "PROJECT") { $projects++; continue }
    if ($kind -eq "FOLDER")  { $folders++;  continue }
    if ($kind -ne "MODULE")  { continue }
    if ([string]::IsNullOrEmpty($path)) { continue }
    if ($seen.Add($path)) { [void]$modules.Add($path) }
}

$arr = $modules.ToArray()
[System.Array]::Sort($arr, [System.StringComparer]::Ordinal)

$sb = New-Object System.Text.StringBuilder
for ($i = 0; $i -lt $arr.Length; $i++) {
    [void]$sb.AppendLine('exportModule("' + $arr[$i] + '", "part_' + $i + '.txt")')
}

$tplPath = Join-Path $OutDir "export_scope.dxl"
$tpl = [System.IO.File]::ReadAllText($tplPath, $enc)
$tpl = $tpl.Replace("__SCOPE_NAME__", $ScopeName)
$tpl = $tpl.Replace("__BATCH_ID__", $BatchId)
$tpl = $tpl.Replace("// __MODULE_CALLS__", $sb.ToString().TrimEnd())

$genPath = Join-Path $OutDir "export_generated.dxl"
[System.IO.File]::WriteAllText($genPath, $tpl, $enc)

Write-Host "projects=$projects folders=$folders uniqueModules=$($arr.Length)"
Write-Host "generated: $genPath"
