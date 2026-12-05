# HAP 运行器 · 竞品调研与下一步开发方向

> 调研时间：2026-12-05（第二轮深挖）　对象：Android 侧 HarmonyOS HAP 宿主容器（包名 `com.haprunner`，v1.3.2 / versionCode 22，arm64-v8a）
> 目的：对照同类 HAP 运行/加载方案、官方跨平台框架、插件化容器安全实践与应用分发工程实践，梳理下一步可落地方向。

## 一、当前基线（v1.3.2 已具备）

- **选包/扫描/送入**：手动选 `.hap`，扫描本机存储与授权目录树，支持「打开方式」送入；Android 11+ 需所有文件访问权限。
- **解析与判定**：读 `module.json`（Stage）/ `config.json`（FA），13 个稳定判定码（`OK` / `NO_ABC` / `ABI_MISSING` / `BYTECODE_UNSUPPORTED` / `HSP_UNSUPPORTED` / `SECURITY_REJECTED` …），每码对应等级 + 人话 + 建议动作。
- **隔离解包**：先解包到私有隔离目录，运行前同步到引擎默认模块树；路径越界、压缩炸弹、条目/体积超限拒绝并回滚。
- **运行链路**：独立进程 `:host` 拉起 ArkTS 页面；运行前探测方舟引擎 `.so`、Java 适配层、宿主 Activity 是否齐备并给缺项提示。
- **多源自更新**：4 源并行探测（自建 8083 / GitHub raw / Gitee raw / 局域网），单源超时与整体封顶；逐源 ✓/✗ 与耗时；全源失败回落缓存清单；下载进度/取消/断点续传，SHA-256 校验通过才安装。
- **管理与诊断**：卡片列表、分类筛选、搜索排序、长按菜单、详情/删除、运行状态与一键停止、日志导出、缓存清理、明暗模式、权限说明。
- **构建链**：`aapt2 → javac → d8 → 资源/原生库/assets 拼装 → zipalign → apksigner` 命令行打包；两种形态（不带/带 ArkUI-X 运行时）。

## 二、同类方案与行业实践盘点

