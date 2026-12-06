# iOS 实现与验收

| 文件 | 职责 |
| --- | --- |
| `VernierApp.swift` | 根视图、方向切页、玻璃导航、原生设置 |
| `WeatherPage.swift`、`WeatherDial.swift`、`LayoutMetrics.swift`、`VernierMaterials.swift`、`WeatherMatrix.swift` | 天气页、四档布局、拨盘、玻璃材质、点阵（后台解码） |
| `SkyPalette.swift`、`WeatherAtmosphere.swift`、`AtmosphericSkyShader.metal` | 光学天光、粒子、Metal 全屏着色器（30 Hz 上限） |
| `WeatherData.swift` | Open-Meteo 与 RainViewer 请求、日期与响应模型 |
| `WeatherStore.swift` | 选城、缓存、任务隔离/取消、系统定位与触觉 |
| `RadarPage.swift`、`RadarPipeline.swift`、`RadarBasemapRepository.swift` | 雷达页、实况/推演管线、底图（Esri World Light/Dark Gray + OSM 兜底） |
| `CitiesPage.swift` | 城市搜索、收藏、移除、选择与当前位置入口 |

天气时间使用服务器 UNIX 秒，按所选城市时区显示。拨盘累加环形短角度差，提交整数时段；时间更新不触发网络请求。选城时天气任务按城市重启并取消旧任务，避免旧响应覆盖新界面；有磁盘缓存的城市先展示缓存再刷新。

定位只在用户触发后请求（15 秒超时）。取到的 fix 本身可能来自系统缓存，因此使用前做新鲜度（≤60 秒）与精度（≤200 米）门控；不合格只显示坐标，不反查地名。反查用 `CLGeocoder` 的 `subLocality + thoroughfare`；气象仍按经纬度请求，不受地名影响。

实况雷达从 RainViewer 元数据读取路径，采样到 30×30 网格；未来推演向 Open-Meteo 做 25 点（5×5）批量请求并上采样。两者在界面上分开标注。天气、AQI、城市检索与降水模型调用 Open-Meteo；底图非 MapKit；双端均无高德/POI 实现。最终 App Store 隐私标签需按实际运营范围与服务端条款确认。

## 任务、缓存与降级

- `WeatherStore` 是 `@MainActor @Observable` 单一状态源；选城后天气任务重启，旧任务取消，避免过期响应覆盖新界面。
- 请求前先读可用缓存，天气和城市详情返回后再更新 UI；网络或字段缺失时保留缓存或以占位展示，不伪造读数。
- 雷达实况和推演管线独立，底图失败不让当前天气不可用；实况不可用或未覆盖时明确降级，不能把推演误标为实况。
- AQI 当前只请求 Open-Meteo 合法参数；单字段不可用时对应结果显示“—”或待同步，不拦截其他天气字段。

## 真机/模拟器验收（当前状态）

- iPad 横屏/竖屏/分屏与 iPhone 横竖屏：安全区、键盘、滚动末尾、地图片区。iPad 横屏雷达圆盘已放大（见根 README 截图）。
- iOS 26 检查玻璃导航展开/收回；旧系统检查材质回退。分别切换减少动态效果、减少透明度与应用设置。
- 跨日拖动拨盘确认指针与读数对应城市时区；测试快速切城、定位拒绝、离线缓存、实况/推演切换、回放暂停。
- 台前调度：窄窗翻转、展开回全屏均可用，无竖纹、无卡死（代码已加去抖/滞回与 30 Hz 上限；真机复现仍待设备确认）。
- 大字号与 VoiceOver：约束已记录，但当前版本未完整验证，见根 [验收](../../docs/QA.md)。

点阵字体与双端对齐见根 [双端能力对照](../../docs/PARITY.md)；历史 `PARITY-1.1.md` 仅保留跳转说明。
