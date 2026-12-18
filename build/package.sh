#!/usr/bin/env bash
# ============================================================================
# FreightTracker packaging script (standard build pipeline)
#   1. javac compile            -> build/classes
#   2. jar with Class-Path      -> dist/input/ft.jar
#   3. collect deps & resources -> dist/input/{lib,sql,webapp}
#   4. jlink trimmed runtime    -> dist/runtime
#   5. jpackage app-image       -> dist/FreightTracker (portable form)
#   6. optional: Setup installer when WiX is available
#
# Usage: bash build/package.sh [version]
#
# NOTE: relative paths only. When the project path contains non-ASCII
#       characters, Windows JDK tools fail to resolve UTF-8 absolute paths
#       passed from Git Bash (symptom: -cp ignored, "package does not exist").
# ============================================================================
set -euo pipefail

cd "$(dirname "$0")/.."

JDK="${JDK:-D:/Program Files/Java/jdk-25}"
VERSION="${1:-1.0.0}"
NAME="FreightTracker"
DIST="dist"
INPUT="$DIST/input"
RUNTIME="$DIST/runtime"
CLASSES="build/classes"

JAVAC="$JDK/bin/javac.exe"
JAR="$JDK/bin/jar.exe"
JLINK="$JDK/bin/jlink.exe"
JPACKAGE="$JDK/bin/jpackage.exe"

# 模块集由 jdeps 实测得出（--print-module-deps --multi-release 17），不是猜测：
#   tomcat-embed-el   -> java.desktop        (java.beans)
#   ecj               -> java.compiler       (Jasper 的 JDT 编译器)
#   mssql-jdbc        -> java.management, java.naming, java.security.jgss, java.sql
#   bcprov            -> java.naming, java.sql
#   自有代码           -> java.desktop(Swing/AWT), java.net.http, java.instrument, java.rmi
#   Tomcat 运行时      -> java.logging, java.xml, java.prefs
# 缺 java.security.jgss 会导致 Tomcat.createDefaultRealm 抛 NoClassDefFoundError。
MODULES="java.base,java.sql,java.desktop,java.logging,java.management,java.naming,java.net.http,java.compiler,java.xml,java.prefs,java.instrument,java.rmi,java.security.jgss,java.transaction.xa,jdk.unsupported,jdk.crypto.ec"