| 编号 | 方案/参照 | 类型 | 可借鉴的高价值点 |
| --- | --- | --- | --- |
| A1 | HOA（harmony-on-android，社区称「鸿易通」） | 开源实验性 HAP on Android，与本运行器定位最接近 | 基于 ArkUI-X weekly_20260518 Android 构建体系，8 个定制仓库（repo+manifest）定向适配；ETS VM 执行 `modules.abc`，ACE 引擎渲染到 SurfaceView；Java 层 `setOhosHapMode(true)` 经 JNI 传入 ETS VM，模块路由激活 OHOS 兼容路径，自动适配 SDK 5.0/6.0 ABC record 名格式差异；`libb.so`（musl ABI bridge，需 NDK 28+ aarch64 clang）在 bionic 上跑 OHOS 闭源 `.so`，ELF patch 替换 `DT_NEEDED libc.so`，`elf_load_with_deps` 拓扑加载无 RUNPATH 的 `.so`；实现 HDC daemon 支持 DevEco 识别与一键部署。**现状**：UI 渲染与原生 `.so` 加载已验证，数千项系统 API 仅完成基础子集，分布式流转/跨设备互联/鸿蒙 AI 等高阶能力不兼容，游戏与专业办公类易闪退 |
| A2 | 卓易通（官方反向兼容容器） | 鸿蒙系统跑安卓应用的官方过渡容器 | 与 HOA 互为正反：官方在系统层做 APK 兼容层；本运行器属于第三方在安卓侧跑 HAP。可对照其「有限兼容、能力裁剪、不可控」的定位边界，避免承诺超出实测范围的兼容度 |
| A3 | ArkUI-X 官方跨平台框架 | 华为官方 | 一套 ArkTS/ArkUI 交叉编译 HAP / APK / IPA；**仅 UI 层跨平台**，系统能力需经 NAPI 桥接或平台分支适配；第三方库必须分平台适配，同一份 HAR 不能直接在 Android/iOS 运行；C/C++ 需为 arm64-v8a / armeabi-v7a / x86_64 / ohos 多套工具链编译；权限、网络、存储在 Android 侧需落到 `AndroidManifest` / OkHttp / `getFilesDir()` 等对等实现 |
| A4 | ArkUI-X 已知不支持/坑点清单 | 平台约束参照 | Core Speech Kit 等系统 Kit 运行期提示 `can't support crossplatform application`；`useNormalizedOHMUrl=true` 在安卓启动直接闪退/白屏；推送等鸿蒙化三方库又要求该配置，存在冲突；社区 issue 集中在 Web 拦截/UA、键盘适配、关系型数据库、高刷列表抖动、Span emoji 显示等 |
| A5 | Google Play In-App Updates | 应用内更新工程实践 | 更新优先级 0–5（灵活更新/立即更新）；灵活更新后台下载 + 状态监听 + 进度条；安装状态回调 |
| A6 | 小米检查更新 SDK | 厂商更新实践 | 增量更新（识别版本跳商店）；按设备属性 / API-Level 过滤推送；系统商店升级成功率 |
| A7 | 自研分发引擎（边缘调度 / 差分合并 / 安全沙箱） | 分发架构参考 | 多候选节点实时探测时延/丢包/带宽并动态选路、故障源剔除；二进制段级差分、块级哈希比对、合并后一致性校验；独立沙箱落盘 + 签名链校验 + 完整性验证 + 安装行为日志 |
| A8 | 企业级多源校验分发 | 安全分发参考 | 下载前 RSA 签名完整性核验 + 服务端哈希比对防中间人；分片签名；版本清单记录编译时间/提交哈希/签发密钥/变更日志，可追溯；增量包 bsdiff |
| A9 | Android 动态代码加载 / 插件化容器安全 | 安全红线参照 | 动态加载代码存在篡改替换、数据渗漏、任意代码执行风险；缓解：代码放内部存储/分区存储等可信位置；加载前做完整性校验（哈希加密存内部存储）；加载前验签；插件化/多开场景需防 UID 共享导致的权限重用、重打包、界面劫持、中间人、提权、数据滥用、代码注入；插件数据重定向到容器私有子目录；签名方案 v1/v2/v3 递进；Android 13 起废弃 shared UID |

## 三、下一步开发方向（编号清单）

