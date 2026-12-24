# HAP Runner for HarmonyOS

> 个人学习项目，与 HarmonyOS / OpenHarmony 官方无关。
> 一个 Android 侧宿主：在安卓手机上选择、解析、解包并运行 HarmonyOS 的 `.hap` 应用，页面经 ArkUI-X 运行时渲染。

- 包名：`com.haprunner`
- 版本：`1.3.14`（versionCode 34）
- 兼容：minSdk 21 / targetSdk 31，arm64-v8a
- 定位：通用容器，APK 不内置任何示例 HAP 模块；装什么跑什么

## 核心闭环

```
选包 / 扫描 / 打开方式送入
  → 解析 module.json（Stage）或 config.json（FA）
  → 结构化判定（能跑 / 为什么不能跑 / 怎么办）
  → 安全解包到私有隔离目录
  → 运行前同步到引擎默认模块树
  → 独立进程 :host 拉起 ArkTS 页面
```

## 特性

- **选择 / 扫描 HAP**：手动挑选 `.hap`，扫描本机存储与已授权目录树（Android 11+ 需「所有文件访问权限」），支持文件管理器「打开方式」直接送入。
- **解析 HAP**：读取 `module.json`，判断模型、兼容级别、主 EntryAbility，生成实例名与摘要，附带文件 SHA-256。
- **结构化判定**：18 个稳定判定码（`OK` / `NO_ABC` / `ABI_MISSING` / `BYTECODE_UNSUPPORTED` / `ABC_VERSION_TOO_OLD` / `HSP_UNSUPPORTED` / `SECURITY_REJECTED` …），每个码对应「等级 + 人话 + 建议动作」，UI 只渲染码，不各写一套文案。
- **解包装配**：HAP 先解包到私有隔离目录 `arkui-x/ext/<包名-模块-短哈希>/`，运行前同步到引擎默认模块树 `arkui-x/<moduleName>/`；路径越界、压缩炸弹、条目/体积超限一律拒绝并回滚。
- **运行时探测**：检测方舟引擎 `.so`、Java 适配层、宿主 Activity 是否齐备；缺失时给出精确缺项提示。
- **多源自更新**：4 源并行探测（自建 8081 / GitHub raw / Gitee raw / 局域网），单源 2.5s+4.5s、整体 9s 封顶；弹窗逐源显示 ✓/✗ 与耗时；全源失败回落上次成功清单并标注「缓存」；换源支持「测试该源」；下载支持进度、取消、断点续传，SHA-256 校验通过才拉起安装。
- **本机操作日志**：环形记录关键交互（启动、协议、公告、导入、扫描、权限、运行/停止、更新、清缓存、切主题、清空日志等），仅写本机私有目录、不联网不上传；弹窗查看 / 清空 / 一键复制到剪贴板，并并入导出运行日志。
- **协议与公告**：首次启动协议授权双按钮（同意 / 不同意并退出）；更新公告联网同步市场清单 notes，单按钮确认。
- **管理与诊断**：卡片列表 / 分类筛选 / 搜索排序 / 长按菜单 / 详情 / 删除；运行状态与一键停止；运行日志导出；存储缓存清理；明暗模式；隐私与权限说明。
- **命令行一键打包**：`aapt2` → `javac` → `d8` → 资源/原生库/assets 拼装 → `zipalign` → `apksigner`，无需 Android Studio。
- **两种构建形态**：不带运行时（仅解析/解包）；带 ArkUI-X 运行时（可真正渲染 ArkTS 页面）。

## 文档

| 文档 | 内容 |
| --- | --- |
| `docs/10-开发记录.md` | 从初始提交到 1.3.14 的版本迭代脉络、关键决策与缺陷修复台账 |
| `docs/11-后期方向展望.md` | 竞品缺口盘点、R1–R14 路线方向与分阶段规划、风险约束 |
| `docs/12-AI开发对话总结.md` | AI 辅助开发的过程分工、关键口径、踩坑记录与交接要点 |
| `docs/15-最小可运行HAP制作指南.md` | 从零做一个最小 Stage HAP：骨架、逐文件内容、命令行构建、送进运行器验证与判定码对照 |
| `docs/16-GitHub同类开源方案调研.md` | GitHub 同类方案匹配：HOA（轻量容器）、MMSpace（虚拟机）、abcde（解析库）、官方 arkui-x 上游对照与借鉴点 |
| `docs/01-需求与验收.md` | 目标、用户、功能清单（FR）、非目标、验收标准（AC） |
| `docs/02-可行性与立项.md` | 技术可行性、成本排期、风险清单、立项结论 |
| `docs/03-产品规划与MVP.md` | 主闭环、页面结构、优先级、版本脉络、下一轮规划 |
| `docs/04-技术方案.md` | 分层架构、运行链路、判定码表、自更新协议、安全方案、构建链 |
| `docs/05-开发实现.md` | 代码如何变成可安装包、改动范围与代码约定 |
| `docs/06-测试与质量.md` | 用例矩阵、离线复跑记录、缺陷台账、未执行项 |
| `docs/07-部署与回滚.md` | 三源拓扑、发布 checklist、三级回滚 |
| `docs/08-运维与迭代.md` | 巡检、故障处置、备份、版本规则、迭代路线 |
| `docs/09-复盘.md` | 目标 vs 结果、做对/做错、流程结论、下一步 |
| `接手文档.md` | 环境准备、目录职责、源码导读、排障对照表 |
| `analysis/audit.md` | 时间线台账、实测过程与判定依据 |

## 目录结构

