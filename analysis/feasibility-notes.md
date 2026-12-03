# 可行性调研记录（只评估，不在当前版本实现）

> 记录时间：2026-12-03 ｜ 基线：1.3.1（code 21）
> 口径：以下结论基于本机实测台账（`analysis/audit.md`、`docs/06`）与源码现状；未实测项明确标注，不冒充结论。

---

## R-1 多 ABI / x86_64 原生打包可行性

### 现状
- 当前 APK 仅编 `arm64-v8a`；解包侧 ABI 白名单为 `arm64-v8a / armeabi-v7a / armeabi / x86_64`，非白名单 so 跳过不落盘。
- 纯 ArkTS（无 so）包不触发 `ABI_MISSING`；包内带原生库且与本机 `Build.SUPPORTED_ABIS` 无交集才判 `ABI_MISSING`。

### 已实测证据
- **x86_64 转译环境不可用**：MuMu 15（Android 15，x86_64，houdini 转译）上，`HeimaMusic-6.1.5`（entry + 新 API）在 `:host` 进程触发 **SIGILL**，`HapHostActivity` 被强杀；APK 仅含 `lib/arm64-v8a`，转译层跑 ArkUI-X 原生库出现非法指令（见 `docs/06` §7）。
- **双 ABI 试验已回退**：曾改 `build.ps1` 出 x86_64 + arm64-v8a 双 ABI（备份 `backup/20261119-abi-x64/build.ps1`）；设备 abilist 为 `x86_64,arm64-v8a,x86`，进程仍以 arm64 houdini 初始化，解压库只留 x86_64，架构错配导致 abc 运行失败、整页黑屏；单 arm64 基线同样复现 `invalid script buffer`，证明黑屏并非双 ABI 回归。脚本已回退单 arm64-v8a（见 `audit.md` §11.4）。

### 结论
1. **当前不投入多 ABI / x86_64 打包**：ArkUI-X 原生库在 x86 转译环境下存在非法指令与架构错配，靠补 ABI 目录无法在模拟器/转译机上跑通；真机目标仍是 arm64-v8a。
2. **可做的前置工作（非打包）**：判定层保持 ABI 白名单与设备交集判断即可；若未来要支持 x86_64 真机，需先拿到 ArkUI-X 官方 x86_64 原生库，并在 x86_64 真机（非转译）上复测 SIGILL 是否复现。
3. **风险边界**：armeabi-v7a 占位 so 能否被 houdini/x86_64 转译层加载，台账中未验证；不据此承诺 32 位 arm 设备可运行。

### 不实现的原因（对齐非目标）
- 多 ABI 会显著增大包体，且当前验证目标单一 arm64 真机；转译架构错配已实测黑屏，收益不足以抵消打包与维护成本。

---

## R-2 反射桥解耦评估

### 现状
- `host-runtime/com/haprunner/HapRuntimeBridge.java` 通过反射取进程内唯一 `StageApplicationDelegate`，在拉起外部 Ability 前把默认模块树 / 原始 hap 挂到引擎路径接口（`setResourcesFilePrefixPath` / `setFileDir` / `setHapPath` / `setAssetsFileRelativePath`），再 `preloadEtsModule` + `loadModule` 登记模块。
- 该层直接依赖 ArkUI-X 引擎内部对象名与方法签名，属壳层与引擎实现的耦合点。

### 耦合点与风险
| 耦合点 | 现状 | 升级引擎时的风险 |
| --- | --- | --- |
| 反射取 `StageApplicationDelegate` | 按类名/方法名反射查找 | 引擎改版后类名、方法签名变更会静默取空，需靠日志锚点兜底 |
| 路径接口挂载 | 反射调用若干 set 路径方法 | 方法增删/改名导致路径注入失效，页面缺 abc/资源 |
| 模块登记 | `preloadEtsModule` + `loadModule` | 引擎模块注册流程变化时需同步改桥接 |

### 解耦方向（远期，仅登记）
1. **收口反射边界**：把所有引擎内部反射调用集中到 `HapRuntimeBridge` 单类，业务层（`HapHostActivity` / `ModuleSync`）不直接接触 `ohos.*` 内部类型——当前已基本满足，`host-runtime/` 不引用 `ohos.*`，保证精简包可编过。
2. **设备画像外部注入**：ABI 现直读 `Build.SUPPORTED_ABIS`；离线 CLI 对照白名单。后续可把设备画像（ABI、SDK 版本、运行时版本）作为参数注入判定逻辑，使 `computeVerdict` 脱离 Android 框架、便于离线复算。
3. **版本适配层**：若未来支持多版本运行时，可在桥接层按引擎版本分派路径接口，避免一套反射签名硬套所有版本。

### 结论
- **当前不解耦**：反射桥在单引擎版本（ArkUI-X 26.0.0）下工作稳定，收口边界已清晰；过早抽象会增加维护面。
- **触发解耦的条件**：① 需要支持第二个引擎/运行时版本；② 反射取空在升级后成为高频问题；③ 判定逻辑要在脱离 Android 的离线环境复算。满足任一条件再立项。

---

## 附：评估结论与版本路线对应
- R-1、R-2 均登记为**冻结/远期**，不进 1.3.x 迭代；当前版本继续聚焦真机验收与兼容性收尾（见 `docs/06` §5 未执行项）。
- 若后续补充实测（x86_64 真机、armeabi-v7a 转译加载），在本文对应小节追加证据与结论，不另起新文档。
