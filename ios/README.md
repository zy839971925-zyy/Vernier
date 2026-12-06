# Vernier for iOS · 1.1.0

iOS 原生移植以 Android 的仪表视觉为基准。iPad 横屏将仪表与天气数据并排，iPhone 横屏保持紧凑布局，竖屏及窄窗口纵向滚动。

- 首页的点阵帧直接由 Android `DotMatrixWeatherEngine` 导出，圆形像素网格和 12 态动画共用同一个生成算法。天气变化时按拖动方向扫掠过渡。
- 天光移植 Android 的太阳高度、基准色板、天气衰减、饱和度护栏与底色。全屏图层含星光、雾、雨雪、扬尘和日光。
- 时间轴与拨盘共用连续位置，天光在相邻时段插值。持有或拖动时保持系统明暗外观，释放后更新。
- iOS 26 的导航使用原生 Liquid Glass，顶栏、定位、回到此刻和雷达回放按钮使用系统玻璃样式。iOS 17–25 使用系统材质或原生边框控件。设置可调玻璃档位、点阵字型、天气背景动效和触觉。

最低运行版本 iOS 17。首次编译需要 Xcode 26 或更新和 XcodeGen；见 [构建与签名](docs/BUILD-IPA.md)。

点阵资源由仓库中现行 Android 矩阵引擎生成。修改引擎后，从仓库根目录运行 `ios/tools/refresh-matrix-atlas.sh`（本地需要 Kotlin CLI 和 JDK），再提交更新后的 `ios/Resources/VernierMatrix.vma`。
