# 交给构建 Agent

当前双端主线为 `zy839971925-zyy/Vernier` 的 `main` 分支，其 `ios/` 目录（iOS 1.2.0，build 3）；`ios` 分支已冻结保留（1.1.0），不再开发。构建请在 `main` 上运行。交付包含 SwiftUI 源码、素材、隐私清单和 XcodeGen 配置。构建工作由接手 Agent 完成。

## 生成工程和做首轮编译

准备 macOS、**Xcode 26 或更新版本**、XcodeGen 2.42 或更新版本。在 GitHub Actions 选择当期提供该 SDK 的 macOS runner，并在日志打印 `xcodebuild -version` 与 `xcodebuild -showsdks`。如 runner 预装多个版本，显式设定 `DEVELOPER_DIR`。指令如下：

```sh
cd ios
xcodegen generate
xcodebuild -list -project Vernier.xcodeproj
xcodebuild -project Vernier.xcodeproj -scheme Vernier \
  -configuration Debug -destination 'generic/platform=iOS Simulator' \
  CODE_SIGNING_ALLOWED=NO build
```

应用支持 iOS 17+。使用 iOS 26 SDK 编译，以便编译器识别 `GlassEffectContainer` 和 `glassEffect`，运行时由 `#available` 选择材质。生成的 `.xcodeproj` 与 Info.plist 由 `project.yml` 管理。

## 签名、归档与 IPA

1. 核对 Apple Team 和归属该团队的 Bundle ID。源码默认 `com.vernierweather.app`，若 Apple Developer 账户需使用其他 ID，在工程配置和描述文件同步修改。
2. 确认目标分发方式。TestFlight/App Store、Ad Hoc 和开发安装需要匹配其各自的证书、描述文件和导出配置。Ad Hoc 还涉及登记目标设备。签名材料及密码通过受保护的 GitHub Actions secrets 或发布环境导入临时钥匙串。
3. 在后续 Agent 的工作流中按签名方式归档，以下以自动签名配置为例。手动签名团队需额外指定签名证书、描述文件和方式。以 runner 的 `xcodebuild -help` 确认当前 SDK 的导出参数和签名选项。

```sh
cd ios
xcodegen generate
xcodebuild -project Vernier.xcodeproj -scheme Vernier -configuration Release \
  -destination 'generic/platform=iOS' -archivePath "$RUNNER_TEMP/Vernier.xcarchive" \
  DEVELOPMENT_TEAM="$APPLE_TEAM_ID" archive

xcodebuild -exportArchive \
  -archivePath "$RUNNER_TEMP/Vernier.xcarchive" \
  -exportOptionsPlist "$RUNNER_TEMP/ExportOptions.plist" \
  -exportPath "$RUNNER_TEMP/VernierExport"
```

由接手 Agent 根据选定的分发方式生成 `ExportOptions.plist`。自动签名需该 runner 拥有对应的授权和配置权限。发布前检查 IPA 中的 Bundle ID、版本、签名和描述文件，再上传 Actions artifact 或 TestFlight。模拟器构建产物不作为真机 IPA 分发。

## 分支导入

在原始仓库根目录执行，根据情况选择一个方式：

- 与交接时的基线一致时，`git fetch /绝对路径/Vernier-ios.bundle refs/heads/ios:refs/heads/ios`，然后 `git switch ios`。
- 默认分支已推进时，从最新的 `origin/main` 创建 `ios` 分支，执行 `git am /绝对路径/vernier-ios.patch` 并检查冲突。若远端已有同名分支，先读其提交记录再合并。
- `source/` 保留 iOS 源码树，便于人工接手。该目录内的 `ios/` 应位于 Android 项目的同级仓库根目录。

推送分支前确认授权。`main` 的 Android 工程及其工作流无需因 iOS 首轮编译而修改。