| 编号 | 方向 | 现状差距 | 参照 | 实现要点 | 优先级 | 投入 |
| --- | --- | --- | --- | --- | --- | --- |
| R1 | 兼容面扩展：FA / HSP 多模块 / 字节码范围 | 旧版 FA、无 `.abc`、依赖 HSP/多模块、超范围字节码均判不支持 | A1、A3 | 补 `config.json` 解析与降级；识别 HSP 依赖并给出明确缺失提示；放宽字节码版本边界并标注实测范围；参考 `setOhosHapMode` 思路适配 SDK 5.0/6.0 ABC record 名格式差异 | P1 | 高 |
| R2 | ABI 覆盖扩展 | 仅验证 arm64-v8a | A1、A3 | 评估 armeabi-v7a / x86_64 适配；`.so` 依赖桥接与拓扑加载；按设备 ABI 标注可运行性；musl/bionic 桥接逐库验证 | P1 | 高 |
| R3 | 高频系统 API 桥接补齐 | 子组件 `aboutToAppear/onAppear` 不回调；部分系统能力未映射 | A1、A3、A4 | 建 API 映射表：网络、存储、Preferences、弹窗、路由、设备信息；缺口用入口预加载 + AppStorage 订阅规避并标注；经 NAPI/反射桥把高频能力落到 Android 对等实现 | P1 | 中高 |
| R4 | 应用管理增强 | 仅列表/删除/搜索，无收藏分组与快捷方式 | A5 | 收藏/分组/标签、最近运行、桌面快捷方式、卡片显示版本与可更新标记、导入历史 | P0 | 中 |
| R5 | 更新分发增强：差分 + 分片校验 + 源质量排序 | 整包下载 + 整包 SHA-256；源探测仅超时/可达 | A7、A8 | 差分包/块级增量；分片哈希与签名校验；多源时延/带宽探测排序与故障剔除；更新优先级（灵活/强制） | P1 | 中高 |
| R6 | 安全与沙箱加固 | 已有隔离目录与越界/炸弹拦截 | A9、A7、A8 | 插件数据重定向到容器私有子目录；包来源标注、签名链/证书指纹记录、恶意包指纹黑名单；加载前完整性校验与验签；安装/运行行为日志；权限最小化提示；不自动提权、不静默安装未校验包 | P1 | 中 |
| R7 | 诊断与可观测 | 有日志导出与运行时探测 | A8、A4 | 日志分级与一键导出；判定码详情与引擎健康自检报告；兼容矩阵（机型/系统/ABI/字节码版本/已命中的不支持 Kit）沉淀到本地 | P0 | 中 |
| R8 | 多端与大屏布局 | 仅手机形态 | A3 | 平板/折叠屏/2in1 响应式；列表与详情在宽屏的双栏排布；键鼠与文件拖拽 | P2 | 中 |
| R9 | 生态示例与接入文档 | 不内置示例 HAP，示例为外部工程 | A3 | 随包带一个最小可运行示例 HAP；判定码对照表、开发者接入与打包说明文档 | P2 | 低 |
| R10 | 真机兼容矩阵回归 | 兼容性目前只覆盖一台真机 | A1、A3 | 建立机型/系统版本/ABI 回归用例；每次发版跑解析-判定-解包-渲染链路离线复跑；记录各 Kit 命中与闪退样本 | P1 | 中 |
| R11 | 后台与进程体验 | 独立进程 `:host`，回收策略未细化 | A7 | 进程隔离与内存回收策略；宿主保活与崩溃恢复；运行态异常捕获回退到主界面 | P2 | 中 |
| R12 | 不支持能力预检（静态依赖扫描） | 目前运行到崩溃才暴露不支持的 Kit/配置 | A4、A1 | 解析 HAP 依赖的 Kit/API 与 `build-profile` 配置（Speech Kit、分布式、推送、Telephony、`useNormalizedOHMUrl` 等），在判定阶段即标注「跨平台不支持 / 未验证 / 已知闪退」，提前给人话提示，避免进运行态白屏闪退 | P1 | 中 |
| R13 | ABC 版本与 record 格式适配 | 字节码版本超范围即拒，未做格式兼容探测 | A1 | 记录 ABC 编译 SDK 版本与 record 命名格式；对 5.0/6.0 格式差异做路由兼容探测；无法识别时给出明确字节码版本提示而非笼统失败 | P2 | 中高 |
| R14 | 容器隔离与防重打包基线 | 解包隔离已有，缺签名/指纹与数据隔离细则 | A9 | 记录每个导入 HAP 的证书指纹与哈希；二次打包/篡改后哈希不符即拒绝运行；容器内存储重定向、禁止跨插件直接读写；导出风险行为审计日志 | P2 | 中 |

## 四、建议路线

- **第一阶段（P0，管理与可观测，纯本地低风险）**：R4 应用管理增强 → R7 诊断与兼容矩阵。先让已导入的 HAP 更好管、问题更好定位。
- **第二阶段（P1，兼容、预检与分发硬骨头）**：R12 不支持能力预检 → R3 API 桥接 → R1 兼容面 → R2 ABI 扩展 → R5 更新分发 → R6 安全加固 → R10 真机回归。这是运行器核心价值，需按实测边界逐步放宽，不做无依据兼容 hack。
- **第三阶段（P2，生态、隔离与体验）**：R13 ABC 格式适配 → R14 容器隔离基线 → R8 多端布局 → R9 示例与文档 → R11 后台进程体验。

## 五、风险与约束

