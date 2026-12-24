#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""打包工程全量快照为 Release 源码压缩包。

排除（敏感 / 非交付）：
  .git/  仓库历史（远端已有完整历史，不随快照分发）
  keys/  签名密钥与含口令的备份脚本

保留：源码、资源、文档、脚本、SDK 装配产物、当前与上一版产物。
"""
import argparse
import os
import zipfile

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))

# 顶层排除项（按归一化后的相对路径第一段）
EXCLUDE_TOP = {".git", "keys"}


def rel_parts(rel):
    return rel.replace("\\", "/").split("/")


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--root", default=ROOT)
    ap.add_argument("--out", required=True)
    ap.add_argument("--tag", default="v1.3.14")
    a = ap.parse_args()

    root = os.path.abspath(a.root)
    n_files = 0
    total_src = 0
    with zipfile.ZipFile(a.out, "w", zipfile.ZIP_DEFLATED, compresslevel=6) as z:
        for dirpath, dirnames, filenames in os.walk(root):
            # 顶层目录排除（原地裁剪 dirnames，避免进入被排除目录）
            rel_dir = os.path.relpath(dirpath, root)
            top = rel_parts(rel_dir)[0] if rel_dir not in (".", "") else ""
            if top in EXCLUDE_TOP:
                dirnames[:] = []
                continue
            dirnames[:] = [d for d in dirnames if rel_parts(d)[0] not in EXCLUDE_TOP]
            for fn in filenames:
                fp = os.path.join(dirpath, fn)
                rel = os.path.relpath(fp, root)
                if rel_parts(rel)[0] in EXCLUDE_TOP:
                    continue
                sz = os.path.getsize(fp)
                total_src += sz
                arc = rel.replace("\\", "/")
                z.write(fp, arc)
                n_files += 1

    out_sz = os.path.getsize(a.out)
    print("打包完成: %s" % a.out)
    print("文件数: %d  源体积: %.2f MB  压缩包: %.2f MB"
          % (n_files, total_src / 1024 / 1024, out_sz / 1024 / 1024))


if __name__ == "__main__":
    main()

