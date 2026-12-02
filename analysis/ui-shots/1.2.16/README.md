# HAP 运行器 1.2.16 回归截图（分类筛选修复）

设备：`emulator-5556`（Android 11，SDK 30，x86_64），2026-12-02。
包：1.2.16 (19)，抽屉内 53 份（50 BulkDemo + Clock_Demo + HeimaMusic-6.1.5 + BadAbi）。

| 文件 | 界面 | 关键内容 |
| --- | --- | --- |
| `22-筛选-全部.png` | 分类 · 全部 | 5 张可见卡片：HeimaMusic-6.1.5、Clock_Demo、BulkDemo-50/49/48 |
| `22-筛选-可运行.png` | 分类 · 可运行 | 只剩 HeimaMusic-6.1.5（verdict runnable） |
| `22-筛选-异常.png` | 分类 · 异常 | 只剩 Clock_Demo 与 BulkDemo 系列，HeimaMusic 不再混进来 |

修复点：`MainActivity.refresh()` 原条件 `if (filter.length() > 0)`，分类筛选只在搜索有词时才生效，导致两个 chip 渲染全部列表；改为 `if (filter.length() > 0 || !"all".equals(category))`。