```
├─ src/com/haprunner/                宿主 Java 源码
│  ├─ MainActivity.java              主界面、权限申请、进度回调、运行入口、自更新交互、操作日志包装
│  ├─ OpLog.java                     本机操作日志环形存储（files/oplog.json，上限 500，新→旧）
│  ├─ UpdateChecker.java             多源清单探测、缓存、下载与校验
│  ├─ HapScanner.java               扫描本地存储 / 目录树下的 .hap，URI 树持久化
│  ├─ HapPackage.java                HAP 解析：模型、兼容判定、主 ability、摘要、校验和
│  ├─ HapStore.java                  HAP 导入、应用目录存放、列表与删除
│  ├─ Verdict.java                   判定码 / 等级 / 文案 / 建议的唯一映射源
│  ├─ RuntimeProbe.java              ArkUI-X 运行时齐备性探测与缺项提示
│  └─ ApkProvider.java               安装包 content:// 提供器
├─ host-runtime/com/haprunner/        运行时齐备时一并编入的宿主类
│  ├─ HapApp.java                    Application 挂载
│  ├─ HapHostActivity.java           ArkUI-X 宿主 Activity（独立进程 :host）
│  ├─ HapRuntimeBridge.java           反射桥接引擎路径接口
│  ├─ ModuleSync.java                 外部隔离目录同步到引擎默认模块树
│  └─ BakedBundleBootstrap.java      内置框架资源自举落盘
├─ tools/                            离线检查 CLI（与 Java 判定同序）
├─ samples/minimal-hap/              最小 Stage HAP 模板源码（参考用，不打包进 APK）
├─ scripts/                          一键发版、发布巡检、投递脚本
├─ docs/                             生命周期文档套件（01–12）
├─ arkuix-template/.arkui-x/         ArkUI-X 工程配置模板
├─ res/                              启动图标与 strings
├─ AndroidManifest.xml               清单：网络 / 存储 / 安装包 / 前台服务权限
├─ build.ps1                         命令行打包脚本
└─ publish.ps1                       生成三份更新清单
```

## 构建环境

| 组件 | 说明 |
| --- | --- |
| Android SDK | build-tools 35.0.0、platforms android-35 |
| JDK | 21（`javac --release 8` 编译） |
| ArkUI-X SDK | 可选；提供 `arkui_android_adapter.jar`、`libarkui_android.so`、`systemres` 与插件 jar/so |
| adb | 用于 `-Install` 装机与 `-Launch` 拉起 |
| PowerShell | **必须 pwsh 7**（5.1 对有序字典/表达式兼容差，会静默丢判定列） |

## 构建

```powershell
# 普通构建（不含 ArkUI-X 运行时，只能解析 / 解包）
.\build.ps1

# 带 ArkUI-X 运行时构建，并安装到已连接设备
.\build.ps1 -ArkuiXSdk "<ArkUI-X SDK 根目录>" -Install

# 精简包（当前发布形态）
.\build.ps1 -ArkuiXSdk "<ArkUI-X SDK 根目录>" -Minimal

# 探测本机 ArkUI-X 运行时是否齐备
.\build.ps1 -Probe

# 构建后拉起应用
.\build.ps1 -Launch
```

参数：

| 参数 | 说明 |
| --- | --- |
| `-ArkuiXSdk <path>` | ArkUI-X SDK 根目录；留空则自动探测常见安装路径 |
| `-MusicProject <path>` | 关联示例工程根目录（仅缺失时补启动图标，不打包内置 HAP） |
| `-Install` | 构建完成后 `adb install -r` 装机 |
| `-Launch` | 装机后拉起主 Activity |
| `-Probe` | 只探测运行时，不构建 |
| `-Minimal` | 精简包（不含运行时） |

当前发布产物：`dist\HapRunner-1.3.14-arkui-x-min.apk`，79,925,664 B，sha256 `abece3d79ea89390d401c5697574c1317e9589fd7ec51a8f1ba22c10e077b949`，apksigner 验签通过。

## 发布

```powershell
.\publish.ps1 -Notes "<更新说明>"                                       # 生成三份清单
pwsh -NoProfile -File scripts\check-release.ps1 -LocalApk dist\<apk>    # 巡检三源
```

清单：`latest.json`（GitHub）、`latest-gitee.json`（Gitee）、`publish\latest-server.json`（自建源）。上线与回滚规则见 `docs/07-部署与回滚.md`。

## 使用

1. 打开「HAP 运行器」→ 选择 `.hap` 文件（或授权目录后扫描）。
2. 在「我的应用」卡片列表中点目标 HAP，查看解析摘要与判定。
3. 点卡片运行：运行时齐备且判定为「可运行」时由 `HapHostActivity` 拉起 ArkTS 页面；否则按判定码提示补齐。
4. 更多菜单 → 操作日志：查看本机最近记录，可清空或一键复制；运行日志可经系统分享面板导出。

## 已知限制

- ArkUI-X 下子组件的 `aboutToAppear` / `onAppear` 不回调，数据加载需放在入口页生命周期并通过 AppStorage 订阅。
- 网络明文仅通过 `networkSecurityConfig` 白名单对已知更新源主机放行，其余域名默认强制 TLS；网络权限必须声明在本宿主清单（HAP 内的权限声明对 Android 无效）。
- 当前仅验证 arm64-v8a 设备。
- 旧版 FA（`config.json`）、无 `.abc` 的包、依赖 HSP/多模块的包、字节码版本超范围的包均判为不支持，不做兼容 hack。
- 兼容性目前只覆盖一台真机（见 `docs/06` 未执行项）。

## 关联项目

- [heimayun-music-self](https://github.com/180lisilence/heimayun-music-self)：由本运行器加载的 HarmonyOS 音乐应用示例。
