<div align="center">

# Vernier

### 中文优先的原生天气应用 · Android + iOS 双端

机械拨盘 · 点阵天气图案 · 随时间变化的天空

<a href="https://github.com/zy839971925-zyy/Vernier/releases">最新稳定版 Release</a>
·
<a href="https://github.com/zy839971925-zyy/Vernier/releases/tag/v6.1.4">v6.1.4 发布说明</a>
·
<a href="CHANGELOG.md">更新记录</a>

</div>

> **当前发布（v6.1.4）**：Android 6.1.4 + iOS 1.3.1。Android 为新正式证书签名的 release APK（升级前必须先卸载旧版）；iOS 为 unsigned IPA（不能直接装真机，需要用 Apple 证书重签）。历史稳定版 v6.1.1～v6.1.3 的 Release 已撤回，不提供下载；v6.0.7 是最后用旧证书签名的版本。

---

## 预览

<table width="100%">
<tr>
<td align="center" width="100%">
  <img src="docs/images/vernier-ipad-weather.jpg" width="100%" alt="Vernier iPad 横屏天气页 — 上海 21°，空气质量 167 AQI" />
  <br />
  <sub><b>iPad 横屏天气</b>：上海 · 21° · 空气质量 167 AQI · 顶部液态玻璃导航</sub>
</td>
</tr>
<tr>
<td align="center" width="100%">
  <img src="docs/images/vernier-ipad-radar.jpg" width="100%" alt="Vernier iPad 横屏雷达页 — 西北方向约 65km 处小雨回波，22:00 推演" />
  <br />
  <sub><b>iPad 横屏雷达</b>：西北方向约 65km 处小雨回波 · 22:00 推演</sub>
</td>
</tr>
<tr>
<td align="center" valign="top" width="50%">
  <img src="docs/images/vernier-phone-weather.jpg" width="100%" alt="Vernier 手机天气页 — 杭州 21°，此刻毛毛雨" />
  <br />
  <sub><b>Android 手机天气</b>：杭州 · 21° · 此刻毛毛雨</sub>
</td>
<td align="center" valign="top" width="50%">
  <img src="docs/images/vernier-phone-radar.jpg" width="100%" alt="Vernier 手机雷达页 — 杭州城区大雨，22:00 推演" />
  <br />
  <sub><b>Android 手机雷达</b>：杭州城区大雨 · 22:00 推演</sub>
</td>
</tr>
</table>

Vernier 把天气做成一台可以拨动的仪表：转动拨盘或滑动时间轴，就能在已过去时段、当前时刻和未来预报之间切换。天空颜色随时间与天气变化，天气图案用点阵呈现，不堆图标。

---

## 下载与安装

**v6.1.4（当前稳定版）**

- Android 正式签名 APK：[vernier-6.1.4-release.apk](https://github.com/zy839971925-zyy/Vernier/releases/download/v6.1.4/vernier-6.1.4-release.apk)（新正式证书）。安装前请先卸载旧版 Vernier——新证书与 v6.0.7 老证书不同，不能覆盖升级；卸载会清除本地缓存与设置。
- 校验文件：[SHA256SUMS](https://github.com/zy839971925-zyy/Vernier/releases/download/v6.1.4/SHA256SUMS)
- iOS IPA：[Vernier-6.1.4-unsigned.ipa](https://github.com/zy839971925-zyy/Vernier/releases/download/v6.1.4/Vernier-6.1.4-unsigned.ipa)（unsigned，不能直接装真机；需用 Apple 证书重签后安装）

**历史签名包**：[v6.0.7 签名 APK](https://github.com/zy839971925-zyy/Vernier/releases/download/v6.0.7/Vernier-6.0.7-release.apk)（老证书，可直接安装；不是当前版本）。

**系统要求**：Android 8.0（API 26）及以上； iOS 17.0 及以上。双端包名 / Bundle ID 均为 `com.vernierweather.app`。

> CI 产物（debug、unsigned release、unsigned IPA）不能直接安装——Android 表现为系统「未知错误」，这是未签名的预期行为，不是包损坏。正式分发只用签名 APK。

### 签名兼容性

- v6.1.4 用新正式证书（SHA-256 `21:5B:CB:41:3B:50:FF:EF:BE:D5:57:3A:FD:E6:1D:12:9C:0F:7A:47:AA:7A:59:D6:CE:CE:4B:63:1E:D8:3E:83`，`apksigner` v2/v3）。因为签名不同，**必须先卸载旧版再装**，不能覆盖升级。细节见 [构建、签名与发布](docs/BUILD.md)。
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
| [更新记录](CHANGELOG.md) | 各版本改动（已撤回版本已标注） |
| [第三方声明](THIRD_PARTY_NOTICES.md) | 依赖与素材归属 |

新贡献者先读 [技术架构](docs/ARCHITECTURE.md) 和 [构建文档](docs/BUILD.md)；后续 AI Agent 请先读 [AGENTS.md](AGENTS.md)。

---

## 数据与授权

天气与空气质量由 [Open-Meteo](https://open-meteo.com/) 提供，实况雷达来自 [RainViewer](https://www.rainviewer.com/)，地图底图来自 Esri / OpenStreetMap。气象预警请以官方应急信息为准。

项目采用 **MIT 协议**开源，版权所有 © 2026 折鸢，见根目录 [LICENSE](LICENSE)。公共数据、点阵字体与图标素材各有适用条款，见 [第三方声明](THIRD_PARTY_NOTICES.md)。

---

<div align="center">

仓库 · [GitHub: zy839971925-zyy/Vernier](https://github.com/zy839971925-zyy/Vernier) &nbsp;|&nbsp; Release 列表 · [releases](https://github.com/zy839971925-zyy/Vernier/releases) &nbsp;|&nbsp; 当前稳定版 · [v6.1.4](https://github.com/zy839971925-zyy/Vernier/releases/tag/v6.1.4)

</div>
