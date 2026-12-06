# 双端能力对照

以当前 `main` 源码为准。`已实现` 表示代码存在且 CI 可构建；`部分实现` 表示有差异或受平台/服务端限制；`待验证` 表示代码存在，但尚未在真机上复现确认。

| 能力 | Android（`app/`） | iOS（`ios/`） | 状态 |
| --- | --- | --- | --- |
| 实况、逐时、逐日预报 | Open-Meteo `current/hourly/daily` | 同左 | 已实现 |
| 空气质量（US AQI / EAQI / PM2.5 / PM10） | 同左（已移除 Open-Meteo 不支持的 `current=co/no2/so2/o3` 参数） | 同左 | 已实现 |
| CO / NO₂ / SO₂ / O₃ 气体 | DTO 可空，当前不从 `current=` 请求（可后续经 `hourly` 补） | 模型可空，当前同左 | 部分实现 |
| 湿度、海平面气压 | 可空展示，无数据占位 | 可空展示，无数据占位 | 已实现 |
| 阵风、云量、降雪、短波辐射 | 当前 + 逐时已接 | 模型已扩展，UI 覆盖以页面为准 | 部分实现 |
| 7 日雨量/降雪/降水时长/最大阵风 | 日尺度已接 | 模型已扩展 | 部分实现 |
| 雷达实况 | RainViewer 过去帧 | RainViewer 过去帧 | 已实现 |
| 雷达未来推演 | Open-Meteo 5×5 网格上采样 | Open-Meteo 5×5 网格上采样 | 已实现（推演，非实况） |
| 雷达底图 | Esri World Light/Dark Gray + OSM 兜底 | 同左 | 已实现 |
| 城市搜索 | 内置目录 + Open-Meteo 地理编码，空查询不搜；输入 1 字即起查（`searchQuery.isNotBlank()`） | Open-Meteo 地理编码；结果列表需输入至少 2 字才展示（`CitiesPage.swift` 的 `key.count < 2`），底层 `search(for:)` 以 1 字触发 | 已实现（路径与可见阈值不同） |
| 定位与地名 | FUSED/GPS/NETWORK + Geocoder → Nominatim → 兜底 | CoreLocation + CLGeocoder | 已实现；精度门待验证 |
| 温度单位 | 摄氏/华氏 | 摄氏/华氏 | 已实现 |
| 拨盘触觉与声音 | 分档触觉 + 短音，尊重系统开关 | 触觉分档，声音层较弱 | 部分实现 |
| 桌面小组件 | Glance 小组件 + WorkManager | 无 | 平台差异 |
| 导航 | 浮动可展开玻璃胶囊（Haze） | 顶部液态玻璃胶囊 + 紧凑可展开（`GlassEffectContainer`） | 已实现（形态按平台原生） |
| iPad 自适应 | 大屏双栏雷达/仪表 | 四档布局 + Stage Manager 去抖/滞回 | 已实现；真机待验证 |

## 明确不宣称的能力

- 路级气象：地名在定位新鲜且精度好时可显示到路段，但气象数值仍是 Open-Meteo 约 9–11 km 网格插值。
- 实况雷达：未来时段是基于预报的推演，界面上与实况区分，不得当作观测。
- iOS 真机安装：当前 IPA 为 unsigned，不能直接安装。

## 历史说明

文件名 `ios/docs/PARITY-1.1.md` 保留自早期版本，其内容已并入本页；以本页为准。
