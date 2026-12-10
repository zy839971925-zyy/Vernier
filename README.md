<div align="center">

# Vernier

### 中文优先的原生天气应用 · Android + iOS 双端

机械拨盘 · 点阵天气图案 · 随时间变化的天空

<a href="https://github.com/zy839971925-zyy/Vernier/releases">最新稳定版 Release</a>
·
<a href="https://github.com/zy839971925-zyy/Vernier/releases/tag/v6.2.1">v6.2.1 发布说明</a>
·
<a href="CHANGELOG.md">更新记录</a>

</div>

> **当前工程基线（Vernier 7.0）**：Android `7.0.0-Vernier`（`versionCode 27`）+ iOS `7.0.0`（`build 10`）。本阶段交付完整源码与 Git 仓库包，尚未生成正式安装包，云端构建与签名验收入口见 [START_HERE.md](START_HERE.md)、[HANDOFF.md](HANDOFF.md) 与 [docs/BUILD.md](docs/BUILD.md)。默认内置免费 Open-Meteo 数据源，并可在设置中按个人凭据（BYOK）接入和风天气。

---

## 预览

<table width="100%">
<tr>
<td align="center" width="100%">
  <img src="docs/images/vernier-ipad-weather.jpg" width="900" height="620" alt="Vernier iPad 横屏天气页 — 上海 21°，空气质量 167 AQI" />
  <br />
  <sub><b>iPad 横屏天气</b>：上海 · 21° · 空气质量 167 AQI · 顶部液态玻璃导航</sub>
</td>
</tr>
<tr>
<td align="center" width="100%">
  <img src="docs/images/vernier-ipad-radar.jpg" width="900" height="620" alt="Vernier iPad 横屏雷达页 — 西北方向约 65km 处小雨回波，22:00 推演" />
  <br />
  <sub><b>iPad 横屏雷达</b>：西北方向约 65km 处小雨回波 · 22:00 推演</sub>
</td>
</tr>
<tr>
<td align="center" valign="top" width="50%">
  <img src="docs/images/vernier-phone-weather.jpg" width="300" height="649" alt="Vernier 手机天气页 — 杭州 21°，此刻毛毛雨" />
  <br />
  <sub><b>Android 手机天气</b>：杭州 · 21° · 此刻毛毛雨</sub>
</td>
<td align="center" valign="top" width="50%">
  <img src="docs/images/vernier-phone-radar.jpg" width="300" height="649" alt="Vernier 手机雷达页 — 杭州城区大雨，22:00 推演" />
  <br />
  <sub><b>Android 手机雷达</b>：杭州城区大雨 · 22:00 推演</sub>
</td>
</tr>
</table>

Vernier 把天气做成一台可以拨动的仪表：转动拨盘或滑动时间轴，就能在已过去时段、当前时刻和未来预报之间切换。天空颜色随时间与天气变化，天气图案用点阵呈现，不堆图标。

使用时先选择城市或开启定位，首页的拨盘与时间带围绕当前选中时段联动；雷达页可切换 RainViewer 实况与 Open-Meteo 未来 6 小时推演，城市页可保存常用地点。数据来自 Open-Meteo、RainViewer 和地图瓦片服务；离线时优先显示本地缓存，不会因为没有新数据而把界面清空。

---

## 下载与安装

**v7.0.0（当前稳定版）**

