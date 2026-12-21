#!/usr/bin/env bash
# ============================================================================
#  report.sh - 查看五类数据的落库条数（Linux / macOS）
# ----------------------------------------------------------------------------
#  优先用 python3 把 JSON 排版成人可读的表格；没有 python3 就原样打印 JSON
#  （这一步永远不该让你空手而归）。
#  服务地址：第二个参数 > 环境变量 EDA_SERVICE_URL > http://127.0.0.1:8090
# ============================================================================
set -uo pipefail

source "$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)/tools/config.sh"
BASE="${1:-$EDA_SERVICE_URL}"
command -v curl >/dev/null 2>&1 || { echo "[FAIL] 需要 curl"; exit 2; }

stats="$(curl -sS --max-time 30 "${BASE}/api/doors/stats" 2>/dev/null)" || {
  echo "[FAIL] 连不上 ${BASE} —— 服务起了吗？（linux/start.sh 的窗口还在吗）"; exit 1; }

if ! command -v python3 >/dev/null 2>&1; then
  echo "[WARN] 没有 python3，原样打印 JSON（字段名见 README.txt）"
  echo "$stats"
  exit 0
fi

STATS="$stats" MODS="$(curl -sS "${BASE}/api/doors/modules")" \
BLS="$(curl -sS "${BASE}/api/doors/baselines")" VWS="$(curl -sS "${BASE}/api/doors/views")" \
python3 - <<'PY'
import json, os

def load(name):
    try: return json.loads(os.environ.get(name) or "null")
    except Exception: return None

s = load("STATS") or {}
print("=========== 五类数据（最新快照）===========")
print(f"  snapshot            : {s.get('snapshotId')}")
print(f"  Object    对象      : {s.get('objects')}")
print(f"      deleted   已删   : {s.get('deleted')}")
print(f"      modified  已改   : {s.get('modified')}")
print(f"  Attribute 属性      : {s.get('attributes')} 条，覆盖 {s.get('objectsWithAttributes')} 个对象")
print(f"  Hierarchy 层级      : {s.get('objectsWithParent')} 个对象有父")
print(f"  Link      链接      : 出链 {s.get('outLinks')} / 入链 {s.get('inLinks')}")
print(f"  Baseline  基线      : {s.get('baselines')}")
print(f"  View      视图      : {s.get('views')}")
print(f"  Module    模块      : {s.get('modules')}")

mods = load("MODS") or []
print("\n=============== 模块清单 ===============")
for m in mods: print("  " + m)

bls = load("BLS") or []
print("\n================ 基线 ================")
if not bls: print("  (无)")
for b in bls:
    print(f"  {b.get('modulePath')}   {b.get('major')}/{b.get('minor')}{b.get('suffix') or ''}   {b.get('label')}")

vws = load("VWS") or []
print("\n================ 视图 ================")
if not vws: print("  (无)")
for v in vws:
    print(f"  {v.get('modulePath')}   ::   {v.get('viewName')}")

print("\n提示：0 不一定是失败 —— 例如现场库确实没有链接数据，Link 就是 0。")
PY
