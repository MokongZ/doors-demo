#!/usr/bin/env bash
# ============================================================================
#  preflight.sh - Linux / macOS 版的启动前检查（linux/start.sh 调用）
# ----------------------------------------------------------------------------
#  与应用同一条思路：把"连不上数据库"这类问题在启动前讲清楚，而不是让 Java
#  抛一大段 Hikari/JDBC 堆栈。只做检查，不改任何配置。
#  退出码 0 = 通过，1 = 有不通过项（start.sh 会提示但允许继续）。
# ============================================================================
set -uo pipefail

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/../.." && pwd)"
# 配置路径可由调用方指定（start.sh 带 h2 参数时指向 conf/application-h2.yml）——
# 校验必须针对【实际会用的】那份配置，否则会校验 PG 而服务其实跑在 H2 上。
if [ -n "${1:-}" ]; then
  case "$1" in /*) CONF="$1" ;; *) CONF="$ROOT/$1" ;; esac
else
  CONF="$ROOT/conf/application.yml"
fi
FAIL=0

ok()   { printf '  [ OK ] %s\n' "$1"; }
warn() { printf '  [WARN] %s\n' "$1"; }
bad()  { printf '  [FAIL] %s\n' "$1"; FAIL=1; }

echo "==== 启动前检查 ===="

# ---- jar ----
[ -f "$ROOT/app/eda.jar" ] && ok "jar 存在" || bad "缺少 app/eda.jar"

# ---- java ----
if command -v java >/dev/null 2>&1; then
  ver="$(java -version 2>&1 | head -1)"
  case "$ver" in
    *'"17.'*) ok "java: $ver" ;;
    *)        warn "期望 Java 17，实际: $ver" ;;
  esac
else
  bad "PATH 里找不到 java —— 请先安装 Java 17"
fi

# ---- 配置 ----
if [ ! -f "$CONF" ]; then bad "缺少 conf/application.yml"; echo; exit 1; fi
ok "配置: conf/application.yml"

# 只取【未注释】的第一处 datasource 配置（注释行以 # 开头）
# 端口等公共推导统一走 tools/config.sh（唯一归属在 conf/application.yml）
source "$(dirname "${BASH_SOURCE[0]}")/config.sh"

ymlval() {
  sed -n "s/^[[:space:]]*$1:[[:space:]]*//p" "$CONF" | head -1 | tr -d '"' | tr -d "'"
}
URL="$(ymlval url)"
PASS="$(ymlval password)"

if [ -z "$URL" ]; then bad "conf/application.yml 里找不到未注释的 spring.datasource.url"; echo; exit 1; fi

case "$URL" in
  jdbc:postgresql://*)
    rest="${URL#jdbc:postgresql://}"          # host:port/db
    hostport="${rest%%/*}"
    db="${rest#*/}"
    host="${hostport%%:*}"
    port="${hostport##*:}"
    echo "       数据库: PostgreSQL  ${host}:${port}/${db}"
    if [ "$PASS" = "CHANGE_ME" ] || [ -z "$PASS" ]; then
      bad "数据库密码还是 CHANGE_ME —— 请改 conf/application.yml 的 spring.datasource.password"
    fi
    # 真实登录一次（而不是只探端口）：
    #   "端口可达" 说明不了 pg_hba.conf 是否放行、认证方式是否匹配、库是否存在 ——
    #   真踩过：端口检查通过，服务启动却死在
    #   "FATAL: no pg_hba.conf entry for host ..., user ..., database ..., no encryption"。
    JAR="$ROOT/app/eda.jar"
    if [ -f "$JAR" ] && command -v java >/dev/null 2>&1; then
      # 不捕获输出（与 windows/tools/preflight.ps1 同一套做法）：让子进程直接写控制台，
      # 用退出码判断结果 —— 避免"捕获后按另一种编码再解码"导致中文乱码。
      # 这里保留 -Dfile.encoding=UTF-8：Linux 的 locale 可能是 C/POSIX（默认 ASCII），
      # 不强制就会把中文日志写成 "?"。
      java -Dfile.encoding=UTF-8 -jar "$JAR" --eda.db.check-only=true \
           --spring.config.additional-location="file:$CONF" \
           --eda.dxl.dir="$ROOT/work/dxl" --eda.doors.enabled=false
      if [ $? -eq 0 ]; then
        ok "数据库登录成功"
      else
        bad "数据库登录失败（原因见上面 [db] 开头的行）"
        echo "       若还没有库，请先建库：CREATE DATABASE $db;"
      fi
    else
      warn "跳过数据库登录校验（缺少 app/eda.jar 或 java）"
    fi
    ;;
  jdbc:h2:*)
    ok "使用内嵌 H2 文件库（无需外部服务），数据目录: $ROOT/work/db/"
    ;;
  *)
    warn "未识别的数据库连接串，跳过连通性检查：$URL"
    ;;
esac

echo
if [ "$FAIL" -ne 0 ]; then
  echo "==== 检查未通过 ===="
  exit 1
fi
echo "==== 检查通过 ===="
exit 0
