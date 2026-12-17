# 14. 系统 API 桥接映射表

记录 ArkTS（鸿蒙）API 在 Android 运行器侧的实现状态。每桥接一个能力更新一行；状态分：
**已桥接** / **未实现** / **已知缺口**。

## 1. 桥接现状说明

- 桥接层：`host-runtime/com/haprunner/ApiBridge.java`，入口注册在 `HapRuntimeBridge`（`queryNetwork` / `queryDeviceInfo`）。
- 回退：桥接方法集中在独立类，注释掉 `HapRuntimeBridge` 里的转发入口即回到“未实现”状态，不影响主流程。
- 通路限制：当前 `ApiBridge` 供宿主查询与后续引擎 napi 回调调用；abc 字节码内 `import ... from '@ohos.xxx'` 的 napi 直连替换，需要引擎侧注册对应原生模块，**尚未接入**。未桥接能力在 HAP 内调用会返回空值/undefined 或走引擎默认行为。

## 2. 已桥接

| ArkTS API | 用途 | Android 实现 | 状态 | 备注 |
| --- | --- | --- | --- | --- |
| `@ohos.deviceInfo`（model / brand / device / product / manufacturer / hardware / sdkInt） | 读取设备型号与厂商信息 | `Build.MODEL` / `Build.BRAND` 等静态字段反射直读 | 已桥接 | 入口 `HapRuntimeBridge.queryDeviceInfo(ctx)`，返回 JSON；取不到回退 `-` |
| `@ohos.net.connection`（网络是否可用 / 连接类型 / 漫游） | 查询网络连接状态 | `ConnectivityManager.getActiveNetworkInfo()` | 已桥接 | 入口 `HapRuntimeBridge.queryNetwork(ctx)`，返回 JSON；需 `ACCESS_NETWORK_STATE`（已声明） |

## 3. 未实现 / 已知缺口

| ArkTS API | 用途 | Android 对应方向 | 状态 | 备注 |
| --- | --- | --- | --- | --- |
| `@ohos.data.preferences` | 轻量键值存储 | `SharedPreferences` / 本地 JSON | 未实现 | 高优先补档位 |
| `@ohos.data.distributedKVStore` | 分布式 KV 存储 | 无对等实现 | 已知缺口 | 跨设备协同，方向一已标记不支持 |
| `@ohos.promptAction` / 弹窗提示 | Toast / 对话框 | Android `Toast` / `AlertDialog` | 未实现 | 子组件 `aboutToAppear/onAppear` 回调在 ArkUI-X 下也存在不回调问题 |
| `@ohos.mediaLibrary` | 媒体库读取 | `MediaStore` | 未实现 | — |
| `@ohos.sensor` | 加速度/陀螺仪等传感器 | `SensorManager` | 未实现 | — |
| `@ohos.geolocation` | 定位 | `LocationManager` | 未实现 | — |
| `@ohos.bluetooth` | 蓝牙扫描/连接 | `BluetoothManager` | 未实现 | 方向一标记不支持 |
| `@ohos.wifiManager` | WLAN 扫描/配置 | `WifiManager` | 未实现 | 方向一标记不支持 |
| `@ohos.call` / `@ohos.telephony` | 通话/蜂窝信息 | 系统 Telephony | 未实现 | 方向一标记不支持 |
| `@ohos.notificationManager` | 通知管理 | `NotificationManager` | 未实现 | — |
| `@ohos.abilityAccessCtrl` | 权限校验 | Android 运行时权限 | 未实现 | — |
| `@ohos.resourceManager` | 应用资源读取 | 引擎资源树 | 部分由引擎提供 | 外部 HAP 资源随模块树同步，非 Java 直读 |

## 4. 后续接入顺序建议

1. 先补 `data.preferences` 键值存储（HAP 最常用，缺了几乎所有持久化都失效）。
2. 再补弹窗 `promptAction` 与设备/网络状态的 napi 直连。
3. 传感器/定位/蓝牙/WLAN 等按样本实际用到的情况逐个桥接，未用到的不提前补。
