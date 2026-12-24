#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""源3/源4：GitHub / Gitee Release 建版并上传 APK 资产（幂等：同名资产跳过）。

仓库沿用本工程既定远端（hap-runner-HarmonyOS 单仓库，APK 挂 Release 附件）：
  GitHub  180lisilence/hap-runner-HarmonyOS
  Gitee   lcllllllliiiiiii/hap-runner-HarmonyOS

令牌：E:\\workaddress\\github-token.env，键 GITHUB_TOKEN；不回显明文。
"""
import argparse
import json
import os
import re
import subprocess
import sys
import urllib.parse
import urllib.request

ENV_FILE = r"E:\workaddress\github-token.env"
ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))


def load_env():
    env = {}
    if not os.path.isfile(ENV_FILE):
        sys.exit("缺少令牌文件 " + ENV_FILE)
    for line in open(ENV_FILE, encoding="utf-8"):
        line = line.strip()
        if not line or line.startswith("#") or "=" not in line:
            continue
        k, v = line.split("=", 1)
        env[k.strip()] = v.strip().strip('"').strip("'")
    return env


def http(method, url, token, body=None, headers=None, raw=None, ctype=None, timeout=60):
    h = {"Accept": "application/vnd.github+json", "User-Agent": "hap-runner-publish"}
    if token:
        h["Authorization"] = "token " + token
    if headers:
        h.update(headers)
    data = None
    if raw is not None:
        data = raw
        h["Content-Type"] = ctype or "application/octet-stream"
    elif body is not None:
        data = json.dumps(body).encode("utf-8")
        h["Content-Type"] = "application/json"
    req = urllib.request.Request(url, data=data, headers=h, method=method)
    try:
        with urllib.request.urlopen(req, timeout=timeout) as r:
            txt = r.read().decode("utf-8", "ignore")
            return r.status, (json.loads(txt) if txt else {})
    except urllib.error.HTTPError as e:
        txt = e.read().decode("utf-8", "ignore")
        try:
            return e.code, json.loads(txt)
        except Exception:
            return e.code, {"raw": txt}


def curl_upload(args):
    """调用 curl.exe 上传大文件；返回 (http_code, 解析后的 JSON 或文本)。"""
    r = subprocess.run(["curl.exe", "-sS", "--max-time", "300", "-w",
                        "\n%{http_code}"] + args,
                       capture_output=True, text=True)
    body, _, code = r.stdout.rpartition("\n")
    try:
        return int(code), json.loads(body) if body.strip() else {}
    except Exception:
        return int(code or "0"), {"raw": body[:300], "err": r.stderr[:300]}


def github_release(token, owner, repo, tag, notes, apk, asset_name):
    base = "https://api.github.com/repos/%s/%s" % (owner, repo)
    # 已有 Release？
    st, rel = http("GET", base + "/releases/tags/" + tag, token)
    if st == 200:
        print("GitHub Release 已存在：%s" % tag)
    else:
        st, rel = http("POST", base + "/releases", token, body={
            "tag_name": tag, "name": tag, "body": notes, "target_commitish": "main",
        })
        if st not in (200, 201):
            sys.exit("GitHub 建 Release 失败 %s: %s" % (st, json.dumps(rel, ensure_ascii=False)[:300]))
        print("GitHub Release 已建：%s" % tag)

    rid = rel["id"]
    # 已有资产？
    st, assets = http("GET", base + "/releases/%d/assets" % rid, token)
    asset_list = assets if isinstance(assets, list) else assets.get("assets", [])
    existing = {a["name"]: a for a in asset_list} if st == 200 else {}
    if asset_name in existing:
        print("GitHub 资产已存在，跳过：%s" % asset_name)
        return existing[asset_name]["browser_download_url"]

    up = ("https://uploads.github.com/repos/%s/%s/releases/%d/assets?name=%s"
          % (owner, repo, rid, urllib.parse.quote(asset_name)))
    args = ["-X", "POST", "-H", "Authorization: token " + token,
            "-H", "Content-Type: application/vnd.android.package-archive",
            "--data-binary", "@" + apk, up]
    st, a = curl_upload(args)
    if st not in (200, 201):
        sys.exit("GitHub 上传资产失败 %s: %s" % (st, json.dumps(a, ensure_ascii=False)[:300]))
    print("GitHub 资产已上传：%s (%d B)" % (asset_name, os.path.getsize(apk)))
    return a["browser_download_url"]


def gitee_token():
    """Gitee 令牌：优先环境变量 GITEE_TOKEN，否则取 git 凭据管理器里缓存的 gitee.com 口令。"""
    t = os.environ.get("GITEE_TOKEN", "")
    if t:
        return t
    p = subprocess.run(["git", "credential", "fill"],
                       input="protocol=https\nhost=gitee.com\n",
                       capture_output=True, text=True)
    for line in p.stdout.splitlines():
        if line.startswith("password="):
            return line.split("=", 1)[1].strip()
    return ""


def gitee_release(token, owner, repo, tag, notes, apk, asset_name):
    base = "https://gitee.com/api/v5/repos/%s/%s" % (owner, repo)
    # 列现有 Release，找同 tag
    st, rels = http("GET", base + "/releases?per_page=20", token)
    rel = next((r for r in rels if r.get("tag_name") == tag), None) if st == 200 else None
    if rel:
        print("Gitee Release 已存在：%s" % tag)
    else:
        st, rel = http("POST", base + "/releases", token, body={
            "tag_name": tag, "name": tag, "body": notes,
            "target_commitish": "main", "prerelease": False,
        })
        if st not in (200, 201):
            sys.exit("Gitee 建 Release 失败 %s: %s" % (st, json.dumps(rel, ensure_ascii=False)[:300]))
        print("Gitee Release 已建：%s" % tag)

    rid = rel["id"]
    # 现有附件
    st, atts = http("GET", base + "/releases/%d" % rid, token)
    atts = atts.get("assets", []) if isinstance(atts, dict) else []
    if any(a.get("name") == asset_name for a in atts):
        print("Gitee 资产已存在，跳过：%s" % asset_name)
        return
    # 附件上传：curl -F multipart（Gitee 端点 attach_files）
    up = base + "/releases/%d/attach_files" % rid
    args = ["-X", "POST", up,
            "-F", "access_token=" + token,
            "-F", "release_id=%d" % rid,
            "-F", "file=@%s;type=application/zip" % apk]
    st, a = curl_upload(args)
    if st not in (200, 201):
        sys.exit("Gitee 上传资产失败 %s: %s" % (st, json.dumps(a, ensure_ascii=False)[:300]))
    print("Gitee 资产已上传：%s (%d B)" % (asset_name, os.path.getsize(apk)))


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--platform", choices=["github", "gitee", "both"], default="both")
    ap.add_argument("--apk", required=True)
    ap.add_argument("--tag", default="")
    a = ap.parse_args()

    mf = open(os.path.join(ROOT, "AndroidManifest.xml"), encoding="utf-8").read()
    mv = re.search(r'android:versionName="([^"]+)"', mf)
    if not mv:
        sys.exit("Manifest 解析失败：缺少 versionName")
    ver = mv.group(1)
    tag = a.tag or ("v" + ver)
    notes = json.load(open(os.path.join(ROOT, "latest.json"), encoding="utf-8")).get("notes", "")
    asset_name = os.path.basename(a.apk)
    env = load_env()
    token = env.get("GITHUB_TOKEN", "")

    print("tag=%s  asset=%s  apk=%d B" % (tag, asset_name, os.path.getsize(a.apk)))

    if a.platform in ("github", "both"):
        url = github_release(token, "180lisilence", "hap-runner-HarmonyOS", tag, notes, a.apk, asset_name)
        print("GitHub 下载：" + url)
    if a.platform in ("gitee", "both"):
        gitee_release(gitee_token(), "lcllllllliiiiiii", "hap-runner-HarmonyOS", tag, notes, a.apk, asset_name)


if __name__ == "__main__":
    main()
