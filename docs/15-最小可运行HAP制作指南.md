# 15 · 最小可运行 HAP 制作指南（接入者上手）

> 面向：想自己做一个 `.hap` 并在本运行器（Android 宿主）里跑起来的接入者。
> 基线：运行器 1.3.11（versionCode 31）；本机 HarmonyOS SDK 26.0.0.105（apiVersion 26，Release）。
> 配套最小模板源码：`samples/minimal-hap/`（仅作模板参考，**不打包进宿主 APK**）。

## 一、先明确边界

1. `.hap` 里的 `ets/modules.abc` 是 Ark 编译器闭源产出，**不能手写/反汇编改写**；正统路径是写 ArkTS Stage 工程 → hvigor 命令行 `assembleHap` 出包。
2. 脱离 DevEco/hvigor 手工拼包不可行：没有官方脚本支撑，缺编译器就没有可执行字节码。
3. 本运行器只能跑已验证的 ArkUI 渲染能力；鸿蒙独有 Kit（分布式流转、服务卡片、推送、TTS、语音识别、通话等）在 Android 侧无对等实现，自制 HAP 应避开这些能力。
4. 未签名包可在运行器内查看/尝试拉起；要真机长期运行或上架分发，需另补调试/发布签名（见第六节与 `docs/13-自制HAP调研.md`）。

## 二、前置环境（本机已核验）

| 组件 | 本机路径 / 值 | 说明 |
| --- | --- | --- |
| DevEco 根目录 | `D:\TOOL\devecostudio\devecostudioapp\DevEco Studio` | 以下相对路径挂在它下面 |
| JBR JDK | `$d\jbr`（OpenJDK 25） | `JAVA_HOME`，编译/签名用 |
| HarmonyOS SDK | `$d\sdk`（联接 `E:\DevEcoSDK\default`） | 26.0.0.105，含 `openharmony/{ets,js,native,toolchains}` |
| Node（DevEco 内置） | `$d\tools\node\node.exe` | hvigor 运行时 |
| hvigor wrapper | `$d\tools\hvigor\bin\hvigorw.js` | 命令行构建入口 |
| 资源编译 | SDK `toolchains\restool.exe` | `resources/` → `resources.index` |
| 组包工具 | SDK `toolchains\lib\app_packing_tool.jar` | 编译产物打成 HAP |
| 签名工具 | SDK `toolchains\lib\hap-sign-tool.jar` | 证书/Profile 签名重签 |

工程 `compatibleSdkVersion` / `targetSdkVersion` 对齐本机 SDK `26.0.0`；`local.properties` 写本机 SDK/node 路径，**不入库**。

## 三、最小工程骨架

```
minimal-hap/
├─ AppScope/
│  ├─ app.json5                         # 包名 / 厂商 / 版本号 / 版本名 / 名称
│  └─ resources/base/element/string.json # 应用名 $string:app_name
├─ entry/
│  ├─ build-profile.json5               # 模块 apiType / arkOptions / targets
│  ├─ oh-package.json5                  # 模块名 / 版本 / 三方依赖
│  └─ src/main/
│     ├─ module.json5                   # 模块定义：类型 / 主入口 / 设备 / 页面 / abilities
│     ├─ ets/
│     │  ├─ entryability/EntryAbility.ets  # UIAbility 入口，loadContent 页面
│     │  └─ pages/Index.ets                 # 最小页面
│     └─ resources/
│        ├─ base/element/{string,color}.json
│        └─ base/profile/main_pages.json  # 路由表 pages 列表
├─ build-profile.json5                  # 工程级 product / SDK 版本 / buildModeSet
├─ oh-package.json5                     # 工程级三方依赖
├─ hvigorfile.ts                        # appTasks 内置插件，不可改
├─ hvigor/hvigor-config.json5            # hvigor 执行 / 日志 / 节点选项
└─ local.properties                      # 本机 SDK/node 路径（不入库）
```

## 四、逐文件内容（与 samples/minimal-hap 一致）

### 4.1 工程级 `build-profile.json5`

```json5
{
  "app": {
    "signingConfigs": [],
    "products": [
      {
        "name": "default",
        "signingConfig": "default",
        "targetSdkVersion": "26.0.0",
        "compatibleSdkVersion": "26.0.0",
        "runtimeOS": "HarmonyOS",
        "buildOption": {
          "strictMode": {
            "caseSensitiveCheck": true,
            "useNormalizedOHMUrl": true
          }
        }
      }
    ],
    "buildModeSet": [ { "name": "debug" }, { "name": "release" } ]
  },
  "modules": [
    {
      "name": "entry",
      "srcPath": "./entry",
      "targets": [ { "name": "default", "applyToProducts": [ "default" ] } ]
    }
  ]
}
```

