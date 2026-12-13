# Vernier 7.0 — 架构决策、风险与验收状态交接 (`HANDOFF.md`)

> **7.0 历史文档。** 当前 7.1.0 候选交付是完整源码 ZIP，不包含旧 Git bundle，发版只看 [RELEASE_HANDOFF.md](RELEASE_HANDOFF.md)。请勿执行以下旧恢复或发布步骤。

本文档记录 Vernier 7.0 的核心技术权衡、已知约束以及诚实分层的验证状态，避免跨文档重复复述。工程入口与恢复步骤见 [START_HERE.md](START_HERE.md)，逐项变更见 [CHANGELOG.md](CHANGELOG.md)。

## 一、核心架构决策

### 1. iOS / iPadOS 父容器空间驱动布局
- **问题根因**：旧版在根视图通过 `onGeometryChange` 读取自身尺寸后写入 `@State` 再向下传递，存在尺寸反馈环、台前调度（Stage Manager）或自由窗口缩放时的过期布局与遮罩裁切风险。
- **7.0 方案**：改由根 `GeometryReader` 获取父容器实际可用空间与安全区，通过环境键 `LayoutTierAnchor` 向下分发，并由 `VernierCockpitLayout`（`Layout` 协议）根据实际空间自动切换单/双栏与内容密度；滚动位置、当前时段与播放状态随场景隔离的 `VernierSceneHost` 独立保持；前景布局刷新与 GPU 天空表面尺寸同步彻底解耦。

### 2. 真实 HDR / EDR 与 Atmosphere Engine 2.0
- **iOS**：替换纯 SwiftUI 滤镜输出假高光方案，新增独立 `CAMetalLayer` 宿主 `VernierMetalSkyView.swift`（`.rgba16Float`、`extendedLinearDisplayP3`、`wantsExtendedDynamicRangeContent = true`、三缓冲 `VernierSkyUniforms` 9×`float4`）；通过渲染视图所属 `window?.windowScene?.screen` 获取场景级 EDR 余量；`AtmosphereEngine2.metal` 实现 Rayleigh/Mie 散射、多层云体与 Beer–Lambert 自阴影、太阳核心/银边/云内闪电局部高光以及三角抖动；前景文字、刻度与转盘保持舒适可控的 SDR 对比度。
- **Android**：`AndroidDisplayHdrController.kt` 结合 `COLOR_MODE_HDR`、API 34 `hdrSdrRatio` 与 API 35 `desiredHdrHeadroom` 动态映射 AGSL 2.0（`AtmosphericSkyShader.kt`）；`NowScreen.kt` 确保深色天顶可读性渐变罩绘制在 `LiveWeatherAtmosphereLayer` 之上；`AtmosphereScheduler.kt` 与 iOS `AtmosphereClockController` 均按可见页面、交互与热状态调度帧率，隐藏页与低电模式停止冗余计算。

### 3. 和风天气 BYOK 与多数据源架构
- **为什么首选 REST BYOK**：官方按量计费且不同订阅权限差异大，客户端 REST BYOK（`X-QW-Api-Key` 与纯原生 Ed25519 JWT）免除共享私钥风险并支持自定义专属 `*.qweatherapi.com` Host；严格校验仅允许 `https://` 且不转发凭据至非预期域名。
- **隔离与配额保护**：凭据仅存于 iOS `Keychain` 与 Android `AndroidKeyStore`（`noBackupFilesDir` AES-GCM，禁用系统备份）；缓存按数据源与模式隔离（`WeatherCacheFileStore` / `WeatherStore`）；`WeatherRequestCoordinator` 提供单飞去重、城市本地午夜过期校验与 401/403/429 熔断回退；多城摘要优先走单次 `/v7/weather/now` 且不伪造当日高低极值；`refer` / `fxLink` / `metadata.attributions` 完整传递并呈现；缺失字段严格保留 `null`/`nil` 显示 `"—"` / `"待同步"`。

