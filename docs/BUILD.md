# 构建、签名与发布

本文是构建与签名说明的权威入口，版本数字以代码为准：Android 版本在 `app/build.gradle.kts`（`versionCode` / `versionName`），iOS 版本在 `ios/project.yml`（`MARKETING_VERSION` / `CURRENT_PROJECT_VERSION`）。README 只给下载入口与兼容性提醒，细节在这里。

## 构建环境

| | Android | iOS |
| --- | --- | --- |
| 工具链 | JDK 17/21、Android SDK Platform 35、Build Tools 35.0.0+、Gradle Wrapper 8.11.1、AGP 8.7.3、Kotlin 2.1.0 | macOS、Xcode 26+、XcodeGen 2.42+ |
| 依赖版本 | `gradle/libs.versions.toml`（Kotlin 2.1.0、Compose BOM 2025.02.00、OkHttp 4.12.0、Coroutines 1.10.1、Haze 1.6.10） | `ios/project.yml`（最低 iOS 17.0；`7.1.0` / `build 11`） |

本地设置 `ANDROID_HOME`，或在仓库根目录创建仅本机可用的 `local.properties` 填写 `sdk.dir`。Windows 用 `gradlew.bat`。首次构建需联网获取 Gradle 与依赖。

```sh
# Android：调试包、单测、未签名 Release
./gradlew :app:assembleDebug :app:testDebugUnitTest :app:assembleRelease

# iOS：生成工程并做模拟器编译
cd ios
xcodegen generate
xcodebuild -project Vernier.xcodeproj -scheme Vernier \
  -configuration Debug -destination 'generic/platform=iOS Simulator' \
  CODE_SIGNING_ALLOWED=NO build
```

可选静态门（不跑完整 Gradle/Xcode 时的低成本检查）：

```sh
python3 scripts/verify_project.py --stage preflight
```

## 产物分类（不要混用）

| 产物 | 能否安装 | 说明 |
| --- | --- | --- |
| Android debug APK | 不能作为正式分发 | 仅开发调试 |
| Android unsigned release APK | 不能 | CI 诊断用；装上去会报「未知错误」（未签名），不是包损坏 |
| Android 正式签名 APK | 能 | 正式分发唯一形态，用 `scripts/sign-release.sh` 签名 |
| iOS unsigned IPA | 不能 | 当前 GitHub 产物；真机安装前必须重签 |
| iOS 签名 IPA | 能（需匹配设备/分发） | 补齐 Apple secrets 后由 workflow 导出 |

## Android 签名

本地签名用 `scripts/sign-release.sh`，需要环境变量：

```sh
export ANDROID_HOME=/path/to/sdk
export VERNIER_KEYSTORE=/secure/path/release.keystore
export VERNIER_KEY_ALIAS=vernier
export VERNIER_STORE_PASS='...'
# export VERNIER_KEY_PASS='...'   # 缺省复用 VERNIER_STORE_PASS
./gradlew :app:assembleRelease
bash scripts/sign-release.sh
"$ANDROID_HOME/build-tools/35.0.0/apksigner" verify --verbose --print-certs \
  app/build/outputs/apk/release/app-release-signed.apk
```

- 规范变量是 `VERNIER_*` 四件套；`KEYSTORE_FILE` 在本地场景只是 `VERNIER_KEYSTORE` 的别名，映射后使用。
- **绝不提交** keystore、私钥、密码（`.gitignore` 已排除 `*.jks/*.keystore/*.p12`）；CI 只在临时目录解码，用后删除。
- 当前正式证书 SHA-256：`21:5B:CB:41:3B:50:FF:EF:BE:D5:57:3A:FD:E6:1D:12:9C:0F:7A:47:AA:7A:59:D6:CE:CE:4B:63:1E:D8:3E:83`（v2/v3）。与 v6.0.7 老证书 `8458b0ea…` 不同，**新版必须先卸载旧版**，不能覆盖升级。更换证书后同步更新工作流里的 `VERNIER_EXPECTED_CERT_SHA256` 与本文记录。

### CI（Android）

