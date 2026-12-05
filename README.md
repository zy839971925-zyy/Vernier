<div align="center">

# Vernier

### 中文优先的原生天气应用 · Android + iOS 双端

机械拨盘 · 点阵天气图案 · 随时间变化的天空

<a href="https://github.com/zy839971925-zyy/Vernier/releases/tag/v6.0.8">下载 v6.0.8</a>
·
<a href="https://github.com/zy839971925-zyy/Vernier/releases/download/v6.0.8/Vernier-6.0.8-debug.apk">直接下载 Android APK（Debug）</a>
·
<a href="https://github.com/zy839971925-zyy/Vernier/releases/download/v6.0.8/Vernier-6.0.8-ios-1.1.0.ipa">直接下载 IPA（unsigned）</a>
·
<a href="https://github.com/zy839971925-zyy/Vernier/tree/ios">iOS 分支</a>
·
<a href="https://github.com/zy839971925-zyy/Vernier/blob/main/CHANGELOG.md">更新记录</a>

</div>

---

## 预览

<table>
<tr>
<td align="center" width="50%">
  <img src="docs/images/vernier-home.jpg" width="300" alt="Vernier 主界面 — 上海静安区，此刻晴，点阵太阳拨盘" />
  <br />
  <sub><b>主界面</b>：上海静安区 · 此刻晴 · 机械拨盘 + 点阵天气图案 + 时间轴</sub>
</td>
<td align="center" width="50%">
  <img src="docs/images/vernier-radar.jpg" width="300" alt="Vernier 雷达页 — 降水回波与未来推演" />
  <br />
  <sub><b>雷达</b>：降水回波 + 未来 6 小时推演 · 滑动波形或旋转拨盘</sub>
</td>
</tr>
</table>

Vernier 把天气做成了一台可以拨动的仪表：转动拨盘或滑动时间轴，就能在已过去的时段和未来预报之间切换。天空配色会随时间段变化，天气图案用点阵呈现，不堆砌图标。

