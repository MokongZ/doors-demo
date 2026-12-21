# ============================================================================
#  config.sh - 由其它脚本 source，推导服务地址（与 windows/tools/read-config.bat 对称）
# ----------------------------------------------------------------------------
#  产出：
#      EDA_PORT          从 conf/application.yml 的 server.port 读取（缺省 8090）
#      EDA_SERVICE_URL   http://<EDA_SERVICE_HOST>:<EDA_PORT>
#
#  为什么从 YAML 读端口而不是在这里再写一份：同一个值出现在两个文件里，
#  早晚会不一致，而现场症状很迷惑（脚本连着一个没人监听的端口，服务却在另一个上）。
#
#  可覆盖：外部若已设 EDA_SERVICE_URL，则尊重它（用于服务在别的机器的场景）。
# ============================================================================

_pkg_root="$(cd "$(dirname "${BASH_SOURCE[0]}")/../.." && pwd)"

# 配置路径：默认 conf/application.yml；start.sh 带 h2 参数时会设成 h2 那份
_conf="$_pkg_root/${EDA_CONF_REL:-conf/application.yml}"

if [ -z "${EDA_PORT:-}" ]; then
  EDA_PORT="$(sed -n 's/^[[:space:]]*port:[[:space:]]*//p' "$_conf" 2>/dev/null | head -1 | tr -d '"' | tr -d ' ')"
  EDA_PORT="${EDA_PORT:-8090}"
fi

if [ -z "${EDA_SERVICE_URL:-}" ]; then
  EDA_SERVICE_URL="http://${EDA_SERVICE_HOST:-127.0.0.1}:${EDA_PORT}"
fi

export EDA_PORT EDA_SERVICE_URL
