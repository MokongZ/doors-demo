#!/usr/bin/env bash
# ============================================================================
#  eda service - Linux / macOS launcher (foreground)
# ----------------------------------------------------------------------------
#  Runs the very same jar as the Windows package. Only this wrapper differs:
#  there is no .bat/.ps1 equivalent on Unix, so the launch + pre-flight checks
#  are plain shell.
#
#  Important: this host does NOT extract data from DOORS by itself. Whole
#  database extraction needs the DXL engine, which only exists on Windows
#  (DOORS 9.6 has no Linux/macOS client). In a split deployment the Windows
#  side runs windows/2-export.bat pointed at THIS host's URL.
#  See README.txt "deployment shapes".
#
#  Foreground on purpose: Ctrl+C stops it. No daemon, no systemd unit, no
#  launchd plist is installed by this package.
# ============================================================================
set -euo pipefail

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
cd "$ROOT"

# 可选参数：h2 -> 用内嵌文件库（零安装），见 conf/application-h2.yml。
#   H2 是打进 jar 的 Java 库，本机不需要安装任何东西。
EDA_CONF_REL="conf/application.yml"
[ "${1:-}" = "h2" ] && EDA_CONF_REL="conf/application-h2.yml"
export EDA_CONF_REL

source "$ROOT/linux/tools/config.sh"

echo "============================================================"
echo " eda"
echo "   package : $ROOT"
echo "   config  : $EDA_CONF_REL"
echo "   page    : http://127.0.0.1:${EDA_PORT}"
echo "   stop    : Ctrl+C"
echo "============================================================"
echo

# ---- pre-flight (advisory: a broken/failing check never blocks the launch) ----
if [ -f "$ROOT/linux/tools/preflight.sh" ]; then
  if ! bash "$ROOT/linux/tools/preflight.sh" "$EDA_CONF_REL"; then
    echo
    echo "[WARN] pre-flight checks did NOT pass (see FAIL lines above)."
    echo "       The service will most likely fail to start."
    if [ -t 0 ]; then
      read -r -p "       Press Enter to try anyway, Ctrl+C to abort... " _ || true
    fi
  fi
else
  echo "[WARN] linux/tools/preflight.sh missing - skipping pre-flight checks."
fi

echo
exec java -Dfile.encoding=UTF-8 -Deda.network.keep-socks-proxy=false \
     -jar "$ROOT/app/eda.jar" \
     --spring.config.additional-location="file:$ROOT/$EDA_CONF_REL"
