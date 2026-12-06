<div align="center">

# Vernier

### 中文优先的原生天气应用 · Android + iOS 双端

机械拨盘 · 点阵天气图案 · 随时间变化的天空

<a href="https://github.com/zy839971925-zyy/Vernier/releases">最新稳定版 Release</a>
·
<a href="https://github.com/zy839971925-zyy/Vernier/releases/tag/v6.1.0">稳定版 v6.1.0（含 unsigned IPA）</a>
·
<a href="https://github.com/zy839971925-zyy/Vernier/releases/download/v6.0.7/Vernier-6.0.7-release.apk">v6.0.7 老证书签名 APK</a>
·
<a href="https://github.com/zy839971925-zyy/Vernier/tree/ios">iOS 分支（已冻结）</a>
·
<a href="https://github.com/zy839971925-zyy/Vernier/blob/main/CHANGELOG.md">更新记录</a>

</div>

> **当前状态（已发布）**：最新稳定版为 **v6.1.4**（Android 6.1.4 + iOS 1.3.1），正式签名 APK 与 IPA 见下方下载区。v6.1.1 / v6.1.2 / v6.1.3 的 Release 已撤回，不再提供下载；v6.1.4 恢复了液态玻璃胶囊导航（iOS 顶部居中 + 紧凑可展开，Android 浮动玻璃胶囊）；定位加了新鲜度与精度门控以减少旧缓存误标风险，AQI 修复为删除非法 `current` 参数以避免整单请求失败。定位场景尚未完成真机复现验证。

---

## 预览

<table>
<tr>
<td align="center" width="100%">
  <img src="docs/images/vernier-ipad-weather.jpg" width="1000" alt="Vernier iPad 横屏天气页 — 上海 21°，空气质量 167 AQI" />
  <br />
  <sub><b>iPad 横屏天气</b>：上海 · 21° · 空气质量 167 AQI · 顶部液态玻璃导航</sub>
</td>
</tr>
<tr>
<td align="center" width="100%">
  <img src="docs/images/vernier-ipad-radar.jpg" width="1000" alt="Vernier iPad 横屏雷达页 — 西北方向约 65km 处小雨回波，22:00 推演" />
  <br />
  <sub><b>iPad 横屏雷达</b>：西北方向约 65km 处小雨回波 · 22:00 推演</sub>
</td>
</tr>
<tr>
<td align="center" width="50%">
  <img src="docs/images/vernier-phone-weather.jpg" width="300" alt="Vernier 手机天气页 — 杭州 21°，此刻毛毛雨" />
  <br />
  <sub><b>Android 手机天气</b>：杭州 · 21° · 此刻毛毛雨</sub>
</td>
<td align="center" width="50%">
  <img src="docs/images/vernier-phone-radar.jpg" width="300" alt="Vernier 手机雷达页 — 杭州城区大雨，22:00 推演" />
  <br />
  <sub><b>Android 手机雷达</b>：杭州城区大雨 · 22:00 推演</sub>
</td>
</tr>
</table>

Vernier 把天气做成了一台可以拨动的仪表：转动拨盘或滑动时间轴，就能在已过去的时段和未来预报之间切换。天空配色会随时间段变化，天气图案用点阵呈现，不堆砌图标。

双端代码都在 `main`：Android 在根目录 `app/`，iOS（SwiftUI 原生移植）在 `ios/` 目录；`ios` 分支已冻结保留（停在 1.1.0），请勿再基于 `ios` 开发，后续双端均在 `main`。

### 双端能力差异（以当前 main 实际代码为准）

