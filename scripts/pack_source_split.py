#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""分卷打包工程全量快照（Gitee 单文件 100MB 限制适配）。

- 排除 .git/、keys/（敏感与历史）
- 二进制（so/apk/idsig/dat/jar/...）原样 STORED，避免压缩膨胀/超限
- 文本类（java/md/ps1/py/xml/html/json/csv/txt）DEFLATED 压缩
- 文件不跨卷；单文件超卷预算独占一卷；每卷默认 ≤90MB
"""
import argparse
import os
import zipfile

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
EXCLUDE_TOP = {".git", "keys"}
TEXT_EXT = {".java", ".md", ".ps1", ".py", ".xml", ".html", ".json",
            ".csv", ".txt", ".js", ".css", ".gitignore", ".md"}


def is_text(fn):
    ext = os.path.splitext(fn)[1].lower()
    return ext in TEXT_EXT


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--root", default=ROOT)
    ap.add_argument("--outdir", required=True)
    ap.add_argument("--tag", default="v1.3.14")
    ap.add_argument("--budget-mb", type=float, default=90.0)
    a = ap.parse_args()

    root = os.path.abspath(a.root)
    budget = a.budget_mb * 1024 * 1024
    os.makedirs(a.outdir, exist_ok=True)

    files = []
    for dirpath, dirnames, filenames in os.walk(root):
        rel_dir = os.path.relpath(dirpath, root)
        top = rel_dir.replace("\\", "/").split("/")[0] if rel_dir not in (".", "") else ""
        if top in EXCLUDE_TOP:
            dirnames[:] = []
            continue
        dirnames[:] = [d for d in dirnames if d not in EXCLUDE_TOP]
        for fn in filenames:
            fp = os.path.join(dirpath, fn)
            rel = os.path.relpath(fp, root).replace("\\", "/")
            if rel.split("/")[0] in EXCLUDE_TOP:
                continue
            files.append((fp, rel, os.path.getsize(fp), is_text(fn)))

    # 估算压后体积：文本 0.4，二进制原样
    def est(item):
        _, _, sz, text = item
        return sz * (0.4 if text else 1.0)

    # 贪心装箱：单文件超预算独占一卷；其余累积不超预算
    volumes, cur, cur_est = [], [], 0.0
    for item in files:
        e = est(item)
        if e > budget:  # 大文件独占
            if cur:
                volumes.append(cur)
                cur, cur_est = [], 0.0
            volumes.append([item])
            continue
        if cur and cur_est + e > budget:
            volumes.append(cur)
            cur, cur_est = [], 0.0
        cur.append(item)
        cur_est += e
    if cur:
        volumes.append(cur)

    manifest = []
    total_src = 0
    for i, vol in enumerate(volumes, 1):
        name = "HapRunner-%s-full-source-part%d.zip" % (a.tag.lstrip("v"), i)
        out = os.path.join(a.outdir, name)
        with zipfile.ZipFile(out, "w", zipfile.ZIP_STORED) as z:
            for fp, rel, sz, text in vol:
                total_src += sz
                comp = zipfile.ZIP_DEFLATED if text else zipfile.ZIP_STORED
                zi = zipfile.ZipInfo(rel)
                zi.compress_type = comp
                if comp == zipfile.ZIP_STORED:
                    zi.compress_type = zipfile.ZIP_STORED
                z.write(fp, rel)
        sz_out = os.path.getsize(out)
        manifest.append((name, len(vol), sz_out, [r for _, r, _, _ in vol]))
        print("卷%d: %s  文件=%d  包体=%.2f MB" % (i, name, len(vol), sz_out / 1024 / 1024))

    # 清单
    with open(os.path.join(a.outdir, "MANIFEST.txt"), "w", encoding="utf-8") as m:
        m.write("HapRunner %s 全量快照分卷清单（Gitee 附件）\n" % a.tag)
        m.write("合并：按 part 顺序解压到同一目录即可还原完整工程。\n\n")
        for name, n, sz_out, rels in manifest:
            m.write("%s  文件=%d  %.2f MB\n" % (name, n, sz_out / 1024 / 1024))
            for r in rels:
                m.write("  " + r + "\n")
            m.write("\n")
    print("源体积 %.2f MB，卷数 %d，目录 %s" % (total_src / 1024 / 1024, len(volumes), a.outdir))


if __name__ == "__main__":
    main()

