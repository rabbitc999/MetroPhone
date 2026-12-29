#!/bin/sh
# MetroAndroid/build.sh —— 一键构建与打包发行产物。
#
# 用法（在本目录跑，Git Bash / MSYS2 / Linux / macOS 均可）：
#   sh build.sh               构建地图前端与 16 城线网、full debug/release APK，汇总到 dist/
#   sh build.sh --gate        构建前先跑离线回归检查（tools/regression_check.py --no-build）
#   sh build.sh --online      Gradle 不加 --offline（需要联网拉依赖时用）
#   sh build.sh --no-bundle   不生成整包 zip
#   sh build.sh --help
#
# 阶段（开始前先检测 JDK / Python / Node，自动纠正指向 bin 的 JAVA_HOME）：
#   1. 地图资源：node map/build.mjs，生成 assets/html/map.js 与 assets/map/ 16 城线网。
#   2. Android：./gradlew :app:assembleFullDebug :app:assembleFullRelease（默认 --offline）。
#   3. 汇总到 dist/，并生成 SHA256SUMS.txt 与整包 zip：
#        dist/MetroView-<version>-full-debug.apk     debug 安装包
#        dist/MetroView-<version>-full-release.apk   release 安装包
#        dist/map/<城市>地铁.json                     16 城线网 JSON
#        dist/SHA256SUMS.txt                          dist 内全部产物的 SHA-256 清单
#        dist/MetroView-<version>-bundle.zip          安装包 + 线网 JSON + 校验清单 + 文档
#
# 前置：Android Studio / JDK 11+ / Android SDK 35 / Node.js 22.13+ / Python 3。
# 只清理本脚本管理的旧产物，dist/ 里其它文件（如 release-notes-*.md）不受影响。

set -eu

root=$(CDPATH= cd -- "$(dirname -- "$0")" && pwd) || exit 2
cd "$root" || exit 2

run_gate=0
online=0
no_bundle=0
while [ "$#" -gt 0 ]; do
    case "$1" in
    --gate) run_gate=1 ;;
    --online) online=1 ;;
    --no-bundle) no_bundle=1 ;;
    -h | --help)
        awk 'NR > 1 && /^#/ { sub(/^# ?/, ""); print; next } NR > 1 { exit }' "$0"
        exit 0
        ;;
    *)
        echo "未知参数：$1（用 --help 看用法）" >&2
        exit 2
        ;;
    esac
    shift
done

have() { command -v "$1" >/dev/null 2>&1; }

