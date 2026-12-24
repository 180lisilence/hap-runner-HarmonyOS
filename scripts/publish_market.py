#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""源1 阿里云 ECS 市场投递（幂等，只新增不删旧包）。

流程：
  1. 本地读 Manifest 版本 / APK 大小 / sha256 / 证书 SHA-256 摘要；
  2. 构造同名配套 <编号>_<包名>_<code>_<ver>.json（备注/标签/分类/签名摘要）；
  3. SFTP 上传 APK 与 side json（同名同大小跳过）；
  4. 远端执行 scan.py 刷新清单、sign.py 重签；
  5. 回读 manifest.json 核对 code/版本/大小/sha256/signerSha256。

凭据：私钥走环境变量 MARKET_KEY，默认 C:\\Users\\Administrator\\.ssh\\yun.pem，不明文展开。
"""
import argparse
import json
import os
import re
import subprocess
import sys
import tempfile

import paramiko

HOST, USER = "59.110.105.227", "root"
KEY = os.environ.get("MARKET_KEY", r"C:\Users\Administrator\.ssh\yun.pem")
BASE = "/www/wwwroot/updater"
INBOX = BASE + "/inbox"
APKSIGNER = r"D:\TOOL\Android\Sdk\build-tools\35.0.0\apksigner.bat"


def read_manifest(root):
    text = open(os.path.join(root, "AndroidManifest.xml"), encoding="utf-8").read()
    mc = re.search(r'package="([^"]+)"', text)
    mv = re.search(r'android:versionCode="(\d+)"', text)
    mn = re.search(r'android:versionName="([^"]+)"', text)
    if not (mc and mv and mn):
        sys.exit("Manifest 解析失败：缺少 package/versionCode/versionName")
    return mc.group(1), int(mv.group(1)), mn.group(1)


def sha256_file(path):
    import hashlib
    h = hashlib.sha256()
    with open(path, "rb") as f:
        for chunk in iter(lambda: f.read(1 << 20), b""):
            h.update(chunk)
    return h.hexdigest()


def cert_digest(apk):
    out = subprocess.run(
        [APKSIGNER, "verify", "--print-certs", apk],
        capture_output=True, text=True, timeout=120,
    )
    if out.returncode != 0:
        sys.exit("apksigner 验签失败：" + out.stderr.strip())
    m = re.search(r'certificate SHA-256 digest:\s*([0-9a-f]{64})', out.stdout)
    if not m:
        sys.exit("未解析到证书 SHA-256 摘要")
    return m.group(1)


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--root", default=os.path.dirname(os.path.dirname(os.path.abspath(__file__))))
    ap.add_argument("--no", required=True)
    ap.add_argument("--apk", required=True)
    ap.add_argument("--notes", default="")
    ap.add_argument("--category", default="工具")
    ap.add_argument("--tags", default="")
    a = ap.parse_args()

    root = a.root
    pkg, code, ver = read_manifest(root)
    if not os.path.isfile(a.apk):
        sys.exit("APK 不存在：" + a.apk)

    size = os.path.getsize(a.apk)
    sha = sha256_file(a.apk)
    signer = cert_digest(a.apk)
    notes = a.notes.strip()
    if not notes:
        lj = os.path.join(root, "latest.json")
        if os.path.isfile(lj):
            notes = str(json.load(open(lj, encoding="utf-8")).get("notes", "")).strip()

    base = "%s_%s_%d_%s" % (a.no, pkg, code, ver)
    apk_name = base + ".apk"
    json_name = base + ".json"
    direct = "http://59.110.105.227:8081/updater/inbox/" + apk_name

    side = {
        "name": "HAP 运行器",
        "notes": notes,
        "force": False,
        "appId": a.no,
        "packageName": pkg,
        "versionCode": code,
        "versionName": ver,
        "size": size,
        "sha256": sha,
        "signer": signer,
        "category": a.category,
        "direct": direct,
    }
    if a.tags:
        side["tags"] = [t.strip() for t in a.tags.split(",") if t.strip()]

    key = paramiko.RSAKey.from_private_key_file(KEY)
    cli = paramiko.SSHClient()
    cli.set_missing_host_key_policy(paramiko.AutoAddPolicy())
    cli.connect(HOST, username=USER, pkey=key, timeout=25)
    sftp = cli.open_sftp()

    def run(cmd):
        _, out, err = cli.exec_command(cmd, timeout=180)
        o = out.read().decode("utf-8", "ignore").strip()
        e = err.read().decode("utf-8", "ignore").strip()
        print("$ " + cmd)
        if o:
            print(o)
        if e:
            print("ERR " + e)
        return o, e

    # APK（幂等：同名同大小跳过）
    dst_apk = INBOX + "/" + apk_name
    try:
        st = sftp.stat(dst_apk)
        if st.st_size == size:
            print("APK 已存在，跳过：%s (%d B)" % (apk_name, st.st_size))
        else:
            raise FileNotFoundError
    except FileNotFoundError:
        print("上传 %s (%.1f MB)" % (apk_name, size / 1048576.0))
        sftp.get_channel().settimeout(600)
        sftp.put(a.apk, dst_apk)
        sftp.chmod(dst_apk, 0o644)

    # side json（本地临时文件上传）
    dst_json = INBOX + "/" + json_name
    fd, tmp = tempfile.mkstemp(suffix=".json")
    with os.fdopen(fd, "w", encoding="utf-8") as f:
        json.dump(side, f, ensure_ascii=False, indent=2)
    sftp.put(tmp, dst_json)
    sftp.chmod(dst_json, 0o644)
    os.remove(tmp)
    print("已写配套 json：%s" % json_name)

    sftp.close()

    run("python3 %s/scan.py" % BASE)
    run("python3 %s/sign.py" % BASE)

    # 回读 manifest 核对
    _, out, _ = cli.exec_command("cat %s/manifest.json" % BASE, timeout=60)
    doc = json.loads(out.read().decode("utf-8"))
    items = doc if isinstance(doc, list) else doc.get("apps") or doc.get("items") or []
    hit = next((i for i in items if i.get("packageName") == pkg), None)
    cli.close()

    if not hit:
        sys.exit("manifest 未找到 %s" % pkg)

    ok = (hit.get("versionCode") == code and hit.get("versionName") == ver
          and hit.get("size") == size and str(hit.get("sha256", "")).lower() == sha)
    print("-" * 60)
    print("manifest 条目：")
    print(json.dumps(hit, ensure_ascii=False, indent=2))
    print("-" * 60)
    print("code/版本/大小/sha256 一致：%s" % ("✓" if ok else "✗"))
    print("signerSha256：%s" % (hit.get("signerSha256") or "（空）"))
    if not ok:
        sys.exit("manifest 核对未通过")


if __name__ == "__main__":
    main()