- Android 正式签名 APK：[vernier-7.0.0-release.apk](https://github.com/zy839971925-zyy/Vernier/releases/download/v7.0.0/vernier-7.0.0-release.apk)（当前正式证书，与 v6.2.1、v6.2.0、v6.1.4 相同，可覆盖升级 v6.2.1 / v6.2.0 / v6.1.4；从 v6.0.7 老证书升级需先卸载旧版，卸载会清除本地缓存与设置）。
- 校验文件：[SHA256SUMS](https://github.com/zy839971925-zyy/Vernier/releases/download/v7.0.0/SHA256SUMS)
- iOS IPA：[Vernier-7.0.0-unsigned.ipa](https://github.com/zy839971925-zyy/Vernier/releases/download/v7.0.0/Vernier-7.0.0-unsigned.ipa)（unsigned，不能直接装真机；需用 Apple 证书重签后安装）

**上一版**：[v6.2.1](https://github.com/zy839971925-zyy/Vernier/releases/tag/v6.2.1)（Android 6.2.1 + iOS 1.4.1）。

**历史签名包**：[v6.0.7 签名 APK](https://github.com/zy839971925-zyy/Vernier/releases/download/v6.0.7/Vernier-6.0.7-release.apk)（老证书，可直接安装；不是当前版本）。

**系统要求**：Android 8.0（API 26）及以上； iOS 17.0 及以上。双端包名 / Bundle ID 均为 `com.vernierweather.app`。

#### 安装前核对

- Android 安装包应为当前 Release 的 `vernier-*.apk`，并在对应 Release 的 `SHA256SUMS` 中有同名条目；从其他来源下载的同名包请先核哈希。
- 若从 v6.0.7 升级到 v7.0.0，必须先卸载旧版，因为 v6.0.7 用老证书、v7.0.0 用当前正式证书；卸载会清除本地缓存、收藏和设置。
- iOS 下载到的 `*-unsigned.ipa` 不能直接装真机，需要按 [iOS 构建与签名](ios/docs/BUILD-IPA.md) 用 Apple 证书重签；不要把 `unsigned` 当作已签名。

> CI 产物（debug、unsigned release、unsigned IPA）不能直接安装——Android 表现为系统「未知错误」，这是未签名的预期行为，不是包损坏。正式分发只用签名 APK。

### 签名兼容性

- v7.0.0 与 v6.2.1、v6.2.0、v6.1.4 使用同一当前正式证书（SHA-256 `21:5B:CB:41:3B:50:FF:EF:BE:D5:57:3A:FD:E6:1D:12:9C:0F:7A:47:AA:7A:59:D6:CE:CE:4B:63:1E:D8:3E:83`，`apksigner` v2/v3），可从 v6.2.0 / v6.1.4 覆盖升级；从 v6.0.7 老证书升级因签名不同，**必须先卸载旧版再装**。细节见 [构建、签名与发布](docs/BUILD.md)。
- iOS 当前没有签名依赖，GitHub 产物为 unsigned IPA；补齐 Apple secrets 后重跑 workflow 才会导出签名 IPA，见 [iOS 构建与签名](ios/docs/BUILD-IPA.md)。

---

## 它能做什么

|  |  |
| --- | --- |
| **天气** | 当地实况、逐时与逐日预报、空气质量、湿度、海平面气压、降水与出行提示。拨盘与时间轴共享同一时间选择；往过去回看、往未来推演是一次滑动。湿度无数据时显示占位，不用伪默认值。 |
| **雷达** | 实况回波（RainViewer）与未来 6 小时模型推演（Open-Meteo 网格），可回放、拨盘与滑杆看未来。iPad 横屏圆盘已放大，与右侧工具区平衡；页面切换为三页（天气 / 雷达 / 城市）。 |
| **城市** | 搜索、保存常用地点、切换当前天气。Android 另有内置城市目录与 Nominatim/BigDataCloud 反查地名； iOS 走 Open-Meteo 地理编码 + CoreLocation 反查。地名仅在定位新鲜（≤90 秒）且精度 ≤200 米时显示到路段；气象仍是 Open-Meteo 网格插值，不宣称路级气象。 |
| **交互与设置** | 液态玻璃胶囊导航（iOS 顶部居中 + 紧凑可展开；Android 浮动玻璃胶囊），主题与物理天空、动效与玻璃强度、触觉与声音、温度/风单位。拨盘转动有分档触觉与短音，反馈尊重系统开关。Android 另有桌面天气小组件。 |

双端能力差异见 [双端能力对照](docs/PARITY.md)。

### 从拨盘到雷达

- **拨盘与时间轴**：拖动拨盘、点按 24 小时逐时中的任意时刻，或拖动底部时间带，读数与时间会落在同一选择上；跨刻度时有分档触觉和短音反馈，系统关闭触觉或静音后会同步减弱。
- **雷达**：页面内可切换“此刻 / 推演”，实况和未来 6 小时模型推演分别标注；推演是预报网格的计算结果，不是气象台实况。iPad 横屏把圆盘和右侧工具区按可用高度平衡放大。
- **城市与定位**：可以搜索、保存和切换城市，也可以在授权后使用当前位置。区县或路名只有在定位足够新鲜且精度合格时才显示；地名精度可以到路段，但气象数值仍是 Open-Meteo 网格插值，不宣称路级气象。
- **设置**：可调整明暗主题、玻璃强度、环境动效、触觉与声音、温度和风速单位。更完整的行为说明见 [交互与视觉设计](docs/DESIGN.md)，数据与权限细节见 [数据与隐私](docs/DATA-AND-PRIVACY.md)。

---

## 双端技术架构速览

|  | Android | iOS |
| --- | --- | --- |
| 工程与 UI | Kotlin + Jetpack Compose / Material 3，单 Activity（`app/`） | Swift + SwiftUI，XcodeGen 工程（`ios/`） |
| 状态与异步 | `WeatherViewModel` + `StateFlow`，Coroutines | `@MainActor @Observable WeatherStore`，Swift Concurrency |
| 网络与缓存 | OkHttp + kotlinx.serialization；缓存优先、后台刷新 | URLSession `async/await`；内存/系统缓存 + `URLCache` |
| 系统能力 | FUSED/GPS/NETWORK 定位、Geocoder、桌面 Glance 小组件 | CoreLocation + `CLGeocoder`、Metal 天光、Liquid Glass |

两端是独立原生实现，不共享业务代码；共享的是数据接口约定、仪表设计语言和点阵资产。完整状态与数据流见 [技术架构](docs/ARCHITECTURE.md)，跨端差异见 [双端能力对照](docs/PARITY.md)。

---

## 源码构建（最小路径）

### Android

需要 JDK 17、Android SDK Platform 35、Build Tools 35.0.0。

```sh
./gradlew :app:assembleDebug
./gradlew :app:testDebugUnitTest
./gradlew :app:assembleRelease
```

Windows 用 `gradlew.bat`。正式分发只用签名后的 release APK（`scripts/sign-release.sh`，证书与 secrets 见 [构建文档](docs/BUILD.md)）。

### iOS

需要 macOS、**Xcode 26+**、XcodeGen 2.42+。源码在 `main` 分支的 `ios/` 目录。

```sh
cd ios
xcodegen generate
xcodebuild -project Vernier.xcodeproj -scheme Vernier \
  -configuration Debug -destination 'generic/platform=iOS Simulator' \
  CODE_SIGNING_ALLOWED=NO build
```

签名导出、三方依赖与 CI 细节见 [iOS 构建与签名](ios/docs/BUILD-IPA.md)。

---

## 常见问题

- **Android 安装时报「未知错误」**：先确认安装的是正式签名 APK，而不是 debug 或 unsigned release。未签名包不能直接安装；若已使用签名包仍失败，核对 `SHA256SUMS`、证书指纹和最低系统版本（API 26），或先卸载旧版后重试。
- **空气质量显示为空**：Open-Meteo 不支持部分气体参数，单个非法字段会让整次请求失败；当前版本只请求合法的 `us_aqi,european_aqi,pm2_5,pm10`。断网或服务无数据时以占位表示，不用伪造 AQI。
- **定位区名不准或忽然显示坐标**：旧缓存或低精度定位不会再直接反查区/路名；位置不确定时应先打开系统定位并等待刷新，或手动选城。
- **iOS IPA 装不上**：当前 Release 的 IPA 是 unsigned，需要用 Apple 证书重签。没有 Apple secrets 时，CI 仍可产出工程验证包，但不能导出可真机安装的签名 IPA。
- **为什么天气不是路级精度**：定位可以精确到街道、路段，但 Open-Meteo 的气象数据是网格插值结果；文档和界面因此只宣传网格精度，不宣传路级气象。

---

## 文档

| 文档 | 内容 |
| --- | --- |
| [技术架构](docs/ARCHITECTURE.md) | 双端总体架构、状态与数据流、定位/雷达链路、渲染与手势 |
| [双端能力对照](docs/PARITY.md) | 已实现 / 部分实现 / 未验证能力的跨端清单 |
| [构建、签名与发布](docs/BUILD.md) | 环境、构建、签名、CI、版本与发版流程 |
| [交互与视觉设计](docs/DESIGN.md) | 仪表语言、导航、拨盘、动效与自适应布局 |
| [数据与隐私](docs/DATA-AND-PRIVACY.md) | 服务、权限、缓存、定位精度与署名条件 |
| [验收与排障](docs/QA.md) | 最小验收矩阵与常见问题 |
| [iOS 说明](ios/README.md) | iOS 端当前能力与工程入口 |
| [贡献指南](CONTRIBUTING.md) | 贡献流程、代码结构、验证与发版边界 |
| [更新记录](CHANGELOG.md) | 各版本改动、撤回记录与验签记录（已撤回版本已标注） |
| [第三方声明](THIRD_PARTY_NOTICES.md) | 依赖与素材归属 |

新贡献者先读 [技术架构](docs/ARCHITECTURE.md) 和 [构建文档](docs/BUILD.md)；后续 AI Agent 请先读 [AGENTS.md](AGENTS.md)。

---

## 数据与授权

天气与空气质量由 [Open-Meteo](https://open-meteo.com/) 提供，实况雷达来自 [RainViewer](https://www.rainviewer.com/)，地图底图来自 Esri / OpenStreetMap。气象预警请以官方应急信息为准。

项目采用 **MIT 协议**开源，版权所有 © 2026 折鸢，见根目录 [LICENSE](LICENSE)。公共数据、点阵字体与图标素材各有适用条款，见 [第三方声明](THIRD_PARTY_NOTICES.md)。

---

<div align="center">

仓库 · [GitHub: zy839971925-zyy/Vernier](https://github.com/zy839971925-zyy/Vernier) &nbsp;|&nbsp; Release 列表 · [releases](https://github.com/zy839971925-zyy/Vernier/releases) &nbsp;|&nbsp; 当前稳定版 · [v6.2.1](https://github.com/zy839971925-zyy/Vernier/releases/tag/v6.2.1)

</div>