`.github/workflows/build-apk.yml`（`main` / `master`）：先跑 `assembleDebug`、`assembleRelease` 与 JVM 单测。若配置了 `VERNIER_KEYSTORE_BASE64`（兼容 `KEYSTORE_FILE_BASE64`）、`VERNIER_KEY_ALIAS`、`VERNIER_STORE_PASS`（`VERNIER_KEY_PASS` 可选），会运行签名脚本、断言证书指纹、上传 `vernier-signed-release-apk` artifact，并生成 `SHA256SUMS`。secrets 缺失时保持 unsigned 产物并打印警告，不失败。

## iOS 签名与导出

`.github/workflows/build-ios.yml`（`main` / `ios`）：`macos-26` runner，显式选 Xcode 26、安装 XcodeGen、先模拟器编译，再做真机目标构建。

签名需要以下 secrets（Settings → Secrets）：

- `APPLE_TEAM_ID`
- `APPLE_CERTIFICATE_P12_BASE64`
- `APPLE_CERTIFICATE_PASSWORD`（缺失或错误会明确报错，不会静默跳过）
- `PROVISIONING_PROFILE_BASE64`
- `PROVISIONING_PROFILE_NAME`

补齐后 workflow 走归档 + `exportArchive` 导出签名 IPA；未补齐时只产出 unsigned IPA artifact 并逐项打印缺失项。完整步骤与排查见 [iOS 构建与签名](../ios/docs/BUILD-IPA.md)。

## 产物验核

- **Android 签名 APK**：`apksigner verify --verbose --print-certs` 应通过，证书指纹与当前正式证书记录一致；再核对 `aapt dump badging` 中的包名、versionCode 与 versionName，并比对 `SHA256SUMS`。
- **Android 未签名包**：只能用于诊断，不能作为下载分发。正式版不要上传 debug 或 unsigned APK。
- **iOS 签名 IPA**：归档导出后确认证书、描述文件与宿主设备或分发方式一致；上一版 v7.0.0 的公开产物是 unsigned，不可直接安装。
- **发布资产**：只下载签名 APK、明确标注的 IPA 与 `SHA256SUMS`，并按实际文件名重算和复核各文件哈希。

## 常见构建失败处置

| 现象 | 首查 | 处置 |
| --- | --- | --- |
| Gradle 找不到 SDK | `ANDROID_HOME`、`local.properties` 的 `sdk.dir`、本机 SDK 版本 | 安装 Platform 35 / Build Tools 35.0.0 后重跑 `./gradlew :app:assembleDebug` |
| APK 安装显示「未知错误」 | 是否为签名 APK、包名和证书指纹 | 使用正式签名 APK；与 v6.0.7 交叉升级时先卸载旧版 |
| 签名脚本未运行或证书断言失败 | `VERNIER_*` 四件套、keystore 路径和 GitHub Secrets 名称 | 补齐 secrets 并核对 workflow 中的证书指纹；不要把 keystore 加入仓库 |
| XcodeGen 或真机构建失败 | macOS、Xcode 26+、XcodeGen 版本、`ios/project.yml` | 先运行 `xcodegen generate`，再跑模拟器编译；检查签名 secrets 是否完整 |

## 发版流程

1. 在 `main` 上改代码并通过 CI（Android / iOS 两条工作流都绿）。
2. 更新版本号（Android `app/build.gradle.kts` + iOS `ios/project.yml`）、CHANGELOG 与必要的文档。
3. 下载 CI 的签名 APK（或本地签名）与 unsigned IPA，核对 `SHA256SUMS` 与证书指纹（Android `apksigner verify --print-certs`）。
4. 打 tag 并创建 GitHub Release，只上传：正式签名 APK、unsigned IPA（并注明 unsigned）、`SHA256SUMS`（对应上传文件名重新生成）。不要上传 debug/unsigned APK。
5. 更新 README 的下载入口（只改到新 Release 链接）并推送。

已撤回版本（v6.1.1～v6.1.3）的 Release 与 tag 已删除，请勿恢复或重新发布；其代码仍在 `main` 历史中可查。

### 发版前检查清单

- 两条 Actions 均通过，或对应失败已如实记录；
- Android / iOS 版本号、CHANGELOG 和 Release 资产名称相互一致；
- 签名 APK 已验签，`SHA256SUMS` 与实际上传文件一致；
- README 只指向真实的新 Release，不保留旧版本链接；
- 未把 debug/unsigned APK、keystore、私钥、密码或临时产物加入仓库。
