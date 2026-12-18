#!/usr/bin/env bash
# ============================================================================
# FreightTracker 本机软件本体压力测试一键脚本
#
# 安全边界（硬性）：只压本机 LocalDB / PipeBridge / 内嵌 Tomcat / Servlet / Store。
# 脚本开头强制检查：classpath、环境变量、传入参数中若出现任何外部服务地址
# （www.example.com、sql.example.com 等）立即报错退出。
#
# 用法：
#   bash build/stress.sh                       # 复用已运行的本机服务
#   bash build/stress.sh -Dstress.threads=32   # 覆盖线程数等参数
#
# 前置：本机服务已启动且 http://127.0.0.1:8765/health 返回 200。
# 退出码：0 = 全部阶段 PASS；1 = 有阶段 FAIL 或服务未就绪；2 = 配置/编译错误。
# ============================================================================
set -uo pipefail

cd "$(dirname "$0")/.."

# ---------- 0/3 安全门禁：禁止任何外部服务地址出现在代码路径或环境变量 ----------
EXTERNAL_HOSTS="www.example.com sql.example.com"
ENV_DUMP="$(env 2>/dev/null)"
CFG_DUMP="${CLASSPATH:-} ${JAVA_TOOL_OPTIONS:-} ${_JAVA_OPTIONS:-} ${PWD:-} $*"
ENV_LOWER="$(printf '%s' "$ENV_DUMP" | tr '[:upper:]' '[:lower:]')"
CFG_LOWER="$(printf '%s' "$CFG_DUMP" | tr '[:upper:]' '[:lower:]')"
for host in $EXTERNAL_HOSTS; do
  case "$ENV_LOWER$CFG_LOWER" in
    *"$host"*)
      echo "安全边界违规：检测到外部服务地址 [$host] 出现在环境变量或代码路径中，拒绝运行。" >&2
      echo "本压测只允许访问本机 127.0.0.1 的 LocalDB / Tomcat，禁止访问任何外部服务。" >&2
      exit 1
      ;;
  esac
done
echo "安全门禁 PASS：未检测到外部服务地址（www.example.com / sql.example.com）"

# ---------- 1/3 检查本机服务就绪 ----------
BASE="${BASE:-http://127.0.0.1:8765}"
HEALTH_CODE="$(curl -s -o /dev/null -w '%{http_code}' --max-time 5 "$BASE/health" || true)"
if [ "$HEALTH_CODE" != "200" ]; then
  echo "本机服务未就绪：$BASE/health 返回 [$HEALTH_CODE]（期望 200）。" >&2
  echo "请先启动本机应用，例如：" >&2
  echo '  java -Dft.app=app -Dft.home="$APPDATA/FreightTracker" -cp "build/classes;app/lib/*" ft.app.Server --no-browser' >&2
  exit 1
fi
echo "本机服务就绪：$BASE/health = 200"

# ---------- 2/3 编译测试类（不触碰生产代码） ----------
JAVAC="${JAVAC:-javac}"
JAVA="${JAVA:-java}"
CP="build/classes;app/lib/*"
STRESS_CP="build/stress-classes;build/classes;app/lib/*"
mkdir -p build/stress-classes
echo "== 编译 tests/LocalStressTest.java =="
"$JAVAC" -encoding UTF-8 -cp "$CP" -d build/stress-classes tests/LocalStressTest.java || {
  echo "编译失败。" >&2
  exit 2
}

# ---------- 3/3 运行并输出中文结构化报告 ----------
echo "== 运行本机压力测试 =="
"$JAVA" -cp "$STRESS_CP" LocalStressTest "$@"
