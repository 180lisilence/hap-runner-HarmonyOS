# 生成 50 个轻量 HAP 样本（同一模板改包名/版本），用于列表与冷启动压测
# 用法: python make-bulk-samples.py
import json, os, zipfile

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
TEMPLATE = os.path.join(ROOT, 'analysis', 'samples', 'security', 'legal-normal.hap')
OUTDIR = os.path.join(ROOT, 'analysis', 'samples', 'bulk')
N = 50

os.makedirs(OUTDIR, exist_ok=True)

# 先把模板整体读进内存，再逐个写出，避免复用 ZipInfo 造成偏移串味
entries = []
with zipfile.ZipFile(TEMPLATE) as src:
    mod = json.loads(src.read('module.json'))
    for info in src.infolist():
        entries.append((info.filename, src.read(info.filename)))

for i in range(1, N + 1):
    tag = f'{i:02d}'
    m = json.loads(json.dumps(mod))
    app = m['app']
    app['bundleName'] = f'com.bulk.demo{tag}'
    app['versionCode'] = 900 + i
    app['versionName'] = f'9.0.{tag}'
    if 'label' in app:
        app['label'] = f'BulkDemo{tag}'
    out = os.path.join(OUTDIR, f'BulkDemo-{tag}.hap')
    with zipfile.ZipFile(out, 'w', zipfile.ZIP_DEFLATED) as z:
        for name, data in entries:
            if name == 'module.json':
                z.writestr(name, json.dumps(m, ensure_ascii=False))
            else:
                z.writestr(name, data)
    print(f'{out}  {os.path.getsize(out)}')
print(f'done: {N} files in {OUTDIR}')
