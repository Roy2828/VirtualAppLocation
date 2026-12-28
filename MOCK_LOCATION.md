# VirtualXposed 模拟定位实现原理与技术文档

## 1. 功能概述

本项目在 VirtualXposed（基于 VirtualApp 沙盒架构）中实现了**免 Root、免开启系统“模拟位置信息应用”**的虚拟定位功能，支持为全部虚拟应用设置**全局模拟位置**，或按 `(userId, packageName)` 为每个虚拟应用（含多开分身）设置**独立模拟位置**。

### 核心特性
- **沙盒级无感拦截**：在虚拟应用进程内通过 Binder 动态代理接管系统定位服务，不修改系统设置、不需要 Root 权限。
- **反检测处理**：自动清除 `Location` 对象的模拟位置标记（`setIsFromMockProvider(false)` / `setMock(false)`），实时注入当前时间戳与 `elapsedRealtimeNanos`，并伪造 GPS 卫星状态和 NMEA 报文。
- **防辅助定位回拉**：同步拦截 WiFi 扫描结果、当前连接 WiFi 的 BSSID/MAC 以及蜂窝基站信息，防止百度/高德/微信等商业定位 SDK 通过 WiFi 或基站反推出真实位置。
- **多坐标系自动转换**：选点与手动输入支持 **WGS-84（标准 GPS）**、**GCJ-02（高德/腾讯）**、**BD-09（百度）**，保存时统一换算为 Android 系统标准的 WGS-84 坐标。
- **零 API Key 交互选点**：基于 WebView + Leaflet 实现高德/OSM 双图层交互式地图选点，同时支持地名搜索、经纬度直达、历史记录、常用城市快捷点及离线手动输入。

---

## 2. 整体架构

```mermaid
flowchart TD
    subgraph UI["宿主 App 进程 (io.va.exposed64)"]
        A["SettingsActivity\n设置入口"] --> B["VirtualLocationActivity\n全局/单应用定位管理"]
        B --> C["LocationPickerActivity\n交互地图 & 坐标输入"]
        C --> D["CoordTransform\nWGS-84 / GCJ-02 / BD-09 转换"]
        C --> E["LocationStorage\n备注名 & 历史记录"]
        B --> F["VirtualLocationManager\nIPC 客户端"]
    end

    subgraph Server["虚拟框架服务端进程 (io.va.exposed64:x)"]
        G["VirtualLocationService\nIVirtualLocationManager.Stub"] --> H["virtual-loc.ini\n持久化配置文件"]
    end

    subgraph VApp["目标虚拟应用进程 (如百度地图 / 微信)"]
        I["目标 App / 定位 SDK"] --> J["LocationManagerStub\nILocationManager 动态代理"]
        I --> K["WifiManagerStub\nIWifiManager 动态代理"]
        I --> L["TelephonyStub\nITelephony 动态代理"]
        J --> M["GPSListenerThread\n定时推流 + 卫星/NMEA"]
        M --> N["MockLocationHelper\n卫星状态 & NMEA 生成"]
        J --> O["VLocation.toSysLocation()\n构造系统 Location"]
    end

    F -- "AIDL / Binder" --> G
    J -- "查询模式与假坐标" --> G
    K -- "查询是否开启模拟定位" --> G
    L -- "查询是否开启模拟定位" --> G
```

---

## 3. 核心模块与代码清单

