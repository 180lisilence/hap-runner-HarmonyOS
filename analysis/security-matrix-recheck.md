# HAP 兼容矩阵

生成时间: 2026-12-02 13:15  样本数: 8

| 文件 | 判定码 | 等级 | 包名 | 版本 | 构建时间 | 模块 | 类型 | ABI | 字节码 | 设备类型 | 依赖 | 签名 | 依据 |
|---|---|---|---|---|---|---|---|---|---|---|---|---|---|
| compat-bad-magic.hap | BYTECODE_UNSUPPORTED | 明确不支持 | com.test.oldmagic | - (0) | 2026-11-19 13:39 | oldmagic | feature |  | UNKNOWN | phone|default |  | unsigned | 字节码魔数不在支持列表 |
| legal-edge.hap | OK | 可运行 | com.test.edge | - (0) | 2026-11-19 13:39 | edge | feature |  | PANDA | phone|default |  | unsigned |  |
| legal-normal.hap | OK | 可运行 | com.ohos.filepicker | 1.1.0.300 (10100300) | 2024-07-04 14:59 | audiopicker | feature |  | PANDA | default|tablet |  | unsigned |  |
| sec-bad-abi.hap | ABI_MISSING | 明确不支持 | com.test.badabi | - (0) | 2026-11-19 13:39 | badabi | feature | mips | PANDA | phone|default |  | unsigned | mips |
| sec-bomb.hap | SECURITY_REJECTED | 明确不支持 | - | - (0) | 2026-11-19 13:39 | - | - |  | - | - |  | unknown | 疑似压缩炸弹：rawfile/fat.bin |
| sec-too-many-entries.hap | SECURITY_REJECTED | 明确不支持 | - | - (0) | 2026-11-19 13:39 | - | - |  | - | - |  | unknown | 条目数超过上限 5000 |
| sec-traversal-abs.hap | SECURITY_REJECTED | 明确不支持 | - | - (0) | 2026-11-19 13:39 | - | - |  | - | - |  | unknown | 条目路径越界：/etc/evil.txt |
| sec-traversal-dir.hap | SECURITY_REJECTED | 明确不支持 | - | - (0) | 2026-11-19 13:39 | - | - |  | - | - |  | unknown | 条目路径越界：../../evil/evil.txt |
