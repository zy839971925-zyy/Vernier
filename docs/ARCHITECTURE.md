# 技术架构

Vernier 是单仓库双原生应用：Android（Kotlin + Jetpack Compose）和 iOS（Swift + SwiftUI）各有独立运行时，不使用跨端框架，也不共享业务代码。双端共享的是仪表设计语言、点阵字体与图案资产、数据接口约定（Open-Meteo / RainViewer）以及刻度/阈值校准；UI、状态管理、存储与渲染都按各平台原生实现。

当前生产版本：Android 6.1.4（versionCode 24）与 iOS 1.3.1（build 7），均在 `main`。`ios` 分支已冻结（停在 1.1.0），只作历史保留。

## 总体结构

```mermaid
flowchart LR
    subgraph AND [Android / app/]
        A1[Kotlin + Compose + Material 3] --> A2[WeatherViewModel / StateFlow]
        A2 --> A3[WeatherRepository]
        A3 --> A4[OkHttp: Open-Meteo / RainViewer]
        A3 --> A5[WeatherCacheStore 缓存]
        A6[NativeLocationProvider] --> A3
    end
    subgraph IOS [iOS / ios/]
        I1[SwiftUI + Observation] --> I2[WeatherStore]
        I2 --> I3[URLSession async/await]
        I3 --> I4[Open-Meteo / RainViewer]
        I5[CoreLocation + CLGeocoder] --> I2
    end
    A4 <--->|字段与时区约定| I4
    A3 -.->|未来降水网格| I3
    A1 -->|点阵引擎| A7[VernierMatrix 资源]
    I1 -->|VMA 光强帧| A7
```

### 双端运行时对照

| 方面 | Android | iOS |
| --- | --- | --- |
| 语言与 UI | Kotlin 2.1.0，Jetpack Compose + Material 3，单 Activity | Swift，SwiftUI，Observation |
| 状态 | `WeatherViewModel` 持有 `StateFlow<KonghouUiState>`，UI 订阅 | `@Observable WeatherStore` / `VernierApp`，SwiftUI 直接绑定 |
| 异步 | Coroutines（`Dispatchers.IO`），`viewModelScope` | Swift Concurrency（`async/await`，`Task`，取消与 15 秒定位超时） |
| 网络 | OkHttp 4.12.0 + kotlinx.serialization | `URLSession`（async/await） |
| 存储 | DataStore 偏好 + 应用目录天气缓存（`WeatherCacheStore`） | 内存缓存 + 系统缓存，`URLCache` 底图/瓦片 |
| 定位 | `LocationManager`（FUSED/GPS/NETWORK），Geocoder | `CLLocationManager`（`kCLLocationAccuracyNearestTenMeters`）+ `CLGeocoder` |
| 天空与粒子 | Compose Canvas 环境光学帧 | Metal 物理天光 shader + SwiftUI Canvas 粒子 |
| 玻璃 | Haze 1.6.10 模糊 + 自绘玻璃材质 | `GlassEffectContainer`（iOS 26 Liquid Glass），旧系统材质回退 |
| 小组件 | Glance 桌面小组件 + WorkManager 后台刷新 | 暂无桌面小组件（平台差异，非未完成项） |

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
| `widget/` | Glance 小组件与后台刷新 |

### 状态与缓存流程

天气加载采用「先缓存、后联网」：`ViewModel.loadCityWeather` 优先显示 `loadCachedOnly` 的缓存，再由 `WeatherRepository.refreshWeather` 覆盖；雷达采用 Stale-While-Revalidate——有旧时间轴先画画面，后台刷新。缓存新鲜度由仓库判断，过期或缺失才走网络。

### 定位链路

`requestCurrentLocationWithTimeout` 按 FUSED → GPS → NETWORK 的可用性顺序取当前定位。反查链：Android 系统 Geocoder → Nominatim（`zoom=18`）→ 城市目录/兜底。精度门：只在定位新鲜（≤90 秒）且水平精度 ≤200 米时才写入区县与路名；否则只显示城市或坐标，避免旧缓存把「静安区」标成「杨浦区」一类的误标。天气本身按经纬度请求，不受地名显示影响。

## iOS 结构

入口：`ios/project.yml`（XcodeGen），源码 `ios/Sources/`（23 个 Swift/Metal 文件）。

| 文件 | 职责 |
| --- | --- |
| `VernierApp.swift` | 根视图、方向切页、玻璃导航、原生设置 |
| `WeatherStore.swift` | 选城、缓存、任务隔离/取消、系统定位与触觉 |
| `WeatherData.swift` | Open-Meteo / RainViewer 请求与响应模型 |
| `WeatherPage.swift`、`WeatherDial.swift`、`LayoutMetrics.swift`、`VernierMaterials.swift` | 天气页、四档自适应布局、拨盘、玻璃材质 |
| `RadarPage.swift`、`RadarPipeline.swift`、`RadarBasemapRepository.swift` | 雷达页面、实况/推演管线、底图 |
| `CitiesPage.swift` | 城市搜索、收藏、当前位置入口 |
| `SkyPalette.swift`、`WeatherAtmosphere.swift`、`AtmosphericSkyShader.metal` | 光学天光、粒子、Metal 全屏着色器 |
| `WeatherMatrix.swift` | 点阵解码与光强帧插值 |

### 状态与任务

`WeatherStore` 是 `@Observable` 单一状态源。选城后天气任务按城市重启，旧任务取消，避免过期响应覆盖新城市。定位只有在用户触发时请求，15 秒超时后停止；取到的 fix 要在 60 秒内且精度合格才拿去反查地名，不合格只显示坐标。

### 雷达

实况（过去）从 RainViewer 元数据取不透明路径，采样到 30×30 网格并计算强度；未来 6 小时由 Open-Meteo 的 5×5 降水网格上采样到 30×30。两条管线在界面上明确区分：实况与推演不混标。底图为 Esri World Light/Dark Gray + OSM 兜底（与 Android 一致），不使用 MapKit。

## 共享约定（非共享代码）

- 数据：双端都用 Open-Meteo 的 `current/hourly/daily` 与空气质量接口，时区按城市 `timezone` 解读；字段缺失保持可空、显示占位，不伪造。
- 雷达研判：50 km 均值/峰值统计、强度分档阈值在双端对齐（见 [双端能力对照](PARITY.md)）；推演始终标为推演，不冒充实况。
- 视觉：扁平仪表语言——深色平面、细线分隔、点阵数字、刻度尺；玻璃只出现在导航与原生控件上，天气内容区不堆叠大圆角卡片。
- 点阵：Android `DotMatrixWeatherEngine` 预计算光强帧，仓库内 `ios/tools/refresh-matrix-atlas.sh` 刷新 iOS 的 `VernierMatrix.vma`。改动矩阵引擎后必须双端一起验证外观。

## 尚未验证 / 设计目标（不要当成既成能力）

- iOS 签名 IPA：需要补齐 Apple secrets 才能导出可真机安装的包；当前产物为 unsigned。
- 定位精度门：代码已加新鲜度与精度门控，但「静安区误标」场景尚未完成真机复现验证。
- 路级气象：地名可到路段，气象仍是 Open-Meteo 约 9–11 km 网格插值，不提供路级气象。
- Dynamic Type 大字号与无障碍语义：设计文档记录了约束，部分细节尚未在当前版本完整落地，见 [设计](DESIGN.md) 与 [验收](QA.md)。
