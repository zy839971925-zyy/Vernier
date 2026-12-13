# Vernier for iOS · 7.1.0 候选（build 11，`main` 的 `ios/`）

iOS 原生移植以 Android 的仪表视觉为基准。iPad 横屏将仪表与天气数据并排，iPhone 横屏保持紧凑布局，竖屏及窄窗口纵向滚动。最低运行版本 iOS 17。

- 首页点阵帧由 Android 矩阵引擎预计算生成，圆形像素网格与 12 态动画共用生成算法；天气变化时按拖动方向扫掠过渡。改动引擎后运行 `ios/tools/refresh-matrix-atlas.sh` 刷新 `ios/Resources/VernierMatrix.vma`。
- 天光移植 Android 的太阳高度、基准色板、天气衰减与底色；全屏图层含星光、雾、雨线、雪、扬尘和日光。Metal 天光按环境暂停或请求 24/45/60 Hz，实际刷新率和台前调度表现待设备验证。
- 时间轴与拨盘共用连续位置，天光在相邻时段插值。持有或拖动时保持系统外观，释放后更新。
- 导航使用系统玻璃：iOS 26 为原生 Liquid Glass（`GlassEffectContainer`），iOS 17–25 用系统材质回退。设置可调玻璃档位、点阵字型、天气背景动效与触觉。
- 雷达：实况（RainViewer）与未来 6 小时推演（Open-Meteo 5×5 网格）分开；底图 Esri World Light/Dark Gray + OSM 兜底。
- 城市：Open-Meteo 地理编码搜索；结果列表需至少输入 2 字才显示，收藏与当前位置入口同样保留。定位只有用户触发时请求，并遵守 ≤60 秒新鲜度和 ≤200 米精度门控。
- 设置：主/暗主题、可调玻璃档位、点阵字型、环境动效与触觉；Web 之外的 Native 设置仍以界面为准。

状态由 `@MainActor @Observable WeatherStore` 统一管理，选城时会取消旧任务，避免旧响应覆盖新城市。完整任务与雷达管线见 [ENGINEERING.md](docs/ENGINEERING.md)。

构建与签名见 [BUILD-IPA.md](docs/BUILD-IPA.md)；实现说明见 [ENGINEERING.md](docs/ENGINEERING.md)；双端对照见 [双端能力对照](../docs/PARITY.md)。

> 分支治理：`ios` 分支已冻结（1.1.0），仅作历史保留；1.2.0 以后双端均在 `main` 的 `ios/` 开发。
