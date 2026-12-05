# 构建、签名与发布

## 构建环境

JDK 17、Android SDK Platform 35、Build Tools 35.0.0、Gradle Wrapper 8.11.1、AGP 8.7.3、Kotlin 2.1.0。依赖版本集中在 `gradle/libs.versions.toml`。

本地设置 `ANDROID_HOME`，或在仓库根目录创建仅在本机使用的 `local.properties`，填写 `sdk.dir`。Windows 用 `gradlew.bat`。首次构建需访问 Gradle、Google Maven 和 Maven Central。

```sh
./gradlew :app:assembleDebug
./gradlew :app:testDebugUnitTest
./gradlew :app:assembleRelease
```

三个命令分别生成调试包、运行现有 JVM 单测、生成未签名 Release。发布 CI 的基本版本走 Debug 构建和已有单测，并上传调试构建产物；正式发布由维护者提供已签名资产。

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

## 后续版本签名

`scripts/sign-release.sh` 读取 `VERNIER_KEYSTORE`、`VERNIER_KEY_ALIAS`、`VERNIER_STORE_PASS`，可选 `VERNIER_KEY_PASS`。维护者在安全环境设置，然后运行脚本。发布签名密钥由原签名持有方保管。自行换签的版本无法覆盖原签名安装包；此前使用过的应用数据在卸载后可能丢失。
