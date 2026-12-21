#!/usr/bin/env bash
# ============================================================================
#  upload.sh - 把一份已导出的快照 zip 推给服务
# ----------------------------------------------------------------------------
#  什么时候用：整库导出只能在 Windows（DOORS 机器）上做，产物是 snapshot_db.zip。
#    - 若 Windows 机器能直接访问服务，用 windows/2-export.bat 就够了（它会自己上传）；
#    - 若 zip 是通过其它方式拿到本机的（U 盘 / scp / 人工拷贝），用本脚本上传。
#
#  用法:  ./linux/upload.sh <snapshot_db.zip> [服务地址]
#         服务地址缺省 http://127.0.0.1:8090
# ============================================================================
set -euo pipefail

ZIP="${1:-}"
source "$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)/tools/config.sh"
BASE="${2:-$EDA_SERVICE_URL}"

if [ -z "$ZIP" ]; then
  echo "用法: $0 <snapshot_db.zip> [服务地址，缺省 http://127.0.0.1:8090]" >&2
  exit 2
fi
if [ ! -f "$ZIP" ]; then
  echo "[FAIL] 文件不存在: $ZIP" >&2
  exit 2
fi
command -v curl >/dev/null 2>&1 || { echo "[FAIL] 需要 curl" >&2; exit 2; }

echo "上传 $ZIP  ->  ${BASE}/api/drop"
echo "        （服务会解压、解析、落库；响应里的 autoExtract 指示是否已自动发起入库）"
curl -sS -X POST -F "file=@${ZIP}" "${BASE}/api/drop"
echo
echo "上传完成。用 linux/report.sh 查看落库结果。"
