#!/usr/bin/env bash
# 流程管理高级功能端到端验证
# 用法：先确保 8765 服务运行，然后 bash build/verify-flow.sh
set -o pipefail
BASE="${BASE:-http://127.0.0.1:8765}"
FT_HOME="${FT_HOME:-${APPDATA:-$HOME}/FreightTracker}"
FT_INSTANCE="${FT_INSTANCE:-MSSQLLocalDB}"
FT_DB="${FT_DB:-FreightTracker}"
C="$(mktemp 2>/dev/null || echo /tmp/ft-flow.verify.cookie)"
PW="$(awk -F: '/^[[:space:]]*口令/{gsub(/^[[:space:]]+|[[:space:]]\r+$/,"",$2); print $2; exit}' "$FT_HOME/initial-admin.txt")"

pass=0; fail=0
check() {
  local name="$1" resp="$2" keyword="$3"
  if echo "$resp" | grep -q "$keyword"; then
    echo "  PASS $name"; pass=$((pass+1))
  else
    echo "  FAIL $name — 期望含 '$keyword'，实际: $(echo "$resp" | head -c 200)"; fail=$((fail+1))
  fi
}

echo "=== 登录 ==="
curl -s -m 30 -c "$C" -o /dev/null -X POST \
  --data-urlencode "op=login" --data-urlencode "username=admin" \
  --data-urlencode "password=$PW" "$BASE/api/desktop"

post() {
  local op="$1"; shift
  local args=(-s -m 30 -b "$C" -X POST --data-urlencode "op=$op")
  for kv in "$@"; do args+=(--data-urlencode "$kv"); done
  curl "${args[@]}" "$BASE/api/desktop"
}

echo "=== 基础流程（已实现） ==="
check "模板加载" "$(post flow_templates)" '"ok":true'
check "看板统计" "$(post flow_summary)" '"counts"'
check "任务列表" "$(post flow_tasks)" '"tasks"'
check "提醒列表" "$(post flow_reminders)" '"reminders"'

echo "=== 高级功能 ==="
# 客户列表（新增 op）
check "客户联想列表" "$(post flow_customers)" '"ok":true'
# 模板节点编辑（新增 op）
check "模板节点新增" "$(post flow_tpl_node_add biz=普通柜 name=测试节点 offset_hours=12 reminder=true)" '"ok":true'
# 提醒扫描（新增 op）
check "提醒扫描" "$(post flow_reminder_scan)" '"ok":true'
# 动态取第一个任务与节点，避免依赖固定 ID
IID=$(post flow_tasks | python -c "import sys,json
try:
 d=json.load(sys.stdin); t=d.get('tasks',[]); print(t[0].get('id','') if t else '')
except: print('')" 2>/dev/null)
if [ -z "$IID" ]; then
  # 全新数据库没有任务：自动创建一个验证任务，保证节点相关断言在干净环境也能完整执行
  echo "  INFO 暂无任务，自动创建验证任务"
  post flow_task_create customer_name=流程验证客户 container="VERIFY$(date +%H%M%S)" \
    biz=普通柜 cutoff="2026-12-31 17:00:00" start_date="2026-12-19" remark=verify-flow >/dev/null
  IID=$(post flow_tasks | python -c "import sys,json
try:
 d=json.load(sys.stdin); t=d.get('tasks',[]); print(t[0].get('id','') if t else '')
except: print('')" 2>/dev/null)
fi
NID=""
if [ -n "$IID" ]; then
  NID=$(post flow_task_nodes id=$IID | python -c "import sys,json
try:
 d=json.load(sys.stdin); n=d.get('nodes',[]); print(n[0].get('id','') if n else '')
except: print('')" 2>/dev/null)
fi
if [ -n "$NID" ]; then
  # 稍后提醒有 max_snooze_count=3 的业务上限；脚本可重复运行，先重置选中节点计数避免累积误判
  sqlcmd -S "(localdb)\$FT_INSTANCE" -d "$FT_DB" -E -b -W -Q \
    "SET QUOTED_IDENTIFIER ON; SET NOCOUNT ON; UPDATE core.instance_nodes SET snooze_count=0, snooze_until=NULL WHERE id='$NID';" >/dev/null 2>&1
  # 兼容节点已被 snooze 到上限的情况：重置全部未删除节点的计数
  sqlcmd -S "(localdb)\$FT_INSTANCE" -d "$FT_DB" -E -b -W -Q \
    "SET QUOTED_IDENTIFIER ON; SET NOCOUNT ON; UPDATE core.instance_nodes SET snooze_count=0, snooze_until=NULL WHERE deleted_at IS NULL AND snooze_count>=3;" >/dev/null 2>&1
  check "稍后提醒" "$(post flow_snooze node_id=$NID minutes=30)" '"ok":true'
  check "节点改期" "$(post flow_node_plan node_id=$NID planned_at='2026-12-20 10:00:00')" '"ok":true'
  check "流转审计" "$(post flow_transitions id=$IID)" '"ok":true'
else
  echo "  SKIP 节点相关测试（无可用任务/节点，请先创建任务）"
fi

echo ""
echo "==== 结果: PASS=$pass FAIL=$fail ===="
[ "$fail" -eq 0 ]
