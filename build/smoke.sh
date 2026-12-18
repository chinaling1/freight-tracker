#!/usr/bin/env bash
# ============================================================================
# FreightTracker 打包产物冒烟测试（HTTP 端到端）
#
# 前置：已执行 build/package.sh，且 dist/FreightTracker/FreightTracker.exe 正在运行
#       （或本脚本以 --start 启动它）。
#
# 用法：
#   bash build/smoke.sh                 # 复用已运行实例
#   bash build/smoke.sh --start         # 自行启动并在结束后关闭
#   bash build/smoke.sh --password XXXX # 指定管理员口令（默认从 initial-admin.txt / 传入）
#
# 退出码：0 = 全部断言通过；1 = 有失败项。
# ============================================================================
set -uo pipefail

cd "$(dirname "$0")/.."

BASE="${BASE:-http://127.0.0.1:8765}"
JAR_DIR="$PWD/dist/FreightTracker"
EXE="$JAR_DIR/FreightTracker.exe"
COOKIE="build/smoke-cookies.txt"
FT_HOME="${FT_HOME:-${APPDATA:-$HOME}/FreightTracker}"
LOG="$FT_HOME/logs/app.log"

START=0
PASSWORD=""
while [ $# -gt 0 ]; do
  case "$1" in
    --start) START=1 ;;
    --password) PASSWORD="$2"; shift ;;
    *) echo "unknown arg: $1"; exit 2 ;;
  esac
  shift
done

PASS=0
FAIL=0
ok()   { PASS=$((PASS+1)); printf '  \033[32mPASS\033[0m %s\n' "$1"; }
bad()  { FAIL=$((FAIL+1)); printf '  \033[31mFAIL\033[0m %s\n' "$1"; }
check(){ if [ "$2" = "$3" ]; then ok "$1 ($3)"; else bad "$1 (期望 $3，实际 $2)"; fi; }
# 注意：不能用 `printf ... | grep -q`——本脚本开了 `set -o pipefail`，而 grep -q 命中后
# 会立刻退出，导致 printf 收到 SIGPIPE，整条管道被判为失败，于是「明明包含却报未找到」。
# 该坑在 build/package.sh 里已踩过一次（unzip | grep -q）。这里改用 case 做纯字符串匹配，
# 既无子进程也无管道，行为确定。
contains(){ case "$2" in *"$3"*) ok "$1" ;; *) bad "$1 (未找到: $3)" ;; esac; }
notcontains(){ case "$2" in *"$3"*) bad "$1 (意外出现: $3)" ;; *) ok "$1" ;; esac; }

code()  { curl -s -o /dev/null -w '%{http_code}' --max-time 20 "$@"; }
body()  { curl -s --max-time 20 "$@"; }
loc()   { curl -s -o /dev/null -w '%{redirect_url}' --max-time 20 "$@"; }

PID=""
cleanup() {
  if [ -n "$PID" ]; then kill "$PID" 2>/dev/null || true; fi
}
trap cleanup EXIT

if [ "$START" = "1" ]; then
  [ -f "$EXE" ] || { echo "找不到 $EXE，请先执行 build/package.sh"; exit 2; }
  echo "== 启动打包产物 =="
  "$EXE" --no-browser &
  PID=$!
fi

echo "== 等待服务就绪 =="
LOG_START=0
[ -f "$LOG" ] && LOG_START=$(wc -l < "$LOG")
READY=0
for i in $(seq 1 40); do
  if [ "$(code "$BASE/health")" = "200" ]; then READY=1; echo "  ready after ${i}s"; break; fi
  sleep 1
done
[ "$READY" = "1" ] || { echo "服务未就绪，日志尾部："; tail -30 "$LOG" 2>/dev/null; exit 1; }

if [ -z "$PASSWORD" ]; then
  CRED="$FT_HOME/initial-admin.txt"
  if [ -f "$CRED" ]; then
    # 注意：不能写成 `tr -d '\r\n' < "$CRED" | awk '{print $NF}'`。
    # 去掉换行会把多行并成一行，最后一个字段变成「生成时间: 2026-12-07 23:25:52」
    # 里的时间戳（实测 8 位），用它登录必然失败，且失败现象是「登录后仍被 302 拦截」，
    # 极易误判成程序故障。这里按「口令」行的冒号右侧取值。
    PASSWORD="$(awk -F: '/^[[:space:]]*口令/{gsub(/^[[:space:]]+|[[:space:]\r]+$/,"",$2); print $2; exit}' "$CRED")"
  fi
fi
if [ -z "$PASSWORD" ]; then
  echo "未找到管理员口令：请用 --password 指定，或先执行 FreightTracker.exe --reset-admin"
  exit 2
fi

rm -f "$COOKIE"

echo "== 1 健康检查 =="
H="$(body "$BASE/health")"
check "GET /health" "$(code "$BASE/health")" "200"
contains "health.ok=true" "$H" '"ok":true'
contains "health.db=1" "$H" '"db":1'

echo "== 2 未登录拦截 =="
check "GET / 未登录 -> 302" "$(code "$BASE/")" "302"
check "GET /customers 未登录 -> 302" "$(code "$BASE/customers")" "302"
check "GET /login -> 200" "$(code "$BASE/login")" "200"
contains "登录页含表单" "$(body "$BASE/login")" 'name="password"'

