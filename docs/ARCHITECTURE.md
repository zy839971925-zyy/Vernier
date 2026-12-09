# 技术架构

Vernier 是单仓库双原生应用：Android（Kotlin + Jetpack Compose）和 iOS（Swift + SwiftUI）各有独立运行时，不使用跨端框架，也不共享业务代码。双端共享的是仪表设计语言、点阵字体与图案资产、数据接口约定（Open-Meteo / RainViewer）以及刻度/阈值校准；UI、状态管理、存储与渲染都按各平台原生实现。

当前生产基线为 Vernier 7.0：Android `7.0.0-Vernier`（`versionCode 27`）与 iOS `7.0.0`（`CURRENT_PROJECT_VERSION 10`），均在 `main`。`ios` 分支已冻结（停在 1.1.0），只作历史保留。

## 总体结构

```mermaid
flowchart LR
    subgraph AND [Android / app/]
        A1[Kotlin + Compose + Material 3] --> A2[WeatherViewModel / StateFlow]
        A2 --> A3[WeatherRepository]
        A3 --> A4[OkHttp: Open-Meteo / 和风天气 / RainViewer]
        A3 --> A5[WeatherCacheStore 隔离命名空间]
        A8[SecureCredentialStore Keystore / Ed25519] --> A4
        A6[NativeLocationProvider] --> A3
    end
    subgraph IOS [iOS / ios/]
        I1[SwiftUI + Observation] --> I2[WeatherStore / SceneHost]
        I2 --> I3[URLSession async/await]
        I3 --> I4[Open-Meteo / 和风天气 / RainViewer]
        I6[VernierKeychainStore Keychain / Ed25519] --> I4
        I5[CoreLocation + CLGeocoder] --> I2
    end
    A4 <--->|多数据源统一语义| I4
    A3 -.->|未来降水网格| I3
    A1 -->|AGSL 2.0 / HDR| A7[VernierMatrix 资源]
    I1 -->|Metal EDR / FP16| A7
```

### 双端运行时对照

| 方面 | Android | iOS |
| --- | --- | --- |
| 语言与 UI | Kotlin 2.1.0，Jetpack Compose + Material 3，单 Activity | Swift，SwiftUI，Observation，多窗口独立 `VernierSceneHost` |
| 状态 | `WeatherViewModel` 持有 `StateFlow<KonghouUiState>`，UI 订阅 | `@Observable WeatherStore` + `WeatherRequestCoordinator`（单飞去重 + 熔断） |
| 异步 | Coroutines（`Dispatchers.IO`），`WeatherRequestCoordinator` 单飞 + 熔断 | Swift Concurrency（`async/await`，actor 协调器，定位 15 秒超时） |
| 网络 | OkHttp 4.12.0 + kotlinx.serialization（Open-Meteo + 和风天气 v7/v1 + RainViewer） | `URLSession`（async/await，Open-Meteo + 和风天气 v7/v1 + RainViewer） |
| 存储与凭据 | DataStore 偏好、按源隔离 `WeatherCacheFileStore`、`AndroidKeyStore` AES-GCM 凭据 | App Group 镜像 + `WeatherStore` 缓存、iOS `Keychain` 凭据 |
| 定位 | `LocationManager`（FUSED/GPS/NETWORK），Geocoder | `CLLocationManager`（`kCLLocationAccuracyNearestTenMeters`）+ `CLGeocoder` |
| 天空与 HDR | AGSL 2.0 散射/体积感云层 + `AndroidDisplayHdrController` + `AtmosphereScheduler` | `VernierMetalSkyView`（`CAMetalLayer` `.rgba16Float` + `extendedLinearDisplayP3` + 场景级 EDR）+ `AtmosphereEngine2.metal` |
| 玻璃 | Haze 1.6.10 模糊 + 自绘玻璃材质 | `GlassEffectContainer`（iOS 26 真正液态玻璃形变），iOS 17–25 材质回退 |
| 小组件与系统能力 | Glance 桌面小组件（读本地缓存，随选城刷新） | `AppIntents` 快捷指令已入主工程；`ios/WidgetExtension/VernierWidgets.swift` 预置源码待配置独立描述文件后启用 |

## 阅读状态生命周期

两端都把用户看到的状态收敛为不可变的 UI 模型，网络响应不会直接驱动视图：

