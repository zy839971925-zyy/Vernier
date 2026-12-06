# 第三方组件与素材

Vernier 的直接构建依赖见 [Gradle 版本目录](gradle/libs.versions.toml) 与 [`ios/project.yml`](ios/project.yml)。下列许可与版权以相应项目或依赖制品随附的文本为准；下载依赖时保留原有制品及其声明。

- [AndroidX](https://github.com/androidx/androidx)（含 Compose、Glance、DataStore、WorkManager）
- [Kotlinx Coroutines](https://github.com/Kotlin/kotlinx.coroutines) 与 [Kotlinx Serialization](https://github.com/Kotlin/kotlinx.serialization)
- [OkHttp](https://github.com/square/okhttp)、[JUnit 4](https://github.com/junit-team/junit4)、[Gradle](https://github.com/gradle/gradle)
- [Haze](https://github.com/chrisbanes/haze) 1.6.10（Apache-2.0），用于 Android 玻璃模糊背景
- Apple 平台框架（SwiftUI、Observation、CoreLocation、Metal）与 Xcode 工具链：随 Apple 平台许可使用，不随源码再分发

## 项目自带素材（授权待确认，不得默认视为 MIT）

随源码保留的 Vernier SVG 图标、启动图标与 Konghou Matrix TTF（Android `app/src/main/res/font/`，iOS `ios/Resources/`）来自早期工程交接，上游包未注明其单独再许可范围。项目本身以根目录 [LICENSE](LICENSE) 的 MIT 发布；**不要**在没有确认前把这些素材一并宣称为 MIT 授权。维护者应在确认作者再分发/再许可权后，在根许可证或单独素材声明中列明其适用范围。

## 网络数据与底图

网络数据和地图瓦片的条款见 [数据与隐私](docs/DATA-AND-PRIVACY.md)。发布包未附带网络缓存、底图瓦片或用户数据。
