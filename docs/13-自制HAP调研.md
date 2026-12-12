# 13 · 自制 HAP 调研：从零产出一个 HarmonyOS HAP

> 调研时间：2026-12-13　范围：本机 LC（Windows）命令行工具链 + 官方公开文档
> 基线：运行器 1.3.11（code 31）；本机 SDK 26.0.0.105（apiVersion 26，Release）
> 目的：摸清「自己制作 HAP 文件」的正统路径、工程骨架、产物结构、签名链路与可行性边界，为后续示例 HAP / 自制模块做准备。

## 一、结论（先看这里）

1. **正统路径**：写一个 ArkTS Stage 模型工程 → hvigor 命令行 `assembleHap` 编译打包出 `.hap`。本机工具链已齐备，且历史已有两个 HAP 工程（黑马云音乐、门联大全）跑通过同一条命令行出包链路。
2. **不建议脱离工具链手工拼包**：HAP 里的 `ets/modules.abc` 是 Ark 编译器闭源产出，手写字节码不现实；脱离 hvigor 只能拿现成 abc + 资源走 `restool`/`app_packing_tool` 组包，成本高、无官方脚本支撑。
3. **签名是分发前提**：本机历史两个工程都只出 unsigned 包；真机/市场分发需要补调试签名或发布签名链路（见第五节）。
4. **能力边界**：自制 HAP 只能用运行器已验证的 ArkUI 渲染能力；鸿蒙独有 Kit（分布式流转、服务卡片、推送、TTS 等）在 Android 运行器上无对等实现，`useNormalizedOHMUrl` 在安卓可能启动闪退。

## 二、本机工具链现状（已逐项核验存在）

| 组件 | 本机路径 / 值 | 说明 |
| --- | --- | --- |
| DevEco 根目录 | `D:\TOOL\devecostudio\devecostudioapp\DevEco Studio` | 安装根，以下相对路径均挂在它下面 |
| JBR JDK | `$d\jbr`（OpenJDK 25.0.2） | `JAVA_HOME`，编译/签名用 |
| HarmonyOS SDK | `$d\sdk`（目录联接 `E:\DevEcoSDK\default`） | 26.0.0.105，含 `openharmony/{ets,js,native,toolchains}` |
| Node.js（DevEco 内置） | `$d\tools\node\node.exe` | hvigor 运行时；另有 `D:\TOOL\nodejs\node.exe` |
| hvigor wrapper | `$d\tools\hvigor\bin\hvigorw.js` | 命令行构建入口（另有 `hvigorw` / `hvigorw.bat`） |
| 资源编译工具 | SDK `toolchains\restool.exe` | `resources/` → `resources.index` + 资源产物 |
| 组包工具 | SDK `toolchains\lib\app_packing_tool.jar` | 把编译产物打成 HAP/APP |
| 签名工具 | SDK `toolchains\lib\hap-sign-tool.jar`、`binary-sign-tool.jar` | 证书/Profile 签名与重签 |
| 设备安装工具 | SDK `toolchains\hdc.exe` | 推包到真机/模拟器安装 |
| `local.properties` | `sdk.dir=E:/DevEcoSDK`，`nodejs.dir=D:/TOOL/nodejs` | 工程级本机环境，不入库 |

SDK 版本：`apiVersion 26`、`platformVersion 26.0.0`、`version 26.0.0.105`、Release 版。工程 `compatibleSdkVersion` / `targetSdkVersion` 应与之对齐（历史工程均写 `26.0.0`）。

## 三、标准 Stage 工程骨架（最小可出包）

```
my-hap/
├─ AppScope/
│  ├─ app.json5                         # 包名/厂商/版本号/版本名/图标/名称
│  └─ resources/base/element/string.json # 应用名 $string:app_name
├─ entry/
│  ├─ build-profile.json5               # 模块 apiType/arkOptions/obfuscation/targets
│  ├─ oh-package.json5                  # 模块名/版本/三方依赖
│  └─ src/main/
│     ├─ module.json5                   # 模块定义：类型/主入口/设备/页面/abilities/权限
│     ├─ ets/
│     │  ├─ entryability/EntryAbility.ets  # UIAbility 入口，loadContent 页面
│     │  ├─ common/                        # 公共服务/工具（可选）
│     │  └─ pages/Index.ets                 # 页面
│     └─ resources/
│        ├─ base/element/{string,color,float}.json
│        ├─ base/media/（图标/图片）
│        ├─ base/profile/main_pages.json  # 路由表 pages 列表
│        ├─ dark/（深色资源，可选）
│        └─ rawfile/（音频/原始文件，可选）
├─ build-profile.json5                  # 工程级 product/SDK 版本/strictMode/buildModeSet
├─ oh-package.json5                     # 工程级三方依赖
├─ hvigorfile.ts                        # appTasks 内置插件，不可改
├─ hvigor/hvigor-config.json5            # hvigor 执行/日志/节点选项
└─ local.properties                     # 本机 SDK/node 路径（不入库）
```