1. **选城**：用户从搜索、收藏、定位或手选城市中改变当前地点，状态层清掉旧城市的进行中任务。
2. **先缓存**：有可用的本地缓存时，先渲染缓存画面，避免断网或弱网白屏；缓存时间或状态会与画面一起呈现。
3. **再联网**：状态层请求 Open-Meteo、空气质量和城市地理编码，雷达另走 RainViewer 实况与 Open-Meteo 推演管线。
4. **校验与变换**：解析服务器时间和数值字段；缺字段保持可空，交给 UI 占位，不用伪造温度、AQI、湿度或气压。
5. **渲染与回路**：点阵图案、物理天光和时间选择在 UI 层联动；时间拖动只更新选择位置，不会为每个中间帧重复发网络请求。
6. **失败降级**：服务不可达、权限缺失或反查失败时，保留已有缓存、城市和设置；更具体的退路见 [QA](QA.md)。

## Android 结构

入口：`KonghouApp.kt`（依赖装配）、`MainActivity.kt`（主题、权限、三页切换、系统栏与 Haze 状态）。

| 路径（相对 `app/src/main/java/com/vernierweather/app`） | 职责 |
| --- | --- |
| `ui/WeatherViewModel.kt` | 状态与任务编排：天气/雷达/城市/设置，`StateFlow` 驱动 UI |
| `data/repository/WeatherRepository.kt` | 取数、组装界面模型、缓存与降级；雷达时间轴（实况 + 5×5 模型网格） |
| `data/remote/OpenMeteoApi.kt`、`RainViewerApi.kt` | 天气/空气质量与雷达 API 客户端 |
| `data/remote/RadarBasemapRepository.kt` | 雷达底图（Esri World Light/Dark Gray 主，OSM 兜底） |
| `data/location/NativeLocationProvider.kt` | 定位与反查地名（含新鲜度/精度门控） |
| `data/local/` | 城市目录、DataStore 偏好、天气缓存 |
| `domain/` | 领域模型、天气码映射、雷达研判 |
| `core/feedback/`、`core/optics/`、`core/matrix/` | 拨盘物理与声触反馈、物理天光、天气点阵 |
| `ui/components/`、`ui/theme/` | 拨盘/时间带/雷达 Canvas、玻璃与仪表组件 |
| `widget/` | Glance 小组件（读本地缓存，随选城刷新） |

### 状态与缓存流程

天气加载采用「先缓存、后联网」：`ViewModel.loadCityWeather` 优先显示 `loadCachedOnly` 的缓存，再由 `WeatherRepository.refreshWeather` 覆盖；雷达采用 Stale-While-Revalidate——有旧时间轴先画画面，后台刷新。缓存新鲜度由仓库判断，过期或缺失才走网络。

### 定位链路

`requestCurrentLocationWithTimeout` 按 FUSED → GPS → NETWORK 的可用性顺序取当前定位。反查链：Android 系统 Geocoder → Nominatim（`zoom=18`）→ 城市目录/兜底。精度门：只在定位新鲜（≤90 秒）且水平精度 ≤200 米时才写入区县与路名；否则只显示城市或坐标，避免旧缓存把「静安区」标成「杨浦区」一类的误标。天气本身按经纬度请求，不受地名显示影响。

## iOS 结构

入口：`ios/project.yml`（XcodeGen），源码 `ios/Sources/` 与扩展预置 `ios/WidgetExtension/`。

| 文件 | 职责 |
| --- | --- |
| `VernierApp.swift` | 根 `GeometryReader` + `LayoutTierAnchor`、多窗口 `VernierSceneHost`、`VernierCommands` 快捷键、液态玻璃导航 |
| `LayoutMetrics.swift`、`VernierAdaptiveContainer.swift` | 父容器空间驱动布局断档与 `VernierCockpitLayout` |
| `WeatherStore.swift`、`WeatherProvider.swift` | 选城、App Group 快照、单飞/熔断协调器、系统定位 |
| `WeatherData.swift`、`QWeatherProvider.swift`、`QWeatherJWT.swift`、`VernierKeychainStore.swift` | 多数据源模型、和风天气 v7/v1 BYOK、Ed25519 JWT、Keychain 存储 |
| `WeatherPage.swift`、`WeatherDial.swift`、`VernierHaptics.swift`、`VernierSettingsView.swift` | 天气页、拨盘、`CoreHaptics`、原生数据源与渲染设置 |
| `RadarPage.swift`、`RadarPipeline.swift`、`RadarBasemapRepository.swift` | 雷达页面、实况/推演管线、底图 |
| `CitiesPage.swift`、`VernierAppIntents.swift` | 城市搜索/收藏与 Siri App Intents |
| `SkyPalette.swift`、`WeatherAtmosphere.swift`、`VernierMetalSkyView.swift`、`AtmosphereEngine2.metal`、`AtmosphericSkyShader.metal` | Scene 级 EDR、FP16 Metal 渲染表面、Atmosphere Engine 2.0 散射/云层/HDR 与粒子调度 |
| `WeatherMatrix.swift` | 点阵解码与光强帧插值 |

