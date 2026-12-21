#!/usr/bin/env bash
# ============================================================================
# FreightTracker CLI 自动化验证（纯本地命令；不访问任何远端服务）
#
# 前置：已执行 build/package.sh，且目标配置目录对应的本地数据库已初始化。
# 用法：
#   bash build/cli-test.sh
#   FT_HOME=/path/to/FreightTracker bash build/cli-test.sh   # 指定配置目录
#
# 覆盖：help / status / config 敏感项打码 / import-key（原始 96 字节与
#       ft-key-v1 文本、拒绝覆盖已有不同密钥）/ backup / 未知命令退出码。
# ============================================================================
set -uo pipefail

cd "$(dirname "$0")/.."

APP_DIR="$PWD/dist/FreightTracker/app"
RUNTIME_JAVA="$PWD/dist/FreightTracker/runtime/bin/java.exe"
JAVA="${FT_JAVA:-$RUNTIME_JAVA}"
if [ ! -x "$JAVA" ]; then
  JAVA="$(command -v java 2>/dev/null || true)"
fi
if [ -z "$JAVA" ] || [ ! -x "$JAVA" ]; then
  echo "找不到 Java：请先执行 build/package.sh 或安装 JDK 25" >&2
  exit 2
fi
if [ ! -f "$APP_DIR/ft.jar" ]; then
  echo "找不到 $APP_DIR/ft.jar，请先执行 build/package.sh" >&2
  exit 2
fi

winpath() {
  # 已经是 Windows 盘符路径时原样返回；cygpath 只用于 POSIX 路径转换
  case "$1" in
    [A-Za-z]:[\\/]*) printf '%s' "$1" ;;
    *) if command -v cygpath >/dev/null 2>&1; then cygpath -m "$1"; else printf '%s' "$1"; fi ;;
  esac
}

APP_M="$(winpath "$APP_DIR")"
APPDATA_ROOT="${FT_APPDATA:-${APPDATA:-$HOME}}"
FT_HOME="${FT_HOME:-$APPDATA_ROOT/FreightTracker}"

PASS=0
FAIL=0
ok()  { PASS=$((PASS+1)); printf '  \033[32mPASS\033[0m %s\n' "$1"; }
bad() { FAIL=$((FAIL+1)); printf '  \033[31mFAIL\033[0m %s\n' "$1"; }
contains() {
  case "$2" in *"$3"*) ok "$1" ;; *) bad "$1（未找到：$3）" ;; esac
}
notcontains() {
  case "$2" in *"$3"*) bad "$1（意外出现：$3）" ;; *) ok "$1" ;; esac
}
check_rc() {
  if [ "$2" = "$3" ]; then ok "$1（退出码 $3）"; else bad "$1（期望退出码 $2，实际 $3）"; fi
}