dist="$root/dist"
mkdir -p "$dist/map"
# 只清理本脚本管理的旧产物与旧线网副本，避免误删用户放在 dist/ 里的其它文件。
# Windows 上杀毒/索引器偶尔短暂占用产物，清理失败先放过，后续 cp 仍会校验能否写入。
rm -f "$dist"/MetroView-*.apk "$dist"/MetroView-*-bundle.zip "$dist"/SHA256SUMS.txt 2>/dev/null || true
rm -f "$dist/map"/*.json "$dist/map"/*.bmetro 2>/dev/null || true

# ---- Python：Windows 商店的 python3 可能只是占位存根，需实际执行一次 ----
py=''
for candidate in python3 python py; do
    if have "$candidate" && "$candidate" -c 'pass' >/dev/null 2>&1; then
        py=$candidate
        break
    fi
done
if [ -z "$py" ]; then
    echo "未找到可用 Python：装 Python 3 后重试" >&2
    exit 2
fi

# ---- 从 app/build.gradle.kts 读取版本 ----
version=$("$py" - "$root/app/build.gradle.kts" <<'PY'
import re, sys
text = open(sys.argv[1], encoding='utf-8').read()
m = re.search(r'versionName\s*=\s*"([^"]+)"', text)
if not m:
    raise SystemExit('app/build.gradle.kts 缺少 versionName')
print(m.group(1))
PY
)
echo "版本：$version"

# ---- Node：map/build.mjs 需要 22.13+ 内置的 stripTypeScriptTypes ----
if ! have node || ! node -e "require('node:module').stripTypeScriptTypes" >/dev/null 2>&1; then
    echo "未找到 Node.js 22.13+：构建地图前端需要 node map/build.mjs" >&2
    exit 2
fi

# ---- JDK：自动纠正指到 bin 的 JAVA_HOME，否则 Gradle 报 invalid directory ----
java_exe=java
case "$(uname -s 2>/dev/null)" in
MINGW* | MSYS* | CYGWIN* | Windows_NT) java_exe=java.exe ;;
esac
if [ -n "${JAVA_HOME:-}" ]; then
    if [ -x "$JAVA_HOME/bin/$java_exe" ]; then
        :
    elif [ -x "$JAVA_HOME/../bin/$java_exe" ]; then
        JAVA_HOME=$(CDPATH= cd -- "$JAVA_HOME/.." && pwd)
    else
        echo "JAVA_HOME 无效：$JAVA_HOME（应指向 JDK 根目录，不是 bin）" >&2
        exit 2
    fi
elif have "$java_exe"; then
    java_bin=$(command -v "$java_exe")
    JAVA_HOME=$(CDPATH= cd -- "$(dirname "$java_bin")/.." && pwd)
else
    for base in "/c/Program Files/Java" "/c/Program Files/Android/Android Studio/jbr" "/c/Program Files/Eclipse Adoptium"; do
        if [ -x "$base/bin/$java_exe" ]; then
            JAVA_HOME=$base
            break
        fi
        for jdk in "$base"/jdk-*; do
            if [ -x "$jdk/bin/$java_exe" ]; then
                JAVA_HOME=$jdk
                break 2
            fi
        done
    done
fi
if [ -z "${JAVA_HOME:-}" ] || [ ! -x "$JAVA_HOME/bin/$java_exe" ]; then
    echo "未找到可用 JDK：设置 JAVA_HOME 为 JDK 根目录" >&2
    exit 2
fi
export JAVA_HOME

# ---- 可选离线回归门禁 ----
if [ "$run_gate" -eq 1 ]; then
    echo "== 0/3 回归门禁 =="
    "$py" tools/regression_check.py --no-build
fi

# ---- 1/3 地图前端与线网资源 ----
echo "== 1/3 构建地图资源 =="
node map/build.mjs

# ---- 2/3 构建 full debug / release APK ----
echo "== 2/3 构建 Android full debug / release APK =="
gradle=./gradlew
[ -x "$gradle" ] || gradle=gradlew.bat
gradle_opts="--console=plain"
[ "$online" -eq 0 ] && gradle_opts="$gradle_opts --offline"
# shellcheck disable=SC2086
"$gradle" :app:assembleFullDebug :app:assembleFullRelease $gradle_opts

apk_debug_src="$root/app/build/outputs/apk/full/debug/app-full-debug.apk"
apk_release_src="$root/app/build/outputs/apk/full/release/app-full-release.apk"
[ -f "$apk_debug_src" ] || { echo "未找到 debug APK：$apk_debug_src" >&2; exit 1; }
[ -f "$apk_release_src" ] || { echo "未找到 release APK：$apk_release_src" >&2; exit 1; }

# ---- 3/3 汇总到 dist/ 并生成校验清单与整包 ----
echo "== 3/3 汇总到 dist/ =="
apk_debug_out="$dist/MetroView-$version-full-debug.apk"
apk_release_out="$dist/MetroView-$version-full-release.apk"
cp "$apk_debug_src" "$apk_debug_out"
cp "$apk_release_src" "$apk_release_out"
for data in "$root"/map/json/*.json "$root"/map/json/*.bmetro; do
    [ -f "$data" ] || continue
    cp "$data" "$dist/map/"
done
map_count=$(find "$dist/map" -maxdepth 1 -type f | wc -l | tr -d ' ')
[ "$map_count" -gt 0 ] || { echo "map/json 下没有线网数据文件" >&2; exit 1; }
echo "已产出：$apk_debug_out"
echo "已产出：$apk_release_out"
echo "已产出：$dist/map/（$map_count 个线网文件）"

if [ "$no_bundle" -eq 0 ]; then
    "$py" - "$dist" "$version" "$root" <<'PY'
import hashlib
import pathlib
import sys
import zipfile

dist, version, root = map(pathlib.Path, sys.argv[1:])
bundle = dist / f"MetroView-{version}-bundle.zip"

def files():
    return sorted(
        (p for p in dist.rglob("*")
         if p.is_file() and p.name != "SHA256SUMS.txt" and p.name != bundle.name),
        key=lambda p: p.relative_to(dist).as_posix(),
    )

loose = files()
(dist / "SHA256SUMS.txt").write_text(
    "".join(
        f"{hashlib.sha256(p.read_bytes()).hexdigest()}  {p.relative_to(dist).as_posix()}\n"
        for p in loose
    ),
    encoding="utf-8",
)
print(f"已产出：{dist / 'SHA256SUMS.txt'}")

written = set()
with zipfile.ZipFile(bundle, "w", zipfile.ZIP_DEFLATED) as archive:
    for p in loose:
        name = p.relative_to(dist).as_posix()
        compress = zipfile.ZIP_STORED if p.suffix.lower() in {".apk", ".zip"} else zipfile.ZIP_DEFLATED
        archive.write(p, name, compress_type=compress)
        written.add(name)
    archive.write(dist / "SHA256SUMS.txt", "SHA256SUMS.txt")
    for rel in ("README.md", "LICENSE", f"dist/release-notes-{version}.md"):
        source = root / rel
        if source.is_file() and source.name not in written:
            archive.write(source, source.name)
print(f"已产出：{bundle}")
PY
    bundle="$dist/MetroView-$version-bundle.zip"
else
    "$py" - "$dist" <<'PY'
import hashlib
import pathlib
import sys

dist = pathlib.Path(sys.argv[1])
loose = sorted(
    (p for p in dist.rglob("*") if p.is_file() and p.name != "SHA256SUMS.txt"),
    key=lambda p: p.relative_to(dist).as_posix(),
)
(dist / "SHA256SUMS.txt").write_text(
    "".join(
        f"{hashlib.sha256(p.read_bytes()).hexdigest()}  {p.relative_to(dist).as_posix()}\n"
        for p in loose
    ),
    encoding="utf-8",
)
print(f"已产出：{dist / 'SHA256SUMS.txt'}")
PY
fi

echo
echo "== 产物清单 =="
ls -lh "$dist"
