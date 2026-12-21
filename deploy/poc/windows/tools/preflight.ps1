# ============================================================================
#  preflight.ps1 - 启动前检查（由 windows\1-start.bat 调用）
# ----------------------------------------------------------------------------
#  为什么需要它：默认数据库是 PostgreSQL，"PG 连不上"在服务里的表现是一大段
#  Hikari/JDBC 堆栈 + APPLICATION FAILED TO START —— 现场很难一眼看出是地址、
#  端口、库不存在还是账号密码错。这里提前把结论直接讲出来。只检查，不改配置。
#
#  两个踩过的坑（都写死在下面的实现里）：
#   1) 包根必须由【调用方传入】。本脚本在 windows\tools\ 下，离包根两层；
#      早先它自己算（只上了一层），于是永远找不到 app\eda.jar，
#      报一个假的 "缺少 jar" —— 而且看起来很像真的缺文件。
#   2) 不要用 $ErrorActionPreference = 'Stop' 配 native 命令：java -version 是往
#      stderr 写的，'Stop' + 2>&1 会被当成终止性错误，脚本直接死在那一行，
#      后面的检查（尤其是数据库）根本不会跑。这里改用 cmd /c 合并两个流。
# ============================================================================
param(
    # 包根，由调用方传入（windows\1-start.bat 里的 %ROOT%）。
    # 不传时退化为"从脚本位置上两层"，便于单独手工运行。
    [string]$Root = "",
    # 配置路径（相对包根或绝对）。1-start.bat 带 h2 参数启动时会传
    # conf\application-h2.yml —— 校验必须针对【实际会用的】那份配置。
    [string]$Conf = "conf\application.yml"
)

$Fail = 0
function Ok($m)   { Write-Host "[ OK ] $m" -ForegroundColor Green }
function Warn($m) { Write-Host "[WARN] $m" -ForegroundColor Yellow }
function Bad($m)  { Write-Host "[FAIL] $m" -ForegroundColor Red; $script:Fail = 1 }

if ([string]::IsNullOrWhiteSpace($Root)) {
    $Root = Join-Path $PSScriptRoot "..\.."
}
if (-not (Test-Path -LiteralPath $Root)) {
    Write-Host "[FAIL] 包根不存在: $Root" -ForegroundColor Red
    exit 1
}
$Root = (Resolve-Path -LiteralPath $Root).Path

Write-Host "==== 启动前检查 ===="
Write-Host "       包目录: $Root" -ForegroundColor DarkGray

try {
    # ---- 1) jar ----
    $Jar = Join-Path $Root "app\eda.jar"
    if (Test-Path -LiteralPath $Jar) {
        Ok "jar 存在"
    } else {
        Bad "缺少 app\eda.jar —— 请完整解压部署包（当前包目录: $Root）"
    }

    # ---- 2) Java ----
    # 用 cmd /c 合并 stdout+stderr，避免 PS 把 java 的 stderr 当成终止错误
    $verLine = ""
    $javaFound = $false
    try { $verLine = (& cmd /c "java -version 2>&1" | Select-Object -First 1) } catch { $verLine = "" }
    if ($verLine -match '"17\.') {
        Ok "java: $verLine"
        $javaFound = $true
    } elseif ($verLine -match "version") {
        Warn "期望 Java 17，实际: $verLine（可能仍可运行，但行为可能有差异）"
        $javaFound = $true
    } else {
        Bad "PATH 里找不到 java（或无法执行）—— 请先安装 Java 17"
        $javaFound = $false
    }

    # ---- 3) 配置文件 ----
    $Yml = Join-Path $Root $Conf
    if (-not (Test-Path -LiteralPath $Yml)) {
        Bad "缺少配置文件: $Conf"
    } else {
        Ok "配置: $Conf"

        # 只取【未注释】的第一处同名配置（注释行以 # 开头，必须跳过）
        function Get-YmlValue([string[]]$lines, [string]$key) {
            foreach ($l in $lines) {
                $t = $l.Trim()
                if ($t.StartsWith("#")) { continue }
                if ($t -match ("^" + [regex]::Escape($key) + "\s*:\s*(.+)$")) {
                    return $Matches[1].Trim().Trim('"').Trim("'")
                }
            }
            return $null
        }
        $lines = @(Get-Content -LiteralPath $Yml -Encoding UTF8)
        $url    = Get-YmlValue $lines "url"
        $driver = Get-YmlValue $lines "driver-class-name"
        $pass   = Get-YmlValue $lines "password"

        if ([string]::IsNullOrWhiteSpace($url)) {
            Bad "conf\application.yml 里找不到未注释的 spring.datasource.url"
        }
        elseif ($url -match "^jdbc:postgresql://([^:/]+):(\d+)/([^?]+)") {
            $dbHost = $Matches[1]; $dbPort = [int]$Matches[2]; $dbName = $Matches[3]
            Write-Host "       数据库: PostgreSQL  ${dbHost}:${dbPort}/${dbName}"

            if ([string]::IsNullOrWhiteSpace($pass) -or $pass -eq "CHANGE_ME") {
                Bad "数据库密码还是 CHANGE_ME —— 请改 conf\application.yml 的 spring.datasource.password"
            }

            # 真实登录一次（而不是只探端口）："端口可达" 说明不了 pg_hba.conf 是否放行、
            # 认证方式是否匹配、库是否存在 —— 真踩过：端口检查通过，服务启动却死在
            # "FATAL: no pg_hba.conf entry for host ..., user ..., database ..., no encryption"。
            $JarPath = Join-Path $Root "app\eda.jar"
            if ((Test-Path -LiteralPath $JarPath) -and $javaFound) {
                # 【不捕获输出】让子进程直接往控制台写，再用【退出码】判断结果。
                # 为什么不捕获：捕获后 PowerShell 会按 [Console]::OutputEncoding 解码子进程
                # 的字节流，一旦 JVM 的编码与控制台代码页不一致，中文就会变成乱码
                # （真发生过：“连接失败” 显示成 “杩炴帴澶辫触”）。不捕获就没有“再解码一次”这一步。
                & cmd /c "java -jar ""$JarPath"" --eda.db.check-only=true --spring.config.additional-location=""file:$Yml"" --eda.dxl.dir=""$Root\work\dxl"" --eda.doors.enabled=false"
                if ($LASTEXITCODE -eq 0) {
                    Ok "数据库登录成功"
                } else {
                    Bad "数据库登录失败（原因见上面 [db] 开头的行）"
                    Write-Host "       若还没有库，请先建库：CREATE DATABASE $dbName;" -ForegroundColor DarkGray
                }
            } else {
                Warn "跳过数据库登录校验（缺少 app\eda.jar 或 java）"
            }
        }
        elseif ($url -match "^jdbc:h2:") {
            Ok "使用内嵌 H2 文件库（无需外部服务）"
            Write-Host "       数据目录: $Root\work\db\" -ForegroundColor DarkGray
        }
        else {
            Warn "未识别的数据库连接串，跳过连通性检查：$url"
        }
        if ($driver) { Write-Host "       driver: $driver" -ForegroundColor DarkGray }
    }
} catch {
    # 不让现场看到原始堆栈：说清是哪一步炸的，然后把结论交回调用方
    Bad "preflight 内部错误: $($_.Exception.Message)"
}

Write-Host ""
if ($Fail -ne 0) {
    Write-Host "==== 检查未通过 ====" -ForegroundColor Red
    exit 1
}
Write-Host "==== 检查通过 ====" -ForegroundColor Green
exit 0
