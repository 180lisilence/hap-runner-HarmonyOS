#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""把工程全量快照 zip 挂到 GitHub / Gitee 的指定 Release（幂等：同名跳过）。

仓库：
  GitHub  180lisilence/hap-runner-HarmonyOS
  Gitee   lcllllllliiiiiii/hap-runner-HarmonyOS
服务器（市场 ECS / 自建 8083）不上传。
"""
import argparse
import json
import os
import subprocess
import sys
import urllib.parse
import urllib.request

ENV_FILE = r"E:\workaddress\github-token.env"


def load_env():
    env = {}
    for line in open(ENV_FILE, encoding="utf-8"):
        line = line.strip()
        if not line or line.startswith("#") or "=" not in line:
            continue
        k, v = line.split("=", 1)
        env[k.strip()] = v.strip().strip('"').strip("'")
    return env


def http(method, url, token, body=None, timeout=30):
    h = {"Accept": "application/vnd.github+json", "User-Agent": "hap-runner-pack"}
    if token:
        h["Authorization"] = "token " + token
    data = json.dumps(body).encode("utf-8") if body is not None else None
    if data:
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
    r = subprocess.run(["curl.exe", "-sS", "--max-time", "600", "-w", "\n%{http_code}"] + args,
                        capture_output=True, text=True)
    body, _, code = r.stdout.rpartition("\n")
    try:
        return int(code), json.loads(body) if body.strip() else {}
    except Exception:
        return int(code or "0"), {"raw": body[:300], "err": r.stderr[:300]}


def gitee_token():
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


def github_upload(token, owner, repo, tag, zip_path, asset_name):
    base = "https://api.github.com/repos/%s/%s" % (owner, repo)
    st, rel = http("GET", base + "/releases/tags/" + tag, token)
    if st != 200:
        sys.exit("GitHub Release 不存在 %s: %s" % (st, json.dumps(rel, ensure_ascii=False)[:300]))
    rid = rel["id"]
    st, assets = http("GET", base + "/releases/%d/assets" % rid, token)
    asset_list = assets if isinstance(assets, list) else assets.get("assets", [])
    if any(a["name"] == asset_name for a in asset_list):
        print("GitHub 资产已存在，跳过：%s" % asset_name)
        return
    up = ("https://uploads.github.com/repos/%s/%s/releases/%d/assets?name=%s"
          % (owner, repo, rid, urllib.parse.quote(asset_name)))
    args = ["-X", "POST", "-H", "Authorization: token " + token,
            "-H", "Content-Type: application/zip",
            "--data-binary", "@" + zip_path, up]
    st, a = curl_upload(args)
    if st not in (200, 201):
        sys.exit("GitHub 上传失败 %s: %s" % (st, json.dumps(a, ensure_ascii=False)[:300]))
    print("GitHub 已上传：%s (%d B)" % (asset_name, os.path.getsize(zip_path)))
    print("下载：" + a["browser_download_url"])


def gitee_upload(token, owner, repo, tag, zip_path, asset_name):
    base = "https://gitee.com/api/v5/repos/%s/%s" % (owner, repo)
    st, rels = http("GET", base + "/releases?per_page=20&access_token=" + token, token)
    rel = next((r for r in rels if r.get("tag_name") == tag), None) if st == 200 else None
    if not rel:
        sys.exit("Gitee Release 不存在 %s" % tag)
    rid = rel["id"]
    st, atts = http("GET", base + "/releases/%d" % rid, token)
    atts = atts.get("assets", []) if isinstance(atts, dict) else []
    if any(a.get("name") == asset_name for a in atts):
        print("Gitee 资产已存在，跳过：%s" % asset_name)
        return
    up = base + "/releases/%d/attach_files" % rid
    args = ["-X", "POST", up,
            "-F", "access_token=" + token,
            "-F", "release_id=%d" % rid,
            "-F", "file=@%s;type=application/zip" % zip_path]
    st, a = curl_upload(args)
    if st not in (200, 201):
        sys.exit("Gitee 上传失败 %s: %s" % (st, json.dumps(a, ensure_ascii=False)[:300]))
    print("Gitee 已上传：%s (%d B)" % (asset_name, os.path.getsize(zip_path)))


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--zip", required=True)
    ap.add_argument("--tag", default="v1.3.14")
    ap.add_argument("--platform", choices=["github", "gitee", "both"], default="both")
    a = ap.parse_args()

    if not os.path.isfile(a.zip):
        sys.exit("压缩包不存在：" + a.zip)
    asset_name = os.path.basename(a.zip)
    env = load_env()
    gh = env.get("GITHUB_TOKEN", "")

    print("tag=%s 资产=%s 大小=%d B" % (a.tag, asset_name, os.path.getsize(a.zip)))
    if a.platform in ("github", "both"):
        github_upload(gh, "180lisilence", "hap-runner-HarmonyOS", a.tag, a.zip, asset_name)
    if a.platform in ("gitee", "both"):
        gitee_upload(gitee_token(), "lcllllllliiiiiii", "hap-runner-HarmonyOS", a.tag, a.zip, asset_name)


if __name__ == "__main__":
    main()