### 关键文件职责

- **`AppScope/app.json5`**：`bundleName`（包名，与 Profile 绑定）、`vendor`、`versionCode`（整数）、`versionName`（字符串）、`icon`、`label`。
- **`entry/src/main/module.json5`**：`module.name`、`type: entry`、`mainElement`（主入口 Ability 名）、`deviceTypes`（phone/tablet）、`pages`（路由 `$profile:main_pages`）、`abilities[]`（`name`/`srcEntry`/`icon`/`label`/`exported`/`skills`）、`requestPermissions[]`。
- **`EntryAbility.ets`**：继承 `UIAbility`；`onWindowStageCreate` 里 `windowStage.loadContent('pages/Index', ...)` 挂首页面。
- **`main_pages.json`**：`src` 数组列出全部页面路由。
- **`build-profile.json5`（工程级）**：`products[].targetSdkVersion/compatibleSdkVersion`、`runtimeOS: HarmonyOS`、`strictMode.caseSensitiveCheck`、`buildModeSet: [debug, release]`。
- **`hvigorfile.ts`**：`import { appTasks } from '@ohos/hvigor-ohos-plugin'`，`system: appTasks`。

## 四、源码 → 产物映射（HAP 内部条目，解包实测）

以本机历史 unsigned HAP 解包为准，标准 entry 型 HAP 顶层条目：

| HAP 内条目 | 来源 / 产出工具 | 作用 |
| --- | --- | --- |
| `ets/modules.abc` | ArkTS `.ets` 经 Ark 编译器产出（hvigor/IDE 插件内） | ArkTS 字节码，运行时 VM 执行 |
| `module.json` | `module.json5` 编译转换 | 模块/Ability/权限/设备的结构化描述 |
| `pack.info` | 打包工具生成 | 包汇总：app（bundleName/type/version）、modules、apiVersion |
| `pkgContextInfo.json` | 打包工具生成 | 包上下文信息 |
| `pkgSdkInfo.json` | 打包工具生成 | 三方 HAR / so 依赖清单（类型、版本、是否直接依赖） |
| `resources.index` | `restool.exe` 资源编译产出 | 资源索引，运行时按名取资源 |
| `resources/base|dark|rawfile/...` | 工程 `resources/` 原样/编译后落入 | 元素串、媒体、路由配置、原始文件 |
| `libs/<abi>/*.so` | 原生库（纯 ArkTS 工程可无） | 对应 ABI 的原生二进制 |
| 签名块 / `META-INF` | 签名工具写入 | 证书 `.cer` + Profile `.p7b`；unsigned 包无签名块 |

> 对照样本：`23dshgohap`（魔改混合包，含 Flutter/node/自研 so）顶层同样是 `module.json / pack.info / ets/modules.abc / libs/<abi> / resources / resources.index`，条目口径一致。

## 五、命令行构建与签名

### 5.1 前置环境

- JDK（`$d\jbr`）、Node、SDK 路径就位；工程 `local.properties` 指向本机 SDK/node。
- 三方依赖：`ohpm install --all`（工程及各模块）。

### 5.2 构建命令（脱离 IDE 界面，本机已验证）

```powershell
$d = 'D:\TOOL\devecostudio\devecostudioapp\DevEco Studio'
$env:JAVA_HOME = Join-Path $d 'jbr'
$env:DEVECO_SDK_HOME = Join-Path $d 'sdk'
$env:Path = (Join-Path $d 'jbr\bin') + ';' + $env:Path
$node = Join-Path $d 'tools\node\node.exe'
$hvigorw = Join-Path $d 'tools\hvigor\bin\hvigorw.js'

# debug 构建
& $node $hvigorw --mode module -p module=entry@default -p product=default `
  -p buildMode=debug assembleHap --no-daemon