### 4. WidgetKit 扩展暂存与启用方式（重要）
- **决策原因**：`ios/WidgetExtension/VernierWidgets.swift` 源码及 `WeatherStore.swift` 中的 App Group 快照（`group.com.vernierweather.app` + caches 兜底、`WidgetCenter.shared.reloadAllTimelines()`）已完成接口与 UI 准备；但当前 `.github/workflows/build-ios.yml` 仅配置了单一 `PROVISIONING_PROFILE_BASE64`（对应 `com.vernierweather.app`）。若直接将 `.appex` target 写入 `ios/project.yml`，会导致现有单描述文件 CI 手动签名失败。
- **如何正式启用**：当 GitHub Secrets 具备第二个扩展专用 Provisioning Profile 与 App Group `group.com.vernierweather.app` 授权后，在 `ios/project.yml` 中加入 `VernierWidgetExtension` target 并挂载 `ios/WidgetExtension/VernierWidgets.swift`，同时补充主包与扩展的 entitlements 与 CI 签名参数即可。

## 二、已知风险与限制

1. **云端未在本地运行 Xcode**：当前交付环境为 Android/Termux（无 macOS / `swift` / `xcodebuild`），Swift / Metal 源代码在交付前仅通过静态架构、Swift 6 并发模型与括号/ABI 检查，须由下一位云端 Agent 在 macOS Runner 上执行 `xcodegen generate` 与 Xcode Release / XCTest 验证。
2. **未消耗付费 API 配额**：所有和风天气测试均基于官方规范构造的离线 Fixture 与 Mock 响应，尚未连接用户真实专属 Host 执行在线测试。
3. **未包含正式安装包**：遵循工程阶段边界，未输出 APK 或 IPA。

## 三、四级分层验证状态矩阵

| 验证级别 | 覆盖范围与具体依据 |
| --- | --- |
| **已静态确认** | - `python3 -B scripts/verify_project.py --stage preflight --no-env` 通过（24 XML、52 Kotlin、31 Swift、2 Metal、12 气象状态对齐、VMA1 图集、文档相对链接、0 泄露密钥）。<br>- 全部 87 个 `.kt`/`.swift`/`.metal` 文件语法分隔符成对平衡；`VernierSkyUniforms` 在 Swift 与 Metal 间同为 9×`float4`；`app/build.gradle.kts` (`7.0.0-Vernier` / `27`) 与 `ios/project.yml` (`7.0.0` / `10`) 版本一致；非测试代码中 0 `?key=` 查询参数与 0 硬编码私钥。<br>- 独立只读 Code Review 已审查双端全部改动并完成 8 项缺陷闭环。 |
| **已通过针对性验证** | - Android 调试单元测试 `./gradlew testDebugUnitTest --no-daemon --rerun-tasks`：`BUILD SUCCESSFUL`，**34 / 34 通过，0 失败，0 跳过**（`KonghouCoreTests` 6、`Phase1BMultiProviderTests` 9、`WeatherProviderAndLayoutTests` 19），覆盖 Ed25519 JWT 签名与缓存、Host HTTPS 白名单校验、v7/v1 解析与缺失字段不伪造、单飞去重、跨午夜缓存失效、401/403/429 熔断、缓存命名空间隔离及 `refer` 归因保留。<br>- `Vernier-7.0-GitHub-Repository.zip` 压缩包完整解压、`git clone vernier-7.0.bundle` 恢复与还原后 `verify_project.py` 门禁验证。 |
| **待云端编译验证** | - GitHub Actions Android Release APK 编译、混淆与既有签名证书验签。<br>- GitHub Actions macOS `xcodegen generate`、`Vernier` Release 编译与 `ios/Tests/VernierCoreTests.swift` XCTest 运行（含 Swift 6 strict concurrency、Metal shader 编译与 iOS 26 SDK `GlassEffectContainer` 可用性编译）。<br>- 如需启用桌面小组件：扩展目标签名配置与真包运行。 |
| **待真机验证** | - iOS / iPadOS 真机 EDR 余量响应、Apple Pro Display / OLED 高光映射与热状态降频平滑度。<br>- Android API 34/35 真机 HDR 与旧机型 AGSL 2.0 功耗/掉帧表现。<br>- iPad 台前调度（Stage Manager）、分屏、滑移、外接显示器自由窗口缩放连续性与零裁切确认。<br>- `CoreHaptics` 与 Android 拨盘触觉/短音在系统静音、触觉开关下的延时与体感。<br>- 真实 `.qweatherapi.com` Host + Key / JWT 在线请求、权限降级与极端预警展示。<br>- Dynamic Type / 字体缩放、VoiceOver / TalkBack、Reduce Motion 与 Reduce Transparency 无障碍实测。 |