- **城市搜索**：Android 使用内置城市目录（含 30+ 别名）+ Open-Meteo 地理编码，另经 `NativeLocationProvider` 用 Nominatim 反查 + BigDataCloud 兜底补区县； iOS 仅走 Open-Meteo 单入口（`CitiesPage` 需至少两个字，单字搜不到，见 `ios/Sources/CitiesPage.swift:212`）。
- **地图/底图**：Android 与 iOS 雷达底图均用 Esri World Light / Dark Gray + OpenStreetMap 兜底（与 `RadarBasemapRepository` 一致），不使用高德地图；双端均无 POI 检索实现，请勿按高德 POI 预期使用。
- **雷达离线能力**：两端均缓存天气与雷达时间线（内存 + 磁盘缓存，断网先展示缓存），实况来自 RainViewer、推演来自 Open-Meteo 5×5 模型网格；Android 另在 `WeatherCacheStore` 持久化 bundle，离线降级更完整，iOS 以内存 `radarCache`（300s TTL）为主。
- **温度单位**：两端设置均可切摄氏/华氏（iOS 见 `VernierApp.swift` 温度单位 Picker 与 `WeatherPage.temperature`），此项已确认存在，双端行为一致。

---

## 下载与安装

> **v6.1.4 下载（已发布）**：
>
> - Android 正式签名 APK：[Vernier 6.1.4 release.apk](https://github.com/zy839971925-zyy/Vernier/releases/download/v6.1.4/vernier-6.1.4-release.apk)（新证书，安装前请先卸载旧版）
> - 校验文件：[SHA256SUMS](https://github.com/zy839971925-zyy/Vernier/releases/download/v6.1.4/SHA256SUMS)
> - iOS IPA：[Vernier 6.1.4 unsigned.ipa](https://github.com/zy839971925-zyy/Vernier/releases/download/v6.1.4/Vernier-6.1.4-unsigned.ipa)（未签名，需用 Apple 证书重签后真机安装）
>
> Release 页：[v6.1.4](https://github.com/zy839971925-zyy/Vernier/releases/tag/v6.1.4)

|  | Android | iOS |
| --- | --- | --- |
| **当前代码状态** | [v6.1.4](https://github.com/zy839971925-zyy/Vernier/releases/tag/v6.1.4) 已发布（发布 tag 对应提交 `e3a7456`，CI 双绿；其后 main 仅有文档提交） | 同上（`ios/`，1.3.1） |
| **已发布稳定版** | [v6.1.4 APK（正式签名）](https://github.com/zy839971925-zyy/Vernier/releases/download/v6.1.4/vernier-6.1.4-release.apk)（新证书，先卸载旧版）+ [v6.0.7 签名 APK](https://github.com/zy839971925-zyy/Vernier/releases/download/v6.0.7/Vernier-6.0.7-release.apk)（老证书，可直接安装） | [v6.1.4 IPA（unsigned）](https://github.com/zy839971925-zyy/Vernier/releases/download/v6.1.4/Vernier-6.1.4-unsigned.ipa)（不能直接真机安装，见下） |
| **系统要求** | Android 8.0（API 26）及以上 | iOS 17.0 及以上 |
| **包名 / Bundle ID** | `com.vernierweather.app` | `com.vernierweather.app` |
| **源码分支** | `main` | `main`（`ios/`） |
| **新版安装包（v6.1.4）** | [vernier-6.1.4-release.apk](https://github.com/zy839971925-zyy/Vernier/releases/download/v6.1.4/vernier-6.1.4-release.apk)（正式签名，新证书）；**必须先卸载旧版再装** | [Vernier-6.1.4-unsigned.ipa](https://github.com/zy839971925-zyy/Vernier/releases/download/v6.1.4/Vernier-6.1.4-unsigned.ipa)；仍为 **unsigned，需用 Apple 签名重签** |
| **签名状态** | 新正式证书 SHA-256 `21:5B:CB:41:3B:50:FF:EF:BE:D5:57:3A:FD:E6:1D:12:9C:0F:7A:47:AA:7A:59:D6:CE:CE:4B:63:1E:D8:3E:83`（v2/v3）；与 v6.0.7 老证书 `8458b0ea…` 不同，**不能覆盖安装，必须先卸载** | **unsigned IPA，不能直接真机安装**（无 `_CodeSignature`）；需自签后安装 |
| **Release 页** | [v6.1.4](https://github.com/zy839971925-zyy/Vernier/releases/tag/v6.1.4)（历史稳定版见上） | 同左 |

**Android**：下载新版正式签名 APK 后用 Android 文件管理器打开，按系统提示允许当前来源安装。**安装前请先卸载已装的 Vernier 旧版**（新证书与老证书不同，无法覆盖升级；卸载会清除本地缓存与设置）。安装后可手动搜索城市，也可使用系统定位。

> **Android 校验与升级**
>
> 同一 Release 内的 `SHA256SUMS` 可用于核对下载完整性（单 APK 时为一行）。
> 新版为**全新正式证书签名**（SHA-256 `21:5B:CB:41…:3E:83`，`apksigner` v2/v3 验签）。与 v6.0.7 老证书 `8458b0ea…` 不同，**必须先卸载旧版再安装**，不能覆盖升级。不要安装 CI 的 debug 或 unsigned 包验证正式版——unsigned/debug 不能直接安装，报“未知错误”为预期（未签名），不是包损坏。

**iOS**：历史 `Vernier-6.1.0-ios-1.2.0.ipa` 由 GitHub Actions 用 Xcode 26 构建，包内无 `_CodeSignature`，**不能直接装到真机**。要用真机，需先按下面「iOS 源码构建」补上 Apple 签名 secrets，再重跑 workflow 导出签名版 IPA；模拟器构建产物不能作为真机 IPA 分发。新版 IPA 待本轮构建后填入上方占位。

---

## 有什么好用

|  |  |
| --- | --- |
| **天气** | 当地实况、逐时与逐日预报、空气质量、降水和出行提示。拨盘与时间轴共享时间选择，往过去回看、往未来推演都是一次滑动。湿度可在天气详情中查看（无数据时显示占位，不再用伪默认值）。 |
| **雷达** | 降水时间带、拨盘与回放。实况来自 RainViewer，未来时段为基于预报生成的推演。默认锁定「此刻」，向右滑动看未来 6 小时，向左回看实况。iPad 横屏雷达圆盘已放大，视觉权重与右侧工具卡片平衡。 |
| **城市** | 查找城市或区县，保存常用地点，切换当前天气。网络异常时优先展示本地缓存和数据状态，不会白屏。位置名称可精确到附近路段（逆地理地名），气象本身仍为 Open-Meteo 网格插值（约 9–11 km），不宣称路级气象。 |
| **交互与设置** | 三页横滑切换、导航、主题与物理天空、动效与玻璃强度、触觉、声音和单位设置。拨盘转动时有分档触觉与短音反馈（尊重系统开关）。Android 另有桌面天气小组件； iOS 使用系统 Liquid Glass（iOS 26）/ 系统材质（iOS 17–25）。 |

iOS 细节见 [ios/README.md](https://github.com/zy839971925-zyy/Vernier/blob/main/ios/README.md)。

---

## 源码构建

### Android

需要 JDK 17、Android SDK Platform 35 和 Build Tools 35.0.0。

在 Android Studio 打开仓库根目录，或运行：

```sh
./gradlew :app:assembleDebug
./gradlew :app:testDebugUnitTest
./gradlew :app:assembleRelease
```

Windows 使用 `gradlew.bat`。首次构建需要联网获取 Gradle 和依赖。Debug APK 位于 `app/build/outputs/apk/debug/`，未签名 Release 位于 `app/build/outputs/apk/release/`。**正式分发只能使用签名后的 release APK**，不要分发 debug/unsigned。

CI：`.github/workflows/build-apk.yml`（`main` 分支）。流水线先做 unsigned 构建与单测；如配置了 `VERNIER_KEYSTORE_BASE64` 等签名 secrets（别名兼容 `KEYSTORE_FILE`，见 `docs/BUILD.md`），会额外走 `scripts/sign-release.sh` 产出签名 APK artifact，签署失败会明确报错。keystore 绝不进仓库（`.gitignore` 已排除 `*.jks/*.keystore`），CI 只在临时目录解码使用，用后删除。

### iOS

需要 macOS、**Xcode 26 或更新版本**、XcodeGen 2.42 或更新版本。源码在 `main`（`ios` 分支已冻结）的 `ios/` 目录，入口为 `ios/project.yml`，最低 iOS 17。

```sh
git switch main
cd ios
xcodegen generate
xcodebuild -list -project Vernier.xcodeproj
xcodebuild -project Vernier.xcodeproj -scheme Vernier \
  -configuration Debug -destination 'generic/platform=iOS Simulator' \
  CODE_SIGNING_ALLOWED=NO build
```

GitHub Actions：`.github/workflows/build-ios.yml`（`main` / `ios` 分支），runner 为 `macos-26`，会显式选中 Xcode 26、安装 XcodeGen、先做模拟器编译，再做真机目标构建。

签名导出：默认 Bundle ID 为 `com.vernierweather.app`，Apple Team 与分发方式由维护者决定。仓库需在 Settings → Secrets 中配置：

- `APPLE_TEAM_ID`
- `APPLE_CERTIFICATE_P12_BASE64`
- `APPLE_CERTIFICATE_PASSWORD`（缺失或错误时 workflow 会明确报错，不会静默跳过）
- `PROVISIONING_PROFILE_BASE64`
- `PROVISIONING_PROFILE_NAME`

补齐后重跑 workflow 会自动走归档与 `exportArchive` 导出签名 IPA；**未补齐时会明确打印缺失的 secrets 并只产出 unsigned IPA artifact，不能真机安装**。完整步骤见 [BUILD-IPA.md](https://github.com/zy839971925-zyy/Vernier/blob/main/ios/docs/BUILD-IPA.md)。

## 文档

| 文档 | 内容 |
| --- | --- |
| [技术架构](docs/ARCHITECTURE.md) | 应用状态、数据流、渲染、手势、小组件（Android） |
| [交互与视觉设计](docs/DESIGN.md) | 导航形态、切页和拨盘设计、图 2 仪表语言 |
| [构建、签名与发布](docs/BUILD.md) | 环境、构建、验签、签名 secrets、版本管理和 CI |
| [验收与排障](docs/QA.md) | 最小验收与常见问题 |
| [数据与隐私](docs/DATA-AND-PRIVACY.md) | 服务、定位、缓存与许可边界 |
| [iOS 说明](https://github.com/zy839971925-zyy/Vernier/blob/main/ios/README.md) | SwiftUI 移植说明、布局与能力 |
| [iOS 构建与签名](https://github.com/zy839971925-zyy/Vernier/blob/main/ios/docs/BUILD-IPA.md) | XcodeGen、归档、IPA 导出与 secrets |
| [iOS 工程说明](https://github.com/zy839971925-zyy/Vernier/blob/main/ios/docs/ENGINEERING.md) | 实现、数据和验收（iOS） |
| [第三方声明](THIRD_PARTY_NOTICES.md) | 依赖和素材归属 |
| [更新记录](CHANGELOG.md) | 当前版本改动（含未发布汇总） |

## 数据与授权

天气与空气质量由 [Open-Meteo](https://open-meteo.com/) 提供，实况雷达来自 [RainViewer](https://www.rainviewer.com/)；地图和地名来源见[数据与隐私](docs/DATA-AND-PRIVACY.md)。请以官方气象预警和应急信息为准。

项目采用 **MIT 协议**开源，版权所有 © 2026 折鸢，详见根目录 [LICENSE](LICENSE)。公共数据、依赖与素材各有自己的适用条款，见 [THIRD_PARTY_NOTICES.md](THIRD_PARTY_NOTICES.md)。

---

<div align="center">

仓库 · [GitHub: zy839971925-zyy/Vernier](https://github.com/zy839971925-zyy/Vernier) &nbsp;|&nbsp; Release 列表 · [releases](https://github.com/zy839971925-zyy/Vernier/releases) &nbsp;|&nbsp; 稳定版 v6.1.0 · [tag](https://github.com/zy839971925-zyy/Vernier/releases/tag/v6.1.0) &nbsp;|&nbsp; 老证书签名 APK · [v6.0.7](https://github.com/zy839971925-zyy/Vernier/releases/download/v6.0.7/Vernier-6.0.7-release.apk)

</div>
