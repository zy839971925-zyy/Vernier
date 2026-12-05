# Vernier for iOS

SwiftUI 原生移植，面向 iPhone 与 iPad。源码与 Android 工程并列，入口为 `ios/project.yml`。

- iPad 横屏采用拨盘与天气详情并排布局。iPhone 横屏采用更紧凑的拨盘。竖屏、分屏窄窗口与无障碍大字号使用纵向滚动。
- 共享天空采用从 Android 移植的太阳高度角计算，按天气、城市与所选时间切换配色。天气页、雷达页和城市页共享背景。
- iOS 26 导航使用系统 Liquid Glass，iOS 17–25 使用系统材质。支持关闭玻璃效果、减少动态效果和减少透明度。
- 支持拨盘和逐时选择、七日趋势、空气质量、城市搜索与收藏、定位、本地天气缓存、RainViewer 实况和 Open-Meteo 降水网格推演。雷达底图使用 MapKit。
- 可点底部的圆形入口切页，也可在页面标题区横滑。地图、拨盘和逐时条保留各自的手势。
- 触觉分为拨盘刻度与切页确认，由 UIKit 反馈生成器处理，遵从应用设置与硬件能力。

最低运行版本 iOS 17。编译需 Xcode 26 或更新版本，以包含 Liquid Glass SDK。Apple Team、唯一的 App ID 和分发方式由仓库维护者决定。

## 交接文档

- [构建与发布](docs/BUILD-IPA.md)
- [实现、数据和验收](docs/ENGINEERING.md)