| 层级 | 文件路径 | 核心职责 |
| :--- | :--- | :--- |
| **UI 入口** | `app/src/main/java/io/virtualapp/settings/SettingsActivity.java` | 设置页接入“虚拟定位”入口 |
| **管理界面** | `app/src/main/java/io/virtualapp/location/VirtualLocationActivity.java` | 全局定位卡片、已安装虚拟应用列表、模式切换、一键停止目标应用、自动申请宿主定位/存储权限 |
| **选点界面** | `app/src/main/java/io/virtualapp/location/LocationPickerActivity.java` | WebView 地图交互、地名搜索、经纬度/海拔/精度输入、常用地点与历史记录 |
| **地图页面** | `app/src/main/assets/location_picker.html` | Leaflet 交互地图，支持高德（GCJ-02 纠偏）/ OSM（WGS-84）双图层切换与离线降级提示 |
| **坐标转换** | `app/src/main/java/io/virtualapp/location/CoordTransform.java` | WGS-84、GCJ-02、BD-09 互相转换（自动跳过中国大陆外区域的偏移转换） |
| **辅助存储** | `app/src/main/java/io/virtualapp/location/LocationStorage.java` | 使用 `SharedPreferences` 持久化地点备注名及最近 15 条历史记录 |
| **IPC 客户端** | `lib/src/main/java/com/lody/virtual/client/ipc/VirtualLocationManager.java` | 封装 `IVirtualLocationManager` 远程调用接口，定义 `MODE_CLOSE` / `MODE_USE_GLOBAL` / `MODE_USE_SELF` |
| **IPC 服务端** | `lib/src/main/java/com/lody/virtual/server/location/VirtualLocationService.java` | 运行在 `:x` 进程，统一管理全局及按 `(userId, pkg)` 隔离的配置，并序列化持久化到 `virtual-loc.ini` |
| **数据模型** | `lib/src/main/java/com/lody/virtual/remote/vloc/VLocation.java` | 封装经纬度、海拔、精度、速度、方向，并负责转换为系统 `android.location.Location` |
| **Hook 注册** | `lib/src/main/java/com/lody/virtual/client/core/InvocationStubManager.java` | 虚拟进程启动时注入 `LocationManagerStub`、`WifiManagerStub`、`TelephonyStub` |
| **定位 Hook** | `lib/src/main/java/com/lody/virtual/client/hook/proxies/location/LocationManagerStub.java` | 动态代理 `Context.LOCATION_SERVICE` (`ILocationManager`) |
| **定位代理逻辑** | `lib/src/main/java/com/lody/virtual/client/hook/proxies/location/MethodProxies.java` | 拦截 `getLastLocation`、`requestLocationUpdates`、`isProviderEnabled`、`registerGnssStatusCallback` 等方法 |
| **主动推流** | `lib/src/main/java/com/lody/virtual/client/hook/proxies/location/GPSListenerThread.java` | 后台定时线程（首帧 200ms，后续每 1s），向已注册的监听器持续下发假定位、卫星状态和 NMEA |
| **卫星/NMEA** | `lib/src/main/java/com/lody/virtual/client/hook/proxies/location/MockLocationHelper.java` | 伪造 23 颗虚拟卫星状态回调（兼容 Android 7/8 参数差异）及标准 `$GPGGA` / `$GPRMC` 等 NMEA 报文 |
| **WiFi 隔离** | `lib/src/main/java/com/lody/virtual/client/hook/proxies/wifi/WifiManagerStub.java` | 拦截 `getScanResults` 返回空列表、抹除 `getConnectionInfo` 的 BSSID/MAC |
| **基站隔离** | `lib/src/main/java/com/lody/virtual/client/hook/proxies/telephony/MethodProxies.java` | 拦截 `getCellLocation` / `getAllCellInfo` / `getNeighboringCellInfo`，防止泄露真实基站 |

---

## 4. 详细实现原理

### 4.1 选点与坐标系转换

Android 原生 `LocationManager` 返回的 GPS 经纬度统一采用 **WGS-84** 坐标系，但国内地图平台采用加密偏移坐标：
- **高德 / 腾讯 / Apple 地图（中国区）**：GCJ-02（火星坐标系）
- **百度地图**：BD-09（在 GCJ-02 基础上二次加密）