# release 构建：把 buildMode=debug 改为 release
```

产物路径：`entry\build\default\outputs\default\entry-default-unsigned.hap`。
常用扩展参数：`-p product=default`、`-p module=entry@default`（需配 `--mode module`）、`-p buildMode={debug|release}`、`--no-daemon`。

### 5.3 签名方式

**A. 自动签名（调试）**
DevEco Studio 登录华为账号，`File > Project Structure > Project > Signing Configs` 勾选 `Automatically generate signature`，自动在本地生成 `.p12`（密钥库）、`.csr`（证书请求）、`.cer`（数字证书）、`.p7b`（Profile）。模拟器多数场景免签即可调试；需 ODID / Push Kit 时才必须签名。

**B. 手动 / 发布签名**
1. DevEco `Build > Generate Key and CSR`：生成 `.p12` + `.csr`（密钥别名、口令记牢，有效期建议 25 年以上）。
2. 到 AppGallery Connect 用 `.csr` 申请发布证书 `.cer` 与发布 Profile `.p7b`（Profile 含包名、证书、权限、允许调试设备；Release 型设备列表为空）。
3. 在 `signingConfigs` 配置：Store File `.p12`、Store Password、Key Alias、Key Password、Sign Alg（固定 `SHA256withECDSA`）、Profile File `.p7b`、Certpath File `.cer`。

**C. 命令行重签（unsigned → signed）**

```powershell
java -jar hap-sign-tool.jar sign-app `
  -keyAlias "<alias>" -signAlg "SHA256withECDSA" -mode "localSign" `
  -appCertFile "<xxx.cer>" -profileFile "<xxx.p7b>" `
  -inFile "<entry-default-unsigned.hap>" -keystoreFile "<xxx.p12>" `
  -outFile "<entry-default-signed.hap>" `
  -keyPwd "<key-pwd>" -keystorePwd "<store-pwd>"
```

**D. 安装到设备**

```powershell
hdc shell bm install -p "<xxx.hap>"
# 启动：hdc shell aa start -a EntryAbility -b <bundleName>
```

## 六、可行性边界与风险

1. **abc 是硬门槛**：`modules.abc` 只能由 Ark 编译器产出，手写/反汇编改写不现实；脱离 hvigor 手工组包不具备工程可行性。
2. **Profile 与包名绑定**：换 `bundleName` 必须重新申请对应 Profile；证书指纹不匹配会被运行时/安装器拒绝。
3. **跨平台能力缺口**：分布式软总线、服务卡片、车机互联、语音 TTS、部分系统 Kit 在 Android 侧无对等实现；`useNormalizedOHMUrl` 配置在安卓可能启动闪退，自制 HAP 应避开这些能力。
4. **SDK 版本对齐**：工程 `compatibleSdkVersion/targetSdkVersion` 需与本机 SDK 26.0.0.105 对齐；abc 字节码版本需在运行器引擎支持范围内（否则判定 `BYTECODE_UNSUPPORTED`）。
5. **本机历史包均为 unsigned**：黑马云音乐、门联大全历史产物都是未签名 HAP；要真机长期运行或上架市场，需先补签名链路。
6. **真机矩阵不足**：自制 HAP 的渲染/兼容结论仍需在目标真机回归，不能只凭模拟器结论。

## 七、下一步落地建议

1. **复用最小模板**：以门联大全工程（单页 `Index` + `EntryAbility` + 最小资源）为骨架，复制后改 `bundleName`、应用名、页面内容，先跑通命令行出 unsigned debug HAP。
2. **运行器内验证**：把出的 HAP 送进运行器，走解析 → 判定 → 解包 → 渲染链路，确认页面能正常拉起显示；记录命中的不支持 Kit/API。
3. **再补签名**：链路通了之后，按需走自动调试签名；若要分发，再申请发布证书与 Profile。
4. **内置示例 HAP（对应 R9）**：若后续要随运行器内置一个最小示例模块，以门联模板为基线裁剪，产物随宿主 assets/分发链路一起出。

## 八、本机既有 HAP 模板清单

| 工程 | 路径 | 形态 | 历史产物 |
| --- | --- | --- | --- |
| 黑马云音乐 | `E:\new-address\6-2-黑马云音乐` | 完整多页音乐 HAP | `dist\HeimaMusic-6.x.x-*-unsigned.hap`（多版本） |
| 门联大全 | `E:\workaddress\2026.11.18-2026.11.28\23-门联大全` | 最小单页样板 | `dist\Couplet-1.x.x-{debug,release}-unsigned.hap` + 市场投递包 `21_com.yunke.couplet_*_*.hap` |

## 九、参考来源

- hvigorw 命令行构建：https://device.harmonyos.com/cn/docs/apiref/harmonyos-guides/ide-hvigor-commandline
- 搭建流水线（命令行 assembleHap / 产物路径）：https://developer.huawei.com/consumer/cn/doc/harmonyos-guides/ide-command-line-building-app
- 命令行/流水线构建并安装应用（含 hap-sign-tool 重签命令、hdc 安装）：https://developer.huawei.com/consumer/cn/doc/harmonyOS-faqs/faqs-command-line-tool-35
- 应用签名（自动签名 / 手动配置签名）：https://developer.huawei.com/consumer/cn/doc/harmonyos-guides/ide-signing-V13
- 发布应用（证书/Profile 申请与配置）：https://developer.huawei.com/consumer/cn/doc/harmonyos-guides/ide-publish-app
- 签名文件基本概念（.p12/.csr/.cer/.p7b）：https://developer.huawei.com/consumer/cn/doc/harmonyos-guides-V14/ide-publish-app-V14