Android 版在 `main` 分支，iOS 版（SwiftUI 原生移植）由 [`ios` 分支](https://github.com/zy839971925-zyy/Vernier/tree/ios) 维护，源码在 `ios/` 目录。

---

## 下载与安装

|  | Android | iOS |
| --- | --- | --- |
| **当前版本** | 6.0.8（`6.0.8-Vernier`，`versionCode 19`） | 1.1.0（build 2，`ios` 分支） |
| **系统要求** | Android 8.0（API 26）及以上 | iOS 17.0 及以上 |
| **包名 / Bundle ID** | `com.vernierweather.app` | `com.vernierweather.app` |
| **源码分支** | `main` | `ios` |
| **安装包** | 本 Release：[Vernier-6.0.8-debug.apk](https://github.com/zy839971925-zyy/Vernier/releases/download/v6.0.8/Vernier-6.0.8-debug.apk)（可装） / [Vernier-6.0.8-release-unsigned.apk](https://github.com/zy839971925-zyy/Vernier/releases/download/v6.0.8/Vernier-6.0.8-release-unsigned.apk)（未签名，需补原证书重签）；上版 [v6.0.7 签名 APK](https://github.com/zy839971925-zyy/Vernier/releases/download/v6.0.7/Vernier-6.0.7-release.apk) | [Vernier-6.0.8-ios-1.1.0.ipa](https://github.com/zy839971925-zyy/Vernier/releases/download/v6.0.8/Vernier-6.0.8-ios-1.1.0.ipa) |
| **签名状态** | Debug 包已签名可装；release 包 **unsigned，需用 v6.0.7 同一发布证书（8458b0ea…）重签后才能覆盖安装** | **unsigned，不能直接真机安装** |
| **Release 页** | [v6.0.8](https://github.com/zy839971925-zyy/Vernier/releases/tag/v6.0.8) | [v6.0.8](https://github.com/zy839971925-zyy/Vernier/releases/tag/v6.0.8)，见 iOS 一节 |

**Android**：下载后用 Android 文件管理器打开 APK，按系统提示允许当前来源安装。安装后可手动搜索城市，也可使用系统定位。

> **Android 校验与升级**
>
> 同一 Release 内的 `SHA256SUMS` 可用于核对下载完整性（两个 APK 与 IPA 共三行）。
> 本次 release 包尚未用原发布证书签名，v6.0.7 可覆盖安装的已签名包仍在 [v6.0.7 Release](https://github.com/zy839971925-zyy/Vernier/releases/tag/v6.0.7)；补齐原 keystore（`scripts/sign-release.sh`）并以指纹 8458b0ea… 核验后，本页 release 包才能覆盖安装。

**iOS**：`Vernier-6.0.8-ios-1.1.0.ipa` 由 GitHub Actions（run 47508187730）在 `ios` 分支用 Xcode 26.4.1 构建，包内无 `_CodeSignature`。要装到真机，需要先按下面「iOS 源码构建」补上 Apple 签名 secrets，再重跑 workflow 导出签名版 IPA；模拟器构建产物不能作为真机 IPA 分发。

---

## 有什么好用

|  |  |
| --- | --- |
| **天气** | 当地实况、逐时与逐日预报、空气质量、降水和出行提示。拨盘与时间轴共享时间选择，往过去回看、往未来推演都是一次滑动。 |
| **雷达** | 降水时间带、拨盘与回放。实况来自 RainViewer，未来时段为基于预报生成的推演。默认锁定「此刻」，向右滑动看未来 6 小时，向左回看实况。 |
| **城市** | 查找城市或区县，保存常用地点，切换当前天气。网络异常时优先展示本地缓存和数据状态，不会白屏。 |
| **交互与设置** | 三页横滑切换、可展开的玻璃导航、主题与物理天空、动效与玻璃强度、触觉、声音和单位设置。Android 另有桌面天气小组件； iOS 使用系统 Liquid Glass（iOS 26）/ 系统材质（iOS 17–25）。 |

iOS 细节见 [ios/README.md](https://github.com/zy839971925-zyy/Vernier/blob/ios/ios/README.md)。

---

## 源码构建

### Android

需要 JDK 17、Android SDK Platform 35 和 Build Tools 35.0.0。

在 Android Studio 打开仓库根目录，或运行：

```sh
./gradlew :app:assembleDebug
```

Windows 使用 `gradlew.bat`。首次构建需要联网获取 Gradle 和依赖。Debug APK 位于 `app/build/outputs/apk/debug/`。

CI：`.github/workflows/build-apk.yml`（`main` 分支）。

### iOS

需要 macOS、**Xcode 26 或更新版本**、XcodeGen 2.42 或更新版本。源码在 `ios` 分支的 `ios/` 目录，入口为 `ios/project.yml`，最低 iOS 17。

```sh
git switch ios
cd ios
xcodegen generate
xcodebuild -list -project Vernier.xcodeproj
xcodebuild -project Vernier.xcodeproj -scheme Vernier \
  -configuration Debug -destination 'generic/platform=iOS Simulator' \
  CODE_SIGNING_ALLOWED=NO build
```

GitHub Actions：`.github/workflows/build-ios.yml`（`ios` 分支），runner 为 `macos-26`，会显式选中 Xcode 26、安装 XcodeGen、先做模拟器编译，再做真机目标构建。

签名导出：默认 Bundle ID 为 `com.vernierweather.app`，Apple Team 与分发方式由维护者决定。仓库需在 Settings → Secrets 中配置：

- `APPLE_TEAM_ID`
- `APPLE_CERTIFICATE_P12_BASE64`
- `APPLE_CERTIFICATE_PASSWORD`
- `PROVISIONING_PROFILE_BASE64`
- `PROVISIONING_PROFILE_NAME`

补齐后重跑 workflow 会自动走归档与 `exportArchive` 导出签名 IPA；未补齐时只产出 unsigned IPA artifact，不能真机安装。完整步骤见 [BUILD-IPA.md](https://github.com/zy839971925-zyy/Vernier/blob/ios/ios/docs/BUILD-IPA.md)。

## 文档

| 文档 | 内容 |
| --- | --- |
| [技术架构](docs/ARCHITECTURE.md) | 应用状态、数据流、渲染、手势、小组件（Android） |
| [交互与视觉设计](docs/DESIGN.md) | 导航形态、切页和拨盘设计（Android） |
| [构建、签名与发布](docs/BUILD.md) | 环境、构建、验签、版本管理和 CI（Android） |
| [验收与排障](docs/QA.md) | 最小验收与常见问题（Android） |
| [数据与隐私](docs/DATA-AND-PRIVACY.md) | 服务、定位、缓存与许可边界 |
| [iOS 说明](https://github.com/zy839971925-zyy/Vernier/blob/ios/ios/README.md) | SwiftUI 移植说明、布局与能力 |
| [iOS 构建与签名](https://github.com/zy839971925-zyy/Vernier/blob/ios/ios/docs/BUILD-IPA.md) | XcodeGen、归档、IPA 导出与 secrets |
| [iOS 工程说明](https://github.com/zy839971925-zyy/Vernier/blob/ios/ios/docs/ENGINEERING.md) | 实现、数据和验收（iOS） |
| [第三方声明](THIRD_PARTY_NOTICES.md) | 依赖和素材归属 |
| [更新记录](CHANGELOG.md) | 当前版本改动 |

## 数据与授权

天气与空气质量由 [Open-Meteo](https://open-meteo.com/) 提供，实况雷达来自 [RainViewer](https://www.rainviewer.com/)；地图和地名来源见[数据与隐私](docs/DATA-AND-PRIVACY.md)。请以官方气象预警和应急信息为准。

项目采用 **MIT 协议**开源，版权所有 © 2026 折鸢，详见根目录 [LICENSE](LICENSE)。公共数据、依赖与素材各有自己的适用条款，见 [THIRD_PARTY_NOTICES.md](THIRD_PARTY_NOTICES.md)。

---

<div align="center">

仓库 · [GitHub: zy839971925-zyy/Vernier](https://github.com/zy839971925-zyy/Vernier) &nbsp;|&nbsp; Release · [v6.0.8](https://github.com/zy839971925-zyy/Vernier/releases/tag/v6.0.8) &nbsp;|&nbsp; Android APK（Debug） · [直接下载](https://github.com/zy839971925-zyy/Vernier/releases/download/v6.0.8/Vernier-6.0.8-debug.apk) &nbsp;|&nbsp; IPA（unsigned） · [直接下载](https://github.com/zy839971925-zyy/Vernier/releases/download/v6.0.8/Vernier-6.0.8-ios-1.1.0.ipa) &nbsp;|&nbsp; 上版签名 APK · [v6.0.7](https://github.com/zy839971925-zyy/Vernier/releases/download/v6.0.7/Vernier-6.0.7-release.apk)

</div>
