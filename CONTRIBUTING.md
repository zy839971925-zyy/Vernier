# 贡献指南

Vernier 同时维护 Android（Kotlin + Jetpack Compose）与 iOS（Swift + SwiftUI）两个原生实现。两端是视觉与行为对齐，不是共享业务代码；任何跨端行为改动都应先检查对应实现，再在提交或 PR 中说明同步情况。

## 先读

- [技术架构](docs/ARCHITECTURE.md)：状态、数据流、定位/雷达链路与渲染边界。
- [构建、签名与发布](docs/BUILD.md)：权威的构建、签名、CI 与发版流程。
- [双端能力对照](docs/PARITY.md)：已实现、部分实现、平台独有和未验证能力。
- [设计语言](docs/DESIGN.md)：长期视觉、导航、拨盘、动效与自适应布局。
- [数据与隐私](docs/DATA-AND-PRIVACY.md)：第三方服务、权限、缓存与定位精度。
- [AGENTS.md](AGENTS.md)：后续 Agent 的最短工程规则与禁止事项。

## 代码结构

| 端 | 入口与主要目录 |
| --- | --- |
| Android | `app/`；状态在 `ui/WeatherViewModel.kt`，数据与降级在 `data/repository/WeatherRepository.kt`，定位在 `data/location/NativeLocationProvider.kt`，点阵与拨盘在 `ui/dial/`、`ui/now/` 及相关组件 |
| iOS | `ios/`；XcodeGen 工程由 `ios/project.yml` 生成，状态在 `ios/Sources/WeatherStore.swift`，网络在 `WeatherData.swift`，雷达在 `RadarPipeline.swift`，点阵/天空渲染在 `WeatherMatrix.swift`、`AtmosphericSkyShader.metal` |

依赖版本以 `gradle/libs.versions.toml` 和 `ios/project.yml` 为准，不要在文档里复制一套数字。

## 贡献流程

1. 从当前 `main` 拉分支，不要直接改历史 tag 或 Release。
2. 改动前先确认它属于 Android、iOS，还是双端行为；双端行为要同时核对另一端。
3. 小步提交：说明改了什么、为什么、影响哪一端；跨端同步情况要写明。
4. 不要把未验证结果写成已通过；真机、读屏、定位误差、Stage Manager 等未测项必须标注「未验证」。
5. 不要擅自打 tag、创建 Release、变更签名证书、重写 Git 历史或提交任何 secrets/keystore/证书材料。

## 实现约定

- 网络字段允许可空；缺数据时显示占位或「待同步」，不要伪造默认值。
- 改 Android 点阵引擎后，必须运行 `ios/tools/refresh-matrix-atlas.sh` 刷新 `ios/Resources/VernierMatrix.vma`，并双端检查外观。
- 定位展示必须遵守新鲜度与精度门控；精度不足时只显示坐标或城市级信息，不要猜测区/街。
- 未来降水推演不能写成真实雷达观测；天气网格精度不能夸大为路级。

## PR 自查

- 说明影响端（Android、iOS 或双端）以及另一端是否受影响；
- 说明是否触及天气、雷达、定位、点阵、单位或设置，并同步 [PARITY.md](docs/PARITY.md)；
- 文档改动只改事实表达、链接和格式，不顺手改版本号或功能代码；
- 未验证的真机、无障碍、定位和手势情况明确写“未验证”，不要用 CI 通过代替。

## 最低验证

- 文档改动：检查相对链接与路径；版本、下载和签名说法先与 Release 资产、CI 和构建配置核对。
- Android 代码：`python3 scripts/verify_project.py --stage preflight`，并运行 `./gradlew :app:testDebugUnitTest`。
- iOS 代码：`xcodegen generate` 后跑模拟器编译，或以 GitHub Actions 结果为准。
- 涉及安装包时，区分 debug、unsigned release、签名 APK、unsigned IPA 与签名 IPA；不要用 debug/unsigned 包冒充正式分发。