1. **ArkUI-X 兼容边界**：跨平台渲染与系统 API 映射存在天然缺口，判定码应如实标注「未验证 / 不支持」，避免承诺超出实测范围；高阶能力（分布式流转、跨设备互联、鸿蒙 AI、部分系统 Kit）当前无对等实现。
2. **ABI 与原生库**：OHOS 闭源 `.so` 的 musl/bionic 桥接复杂度高，需逐库验证；x86_64 模拟器适配优先级低于 arm64 真机；libb 类桥接需 NDK 28+ 工具链。
3. **已知配置坑**：`useNormalizedOHMUrl` 在安卓可能启动闪退；Speech Kit 等不支持跨平台；这些应在 R12 预检阶段拦截并提示，而不是运行态崩溃。
4. **真机矩阵不足**：当前仅单台设备结论，R1/R2/R10/R13 的兼容性结论需多机型回归后再写入说明。
5. **安全合规**：第三方 HAP 来源不可控，动态加载须默认走可信目录 + 完整性校验 + 验签 + 行为日志；防 UID 共享权限重用、重打包与劫持；不自动提权、不静默安装未校验包。
6. **明文网络**：当前依赖明文 HTTP 清单，后续按 R5 引入签名校验时一并收敛传输安全。

## 六、参考来源

- HOA · Run OpenHarmony hap on Android（codeKK）：https://p.codekk.com/detail/Android/harmony-on-android/HOA
- HOA · 原理与仓库适配（trinea 转载）：https://p.trinea.cn/detail/Android/harmony-on-android/HOA
- HOA · BUILD.md（8 仓库 manifest / musl bridge NDK 28+）：http://raw.githubusercontent.com/harmony-on-android/HOA/master/docs/BUILD.md
- 今日头条 · 卓易通（鸿蒙跑安卓）与鸿易通/HOA（安卓跑鸿蒙）对照：http://m.toutiao.com/group/7656134295639081526/
- 华为开发者 · 鸿蒙应用打包 APK 与 ArkUI-X 跨平台构建：https://developer.huawei.com/consumer/cn/blog/topic/03229196563776637
- 华为开发者 · 鸿蒙跨平台架构与第三方库集成实践：https://developer.huawei.com/consumer/cn/forum/topic/0203229014158487251
- 华为开发者 · 鸿蒙 ArkUI-X 跨平台路漫漫（不支持能力与配置坑）：https://developer.huawei.com/consumer/cn/blog/topic/03175193539859095
- ArkUI-X 社区 issues（Web/键盘/数据库/高刷/emoji 等）：https://gitcode.host/arkui-x/docs/issues
- ArkUI-X Gitee 组织（xts/arkxtest/samples/plugins 等仓）：https://gitee.com/organizations/arkui-x/projects?lang=C++
- Android Developers · 动态代码加载安全风险与缓解：https://developer.android.google.cn/privacy-and-security/risks/dynamic-code-loading
- 武汉大学学报 · Android 多开应用安全研究综述（容器/UID 共享/重打包/劫持/提权）：https://xblx.whu.edu.cn/zh/article/doi/10.14188/j.1671-8836.2023.0261/
- AOSP · 应用签名（v1/v2/v3、shared UID 废弃）：https://source.android.google.cn/docs/security/features/apksigning?hl=zh-cn
- HarmonyOS · UI 相关应用崩溃常见问题：https://device.harmonyos.com/cn/docs/apiref/harmonyos-guides/arkts-stability-crash-issues
- Android Developers · 应用内更新（Kotlin/Java）：https://developer.android.google.cn/guide/playcore/in-app-updates/kotlin-java?hl=zh-cn
- 小米澎湃 OS · 检查更新 SDK 集成指南：https://dev.mi.com/xiaomihyperos/documentation/detail?pId=1315
- 站长之家 · 自研分发引擎三层架构（边缘调度/差分合并/安全沙箱）：https://www.chinaz.com/2026/1025/65625356.shtml
