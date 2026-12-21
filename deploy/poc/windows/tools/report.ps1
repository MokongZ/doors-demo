# ============================================================================
#  report.ps1 - 打印五类数据的实际落库条数，用于确认"数据是否都拿到"
#  由 3-report.bat 调用。服务未启动时会给出明确提示而不是一堆异常。
# ============================================================================
param([string]$BaseUrl = "http://127.0.0.1:8090")

function Get-Json($url) {
    try { return Invoke-RestMethod -Uri $url -TimeoutSec 30 }
    catch {
        Write-Host "[FAIL] cannot reach $url" -ForegroundColor Red
        Write-Host "       $($_.Exception.Message)" -ForegroundColor Red
        Write-Host "       Is the 1-start.bat window still open?" -ForegroundColor Yellow
        exit 1
    }
}

Write-Host "==================== snapshots ====================" -ForegroundColor Cyan
$snaps = Get-Json "$BaseUrl/api/doors/snapshots?limit=5"
if (-not $snaps -or @($snaps).Count -eq 0) {
    Write-Host "  (empty)  -- 先跑 2-export.bat" -ForegroundColor Yellow
    exit 0
}
foreach ($s in @($snaps)) {
    Write-Host ("  {0,-40} objects={1}" -f $s.snapshotId, $s.objectCount)
}

Write-Host ""
Write-Host "=========== five data categories (latest snapshot) ===========" -ForegroundColor Cyan
$st = Get-Json "$BaseUrl/api/doors/stats"
Write-Host ("  snapshot           : {0}" -f $st.snapshotId)
Write-Host ("  Object    对象     : {0}" -f $st.objects)
Write-Host ("      deleted   已删  : {0}" -f $st.deleted)
Write-Host ("      modified  已改  : {0}" -f $st.modified)
Write-Host ("  Attribute 属性     : {0} 条，覆盖 {1} 个对象" -f $st.attributes, $st.objectsWithAttributes)
Write-Host ("  Hierarchy 层级     : {0} 个对象有父" -f $st.objectsWithParent)
Write-Host ("  Link      链接     : 出链 {0} / 入链 {1}" -f $st.outLinks, $st.inLinks)
Write-Host ("  Baseline  基线     : {0}" -f $st.baselines)
Write-Host ("  View      视图     : {0}" -f $st.views)
Write-Host ("  Module    模块     : {0}" -f $st.modules)

Write-Host ""
Write-Host "====================== modules ======================" -ForegroundColor Cyan
foreach ($m in @(Get-Json "$BaseUrl/api/doors/modules")) { Write-Host "  $m" }

Write-Host ""
Write-Host "===================== baselines =====================" -ForegroundColor Cyan
$bls = @(Get-Json "$BaseUrl/api/doors/baselines")
if ($bls.Count -eq 0) { Write-Host "  (none)" }
else { foreach ($b in $bls) { Write-Host ("  {0}   {1}/{2}{3}   {4}" -f $b.modulePath, $b.major, $b.minor, $b.suffix, $b.label) } }

Write-Host ""
Write-Host "======================= views =======================" -ForegroundColor Cyan
$vws = @(Get-Json "$BaseUrl/api/doors/views")
if ($vws.Count -eq 0) { Write-Host "  (none)" }
else { foreach ($v in $vws) { Write-Host ("  {0}   ::   {1}" -f $v.modulePath, $v.viewName) } }

Write-Host ""
Write-Host "Note: 0 并不一定是失败 —— 例如现场库确实没有链接数据，Link 就是 0。" -ForegroundColor DarkGray