因此设计了双层坐标一致机制：
1. **地图展示层**（`location_picker.html`）：
   - 内部始终以 WGS-84 维护当前选中点 `currentWgsLat / currentWgsLng`。
   - 当用户使用**高德图层**时，渲染前通过 `wgs84ToGcj02` 偏移再绘制大头针；点击/拖拽大头针后通过 `gcj02ToWgs84` 还原为 WGS-84 回传给 Android。
   - 切换到 **OSM 图层**时直接使用 WGS-84，切换图层时大头针位置完全重合不漂移。
2. **手动输入层**（`LocationPickerActivity` + `CoordTransform`）：
   - 用户可直接粘贴从高德或百度拾取的坐标，在下拉框选择对应坐标系，保存时通过 `CoordTransform.toWgs84(lat, lng, coordType)` 自动转回 WGS-84 写入 `VLocation`。

---

### 4.2 跨进程配置与隔离策略

`VirtualLocationService` 运行在 VirtualApp 的常驻服务端进程（`:x`），通过 `BinderProvider` 注册为 `ServiceManagerNative.VIRTUAL_LOC` 服务，所有虚拟应用进程均通过 AIDL 与其通信。

支持三种工作模式（按 `userId + packageName` 独立生效）：
- `MODE_CLOSE (0)`：关闭模拟定位，全部系统调用放行给真实硬件/系统服务。
- `MODE_USE_GLOBAL (1)`：跟随全局模拟位置（读取 `mGlobalConfig.location`）。
- `MODE_USE_SELF (2)`：使用该应用独立配置的模拟位置（读取 `mLocConfigs[userId][pkg].location`）。

配置变更（`setMode`、`setLocation`、`setGlobalLocation` 等）会在 `synchronized (mLocConfigs)` 保护下通过 `PersistenceLayer` 实时落盘到 `virtual-loc.ini`，重启后自动恢复。

---

### 4.3 系统服务 Binder Hook 原理

在 Android 中，应用通过 `Context.getSystemService(Context.LOCATION_SERVICE)` 获取 `LocationManager`，其底层通过 `ServiceManager.getService("location")` 拿到系统服务 `ILocationManager` 的 Binder 代理对象，并缓存在 `ServiceManager.sCache` 中。

VirtualApp 在虚拟应用进程初始化时（`InvocationStubManager.injectInternal()`）：
1. 通过 `BinderInvocationProxy` 为 `location`、`wifi`、`phone` 等服务创建 Java 动态代理（`Proxy.newProxyInstance`）。
2. 将代理后的 `IBinder` 替换写入当前虚拟进程的 `ServiceManager.sCache`。
3. 目标 App 及其内置的所有第三方定位 SDK（高德、百度、腾讯等）调用系统 API 时，都会透明地进入 VirtualApp 的 `MethodProxy`。
4. 在 `MethodProxy.isFakeLocationEnable()` 中实时查询：
   ```java
   VirtualLocationManager.get().getMode(VUserHandle.myUserId(), VClientImpl.get().getCurrentPackage()) != 0
   ```
   以此决定是“拦截并伪造”还是“放行给真实系统”。

---

### 4.4 GPS 定位全链路伪造

#### 1) Provider 状态伪造
拦截以下方法，确保即便室内无信号或系统 GPS 开关关闭，目标 App 依然认为 GPS 可用：
- `getProviders` / `getAllProviders`：返回 `[gps, passive, network]`。
- `isProviderEnabled` / `isProviderEnabledForUser`（兼容 Android 9+）：对 `gps`、`network`、`passive` 均返回 `true`。
- `getBestProvider`：返回 `gps`。
- `getProviderProperties`：反射将 `mRequiresNetwork` 和 `mRequiresCell` 置为 `false`。
- `sendExtraCommand`：直接返回 `true`。

