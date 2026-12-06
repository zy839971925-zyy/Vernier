# iOS 构建与签名

当前双端主线为 `zy839971925-zyy/Vernier` 的 `main` 分支，其 `ios/` 目录（iOS 1.3.1，build 7）。构建请在 `main` 上运行；`ios` 历史分支仅作保留，不作为开发入口。

## 生成工程与首轮编译

准备 macOS、**Xcode 26+**、XcodeGen 2.42+。GitHub Actions 使用 `macos-26` runner，显式选 Xcode 26 并打印 SDK（见 `.github/workflows/build-ios.yml`）。

```sh
cd ios
xcodegen generate
xcodebuild -list -project Vernier.xcodeproj
xcodebuild -project Vernier.xcodeproj -scheme Vernier \
  -configuration Debug -destination 'generic/platform=iOS Simulator' \
  CODE_SIGNING_ALLOWED=NO build
```

应用支持 iOS 17+；用 iOS 26 SDK 编译以识别 `GlassEffectContainer` / `glassEffect`，运行时用 `#available` 选择材质。生成的 `.xcodeproj` 与 Info.plist 由 `project.yml` 管理。

## 产物分类

| 产物 | 能否装真机 | 说明 |
| --- | --- | --- |
| 模拟器构建 | 否 | 只用于开发检查 |
| unsigned IPA（当前 GitHub 产物） | 否 | 无 `_CodeSignature`；装真机前必须重签 |
| 签名 IPA | 能（匹配证书/描述文件/设备） | 补齐 secrets 后由 workflow 导出 |

## 签名、归档与 IPA（手动/CI 通用）

1. 核对 Apple Team 与 Bundle ID。源码默认 `com.vernierweather.app`；若 Apple Developer 账户需要其他 ID，在 `project.yml` 与描述文件同步修改。
2. 确认分发方式（TestFlight/App Store、Ad Hoc、开发安装），其证书、描述文件与导出配置各不相同；Ad Hoc 还需登记目标设备。
3. 签名材料与密码只通过受保护的 GitHub Actions secrets 或发布环境导入临时钥匙串，绝不进仓库。常用 secrets 见根 [构建文档](../../docs/BUILD.md) 的 CI（iOS）一节。
4. 归档与导出（CI 以此为准，手动执行时按当前 SDK 的 `xcodebuild` 参数与所选分发方式生成 `ExportOptions.plist`）：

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

发布前检查 IPA 的 Bundle ID、版本、签名与描述文件，再上传 Actions artifact 或 TestFlight。模拟器构建产物不得作为真机 IPA 分发。

## Secrets 缺失时的行为

未补齐 Apple secrets 时，workflow 会逐项打印缺失项并只产出 **unsigned IPA**（artifact 名含 `unsigned`），并明确标注不能真机安装。证书 material 存在但密码为空会直接报错，不会回退为 unsigned。

## 历史说明

早期交接包的分支导入与补丁流程已归档，不再是当前入口。`ios` 分支停在 1.1.0，仅作历史保留。