# 以指定配置目录执行 CLI，结果写入 OUT，退出码写入 RC
run_cli() {
  local home="$1"; shift
  local home_m
  home_m="$(winpath "$home")"
  OUT="$("$JAVA" -Dfile.encoding=UTF-8 -Dstdout.encoding=UTF-8 -Dstderr.encoding=UTF-8 "-Dft.home=$home_m" "-Dft.app=$APP_M" -cp "$APP_M/ft.jar;$APP_M/lib/*" ft.app.Cli "$@" 2>&1)"
  RC=$?
}

TMP="$(mktemp -d 2>/dev/null || echo "/tmp/ft-cli-test.$$")"
mkdir -p "$TMP"
cleanup() { find "$TMP" -mindepth 1 -delete 2>/dev/null || true; rmdir "$TMP" 2>/dev/null || true; }
trap cleanup EXIT

echo "== 1 help =="
run_cli "$FT_HOME" help
check_rc "help 退出码" 0 "$RC"
contains "help 含 status" "$OUT" "status"
contains "help 含 import-key" "$OUT" "import-key"
contains "help 含 backup" "$OUT" "backup"

echo "== 2 status =="
run_cli "$FT_HOME" status
check_rc "status 退出码" 0 "$RC"
contains "status 含版本行" "$OUT" "应用版本"
contains "status 含独立本地版" "$OUT" "独立本地版"
contains "status 本地数据库正常" "$OUT" "正常"

echo "== 3 config 敏感项打码 =="
MASK_HOME="$TMP/mask-home"
mkdir -p "$MASK_HOME"
printf '%s\n' 'api.key=super-secret-token' 'db.name=FreightTracker' > "$MASK_HOME/app.properties"
run_cli "$MASK_HOME" config
check_rc "config 退出码" 0 "$RC"
contains "api.key 已打码" "$OUT" "api.key = ****"
notcontains "config 不泄露明文敏感值" "$OUT" "super-secret-token"

echo "== 4 import-key =="
KEY_HOME="$TMP/key-home"
mkdir -p "$KEY_HOME"
WIN_TMP="$(winpath "$TMP")"
python - "$TMP" <<'PY'
import base64, os, sys
tmp = sys.argv[1]
k1 = bytes((i + 1) % 256 for i in range(96))
k2 = bytes((255 - i) % 256 for i in range(96))
open(os.path.join(tmp, 'key1.bin'), 'wb').write(k1)
open(os.path.join(tmp, 'key2.bin'), 'wb').write(k2)
open(os.path.join(tmp, 'key2.txt'), 'w', encoding='ascii').write(
    'ft-key-v1:' + base64.urlsafe_b64encode(k2).decode('ascii').rstrip('='))
PY
run_cli "$KEY_HOME" import-key "$WIN_TMP/key1.bin"
check_rc "import-key 原始 96 字节" 0 "$RC"
contains "import-key 成功提示" "$OUT" "导入成功"
if [ "$(wc -c < "$KEY_HOME/offline.keyring")" = "108" ]; then ok "offline.keyring 文件已生成（108 字节）"; else bad "offline.keyring 文件大小不正确"; fi
run_cli "$KEY_HOME" import-key "$WIN_TMP/key2.bin"
check_rc "已有不同密钥时拒绝覆盖" 1 "$RC"
contains "拒绝覆盖提示" "$OUT" "拒绝覆盖"
if [ "$(wc -c < "$KEY_HOME/offline.keyring")" = "108" ]; then ok "拒绝覆盖后原密钥库保持不变"; else bad "拒绝覆盖后原密钥库被改动"; fi
KEY_HOME2="$TMP/key-home2"
mkdir -p "$KEY_HOME2"
run_cli "$KEY_HOME2" import-key "$WIN_TMP/key2.txt"
check_rc "import-key ft-key-v1 文本" 0 "$RC"
if [ "$(wc -c < "$KEY_HOME2/offline.keyring")" = "108" ]; then ok "ft-key-v1 解码结果正确"; else bad "ft-key-v1 解码结果不一致"; fi

echo "== 5 backup =="
BAK_DIR="$TMP/backup"
mkdir -p "$BAK_DIR"
run_cli "$FT_HOME" backup "$(winpath "$BAK_DIR")"
check_rc "backup 退出码" 0 "$RC"
contains "backup 完成提示" "$OUT" "备份完成"
BAK_FILE="$(find "$BAK_DIR" -maxdepth 1 -name '*.bak' -type f | head -1)"
if [ -n "$BAK_FILE" ] && [ -s "$BAK_FILE" ]; then ok "生成非空备份文件 $(basename "$BAK_FILE")"; else bad "未生成有效备份文件"; fi

echo "== 6 未知命令 =="
run_cli "$FT_HOME" no-such-command
check_rc "未知命令退出码" 2 "$RC"
contains "未知命令提示" "$OUT" "未知命令"

echo
echo "==== 结果: PASS=$PASS FAIL=$FAIL ===="
[ "$FAIL" = "0" ] || exit 1
