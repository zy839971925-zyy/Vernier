# 构建、签名与发布

## 构建环境

JDK 17、Android SDK Platform 35、Build Tools 35.0.0、Gradle Wrapper 8.11.1、AGP 8.7.3、Kotlin 2.1.0。依赖版本集中在 `gradle/libs.versions.toml`。

本地设置 `ANDROID_HOME`，或在仓库根目录创建仅在本机使用的 `local.properties`，填写 `sdk.dir`。Windows 用 `gradlew.bat`。首次构建需访问 Gradle、Google Maven 和 Maven Central。

```sh
./gradlew :app:assembleDebug
./gradlew :app:testDebugUnitTest
./gradlew :app:assembleRelease
```

三个命令分别生成调试包、运行现有 JVM 单测、生成未签名 Release。发布 CI 的基本版本走 Debug/Release 构建和已有单测，并上传调试与未签名产物以便诊断；**正式分发只能使用签名后的 release APK**。维护者在配置签名 secrets 后，CI 会额外产出 `vernier-signed-release-apk` artifact（见下「CI 签名」）。

## 检查 6.0.7 安装包

在交接包内进入 `release/`（从 GitHub 下载则进入下载目录），执行：

```sh
sha256sum -c SHA256SUMS
"$ANDROID_HOME/build-tools/35.0.0/apksigner" verify --verbose --print-certs Vernier-6.0.7-release.apk
```

| 字段 | 值 |
| --- | --- |
| 正式包名 | `com.vernierweather.app` |
| versionCode / versionName | `18` / `6.0.7-Vernier` |
| APK SHA-256 | `4684af37f8c8049b15363614dd9f32d2137d334d4df2c829d92f28e0c0114d39` |
| 签名证书 SHA-256 | `8458b0ea7662b276fc5a19cad751cc7db47b28508a31dfbdfcafe4c6d290f51e` |
| 已验证签名方案 | v2、v3 |

应将现成 APK 原样上传到 `v6.0.7` 的 GitHub Release。后续版本增加 `versionCode`，更新版本名、更新日志和 Release 资产的校验值。

> **新正式证书（待发版）**：SHA-256 `21:5B:CB:41:3B:50:FF:EF:BE:D5:57:3A:FD:E6:1D:12:9C:0F:7A:47:AA:7A:59:D6:CE:CE:4B:63:1E:D8:3E:83`。与 6.0.7 老证书不同，**必须先卸载旧版再安装，不能覆盖升级**；卸载会清除本地缓存与设置。v6.1.1 / v6.1.2 的 Release 已撤回，文档中的历史版本号仅作底稿，不提供下载。

## 后续版本签名（本地）

`scripts/sign-release.sh` 读取 `VERNIER_KEYSTORE`、`VERNIER_KEY_ALIAS`、`VERNIER_STORE_PASS`，可选 `VERNIER_KEY_PASS`。维护者在安全环境设置，然后运行脚本。发布签名密钥由原签名持有方保管。自行换签的版本无法覆盖原签名安装包；此前使用过的应用数据在卸载后可能丢失。

```sh
export ANDROID_HOME=/path/to/sdk
export VERNIER_KEYSTORE=/secure/path/release.keystore
export VERNIER_KEY_ALIAS=vernier
export VERNIER_STORE_PASS='...'
# export VERNIER_KEY_PASS='...'  # 未设时复用 VERNIER_STORE_PASS
./gradlew :app:assembleRelease
bash scripts/sign-release.sh
"$ANDROID_HOME/build-tools/35.0.0/apksigner" verify --verbose --print-certs app/build/outputs/apk/release/app-release-signed.apk
```

`KEYSTORE_FILE` 在本地场景下只是 `VERNIER_KEYSTORE` 的别名（维护者若习惯 `KEYSTORE_FILE=/path/file.jks`，在 CI/脚本前映射为 `VERNIER_KEYSTORE` 即可）；仓库内规范变量仍是 `VERNIER_*` 四件套，**绝不提交 keystore/private key**（`.gitignore` 已排除 `*.jks/*.keystore/*.p12`）。

## CI 签名（Android）

`.github/workflows/build-apk.yml` 在 unsigned 构建与单测之后有一步「Sign release APK when keystore secrets are present」（`id: sign`）：

- 需要配置以下 secrets（任选 canonical 或兼容命名）：
  - keystore 内容：`VERNIER_KEYSTORE_BASE64`（`.jks/.keystore` 的 base64，canonical）或兼容 `KEYSTORE_FILE_BASE64`；
  - `VERNIER_KEY_ALIAS`、`VERNIER_STORE_PASS`（必需）；`VERNIER_KEY_PASS` 可选（缺省复用 `VERNIER_STORE_PASS`）。
- 三者齐全时：把 keystore 解码到 `$RUNNER_TEMP/vernier-release.jks`，导出 `VERNIER_KEYSTORE/VERNIER_KEY_ALIAS/VERNIER_STORE_PASS/VERNIER_KEY_PASS` 后运行 `scripts/sign-release.sh`，再用 `apksigner verify --verbose --print-certs` 校验，成功后上传 `vernier-signed-release-apk` 并 `rm -f` 删除临时 keystore。
- 任一缺失时：明确打印警告（说明需要哪三个 secrets）并保持 unsigned 产物，**不失败**，保证无 secrets 时旧 CI 仍绿；这一步从不 commit、从不打印 keystore 内容。
- 分发前仍需维护者复核 `SHA256SUMS` 并确认证书为新正式证书 `21:5B…:3E:83`，且提醒用户先卸载旧版。

## CI 签名（iOS）

`.github/workflows/build-ios.yml` 需要五项 secrets（`APPLE_TEAM_ID`、`APPLE_CERTIFICATE_P12_BASE64`、`APPLE_CERTIFICATE_PASSWORD`、`PROVISIONING_PROFILE_BASE64`、`PROVISIONING_PROFILE_NAME`）。密码预检失败（证书材料存在但密码为空）会直接报错，不再静默回退；unsigned 分支会逐项打印缺失的 secrets，并注明 unsigned IPA 不能真机安装。详见 `ios/docs/BUILD-IPA.md` 与根 README 的 iOS 小节。
