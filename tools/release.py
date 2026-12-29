# -*- coding: utf-8 -*-
"""把打好的 release APK 发成 GitHub Release。

本机**没有 gh CLI**，但 Git 凭据管理器里存着能推 origin 的 token，
所以走 `git credential fill` 取凭据 + GitHub REST API，不需要额外配置。

前置：先出包
    ./gradlew assembleFullRelease

用法：
    python tools/release.py --tag v1.0.0 --notes-file notes.md --dry-run
    python tools/release.py --tag v1.0.0 --name "v1.0.0 - 更新说明" --notes-file notes.md

发布前默认先跑 CI 门禁（tools/regression_check.py --no-build），失败直接停止；
--skip-gate 仅用于紧急绕过。

versionName 与 tag 都是三段主版本，tag 去掉前缀 v 后须与 versionName 完全一致，每次发布同步递增版本号。
--dry-run 只校验：凭据能不能用、APK 在不在、tag 与版本口径对不对，不创建任何东西。
"""

import argparse
import json
import os
import re
import subprocess
import sys
import time
import urllib.error
import urllib.request

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
API = "https://api.github.com"
UA = "MetroAndroid-release/1.0"
# 1.3.1 起只发一个包：ocr / lite / tiny flavor 均已移除
FLAVORS = ["full"]


def git(*args):
    """在项目根目录执行 git 命令并返回标准输出。"""
    return subprocess.run(["git", "-C", ROOT] + list(args),
                          capture_output=True, text=True, check=True).stdout.strip()


def token():
    """从 Git 凭据管理器取 github.com 的密码（就是能推 origin 的那个 token）。"""
    p = subprocess.run(["git", "credential", "fill"],
                       input="protocol=https\nhost=github.com\n\n",
                       capture_output=True, text=True)
    cred = dict(l.split("=", 1) for l in p.stdout.strip().splitlines() if "=" in l)
    tok = cred.get("password", "")
    if not tok:
        raise SystemExit("拿不到 GitHub 凭据：git push 能用的话这里才有；"
                         "否则请手动在网页上发布。")
    return tok


def repo_slug():
    """从 git remote 地址解析 GitHub 仓库标识。"""
    url = git("remote", "get-url", "origin")
    m = re.search(r"github\.com[:/]([^/]+)/([^/.]+)", url)
    if not m:
        raise SystemExit("origin 不是 GitHub 仓库：%s" % url)
    return "%s/%s" % (m.group(1), m.group(2))


def apk_paths():
    """收集各构建变体的 APK 输出路径。"""
    out = {}
    for f in FLAVORS:
        p = os.path.join(ROOT, "app", "build", "outputs", "apk", f,
                         "release", "app-%s-release.apk" % f)
        if os.path.exists(p):
            out[f] = p
    return out


def build_meta(flavor):
    """读取 APK 构建元数据，提取文件名与版本信息。"""
    p = os.path.join(ROOT, "app", "build", "outputs", "apk", flavor,
                     "release", "output-metadata.json")
    with open(p, encoding="utf-8") as fp:
        el = json.load(fp)["elements"][0]
    return el["versionName"]


def tag_matches(tag, name):
    """校验 tag 是三段主版本，去掉前缀 v 后与 APK 的 versionName 完全一致。

    每次发布独立建一个 Release，不复用或覆盖旧发行版。
    """
    tail = tag[1:] if tag.startswith("v") else tag
    return re.fullmatch(r"\d+\.\d+\.\d+", tail) is not None and tail == name


