#!/bin/sh
# MetroAndroid/ci.sh —— 发版前 CI 门禁（与 .github/workflows/ci.yml 共用入口）。
#
# 用法（Git Bash / MSYS2 / Linux / macOS）：
#   sh ci.sh               本地默认离线，复用已有 Gradle 依赖缓存
#   sh ci.sh --online      允许 Gradle 联网拉依赖（CI 或首次运行用）
#   sh ci.sh --help
#
# 执行与 GitHub Actions 相同的 9 步回归，任何一步失败都以非零码退出。

set -eu

root=$(CDPATH= cd -- "$(dirname -- "$0")" && pwd) || exit 2
cd "$root" || exit 2

online=0
while [ "$#" -gt 0 ]; do
    case "$1" in
    --online) online=1 ;;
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

# Windows 控制台默认编码不是 UTF-8，脚本与子进程统一走 UTF-8。
PYTHONUTF8=1
PYTHONIOENCODING=utf-8
export PYTHONUTF8 PYTHONIOENCODING

# JAVA_HOME 可能被误设成 ...\bin，自动纠正到 JDK 根目录。
if [ -n "${JAVA_HOME:-}" ]; then
    case "$JAVA_HOME" in
    */bin | */bin/) JAVA_HOME=$(dirname "$JAVA_HOME"); export JAVA_HOME ;;
    esac
fi

py=''
for candidate in python3 python py; do
    if command -v "$candidate" >/dev/null 2>&1 && "$candidate" -c 'pass' >/dev/null 2>&1; then
        py=$candidate
        break
    fi
done
if [ -z "$py" ]; then
    echo "未找到可用 Python：装 Python 3 后重试" >&2
    exit 2
fi

if [ "$online" -eq 1 ]; then
    REGRESSION_ONLINE=1
    export REGRESSION_ONLINE
fi

exec "$py" tools/regression_check.py --no-build