### 状态与任务

`WeatherStore` 是 `@MainActor @Observable` 单一状态源。选城后天气任务按城市重启，旧任务取消，避免过期响应覆盖新城市。定位只有在用户触发时请求，15 秒超时后停止；取到的 fix 要在 60 秒内且精度合格才拿去反查地名，不合格只显示坐标。

### 雷达

实况（过去）从 RainViewer 元数据取不透明路径，采样到 30×30 网格并计算强度；未来 6 小时由 Open-Meteo 的 5×5 降水网格上采样到 30×30。两条管线在界面上明确区分：实况与推演不混标。底图为 Esri World Light/Dark Gray + OSM 兜底（与 Android 一致），不使用 MapKit。

## 跨端变更核对清单

| 改动类型 | 必须核对的另一端 | 通常要改的地方 |
| --- | --- | --- |
| 新增或更名天气/AQI 字段 | 两端 DTO 与 UI 模型 | `OpenMeteoApi.kt` / `WeatherData.swift` 以及双端界面模型 |
| 改变城市搜索触发字数、排序或地名门控 | 两端搜索与定位链路 | Android 内置目录与地理编码；iOS `CitiesPage.swift` 与 `WeatherStore.swift` |
| 雷达采样网格、距离/强度阈值、实况与推演标识 | 两端雷达管线 | `WeatherRepository.kt` / `RadarPipeline.swift`，并更新 [PARITY](PARITY.md) |
| 点阵图案、太阳高度、刻度或拨盘反馈 | 双端渲染与反馈 | Android `DotMatrixWeatherEngine`、`core/feedback/`；iOS `WeatherMatrix.swift`、`VernierHaptics.swift` |
| 设计令牌、导航形态、布局断点 | 双端 UI 与文档 | 对应 Compose/SwiftUI 页面与 [DESIGN](DESIGN.md) |
| 缓存、单位或设置键 | 两端偏好与缓存 | Android DataStore；iOS 系统缓存与设置 UI |

## 共享约定（非共享代码）

- 数据：双端都用 Open-Meteo 的 `current/hourly/daily` 与空气质量接口，时区按城市 `timezone` 解读；字段缺失保持可空、显示占位，不伪造。
- 雷达研判：50 km 均值/峰值统计、强度分档阈值在双端对齐（见 [双端能力对照](PARITY.md)）；推演始终标为推演，不冒充实况。
- 视觉：扁平仪表语言——深色平面、细线分隔、点阵数字、刻度尺；玻璃只出现在导航与原生控件上，天气内容区不堆叠大圆角卡片。
- 点阵：Android `DotMatrixWeatherEngine` 预计算光强帧，仓库内 `ios/tools/refresh-matrix-atlas.sh` 刷新 iOS 的 `VernierMatrix.vma`。改动矩阵引擎后必须双端一起验证外观。

## 新人入手路线

- 只想理解产品：先读根 [README](../README.md) 和 [QA](QA.md) 的验收矩阵；不必立即读源码。
- 要改 Android：从 `WeatherViewModel` 追到 `WeatherRepository`，再查 `OpenMeteoApi.kt`、`NativeLocationProvider.kt` 和 `WeatherCacheStore`。
- 要改 iOS：从 `VernierApp.swift` 进入 `WeatherStore`，再查 `WeatherData.swift`、`RadarPipeline.swift` 和 `WeatherMatrix.swift`。
- 要改点阵或天光：Android 点阵引擎或光学帧变化后，必须更新 `VernierMatrix.vma` 并同时看两端外观；批量生成说明在 [BUILD](BUILD.md)。
- 要改文档：先用当前构建配置、Actions 与 Release 资产核对事实，再同步本架构页和 [PARITY](PARITY.md)。

## 尚未验证 / 设计目标（不要当成既成能力）

- iOS 签名 IPA：需要补齐 Apple secrets 才能导出可真机安装的包；当前产物为 unsigned。
- 定位精度门：代码已加新鲜度与精度门控，但「静安区误标」场景尚未完成真机复现验证。
- 路级气象：地名可到路段，气象仍是 Open-Meteo 网格插值，不提供路级气象。
- Dynamic Type 大字号与无障碍语义：设计文档记录了约束，部分细节尚未在当前版本完整落地，见 [设计](DESIGN.md) 与 [验收](QA.md)。
