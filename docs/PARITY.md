# 双端能力对照

以当前 `main` 源码为准。`已实现` 表示代码存在且 CI 可构建；`部分实现` 表示有差异或受平台/服务端限制；`待验证` 表示代码存在，但尚未在真机上复现确认。

| 能力 | Android（`app/`） | iOS（`ios/`） | 状态 |
| --- | --- | --- | --- |
| 实况、逐时、逐日预报 | Open-Meteo（默认）或和风天气 v7/v1 | 同左 | 已实现（7.0 多源统一模型） |
| 多数据源模式与 BYOK 凭据 | `OPEN_METEO_ONLY` / `QWEATHER_PRIMARY` / `HYBRID_SUPPLEMENT`，`AndroidKeyStore` + Ed25519 JWT | 同左，`Keychain` + CryptoKit Ed25519 | 已实现（待真机实测和风接口） |
| 空气质量、预警、分钟降水、生活指数 | Open-Meteo AQI + 和风天气 v1/v7 增强（含归因元数据与缺字段不伪造 `null` 表达） | 同左 | 已实现 |
| 阵风、云量、降雪、太阳辐射、月相 | 实况、逐时、逐日全量扩展并在传感阵与天体地平仪展示 | 同左 | 已实现 |
| HDR / EDR 物理天光与大气引擎 2.0 | `COLOR_MODE_HDR` + API 34/35 headroom + AGSL 2.0 + `AtmosphereScheduler` | `CAMetalLayer` `.rgba16Float` + `extendedLinearDisplayP3` + 场景级 EDR + `AtmosphereEngine2.metal` | 已实现（待云端编译与真机验证） |
| 雷达实况、推演与底图 | RainViewer 过去帧 + Open-Meteo 5×5 推演 + Esri/OSM 底图 | 同左 | 已实现（推演非实况） |
| 城市搜索与定位 | 内置目录 + 地理编码；FUSED/GPS/NETWORK + Geocoder | 地理编码 + `CoreLocation` + `CLGeocoder` | 已实现 |
| 温度/风速单位、拨盘触觉 | 分档触觉与短音，尊重系统开关 | `CoreHaptics` 分档与系统触觉联动 | 已实现 |
| 桌面小组件与系统集成 | Glance 小组件（实时随选城刷新） | `AppIntents` 已集成；`ios/WidgetExtension/VernierWidgets.swift` 源码预置，因 CI 单描述文件签名暂未加入 `project.yml` | 平台配置差异 |
| 导航与动态窗口 | 左下角可展开玻璃胶囊（Haze） | 顶部液态玻璃胶囊（iOS 26 `GlassEffectContainer`）+ 父容器空间驱动布局与自由窗口连续性 | 已实现（iPad/macOS/真机待验证） |

## 已实现但仍待真机确认

| 项目 | 原因 |
| --- | --- |
| iPad 布局、Stage Manager 缩放与台前调度 | 代码有去抖、滞回和 30 Hz 天幕上限，但未完成真机完整复现 |
| 定位误标 | 代码已有新鲜度与精度门控，但“静安区标成杨浦区”的原场景未在设备上复现验证 |
| 触觉与声音 | 时序与节流已对齐，最终体感、延时和系统开关组合仍待设备验证 |
| Dynamic Type / TalkBack / VoiceOver 与 OLED 功耗 | 已有约束和检查项，尚未被当前版本完整验证 |

## 明确不宣称的能力

- 路级气象：地名仅在定位新鲜（≤90 秒）且精度 ≤200 米时可显示到路段；气象数值仍是 Open-Meteo 网格插值。
- 实况雷达：未来时段是基于预报的推演，界面上与实况区分，不得当作观测。
- iOS 真机安装：当前 IPA 为 unsigned，不能直接安装。

## 历史说明

文件名 `ios/docs/PARITY-1.1.md` 保留自早期版本，其内容已并入本页；以本页为准。
