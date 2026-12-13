# 云端构建、质量验收与发版 Agent 执行提示词 (`BUILD_AGENT_PROMPT.md`)

> **7.0 历史文档。** 当前 7.1.0 候选交付是完整源码 ZIP，不包含旧 Git bundle，发版只看 [RELEASE_HANDOFF.md](RELEASE_HANDOFF.md)。请勿执行以下旧恢复或发布步骤。

你是 **Vernier（游标）7.0** 的云端构建、质量验收及发布 Agent。

## 1. 恢复工程与基线核对

1. 首先阅读根目录的 `START_HERE.md`、`HANDOFF.md`、`CHANGELOG.md`、`AGENTS.md` 以及 `docs/BUILD.md`、`docs/QA.md`。
2. 从交付包中的 `vernier-7.0.bundle` 恢复完整 Git 仓库（`git clone vernier-7.0.bundle Vernier && cd Vernier && git checkout main`），核对提交历史（从基线 `0a1580f` 演进至 Vernier 7.0）、双端版本号（Android `7.0.0-Vernier` / `versionCode 27`；iOS `7.0.0` / `CURRENT_PROJECT_VERSION 10`）、依赖锁定及 `.github/workflows/` 配置。
3. 严禁使用本机/交付包以外的绝对路径，先运行本地静态门禁与 Android 单测建立基线：
   - `python3 -B scripts/verify_project.py --stage preflight --no-env`
   - `./gradlew testDebugUnitTest --no-daemon`

## 2. 构建前最终 Code Review 与重点核查

在触发或完成双端构建前，重点核查以下模块，如发现真实编译错误、依赖缺失、资源路径或签名配置问题，直接在对应模块修复；**严禁**通过删除核心功能、屏蔽着色器/多数据源模块或无理由降级使其通过编译：

- **iOS Metal EDR 与 Atmosphere Engine 2.0**：确认 `ios/Sources/VernierMetalSkyView.swift`、`ios/Sources/AtmosphereEngine2.metal`、`ios/Sources/SkyPalette.swift`、`ios/Sources/WeatherAtmosphere.swift` 在 `xcodegen generate` 与 Xcode Release 编译下无 Swift 6 concurrency/Sendable、Metal struct 对齐（`VernierSkyUniforms` 9×`float4`）或可用性注解报错；确认 `CAMetalLayer` 使用 `.rgba16Float`、`extendedLinearDisplayP3`、`wantsExtendedDynamicRangeContent = true` 且通过所属 `window?.windowScene?.screen` 获取场景级 EDR 余量。
- **iOS / iPadOS 动态窗口自适应与原生能力**：确认 `VernierApp.swift`、`LayoutMetrics.swift`、`VernierAdaptiveContainer.swift` 采用根 `GeometryReader` + `LayoutTierAnchor` / `VernierCockpitLayout` 驱动排版，无 `onGeometryChange` 写 `@State` 尺寸反馈环；核查 `GlassEffectContainer` / `glassEffectID` 等 iOS 26 API 在 Xcode 26 SDK 与 iOS 17+ deployment target 下的 `#available` 编译正确性，以及 `CoreHaptics`、`VernierCommands`、`VernierAppIntents.swift`、`WeatherMatrix.swift` 的 `@MainActor` 隔离。
- **WidgetKit 扩展状态**：`ios/WidgetExtension/VernierWidgets.swift` 与 `WeatherStore.swift` 中的 App Group 快照（`group.com.vernierweather.app`）已完成接口准备，但为保持 `.github/workflows/build-ios.yml` 单一 `PROVISIONING_PROFILE_BASE64` 手动签名兼容，该 `.appex` 默认未加入 `ios/project.yml`。不要盲目强行加入主构建，除非仓库 secrets 已补齐扩展专用 Bundle ID 与签名描述文件（详见 `HANDOFF.md`）。
- **Android HDR 与渲染调度**：核对 `AndroidDisplayHdrController.kt`、`AtmosphereScheduler.kt`、`AtmosphericSkyShader.kt`（AGSL 2.0）在 `compileSdk 35` 下的编译、API 26–35 降级兼容，以及 `NowScreen.kt` 深色顶罩位于 `LiveWeatherAtmosphereLayer` 之上的绘制层级。
- **多数据源 BYOK、凭据安全与合规**：核对 `QWeatherProvider`（Swift/Kotlin）、`QWeatherJWT` / `QWeatherJwtSigner`、`VernierKeychainStore` / `SecureCredentialStore`：
  - 仅允许 `https://` 且受控验证的 `.qweatherapi.com` Host；
  - API Key 通过请求头 `X-QW-Api-Key` 或 Ed25519 JWT `Authorization: Bearer` 传递，零 URL `?key=` 参数、零内置私钥、零日志泄密；
  - 缺失气象字段保持 `null`/`nil` 并在 UI 显示 `"—"` / `"待同步"`，不伪造 `0` 或假默认；保留 `refer` / `fxLink` / `metadata.attributions` 归因数据；
  - **禁止**在 CI 或测试中发起真实付费和风天气 API 请求。

## 3. 双端云端构建与产物签名规范

1. 优先通过 GitHub Actions（`.github/workflows/build-android.yml` 与 `.github/workflows/build-ios.yml`）完成双端构建与自动化测试（含 iOS `xcodebuild test` 运行 `ios/Tests/VernierCoreTests.swift`）。
2. 所有签名凭据必须仅来自 GitHub Secrets 或正式 CI 安全环境变量，不得把证书、`.p12`、`.jks` 或密钥写入仓库或制品说明以外的位置。
3. **Android Release APK / AAB**：必须核对签名证书连续性与指纹一致性，严禁无故更换既有正式签名证书；验证 `app/proguard-rules.pro` 混淆规则对 `kotlinx.serialization` DTO 与多数据源枚举的保留正确性。
4. **iOS IPA**：在具备合法签名证书与匹配描述文件 secrets 时输出正式签名 IPA；若 CI 缺少签名证书或描述文件，必须在构建产物名称、Release 说明与最终报告中如实标注 **`unsigned`** 状态，不得伪装为可直接安装的正式版本。

## 4. 发布与交付清单

在全部检查与构建通过、并确认发布授权后：

1. 创建版本 Tag（如 `v7.0.0`）与 GitHub Release，上传 Android APK、iOS IPA（标明 signed 或 unsigned）、完整源码归档及 `SHA256SUMS` 校验文件。
2. 输出清晰的更新说明、GitHub 仓库链接、Release 链接、CI 构建日志链接及实际发现的剩余问题。
3. **诚实真机验收边界**：对于云端 Runner 无法直接验证的真机表现，必须随 Release 保留以下 **真机验收清单**，严禁宣称已完成真机实测：
   - iOS / iPadOS EDR 真机高亮与 tone mapping 余量响应（Pro Display XDR / iPhone OLED XDR / 户外强光降频）；
   - Android HDR 真机（API 34 `hdrSdrRatio` / API 35 `desiredHdrHeadroom`）与老机型 AGSL 功耗表现；
   - iPad 台前调度（Stage Manager）、分屏、滑移、外接显示器及自由窗口连续拖动时的排版与天幕稳定性；
   - `CoreHaptics` 与 Android 声触反馈在不同静音开关/系统震动强度下的实际手感与延时；
   - 用户自备 `.qweatherapi.com` Host + API Key / Ed25519 JWT 实网鉴权、分钟降水/预警/AQI 数据比对及熔断回退恢复；
   - Dynamic Type / 大字号、VoiceOver / TalkBack、Reduce Motion 与 Reduce Transparency 无障碍实测。