#### 2) 构造逼真的系统 `Location` 对象（`VLocation.toSysLocation`）
在拦截 `getLastLocation` / `getLastKnownLocation` 以及主动推流时，通过 `VLocation.toSysLocation(provider)` 构造 `android.location.Location`：
- 写入 `latitude`、`longitude`、`altitude`、`accuracy`（默认 `8f`）、`speed`、`bearing`。
- **实时时间戳**：设置 `setTime(System.currentTimeMillis())` 和 `setElapsedRealtimeNanos(SystemClock.elapsedRealtimeNanos())`，避免被商业 SDK 判定为陈旧缓存而丢弃。
- **去除模拟位置标记**：反射调用 `setIsFromMockProvider(false)`（Android 12+ 回退尝试 `setMock(false)`），绕过常规的 `location.isFromMockProvider()` 检测。
- **附加卫星数**：在 `extras` 中填入 `satellites` 和 `satellitesvalue`（取自 `VirtualGPSSatalines`，共 23 颗虚拟卫星）。

#### 3) 主动定位推流、卫星回调与 NMEA 伪造
大多数地图和打卡类 App 不会只读 `getLastKnownLocation`，而是调用 `requestLocationUpdates` 与 `registerGnssStatusCallback` / `addGpsStatusListener` 监听实时定位流：
1. 拦截 `requestLocationUpdates` 时，不转发给系统 `ILocationManager`，而是提取 `ListenerTransport.this$0` 拿到目标 App 的 `LocationManager` 实例，并注册到 `GPSListenerThread`（内部使用 `ConcurrentHashMap` 保证线程安全）。
2. `GPSListenerThread` 在注册后 **200ms** 即触发首帧回调，之后通过 `Timer` **每秒**执行一次：
   - 若虚拟定位已关闭，自动清理监听并停止推送；
   - 通过反射读取 `LocationManager.mListeners`，遍历回调每个活跃 `ListenerTransport.onLocationChanged(fakeLocation)`；
   - 同时读取 `mGnssStatusListeners` / `mGpsStatusListeners` / `mGnssNmeaListeners` / `mNmeaListeners`，调用 `MockLocationHelper`：
     - **卫星状态**（`invokeSvStatusChanged`）：针对 Android 8.0+ 传 6 参数（含 `float[] carrierFreqs`）、Android 7.x 传 5 参数，回调 23 颗虚拟卫星的 PRN、信噪比、仰角、方位角；
     - **NMEA 报文**（`invokeNmeaReceived`）：将当前假经纬度按标准度分格式（`ddmm.mmmm` + N/S/E/W + XOR 校验和）拼装 `$GPGGA`、`$GPRMC`、`$GPGSV`、`$GPVTG`、`$GPGSA` 报文并回调。

---

### 4.5 防辅助定位泄漏（WiFi 与基站隔离）

仅 Hook GPS 往往会被国内商业定位 SDK 击穿——它们会同时扫描周边 WiFi AP 和蜂窝基站，向云端定位库反查真实经纬度，并在 GPS 信号不足或融合定位时直接采用网络定位结果。为此同步做了两道隔离：

1. **WiFi 隔离（`WifiManagerStub`）**：
   - `getScanResults()`：开启模拟定位时直接 `return new ArrayList<ScanResult>(0)`（返回空列表）。
   - `getConnectionInfo()`：将当前已连接 WiFi 的 `mBSSID` 和 `mMacAddress` 置为 `"00:00:00:00:00:00"`。
2. **蜂窝基站隔离（`telephony/MethodProxies`）**：
   - `getCellLocation()`：若未配置自定义 `VCell`，直接返回 `null`。
   - `getAllCellInfo()` / `getNeighboringCellInfo()`：若未配置自定义假基站，返回空列表 `[]`，不再回退调用真实系统 `super.call()`。
   - `getAllCellInfoUsingSubId()`：开启模拟定位时直接返回 `null`。

---

## 5. 核心调用时序