### 4.2 工程级 `oh-package.json5`

```json5
{
  "modelVersion": "26.0.0",
  "description": "最小 HAP 模板",
  "dependencies": {},
  "devDependencies": {
    "@ohos/hypium": "1.0.25",
    "@ohos/hamock": "1.0.0"
  }
}
```

### 4.3 `hvigorfile.ts`

```ts
import { appTasks } from '@ohos/hvigor-ohos-plugin';

export default {
  system: appTasks, /* Built-in plugin of Hvigor. It cannot be modified. */
  plugins: []       /* Custom plugin to extend the functionality of Hvigor. */
}
```

### 4.4 `AppScope/app.json5`

```json5
{
  "app": {
    "bundleName": "com.example.minimal",
    "vendor": "example",
    "versionCode": 1000000,
    "versionName": "1.0.0",
    "label": "$string:app_name"
  }
}
```

> 换包名必须同步改 `bundleName`；若后续走签名分发，Profile 与包名绑定，换名要重新申请对应 Profile。

### 4.5 `AppScope/resources/base/element/string.json`

```json
{
  "string": [
    { "name": "app_name", "value": "最小示例" }
  ]
}
```

### 4.6 `entry/src/main/module.json5`

```json5
{
  "module": {
    "name": "entry",
    "type": "entry",
    "description": "$string:module_desc",
    "mainElement": "EntryAbility",
    "deviceTypes": [ "phone", "tablet" ],
    "deliveryWithInstall": true,
    "installationFree": false,
    "pages": "$profile:main_pages",
    "abilities": [
      {
        "name": "EntryAbility",
        "srcEntry": "./ets/entryability/EntryAbility.ets",
        "description": "$string:EntryAbility_desc",
        "label": "$string:EntryAbility_label",
        "exported": true,
        "orientation": "portrait",
        "skills": [
          {
            "entities": [ "entity.system.home" ],
            "actions": [ "ohos.want.action.home" ]
          }
        ]
      }
    ]
  }
}
```

### 4.7 `entry/src/main/ets/entryability/EntryAbility.ets`

```ts
import { AbilityConstant, UIAbility, Want } from '@kit.AbilityKit';
import { window } from '@kit.ArkUI';

export default class EntryAbility extends UIAbility {
  onCreate(want: Want, launchParam: AbilityConstant.LaunchParam): void {
  }

  onWindowStageCreate(windowStage: window.WindowStage): void {
    windowStage.loadContent('pages/Index', (err) => {
      if (err.code) {
        return;
      }
    });
  }
}
```

### 4.8 `entry/src/main/ets/pages/Index.ets`

```ts
@Entry
@Component
struct Index {
  @State count: number = 0;

  build() {
    Column({ space: 16 }) {
      Text('最小示例 HAP')
        .fontSize(22)
        .fontWeight(FontWeight.Bold)
      Text(`点击次数：${this.count}`)
        .fontSize(16)
      Button('点我')
        .onClick(() => { this.count += 1; })
    }
    .width('100%')
    .height('100%')
    .justifyContent(FlexAlign.Center)
  }
}
```

### 4.9 资源与路由

`entry/src/main/resources/base/profile/main_pages.json`：

```json
{
  "src": [ "pages/Index" ]
}
```

`entry/src/main/resources/base/element/string.json`：

```json
{
  "string": [
    { "name": "module_desc", "value": "最小示例主模块" },
    { "name": "EntryAbility_desc", "value": "最小示例" },
    { "name": "EntryAbility_label", "value": "最小示例" }
  ]
}
```

`entry/src/main/resources/base/element/color.json`：

```json
{
  "color": [
    { "name": "start_window_background", "value": "#000000" }
  ]
}
```

### 4.10 模块级 `entry/build-profile.json5` 与 `entry/oh-package.json5`

`entry/build-profile.json5`：

```json5
{
  "apiType": "stageMode",
  "buildOption": {
    "resOptions": { "copyCodeResource": { "enable": false } }
  },
  "targets": [
    { "name": "default" },
    { "name": "ohosTest" }
  ]
}
```

`entry/oh-package.json5`：

```json5
{
  "name": "entry",
  "version": "1.0.0",
  "description": "最小示例 entry 模块",
  "main": "",
  "author": "",
  "license": "",
  "dependencies": {}
}
```

