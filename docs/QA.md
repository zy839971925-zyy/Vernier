# 最小验收与排障

本页是长期验收规范，不是某次发布的测试报告。诚实口径：Vernier 7.0 已在本地完成 `scripts/verify_project.py` 静态门禁与 Android JVM 单元测试，尚未执行双端真机 HDR / EDR、iPad Stage Manager、多窗口、CoreHaptics、和风天气实盘接口及签名包安装测试。

## 验收矩阵

| 场景 | 期望 | 快速检查 |
| --- | --- | --- |
| 安装 | 正式签名 APK 可安装；新证书需先卸载旧版 | 核对包名 `com.vernierweather.app`、versionCode/versionName（7.0.0-Vernier / 27）与证书指纹；unsigned IPA 不得直接安装 |
| 导航 | 胶囊展开/选中/自动收回；左右滑切页；快速反向切换不丢状态 | iOS 顶部胶囊可点击切换、支持 iOS 26 `GlassEffectContainer` 形变；Android 左下胶囊展开后自动收回 |
| 触摸与手势 | 拨盘、时间轴、雷达波形、主页面横滑互不抢手势 | 外圈拨盘与点击命中正确；时间轴长按与滚动抢占按设计（横锁主导） |
| 拨盘反馈 | 跨刻度有分档触觉与短音，尊重系统开关 | iOS `CoreHaptics` 与 Android `DialFeedback` 在静音/关闭触觉开关时静音 |
| HDR / EDR 天幕 | 太阳核心、云层银边与闪电具备物理余量高光，前景仪表维持稳定可读的 SDR 对比度 | iOS 确认 `CAMetalLayer` FP16 + `extendedLinearDisplayP3` 场景级 EDR；Android 确认 API 34/35 headroom 动态映射 |
| 动态窗口与台前调度 | iPad 台前调度、分屏、自由缩放实时重排、无遮罩裁切、不丢失选中时段与滚动位置 | 压缩到小窗再展开全屏、切换横竖屏，确认拨盘/雷达完整重排且天幕无堆积 |
| 多数据源（BYOK） | 默认 Open-Meteo 免配置可用；配置和风 Host（`*.qweatherapi.com`）+ Key/JWT 后可测试连接、切换模式、展示归因，缺字段不显示 `0` | 确认 `X-QW-Api-Key` / JWT 鉴权、`?key=` 零泄露、401/403/429 熔断回退、切换城市不串缓存 |
| 雷达 | iPad 横屏圆盘与右侧工具区平衡；实况与推演分开标注 | 隐藏页签暂停背景推理与回放；确认 RainViewer 实况与 Open-Meteo 推演分开标示 |
| 城市与定位 | 拒绝定位后可手选城市；定位新鲜且精度好才显示区/路 | 精度不足只显示坐标；快速切城旧任务取消 |
| 设置 | 主题、动效、玻璃档位、数据源与刷新策略可切换且回写 | 验证和风凭据保存在 Keychain / AndroidKeyStore，删除后即时失效 |
| 无障碍（待验证） | 大字号、读屏、焦点顺序可用 | Dynamic Type、Reduce Motion、Reduce Transparency、TalkBack/VoiceOver 真机检查 |

## 回归与证据记录

- **回归场景**：切城市后旧任务不覆盖新界面；拨盘跨日与时区一致；雷达实况、推演和回放时间同步；断网、权限拒绝、精度不足和字段缺失时不白屏；窄窗、Stage Manager 缩放和展开后仍可操作。
- **证据记录**：每次复测应写清应用版本、代码或 CI run、设备与系统、网络状态、步骤和实际结果；自动化通过不等于真机体验通过。
- **缺陷记录**：补充发生时间、城市/地点、触发路径、截图或日志、期望与实际；淡化颜色或“看起来有”的新版本描述不能替代证据。

## 排障

- Gradle 报 SDK 缺失：检查 JDK 17、Android SDK 35、Build Tools 35.0.0 与 `sdk.dir`。
- 安装失败：先检查证书指纹、版本号与最低 Android 版本（8.0 / API 26）；新旧证书不同必须先卸载。
- AQI 为空：检查请求是否包含 Open-Meteo 不支持的 `current=co/no2/so2/o3`（已移除）；只请求 `us_aqi,european_aqi,pm2_5,pm10`。
- 雷达只有推演：检查 RainViewer 实况端点与当前城市覆盖，确认降级路径与底图署名。
- iOS 不能装真机：当前 IPA 为 unsigned，需要补齐 Apple secrets 后重跑 workflow 导出签名 IPA。