echo "== 3 登录 =="
L="$(loc -c "$COOKIE" -d "username=admin&password=wrong-password" "$BASE/login")"
# 失败时是 /login?error=...，用精确比对而不是 contains：
# contains "$BASE/" 会被任何指向本机的重定向满足，等于没断言。
check "错误口令跳回 /login" "$L" "$BASE/login"
L="$(loc -c "$COOKIE" -b "$COOKIE" -d "username=admin&password=$PASSWORD" "$BASE/login")"
check "正确口令跳转 /" "$L" "$BASE/"

echo "== 4 页面与 JSP 渲染 =="
for p in / /customers /contacts /admin/config /flow; do
  check "GET $p" "$(code -b "$COOKIE" "$BASE$p")" "200"
done
D="$(body -b "$COOKIE" "$BASE/")"
contains "概览页含应用名" "$D" "FreightTracker"
C="$(body -b "$COOKIE" "$BASE/customers")"
contains "客户列表含表头" "$C" "客户"
F="$(body -b "$COOKIE" "$BASE/flow")"
contains "流程页含任务看板" "$F" "任务看板"
check "已移除 /sync -> 404" "$(code -b "$COOKIE" "$BASE/sync")" "404"
check "已移除 /update -> 404" "$(code -b "$COOKIE" "$BASE/update")" "404"

echo "== 5 业务写入（新增 / 乐观锁 / 软删除） =="
CODE="SMOKE$(date +%H%M%S)"
L="$(loc -b "$COOKIE" -c "$COOKIE" \
      --data-urlencode "act=save" \
      --data-urlencode "code=$CODE" \
      --data-urlencode "name=冒烟测试客户" \
      --data-urlencode "status=potential" \
      "$BASE/customers")"
contains "新增客户后跳回列表" "$L" "/customers"
C="$(body -b "$COOKIE" "$BASE/customers?q=$CODE")"
# 注意：列表页会把搜索词回显在搜索框里，直接断言客户编码会误判。
# 因此一律以「编辑链接 act=edit&id=...」是否出现作为行是否存在的判据。
ID="$(printf '%s' "$C" | grep -oE 'act=edit&id=[A-Za-z0-9]+' | head -1 | sed 's/.*id=//')"
RV=""
if [ -n "$ID" ]; then
  ok "列表出现新客户（id=$ID）"
  E="$(body -b "$COOKIE" "$BASE/customers?act=edit&id=$ID")"
  RV="$(printf '%s' "$E" | grep -oE 'name="row_version" value="[0-9]+"' | head -1 | grep -oE '[0-9]+')"
  [ -n "$RV" ] && ok "解析到 row_version=$RV" || bad "编辑页未找到 row_version"
fi
if [ -n "$ID" ] && [ -n "$RV" ]; then
  STALE=$((RV-1))
  # 失败时是 302 + flash，必须跟随重定向才能看到提示文字
  R="$(body -L -b "$COOKIE" -c "$COOKIE" \
        --data-urlencode "act=save" \
        --data-urlencode "id=$ID" \
        --data-urlencode "row_version=$STALE" \
        --data-urlencode "code=$CODE" \
        --data-urlencode "name=冒烟测试客户-改" \
        --data-urlencode "status=potential" \
        "$BASE/customers")"
  contains "过期 row_version 被乐观锁拒绝" "$R" "乐观锁"
  L="$(loc -b "$COOKIE" -c "$COOKIE" --data-urlencode "act=save" \
        --data-urlencode "id=$ID" --data-urlencode "row_version=$RV" \
        --data-urlencode "code=$CODE" --data-urlencode "name=冒烟测试客户-改" \
        --data-urlencode "status=potential" "$BASE/customers")"
  contains "正确 row_version 更新成功" "$L" "/customers"
  C="$(body -b "$COOKIE" "$BASE/customers?q=$CODE")"
  contains "更新已生效" "$C" "冒烟测试客户-改"
  L="$(loc -b "$COOKIE" -c "$COOKIE" --data-urlencode "act=delete" \
        --data-urlencode "id=$ID" "$BASE/customers")"
  contains "软删除跳转" "$L" "/customers"
  C="$(body -b "$COOKIE" "$BASE/customers?q=$CODE")"
  notcontains "列表中已消失" "$C" "act=edit&id=$ID"
else
  bad "未能解析 id / row_version（页面结构可能已变更）"
fi

echo "== 6 权限边界 =="
check "未登录访问 /admin/config -> 302" "$(code "$BASE/admin/config")" "302"

echo "== 7 日志无异常 =="
# 只检查本次运行新增的日志行：app.log 是追加写入的，历史故障不能算在本次头上。
if [ -f "$LOG" ]; then
  T="$(tail -n +$((LOG_START+1)) "$LOG")"
  if printf '%s' "$T" | grep -qE "Exception in thread|SEVERE|java\.lang\.[A-Za-z]+Error|NoSuchMethodError|NoClassDefFoundError"; then
    bad "日志中存在异常"
    printf '%s\n' "$T" | grep -nE "Exception in thread|SEVERE|java\.lang\.[A-Za-z]+Error|NoSuchMethodError|NoClassDefFoundError" | head -10
  else
    ok "日志无异常（本次新增 $(( $(wc -l < "$LOG") - LOG_START )) 行）"
  fi
else
  bad "日志文件不存在: $LOG"
fi

echo
echo "==== 结果: PASS=$PASS FAIL=$FAIL ===="
[ "$FAIL" = "0" ] || exit 1
