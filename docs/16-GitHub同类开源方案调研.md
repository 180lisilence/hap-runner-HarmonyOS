# 16 · GitHub 同类开源方案匹配调研

> 调研时间：2026-12-19。基线版本：1.3.13(33)，arm64-v8a，Android 21–31。
> 调研方式：GitHub 仓库检索（arkui-x / openharmony / harmonyos hap runner android / arkts runtime android 等），对命中仓库实读 README 与组织仓库列表。
> 结论先行：与本项目（Android 侧宿主，选包→解析解包→判定→ArkUI-X 渲染运行）形态最接近的成熟开源成品只有 **HOA**；**MMSpace** 是另一路线（整套鸿蒙虚拟机）；**abcde** 是可被 Java 工程引用的解析/逆向库；**arkui-x 官方组织**是上游框架而非同类成品。除这四类外，未检索到其他可运行的鸿蒙安卓移植成品。

## 一、结论速览

| 仓库 | 路线 | 语言/栈 | Star | 活跃度 | 与本项目匹配度 | 关系定位 |
| --- | --- | --- | --- | --- | --- | --- |
| [harmony-on-android/HOA](https://github.com/harmony-on-android/HOA) | 轻量运行时容器：ArkUI-X 体系直接加载原生 HAP | Kotlin + C++ 补丁链 | 846 | 近期仍有更新（组织 14 仓） | ★★★★★ 最直接对标 | 同类竞品，能力可对照/部分借鉴 |
| [corespaceteam/MMSpace](https://github.com/corespaceteam/MMSpace) | 整套 OpenHarmony 7.0 镜像虚拟机 | 原生安卓壳 + OHOS 镜像 | 236 | 2026-12 更新，已上 Google Play | ★★☆ 路线不同 | 参照系：虚拟机路线的能力清单 |
| [Yricky/abcde](https://github.com/Yricky/abcde) | 鸿蒙逆向/解析工具包，可出平台无关 JVM jar | Kotlin（JVM） | 551 | 2026-12 更新 | ★★★ 解析层可集成/借鉴 | 可直接被 Java 宿主引用的解析库 |
| [arkui-x](https://github.com/arkui-x) 组织 | 官方跨端 UI 框架与 Android/iOS 适配层 | C++/JS/TS | 单仓 5–29 | 2026-12 更新 | ★★★ 本项目运行时上游 | 依赖的上游框架，非竞品 |

检索未命中：HAP 安装器/应用市场、独立 ArkTS 运行时容器、其他鸿蒙安卓移植成品；`harmonyos hap runner android`、`arkts runtime android` 关键词在 GitHub 仓库检索结果为 0。

## 二、逐个拆解

### 2.1 HOA — Harmony on Android（最直接同类）

- 定位：在 Android 上无需修改运行 OpenHarmony / HarmonyOS 的 HAP；实验性项目，核心运行时已搭，ArkTS 页面渲染与原生 `.so` 加载均验证通过，大量系统 API 尚未实现，兼容性有限。
- 已支持能力（README 实读）：
  - ArkTS 页面渲染：SurfaceView + Skia，兼容 SDK 5.0 / 6.0 ABC 格式；
  - HAP 安装与启动：ZIP 解析、流式解压、多进程槽位管理（5 槽）；
  - `resources.index` 解析：V1（OHOS 5.0）/ V2（SDK 6.0）双版本；
  - 原生 `.so` 加载：无 RUNPATH 的闭源 `.so` 拓扑依赖加载 + musl ABI bridge（`libb.so`）；
  - C++ STL（libc++_shared）：std::string/vector/map/thread/exception/RTTI 通过；
  - HDC 协议：TCP 8710，install/uninstall/shell/file send，DevEco Studio 可识别为设备；
  - 权限映射：普通权限自动映射，危险权限需手动；生命周期：onCreate/onResume/onPause/onDestroy 对接，中间状态未实现；HDS 组件 70+ 为 mock。
- 未支持：完整 Bundle Manager、后台能力/Service、分布式/多设备。
- 底层依赖链（组织 14 仓）：`arkui_for_android`、`arkui_ace_engine`、`app_framework`、`arkcompiler_ets_runtime`、`arkui_napi`、`graphic_graphic_2d`、`third_party_skia`、`third_party_musl`、`plugins`、`build_plugins`、`build`、`manifest`、`sample_in_harmonyos` 等，是 ArkUI-X 源码的定向 fork + 补丁集。
- 原理要点：Java 层 `setOhosHapMode(true)` 经 JNI 传入 ETS VM，模块路由时激活 OHOS 兼容路径，自动适配 SDK 5.0/6.0 ABC record 名格式差异；ELF patch 将 DT_NEEDED `libc.so` 替换为 `libb.so`。
- 环境要求：Android 11+，arm64-v8a；构建约 100GB 磁盘、数小时。

### 2.2 MMSpace — 蒙蒙空间（虚拟机路线参照系）

- 定位：在安卓上以普通应用运行整套 OpenHarmony 7.0，无需 Root/刷机；提供独立空间、应用克隆、文件互传。
- 能力清单（可作为本项目 API 桥接/设备能力对照）：
  - 空间管理：新建虚拟机、分辨率（480p/540p/720p/1080p/自定义）、横竖屏、帧率（30/60/90/120）、渲染方式（智能/GPU/CPU 软渲染）；
  - 克隆虚拟机、应用克隆（单应用最多 100 分身，数据独立）；
  - 宿主能力桥接：相机、麦克风、音频播放、定位、传感器（加速度/陀螺仪/磁场/光照/气压/接近）、剪贴板双向复制；
  - Root 权限管理（仅虚拟机内生效）、USB 调试经 ADB 端口转发后 hdc 连入 shell、安卓↔鸿蒙文件双向传输、快捷启动。
- 约束：Android 9+ ARM64；Android 9/10 仅 CPU 软渲染；同一时间只运行一个空间，启动新空间自动停旧空间。
- 与本项目路线差异：MMSpace 虚拟化完整系统镜像（镜像重、吃存储、软渲染卡顿）；本项目不跑整镜像，只把单个 HAP 交给 ArkUI-X 宿主渲染，轻量但兼容面受上游 ArkUI-X 约束。

### 2.3 abcde — 鸿蒙解析/逆向库（解析层候选，需先构建接入）

- 定位：Kotlin Multiplatform 编写的 OpenHarmony 逆向工具包；核心库只发布 **JVM 变体**（`jvm { withJava() }`，jvmToolchain 17），非 Android 库。
- 能力：解析方舟字节码 `.abc` 的类信息、方法信息、字面量数组；反汇编；解析资源索引 `resources.index`；GUI 可树形查看 `.abc / .hap / .index`；命令行 `--cli --dump-class` / `--dump-index` 输出文本/JSON。
- 工程结构与发布范围（2026-12-19 实读 `settings.gradle.kts` / `build.gradle.kts` / 各模块 `build.gradle.kts`）：
  - 已发布模块：`modules:common`、`modules:abcde`（字节码）、`modules:resde`（资源索引）；
  - **未发布模块：`modules:hapde`**（hap 容器树形解析）不在 `publishToMavenLocal` 列表；需先自行解包 hap（本项目已有解包逻辑），把 `modules.abc` / `resources.index` 喂给核心库；
  - `abcdecoder` 主 GUI 是 JetBrains Compose Desktop 应用，**不能进 Android**，只能取库代码；
  - 依赖：Kotlin stdlib、`kotlinx-serialization-json 1.7.0`；resde 仅依赖 common。
- 获取方式（核实结果）：
  - 无 GitHub Releases 附件；Maven Central 坐标 `io.github.yricky.oh:abcde-jvm:*` 返回 404，**未上中央仓**；
  - 只能 clone 源码跑 `./gradlew publishToMavenLocal`（要求 JDK17 工具链、Gradle、联网拉 Kotlin Multiplatform / serialization 依赖），或取 GitHub Actions 工作流产物；
  - 发布坐标 `io.github.yricky.oh:abcde-jvm:0.1.0-dev-<commit>`，版本为开发快照，API 可能变动。
- 许可证：Apache-2.0，可商用/可引用，需保留 LICENSE 与署名。
- 对本项目的两条接入路线：
  - **路线 A（推荐，低风险）**：不打进 APK，仅在构建机/离线矩阵脚本里把 abcde 当命令行解析器，dump 结果并入静态体检报告与兼容矩阵（`scripts/run-matrix.ps1`）；不碰 Android 运行时兼容问题。
  - **路线 B（后续验证项）**：构建 `abcde-jvm` jar（含 Kotlin stdlib + serialization）放入 `libs` 进 d8 编 dex；需先在真机/模拟器验证类加载、`FileChannel.map` mmap 与序列化不炸；Kotlin/serialization 进 dex 会增加体积，桌面 JVM API 在 ART 上的行为未验证。
- 对判定码的可借鉴点：补强 `NO_ABC / ABC_VERSION_TOO_OLD / ABC_FORMAT_UNKNOWN` 的字节码版本与格式识别；补 `resources.index` 资源名/类型/条目解析。
- 局限：反编译为实验性（不支持 tryCatch、部分 async 字节码）；API 示例基于桌面 JVM 的 mmap。

### 2.4 官方 arkui-x 组织（上游框架）

- 仓库：`docs`（开发者文档）、`arkui_for_android`（Android 适配层）、`arkui_for_ios`（iOS 适配层）、`app_framework`（应用适配层）、`plugins`（@ohos.xxx 跨端插件）、`samples`（跨端示例）、`cli`（跨平台构建命令行）。
- 本项目当前使用其预编译 ArkUI-X 运行时（`arkui-x` SDK 目录），未 fork 源码打补丁；这是与 HOA 的根本工程差异之一。
- 上游已知限制（与 `docs/11` 一致）：跨 Android/iOS 的三方插件生态空白；鸿蒙独有 Kit（软总线、服务卡片、车机互联、TTS 等）在安卓无对等实现；部分 Kit 运行期提示不支持跨平台。

## 三、与本项目现状对照

| 维度 | 本项目 1.3.13 | HOA | MMSpace | abcde |
| --- | --- | --- | --- | --- |
| 运行路线 | 单 HAP 交 ArkUI-X 宿主渲染 | ArkUI-X + 自研补丁链直接加载原生 HAP | 整套 OHOS 镜像虚拟机 | 不运行，只解析 |
| 宿主栈 | Java | Kotlin + C++ | 原生安卓壳 + 镜像 | Kotlin/JVM 库 |
| OHOS 闭源 `.so` | 不支持（判定 ABI_MISSING 等拦截） | musl bridge + ELF patch 加载 | 镜像内原生运行 | 不涉及 |
| 静态判定/诊断 | 18 判定码 + 健康自检 + 诊断详情 | 无面向用户的判定报告 | 环境检测（设置项） | 解析展示，非判定 |
| 多源分发/自更新 | 4 源并行探测、分片校验、断点续传、指纹台账 | 无 | 应用商店分发 | 不涉及 |
| 管理/收藏/日志 | 列表/分组/收藏/最近运行/操作日志/导出 | 5 槽位管理 | 空间/分身管理 | 不涉及 |
| HDC/调试协议 | 无 | TCP 8710 HDC daemon | hdc 经端口转发 | 不涉及 |
| 设备能力桥接 | 方向二 API 桥接（高频系统 API） | 部分 HDS mock | 相机/麦/定位/传感器/剪贴板 | 不涉及 |

## 四、可落地的借鉴/集成建议（优先级自排，未开工）

1. **解析层补强（路线 A 优先）**：先在构建机/离线矩阵以命令行方式复用 abcde 解析 `.abc`/`.index`，补齐字节码版本/格式与资源索引静态体检；内嵌 APK（路线 B）列为后续真机验证项。注意 abcde 无预编译 jar、未上中央仓，需先 clone 用 Gradle 出包；`hapde` 未发布，hap 解包仍由本项目负责。
2. **运行时能力缺口对照**：对照 HOA 的 musl bridge / ELF patch / 多槽位方案，明确本项目若要跑带 OHOS 闭源 `.so` 的 HAP，必须补的底层链路；当前以 `ABI_MISSING / RUNTIME_MISSING` 拦截属于已知边界。
3. **设备能力桥接清单**：参照 MMSpace 的相机/麦克风/定位/传感器/剪贴板桥接项，盘点方向二 API 桥接尚未覆盖的能力，按高频度排期。
4. **工程化备选**：若后续需要改 ArkUI-X 源码补丁，再评估 HOA 的 repo manifest 多仓管理方式；当前单仓 + 预编译 SDK 维持不变。

## 五、边界与未执行项

- 本轮仅做仓库检索与 README/组织列表实读，未克隆编译任一外部项目，未跑其运行时；star/活跃度以检索时点为准。
- 未对 HOA 的补丁链、MMSpace 的镜像做源码级走查；上述能力描述来自其公开 README。
- 外部项目许可：HOA 组织多仓 Apache-2.0；MMSpace 另有分发条款；abcde 许可以其仓库为准。若后续集成代码，需单独核对许可证与溯源。