### 4.11 `local.properties`（本机环境，不入库）

```properties
sdk.dir=E:/DevEcoSDK
nodejs.dir=D:/TOOL/nodejs
```

## 五、命令行构建

```powershell
$d = 'D:\TOOL\devecostudio\devecostudioapp\DevEco Studio'
$env:JAVA_HOME = Join-Path $d 'jbr'
$env:DEVECO_SDK_HOME = Join-Path $d 'sdk'
$env:Path = (Join-Path $d 'jbr\bin') + ';' + $env:Path
$node = Join-Path $d 'tools\node\node.exe'
$hvigorw = Join-Path $d 'tools\hvigor\bin\hvigorw.js'

# 在工程根目录执行；debug 构建
& $node $hvigorw --mode module -p module=entry@default -p product=default `
  -p buildMode=debug assembleHap --no-daemon

# release 构建：把 buildMode=debug 改为 release
```

产物路径：`entry\build\default\outputs\default\entry-default-unsigned.hap`。

构建前置：三方依赖按需 `ohpm install --all`（工程及各模块）；纯 ArkTS 最小模板通常无三方依赖。

## 六、送进运行器验证

1. 打开「HAP 运行器」→「＋ 导入应用」选择上一步产出的 `.hap`（或文件管理器「打开方式」送入）。
2. 列表卡片查看解析摘要与判定码；判定为「可运行」时点卡片拉起。
3. 拉起链路：解析 `module.json` → 结构化判定 → 安全解包到私有隔离目录 → 同步到引擎模块树 → 独立进程 `:host` 加载 `modules.abc` 渲染页面。
4. 观察：页面是否正常显示、按钮交互是否响应；异常可从 ⋮ → 导出运行日志 取排查信息，并在运行器操作日志里记录命中的能力。

### 常见判定码对照

| 判定码 | 含义 | 处理 |
| --- | --- | --- |
| `NO_ABC` | 缺 `ets/modules.abc` | 用完整构建输出的 `.hap`，不要拿源码工程包直接装入 |
| `BYTECODE_UNSUPPORTED` / `ABC_VERSION_TOO_OLD` / `ABC_FORMAT_UNKNOWN` | 字节码版本过旧或格式无法识别 | 用配套 DevEco 工具链重新编译，对齐本机 SDK 26.0.0 |
| `DEVICE_MISMATCH` | 设备类型不含 phone/default | 改 `deviceTypes` 为手机/平板适配类型 |
| `HSP_UNSUPPORTED` | 依赖共享模块 / 多模块 | 单模块打包，暂不支持 HSP 拆分 |
| `FA_UNSUPPORTED` | 旧版 FA（`config.json`） | 改 Stage 模型（`module.json`） |
| `ABI_MISSING` | 无匹配 `.so` ABI | 纯 ArkTS 工程一般不涉及；带原生库时补 arm64-v8a |

## 七、签名（分发前提）

- **调试签名**：DevEco 登录华为账号，`File → Project Structure → Project → Signing Configs` 勾选自动生成签名；模拟器多数场景免签即可调试。
- **发布签名**：先 `Build → Generate Key and CSR` 生成 `.p12` + `.csr`，到 AppGallery Connect 申请发布证书 `.cer` 与 Profile `.p7b`，再在 `signingConfigs` 配置密钥库/别名/Profile/证书。
- **命令行重签**（unsigned → signed）：

```powershell
java -jar hap-sign-tool.jar sign-app `
  -keyAlias "<alias>" -signAlg "SHA256withECDSA" -mode "localSign" `
  -appCertFile "<xxx.cer>" -profileFile "<xxx.p7b>" `
  -inFile "<entry-default-unsigned.hap>" -keystoreFile "<xxx.p12>" `
  -outFile "<entry-default-signed.hap>" `
  -keyPwd "<key-pwd>" -keystorePwd "<store-pwd>"
```

签名字段/Profile 申请细则与既有模板清单见 `docs/13-自制HAP调研.md` 第五节、第八节。

## 八、samples 目录说明

- `samples/minimal-hap/` 是可直接复制改造的最小 Stage 工程模板；文件内容与本指南第四节一一对应。
- 该目录**不参与宿主 APK 打包**（`build.ps1` 只采集 `src/`、`host-runtime/`、`res/`、`assets/`、原生库），仅作为仓库内参考源码。
- 复制后改 `bundleName`、应用名、`pages/Index.ets` 内容即可起步；再复杂的组件/页面参考既有工程 `E:\new-address\6-2-黑马云音乐` 与门联大全样板。
