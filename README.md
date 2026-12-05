# Vernier

Vernier 是一款中文优先的原生 Android 天气应用。它以机械拨盘、点阵天气图案和随时段变化的天空配色呈现天气。通过转动拨盘或滑动时间轴，可查看已过去的时段和未来预报。

## 下载与安装

| 项目 | 信息 |
| --- | --- |
| 当前版本 | 6.0.7，应用显示版本 `6.0.7-Vernier` |
| Android | Android 8.0（API 26）及以上 |
| 正式包名 | `com.vernierweather.app` |
| 安装包 | [在 GitHub Releases 选择 `v6.0.7`](https://github.com/zy839971925-zyy/Vernier/releases/tag/v6.0.7) 并下载 `Vernier-6.0.7-release.apk` |
| 校验 | 对照同一 Release 的 `SHA256SUMS`；旧版 6.0.6 同签名安装可直接升级 |

下载完成后，在 Android 文件管理器打开 APK。按系统提示允许当前来源安装应用。可手动搜索城市，也可使用系统定位。

## 功能

- **天气** · 当地实况、逐时与逐日预报、空气质量、降水和出行提示。拨盘和时间轴共享时间选择。
- **雷达** · 降水时间带、拨盘与回放。实况来自 RainViewer，未来时段为基于预报生成的推演。
- **城市** · 查找城市或区县，保存常用地点，切换当前天气。网络异常时优先展示本地缓存和数据状态。
- **交互与设置** · 三页横滑切换、可展开的玻璃导航、主题与物理天空、动效与玻璃强度、触觉、声音和单位设置。支持 Android 桌面天气小组件。

## 源码构建

准备 JDK 17、Android SDK Platform 35 和 Build Tools 35.0.0。在 Android Studio 打开仓库根目录，或运行：

```sh
./gradlew :app:assembleDebug
```

Debug APK 位于 `app/build/outputs/apk/debug/`；Windows 使用 `gradlew.bat`。首次构建需要联网获取 Gradle 和依赖。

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

项目授权以仓库根目录正式的 `LICENSE` 为准。公共数据、依赖与素材各有自己的适用条款。