def call(url, tok, method="GET", body=None, ctype="application/json", raw=None):
    """调用 GitHub API 并处理鉴权、重试与错误响应。"""
    headers = {"Authorization": "Bearer " + tok,
               "Accept": "application/vnd.github+json",
               "User-Agent": UA}
    data = None
    if raw is not None:
        headers["Content-Type"] = ctype
        data = raw
    elif body is not None:
        headers["Content-Type"] = "application/json"
        data = json.dumps(body).encode("utf-8")
    req = urllib.request.Request(url, data=data, headers=headers, method=method)
    # 本机到 api.github.com 偶发 TLS EOF，重试几次；HTTP 错误不重试。
    for attempt in range(4):
        try:
            with urllib.request.urlopen(req, timeout=900) as r:
                payload = r.read()
                return json.loads(payload) if payload.strip() else {}
        except urllib.error.HTTPError as exc:
            raise SystemExit("GitHub API %s %s：%s" % (
                method, url, exc.read()[:300].decode("utf-8", "replace")))
        except (urllib.error.URLError, OSError) as exc:
            if attempt == 3:
                raise SystemExit("GitHub API 网络失败 %s %s：%s" % (method, url, exc))
            time.sleep(1 + attempt)


def main():
    """命令行入口：解析参数、执行主流程并输出结果。"""
    ap = argparse.ArgumentParser()
    ap.add_argument("--tag", required=True, help="如 v1.0.0（带 v）")
    ap.add_argument("--name", help="发行版标题，默认同 tag")
    ap.add_argument("--notes-file", help="正文 Markdown 文件")
    ap.add_argument("--notes", help="正文（和 --notes-file 二选一）")
    ap.add_argument("--dry-run", action="store_true")
    ap.add_argument("--skip-gate", action="store_true",
                    help="跳过发布前 CI 门禁（仅紧急情况；正常发布不要用）")
    args = ap.parse_args()

    # ---- 发布前 CI 门禁：与 .github/workflows/ci.yml 同一回归入口，失败不发版 ----
    if not args.skip_gate:
        print("== CI 门禁 ==")
        gate = os.path.join(ROOT, "tools", "regression_check.py")
        rc = subprocess.run([sys.executable, gate, "--no-build"]).returncode
        if rc != 0:
            raise SystemExit("CI 门禁未通过，已停止发布；先在本地修到 tools/regression_check.py 全绿")

    slug = repo_slug()
    apks = apk_paths()
    if not apks:
        raise SystemExit("没找到 release APK，先跑 ./gradlew assembleFullRelease")

    print("仓库 %s / tag %s" % (slug, args.tag))
    for flavor, p in apks.items():
        name = build_meta(flavor)
        print("  %-5s versionName=%-10s %5.1f MB"
              % (flavor, name, os.path.getsize(p) / 1048576.0))
        if not tag_matches(args.tag, str(name).split("-")[0]):
            raise SystemExit("tag 不符合发布口径：%s vs versionName %s（tag 去 v 后须与 versionName 一致）"
                             % (args.tag, name))

    if "full" not in apks:
        raise SystemExit("没有 full 包（用户默认装这个）")

    tok = token()
    me = call(API + "/repos/" + slug, tok)
    print("  凭据可用，目标仓库：%s" % me.get("full_name"))

    notes = args.notes or ""
    if args.notes_file:
        with open(args.notes_file, encoding="utf-8") as fp:
            notes = fp.read()
    if not notes.strip():
        raise SystemExit("正文是空的：用 --notes 或 --notes-file 给一段发版说明")

    if args.dry_run:
        print("dry-run：正文 %d 字符，将上传 %d 个包，未做任何改动"
              % (len(notes), len(apks)))
        return 0

    rel = call(API + "/repos/%s/releases" % slug, tok, method="POST", body={
        "tag_name": args.tag, "name": args.name or args.tag,
        "body": notes, "draft": False, "prerelease": False})
    print("已创建 %s" % rel["html_url"])

    for flavor, p in apks.items():
        name = "MetroAndroid-%s-%s.apk" % (args.tag.lstrip("v"), flavor)
        url = rel["upload_url"].split("{")[0] + "?name=" + name
        with open(p, "rb") as fp:
            raw = fp.read()
        a = call(url, tok, method="POST",
                 ctype="application/vnd.android.package-archive", raw=raw)
        print("  上传 %-32s %5.1f MB  %s"
              % (a["name"], a["size"] / 1048576.0, a["state"]))
    return 0


if __name__ == "__main__":
    sys.exit(main())
