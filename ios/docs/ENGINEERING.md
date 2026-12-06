# 实现与验收

| 文件 | 职责 |
| --- | --- |
| `VernierApp.swift` | 共享背景、方向切页、圆形玻璃入口、原生设置 |
| `WeatherPage.swift`、`WeatherDial.swift`、`LayoutMetrics.swift`、`VernierMaterials.swift`、`WeatherMatrix.swift` | 横竖/四档布局、逐时与七日读数、点阵（后台解码）、环形拖动、原生玻璃材质 |
| `SkyPalette.swift` | 太阳高度角、昼夜/暮光插值和天气调色 |
| `WeatherData.swift` | Open-Meteo 与 RainViewer 请求、日期与响应模型 |
| `WeatherStore.swift` | 选城、缓存、任务隔离、系统定位与触觉 |
| `RadarPage.swift`、`RadarPipeline.swift`、`RadarBasemapRepository.swift` | 雷达地图（Esri World Light/Dark Gray + OSM 兜底）、Open-Meteo 模型网格、时间帧与回放 |
| `CitiesPage.swift` | 城市搜索、收藏、移除、选择和当前位置入口 |

天气时间使用服务器 UNIX 秒，按所选城市时区显示。拨盘累加环形短角度差，提交整数时段，刻度触觉按 45 ms 最小间隔限流。时间更新不触发网络请求。用户选择城市时，天气请求按城市重启且检查标记，避免旧请求覆盖新界面。单个城市若有磁盘缓存，会先展示缓存再刷新。定位仅在用户点击后请求，坐标在用于天气或持久化前精确到百分之一度。

实况雷达从 RainViewer 元数据读取不透明路径，使用 HTTPS 瓦片和本地 URLCache。未来推演向 Open-Meteo 发出一次 25 点批量请求，由圆形叠加层表示降水网格；推演与实况在界面上分开。天气、AQI、城市检索和降水模型调用 Open-Meteo；底图为 Esri World Light/Dark Gray + OpenStreetMap 兜底（见 `RadarBasemapRepository` 与 `RadarPage.swift` 署名行），非 Apple MapKit；双端均无高德/POI 实现。最终 App Store 隐私标签需根据实际运营范围及服务端条款确认。

## 首次真机或模拟器验收

- 在 iPad 横屏、竖屏和分屏中打开天气、雷达与城市，再在 iPhone 横竖屏旋转。检查安全区、键盘、滚动末尾、地图片区，以及大字号时的布局。
- 用 iOS 26 检查玻璃入口展开和收回；用 iOS 17–25 的环境检查材质回退。分别切换系统减少动态效果、减少透明度和应用设置。
- 跨日拖动拨盘，确认指针不绕整圈、读数对应城市时区。测试城市快速切换、定位拒绝、离线缓存、实况与推演切换、回放暂停。
- 在支持触觉的 iPhone 上检查刻度和切页反馈。触觉由系统及硬件能力决定。

点阵字体、矩阵天气及全屏装饰的迁移说明见 [双端视觉对齐](PARITY-1.1.md)（文件名沿用 1.1.0，内含 1.2.0 续补）。Android 桌面小组件尚未迁入。
