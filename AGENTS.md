# AGENTS.md — Vernier 工程指南（给后续 Agent）

本文件是 Vernier 的长期工程指南，短而实用。它不是发布脚本，也不是权限授权书。

## 阅读顺序与事实来源

1. [docs/ARCHITECTURE.md](docs/ARCHITECTURE.md) — 双端总体架构与数据流。
2. [docs/BUILD.md](docs/BUILD.md) — 构建、签名、CI 与发版（权威）。
3. [docs/PARITY.md](docs/PARITY.md) — 双端能力对照与未验证清单。
4. [docs/DESIGN.md](docs/DESIGN.md) — 长期设计语言与导航形态。
5. [docs/DATA-AND-PRIVACY.md](docs/DATA-AND-PRIVACY.md) — 权限、缓存、定位精度与署名。

事实优先级：当前源码 > `app/build.gradle.kts` 与 `ios/project.yml` > 两条 GitHub Actions 工作流 > 本文档集。README 只是入口；历史交接材料（`HANDOFF_AGENT_PROMPT.md`、`release/RELEASE_NOTES.md`）仅供查证，不得作为当前发布依据。

## 双端入口

- Android：根目录 `app/`，单 Activity + Compose。状态在 `ui/WeatherViewModel.kt`，取数与降级在 `data/repository/WeatherRepository.kt`，定位在 `data/location/NativeLocationProvider.kt`。
- iOS：`ios/` 目录，XcodeGen 工程，源码 `ios/Sources/`。状态在 `WeatherStore.swift`，网络在 `WeatherData.swift`，雷达在 `RadarPipeline.swift`。

## 跨平台改动规则

- 影响双端行为的改动（阈值、雷达研判、刻度/触觉、点阵、单位、定位门控）必须同时检查另一端的对应实现，并在 PR/提交说明中写明同步情况。
- 不得把视觉一致误写为代码共享；两端是独立原生实现。
- 改天气点阵引擎后，必须运行 `ios/tools/refresh-matrix-atlas.sh` 刷新 `ios/Resources/VernierMatrix.vma`，并双端一起看外观。
- 网络字段允许可空；缺数据只能显示占位或「待同步」，不许伪造默认值。

## 修改前检查

- 需要改双端行为时，先看 [PARITY.md](docs/PARITY.md)，再定位 Android 与 iOS 同类文件；
- 需要改版本、构建或签名时，先读 [BUILD.md](docs/BUILD.md)；
- 需要改定位或数据口径时，先读 [DATA-AND-PRIVACY.md](docs/DATA-AND-PRIVACY.md)；
- 需要改设计时，先读 [DESIGN.md](docs/DESIGN.md) 的组件与状态约束，不要凭历史截图猜当前形态。

## 最低验证

- 文档改动：检查链接与路径存在；涉及版本/发布说明时先核对 Release 资产与 CI 记录。
- 代码改动：至少跑 `python3 scripts/verify_project.py --stage preflight`；Android 另跑 `./gradlew :app:testDebugUnitTest`；iOS 另跑 XcodeGen + 模拟器编译（或以 CI 为准）。
- 真机验证（拨盘手感、Stage Manager、定位、读屏、功耗等）未做时必须如实标注「未验证」，不得写成已通过。

## 禁止

- 不得擅自发布新版本、打 tag、创建 Release 或重签安装包（发版需维护者明确指令并走 `docs/BUILD.md` 流程）。
- 不得擅自变更签名证书、重写 Git 历史（force-push / 改写 tag）、删除已有 Release。
- 不得泄露、提交或打印任何密钥、证书、私钥、密码或 Apple 凭据；keystore 与证书只走 GitHub Secrets。
- 不得用 debug/unsigned 包冒充正式分发；不得宣称未经验证的路级气象、实况雷达或测试通过。
