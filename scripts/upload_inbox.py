#!/usr/bin/env python3
"""把发版产物推到收件箱，并按规范命名，重建 registry.json。

用法：
    python upload_inbox.py <本地文件> --no 10 --pkg com.workbuddy.app [--clean]

- 目标是 /www/wwwroot/updater/inbox/{编号}_{包名}_{versionCode}_{versionName}.apk|.hap
- 只新增，不删除旧包；旧版本交给 clean_inbox.py --apply 处理
"""
import argparse
import os
import re
import stat
import sys

import paramiko

HOST, USER = "59.110.105.227", "root"
KEY = os.environ.get("MARKET_KEY", r"C:\Users\Administrator\.ssh\yun.pem")
INBOX = "/www/wwwroot/updater/inbox"


def parse_version(path, kind):
    # 只读前 4MB：AXML/JSON 清单与版本字符串通常在包前部，避免整包（数十 MB）全量入内存；
    # 解析不到时由调用方用 --code / --ver 显式传入。
    with open(path, "rb") as f:
        raw = f.read(4 * 1024 * 1024)
    text = raw.decode("utf-8", "ignore")
    if kind == "apk":
        code = re.search(r'android:versionCode="(\d+)"', text)
        name = re.search(r'android:versionName="([^"]+)"', text)
    else:
        code = re.search(r'"versionCode"\s*:\s*(\d+)', text)
        name = re.search(r'"versionName"\s*:\s*"([^"]+)"', text)
    if not code or not name:
        return None, None
    return int(code.group(1)), name.group(1)


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("file")
    ap.add_argument("--no", required=True)
    ap.add_argument("--pkg", required=True)
    ap.add_argument("--code", type=int)
    ap.add_argument("--ver")
    ap.add_argument("--clean", action="store_true")
    a = ap.parse_args()

    src = a.file
    if not os.path.isfile(src):
        sys.exit("文件不存在：" + src)
    ext = os.path.splitext(src)[1].lower().lstrip(".")
    if ext not in ("apk", "hap"):
        sys.exit("只支持 .apk / .hap")

    code, ver = a.code, a.ver
    if not code or not ver:
        c2, v2 = parse_version(src, ext)
        code = code or c2
        ver = ver or v2
    if not code or not ver:
        sys.exit("无法读取 versionCode/versionName，请用 --code / --ver 指定")

    name = "%s_%s_%d_%s.%s" % (a.no, a.pkg, code, ver, ext)
    dst = INBOX + "/" + name

    cli = paramiko.SSHClient()
    cli.set_missing_host_key_policy(paramiko.AutoAddPolicy())
    cli.connect(HOST, username=USER, key_filename=KEY, timeout=25)
    sftp = cli.open_sftp()

    # 同名文件大小一致就跳过上传（重跑幂等）
    try:
        st = sftp.stat(dst)
        if st.st_size == os.path.getsize(src):
            print("已存在，跳过上传：%s (%d B)" % (name, st.st_size))
            sftp.close()
            cli.close()
            print("URL http://59.110.105.227:8081/updater/inbox/" + name)
            return
    except FileNotFoundError:
        pass

    print("上传 %s -> %s (%.1f MB)" % (os.path.basename(src), dst, os.path.getsize(src) / 1048576.0))
    sftp.get_channel().settimeout(600)
    sftp.put(src, dst)
    sftp.chmod(dst, stat.S_IRUSR | stat.S_IWUSR | stat.S_IRGRP | stat.S_IROTH)
    sftp.close()

    def run(cmd):
        _, out, err = cli.exec_command(cmd, timeout=120)
        o = out.read().decode("utf-8", "ignore").strip()
        e = err.read().decode("utf-8", "ignore").strip()
        if o:
            print(o)
        if e:
            print("ERR " + e)

    run("python3 /www/wwwroot/updater/make_registry.py")
    if a.clean:
        run("python3 /www/wwwroot/updater/clean_inbox.py --apply")
        run("python3 /www/wwwroot/updater/make_registry.py")
    run("sha256sum '%s'" % dst)
    cli.close()
    print("URL http://59.110.105.227:8081/updater/inbox/" + name)


if __name__ == "__main__":
    main()
