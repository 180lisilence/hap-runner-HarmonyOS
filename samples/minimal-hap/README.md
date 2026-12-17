# minimal-hap（最小 Stage 模板）

可直接复制改造的最小 HarmonyOS Stage 工程，配套指南见仓库根 `docs/15-最小可运行HAP制作指南.md`。

## 用法

1. 复制本目录为新工程，改 `AppScope/app.json5` 的 `bundleName`、`versionCode`、`versionName` 与应用名。
2. 改 `entry/src/main/ets/pages/Index.ets` 页面内容；新页面在 `resources/base/profile/main_pages.json` 注册路由。
3. 命令行构建（路径见指南第二节/第五节）：产物在 `entry/build/default/outputs/default/entry-default-unsigned.hap`。
4. 把产出的 `.hap` 送进 HAP 运行器导入、判定、拉起。

## 说明

- 本目录仅作仓库内参考源码，**不打包进宿主 APK**（`build.ps1` 只采集 `src/`、`host-runtime/`、`res/`、`assets/` 与原生库）。
- `local.properties` 是本机 SDK/node 路径，不入库；换机器按本机环境改。
- 纯 ArkTS 最小模板无原生库；依赖鸿蒙独有 Kit（分布式/推送/卡片/TTS 等）的能力在 Android 运行器上无对等实现，应避开。