echo "== 0/7 preflight: 依赖冲突检查 =="
# 曾经踩过的坑：lib 里同时存在 servlet-api.jar(Servlet 3.x) 与 tomcat-embed-core(Servlet 4.0)，
# 两者都提供 javax.servlet.http.HttpServletRequest，类路径上先出现者胜出，
# 一旦命中 3.x 版本，Tomcat 9 运行时会抛
#   NoSuchMethodError: HttpServletRequest.getHttpServletMapping()
# 且该故障只在打包产物上出现（开发态通配符展开顺序不同），因此必须在打包前拦截。
SERVLET_PROVIDERS=""
for j in app/lib/*.jar; do
  # 注意：不能用 `unzip -l | grep -q`——grep -q 提前退出会让 unzip 收到 SIGPIPE，
  # 在 set -o pipefail 下整条管道被判为失败，导致检测永远为假。改为先取值再匹配。
  entries="$(unzip -Z1 "$j" 2>/dev/null || true)"
  case "$entries" in
    *"javax/servlet/http/HttpServletRequest.class"*) SERVLET_PROVIDERS="$SERVLET_PROVIDERS $j" ;;
  esac
done
COUNT=$(printf '%s' "$SERVLET_PROVIDERS" | wc -w)
if [ "$COUNT" -ne 1 ]; then
  echo "错误: javax.servlet.http.HttpServletRequest 必须有且仅有一个提供者，当前 $COUNT 个:"
  for j in $SERVLET_PROVIDERS; do echo "  - $j"; done
  exit 1
fi
sig="$(unzip -p $SERVLET_PROVIDERS javax/servlet/http/HttpServletRequest.class 2>/dev/null | strings || true)"
case "$sig" in
  *getHttpServletMapping*) echo "  servlet-api provider: $SERVLET_PROVIDERS (Servlet 4.0)" ;;
  *) echo "错误: $SERVLET_PROVIDERS 不是 Servlet 4.0（缺少 getHttpServletMapping）"; exit 1 ;;
esac

echo "== 1/6 compile =="
clean_dir() { [ -d "$1" ] || { mkdir -p "$1"; return; }; find "$1" -mindepth 1 -delete; }
clean_dir "$CLASSES"
"$JAVAC" -encoding UTF-8 -cp "app/lib/*" -d "$CLASSES" $(find app/src -name "*.java")

echo "== 2/6 prepare input dir =="
clean_dir "$DIST"
mkdir -p "$INPUT/lib" "$INPUT/sql" "$INPUT/webapp"

echo "== 3/6 main jar + resources =="
cp app/lib/*.jar "$INPUT/lib/"
cp app/sql/*.sql "$INPUT/sql/"
cp -r app/webapp/. "$INPUT/webapp/"

# jpackage has no --class-path option: dependencies must be declared by the
# main jar manifest Class-Path attribute. Manifest lines are limited to 72
# bytes, so long values must be wrapped with a leading space continuation.
CP=""
for j in "$INPUT"/lib/*.jar; do
  base="$(basename "$j")"
  CP="$CP lib/$base"
done
CP="${CP# }"

MANIFEST="build/manifest.txt"
{
  echo "Main-Class: ft.app.Server"
  printf 'Class-Path: '
  line=""
  for entry in $CP; do
    if [ -z "$line" ]; then
      line="$entry"
    elif [ $(( ${#line} + ${#entry} + 1 )) -le 68 ]; then
      line="$line $entry"
    else
      echo "$line"
      printf ' '
      line="$entry"
    fi
  done
  echo "$line"
} > "$MANIFEST"

"$JAR" --create --file "$INPUT/ft.jar" --manifest "$MANIFEST" -C "$CLASSES" .

echo "== 4/6 jlink trimmed runtime =="
"$JLINK" \
  --add-modules "$MODULES" \
  --strip-debug --no-header-files --no-man-pages \
  --compress=zip-6 \
  --output "$RUNTIME"

echo "== 5/6 jpackage app-image (portable) =="
# 注意：jpackage 的 $APPDIR 已经指向输入目录本身（即 ft.jar / lib / sql / webapp 的父目录），
#       因此 -Dft.app 必须是 $APPDIR，而不是 $APPDIR/app（否则会得到不存在的 .../app/app）。
# 堆上限必须显式给出：JVM 默认按物理内存的 1/4 分配最大堆，在 8GB 机器上可达 2GB，
# 桌面端根本用不到，反而会在内存紧张的机器上挤占 LocalDB 的缓冲池
# （实测：整机可用内存低于 1GB 时 LocalDB 抛 Msg 802「缓冲池内存不足」，
#   新连接登录被延迟，表现为页面长时间无响应）。
"$JPACKAGE" \
  --type app-image \
  --name "$NAME" \
  --app-version "$VERSION" \
  --input "$INPUT" \
  --main-jar ft.jar \
  --main-class ft.app.Server \
  --runtime-image "$RUNTIME" \
  --dest "$DIST" \
  --java-options '-Dft.app=$APPDIR' \
  --java-options '-Dfile.encoding=UTF-8' \
  --java-options '-XX:+UseSerialGC' \
  --java-options '-XX:TieredStopAtLevel=1' \
  --java-options '-Xss512k' \
  --java-options '-XX:+UseCompressedOops' \
  --java-options '-Xms64m' \
  --java-options '-Xmx512m'

echo "== 6/6 size report =="
APP="$DIST/$NAME"
if [ -d "$APP" ]; then
  # du 在 Windows/Git Bash 下按 512K 簇取整，会把体积严重高估；这里统计真实字节数。
  bytes() { find "$1" -type f -printf '%s\n' | awk '{s+=$1} END {printf "%.2f MB", s/1048576}'; }
  echo "total  : $(bytes "$APP")"
  echo "runtime: $(bytes "$APP/runtime")"
  echo "app    : $(bytes "$APP/app")"
  echo "exe    : $(ls -l "$APP/$NAME.exe" | awk '{print $5}') bytes"
  echo "files  : $(find "$APP" -type f | wc -l)"
fi

# ---- WiX 探测（MSI / Setup 依赖 WiX 3 的 candle.exe + light.exe）-------------
# WiX 可能装在以下任一位置，或已加入 PATH。
find_wix() {
  if command -v candle.exe >/dev/null 2>&1; then
    command -v candle.exe | xargs dirname
    return 0
  fi
  local c
  for c in \
    "${WIX_HOME:-}/bin" \
    "/c/Program Files (x86)/WiX Toolset v3.14/bin" \
    "/c/Program Files (x86)/WiX Toolset v3.11/bin" \
    "/c/Program Files/WiX Toolset v3.14/bin" \
    "/c/Program Files/WiX Toolset v3.11/bin"
  do
    if [ -f "$c/candle.exe" ]; then echo "$c"; return 0; fi
  done
  return 1
}

WIX_BIN=""
if WIX_BIN="$(find_wix)"; then
  echo "== 7/7 WiX detected: building MSI installer =="
  echo "  wix: $WIX_BIN"

  # 关键：jpackage 会把当前环境原样传给 candle/light。当宿主环境里存在超大变量
  # （实测 CODEBUDDY_MCP_CONFIG 约 25KB）时，Windows 无法为子进程分配环境块，
  # light.exe 启动即失败并返回退出码 216，日志里伴随 `xargs: environment is too large for exec`。
  # 因此 MSI 阶段用精简环境调用 jpackage，只保留 WiX 与 JDK 所需变量。
  JP_ENV=(
    -u CODEBUDDY_MCP_CONFIG
    -u CODEBUDDY_SKILL_DESC_MAX_OVERRIDES
    -u CODEBUDDY_SKILL_TIERS
    -u CODEBUDDY_SHELL_PREPEND_PATH
    -u WORKBUDDY_EXTRA_PATHS
    -u BAGGAGE
    -u WECOM_CLI_ADDITIONAL_HEADERS_AGENT_TICKET
  )

  # --win-upgrade-uuid 必须固定：MSI 依据它识别「同一产品的更高版本」，
  # 从而执行覆盖升级而不是并排安装。改动它会让用户升级后出现两份程序。
  # 固定值由本项目首次发布时确定，后续版本不得修改。
  UPGRADE_UUID="7C3E1A52-9B4D-4F08-A6C1-2D5E8B7A0F31"

  # 安装作用域：默认「每用户」（--win-per-user-install）。
  # 依据（均为实测，不是推测）：
  #   1. 目标用户是「没有计算机经验的人」，索要管理员密码是最大的安装障碍；
  #      每用户安装双击即完成，全程不弹 UAC。
  #   2. 本项目数据库是 SQL Server LocalDB，本身就是每用户实例
  #      （(localdb)\MSSQLLocalDB 属于当前登录用户），每机安装反而会出现
  #      「程序装好了，但数据库不在这个用户下」的错配。
  #   3. 每机安装在非提权会话下直接失败（实测）：
  #      Error 1925. You do not have sufficient privileges to complete this
  #      installation for all users of the machine.
  # 需要为所有用户安装时：FT_MSI_ALLUSERS=1 bash build/package.sh
  if [ "${FT_MSI_ALLUSERS:-0}" = "1" ]; then
    MSI_SCOPE=()
    MSI_TAG="-allusers"
    echo "  作用域: 每机（安装时需要管理员权限）"
  else
    MSI_SCOPE=(--win-per-user-install)
    MSI_TAG=""
    echo "  作用域: 每用户（无需管理员权限）"
  fi

  env "${JP_ENV[@]}" PATH="$WIX_BIN:$PATH" \
  "$JPACKAGE" \
    --type msi \
    --name "$NAME" \
    --app-version "$VERSION" \
    --input "$INPUT" \
    --main-jar ft.jar \
    --main-class ft.app.Server \
    --runtime-image "$RUNTIME" \
    --dest "$DIST" \
    --win-upgrade-uuid "$UPGRADE_UUID" \
    "${MSI_SCOPE[@]}" \
    --win-shortcut --win-menu \
    --win-menu-group "$NAME" \
    --description "FreightTracker 货运流程管理系统" \
    --vendor "FreightTracker" \
    --java-options '-Dft.app=$APPDIR' \
    --java-options '-Dfile.encoding=UTF-8' \
    --java-options '-XX:+UseSerialGC' \
    --java-options '-XX:TieredStopAtLevel=1' \
    --java-options '-Xss512k' \
    --java-options '-XX:+UseCompressedOops' \
    --java-options '-Xms64m' \
    --java-options '-Xmx512m'

  MSI="$(ls "$DIST"/*.msi 2>/dev/null | head -1 || true)"
  if [ -n "$MSI" ]; then
    # 两种作用域的产物文件名必须区分，否则同目录构建会互相覆盖。
    if [ -n "$MSI_TAG" ]; then
      mv "$MSI" "${MSI%.msi}${MSI_TAG}.msi"
      MSI="${MSI%.msi}${MSI_TAG}.msi"
    fi
    echo "  msi   : $MSI"
    echo "  size  : $(ls -l "$MSI" | awk '{print $5}') bytes"
    echo "  sha256: $(sha256sum "$MSI" | cut -d' ' -f1)"
  else
    echo "错误: MSI 未生成" >&2
    exit 1
  fi
else
  echo "== 7/7 WiX not found: MSI skipped =="
  echo "  安装包构建需要 WiX 3（candle.exe / light.exe）。"
  echo "  请双击 build/tools/WiX-3.14-安装器.exe 完成安装后重新运行本脚本。"
  echo "  （当前仅生成免安装的 app-image，可用 build/install.bat 安装）"
fi

echo "done: $DIST"
