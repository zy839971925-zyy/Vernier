<div align="center">

# Vernier

### 中文优先的原生 Android 天气应用

机械拨盘 · 点阵天气图案 · 随时间变化的天空

<a href="https://github.com/zy839971925-zyy/Vernier/releases/tag/v6.0.7">下载 v6.0.7</a>
·
<a href="https://github.com/zy839971925-zyy/Vernier/releases/download/v6.0.7/Vernier-6.0.7-release.apk">直接下载 APK</a>
·
<a href="https://github.com/zy839971925-zyy/Vernier/blob/main/CHANGELOG.md">更新记录</a>

</div>

---

> iOS 原生移植说明见 [ios/README.md](ios/README.md)。本页介绍 Android 发布版。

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

---

## 下载与安装

|  |  |
| --- | --- |
| **当前版本** | 6.0.7（`6.0.7-Vernier`，`versionCode 18`） |
| **系统要求** | Android 8.0（API 26）及以上 |
| **包名** | `com.vernierweather.app` |
| **Release 页** | [v6.0.7](https://github.com/zy839971925-zyy/Vernier/releases/tag/v6.0.7) |
| **APK 直链** | [Vernier-6.0.7-release.apk](https://github.com/zy839971925-zyy/Vernier/releases/download/v6.0.7/Vernier-6.0.7-release.apk) |
| **仓库** | [zy839971925-zyy/Vernier](https://github.com/zy839971925-zyy/Vernier) |

下载后用 Android 文件管理器打开 APK，按系统提示允许当前来源安装。安装后可手动搜索城市，也可使用系统定位。

> **校验与升级**
>
> 同一 Release 内的 `SHA256SUMS` 可用于核对下载完整性。
> 与旧版 6.0.6，使用同一签名，直接覆盖安装即可升级。

---

## 有什么好用

|  |  |
| --- | --- |
| **天气** | 当地实况、逐时与逐日预报、空气质量、降水和出行提示。拨盘与时间轴共享时间选择，往过去回看、往未来推演都是一次滑动。 |
| **雷达** | 降水时间带、拨盘与回放。实况来自 RainViewer，未来时段为基于预报生成的推演。默认锁定「此刻」，向右滑动看未来 6 小时，向左回看实况。 |
| **城市** | 查找城市或区县，保存常用地点，切换当前天气。网络异常时优先展示本地缓存和数据状态，不会白屏。 |
| **交互与设置** | 三页横滑切换、可展开的玻璃导航、主题与物理天空、动效与玻璃强度、触觉、声音和单位设置。支持 Android 桌面天气小组件。 |

---

## 源码构建

需要 JDK 17、Android SDK Platform 35 和 Build Tools 35.0.0。

在 Android Studio 打开仓库根目录，或运行：

```sh
./gradlew :app:assembleDebug
```

Windows 使用 `gradlew.bat`。首次构建需要联网获取 Gradle 和依赖。Debug APK 位于 `app/build/outputs/apk/debug/`。

## 文档

| 文档 | 内容 |
| --- | --- |
| [技术架构](docs/ARCHITECTURE.md) | 应用状态、数据流、渲染、手势、小组件 |
| [交互与视觉设计](docs/DESIGN.md) | 导航形态、切页和拨盘设计 |
| [构建、签名与发布](docs/BUILD.md) | 环境、构建、验签、版本管理和 CI |
| [验收与排障](docs/QA.md) | 最小验收与常见问题 |
| [数据与隐私](docs/DATA-AND-PRIVACY.md) | 服务、定位、缓存与许可边界 |
| [第三方声明](THIRD_PARTY_NOTICES.md) | 依赖和素材归属 |
| [更新记录](CHANGELOG.md) | 当前版本改动 |

## 数据与授权

天气与空气质量由 [Open-Meteo](https://open-meteo.com/) 提供，实况雷达来自 [RainViewer](https://www.rainviewer.com/)；地图和地名来源见[数据与隐私](docs/DATA-AND-PRIVACY.md)。请以官方气象预警和应急信息为准。

项目采用 **MIT 协议**开源，版权所有 © 2026 折鸢，详见根目录 [LICENSE](LICENSE)。公共数据、依赖与素材各有自己的适用条款，见 [THIRD_PARTY_NOTICES.md](THIRD_PARTY_NOTICES.md)。

---

<div align="center">

仓库 · [GitHub: zy839971925-zyy/Vernier](https://github.com/zy839971925-zyy/Vernier) &nbsp;|&nbsp; Release · [v6.0.7](https://github.com/zy839971925-zyy/Vernier/releases/tag/v6.0.7) &nbsp;|&nbsp; APK · [直接下载](https://github.com/zy839971925-zyy/Vernier/releases/download/v6.0.7/Vernier-6.0.7-release.apk)

</div>