```mermaid
sequenceDiagram
    participant User as 用户
    participant UI as VirtualLocationActivity / Picker
    participant VLM as VirtualLocationService (:x)
    participant App as 目标虚拟 App (如百度地图)
    participant Hook as Location/Wifi/Telephony Stub
    participant Thread as GPSListenerThread

    User->>UI: 地图选点 / 输入坐标 (支持 GCJ-02/BD-09)
    UI->>UI: CoordTransform 换算为 WGS-84
    UI->>VLM: setGlobalLocation / setLocation + setMode
    VLM->>VLM: 持久化写入 virtual-loc.ini

    User->>App: 启动虚拟应用
    App->>Hook: getScanResults() / getAllCellInfo()
    Hook->>VLM: getMode(userId, pkg)
    VLM-->>Hook: MODE_USE_GLOBAL / MODE_USE_SELF
    Hook-->>App: 返回空 WiFi / 空基站 (阻断辅助定位)

    App->>Hook: isProviderEnabled("gps")
    Hook-->>App: true

    App->>Hook: getLastKnownLocation("gps")
    Hook->>VLM: getLocation(userId, pkg)
    VLM-->>Hook: VLocation (WGS-84)
    Hook-->>App: VLocation.toSysLocation() (实时时间戳, isMock=false)

    App->>Hook: registerGnssStatusCallback() & requestLocationUpdates()
    Hook->>Thread: addListenerTransport(locationManager)
    loop 首帧 200ms，随后每 1 秒
        Thread->>VLM: getLocation()
        VLM-->>Thread: VLocation
        Thread-->>App: onSvStatusChanged(23颗卫星) & onNmeaReceived($GPGGA/$GPRMC)
        Thread-->>App: onLocationChanged(fakeLocation)
    end
```

---

## 6. 使用说明与注意事项

1. **配置步骤**：
   - 打开 VirtualXposed → **设置** → **虚拟定位**（首次进入会自动申请宿主的定位和外部存储权限，请点击允许）。
   - 点击 **地图选点** 设置全局位置，或点击应用列表中的单个应用选择 **设置独立模拟定位**。
   - 若目标应用已在后台运行，建议通过弹窗中的 **强制停止该应用** 重新打开，避免应用内存里残留之前的定位缓存。
2. **宿主权限说明**：
   - 目标 App 在沙盒内调用 `checkSelfPermission(ACCESS_FINE_LOCATION)` 时检查的是宿主的授权状态，因此宿主必须授予**定位权限**，目标 App 才会主动发起定位请求。
   - 目标 App 访问 `/storage/emulated/0/Android/data/<target_pkg>/` 时需要宿主具备**存储权限**。
3. **Debug 包与 CheckJNI 说明**：
   - 在 Android 8.1 等系统上，使用 `aospDebug`（`debuggable=true`）会开启 ART CheckJNI，部分带原生反调试/兼容探测的应用（如新版微信）可能会触发 CheckJNI 中止；测试此类应用时请使用 **`aospRelease`** 构建变体（`debuggable=false`）。

---

## 7. 已知限制与后续可扩展方向

- **IP 地理定位**：本方案拦截的是 Android 系统层的 GPS / WiFi / 基站接口，不修改网络出口 IP；如果目标 App 通过服务端 IP 库粗定位，需配合代理/VPN 使用。
- **Android 11 / 12+ 新定位 API 扩展**：当前 Hook 已完整覆盖 Android 5–10 的 `requestLocationUpdates` / `getLastLocation` / `GnssStatusListenerTransport`；若后续迁移到 Android 11/12+ 运行，可在 `LocationManagerStub` 中补充代理 `getCurrentLocation`（API 30+）与 `registerLocationListener` / `LocationListenerTransport`（API 31+）。
- **高级能力扩展**：基于现有的 `GPSListenerThread` 与 `VLocation`（已包含 `speed`、`bearing`、`altitude` 字段），后续可平滑扩展**路线模拟（沿轨迹移动）**、**虚拟摇杆**、**微小随机抖动（防静态坐标风控）**以及**自定义假 WiFi/假基站配置**。
