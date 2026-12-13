# 更新记录

## 7.1.0（Android 7.1.0-Vernier + iOS 7.1.0）— 2026-12-13

> 已发布：CI 双绿（Android run 49076835715 / iOS run 49076837544 @ f69e81a）；签名 APK 已 apksigner 核验（v2/v3 通过，证书 `215bcb41…3E:83`，包 `com.vernierweather.app` / versionCode 28 / 7.1.0-Vernier / minSdk 26，hash `b6335a47…d654` 与 SHA256SUMS 一致）；IPA hash `4f8bdfdb…acdaa`（unsigned，7.1.0/build 11，MinimumOS 17.0，无 `_CodeSignature`）；远端资产 digest 已复核一致，Release 见 v7.1.0。完整构建、签名及发布已核验；真机（iPad 窗口模式、EDR 高光、Android HDR/AGSL 功耗、无障碍与真实和风凭据在线请求）仍待验收。

- 天气动画：风向改用连续位移积分，分离近远层速度与雨雪混合；低电量、减弱动态、后台状态限制刷新。iOS 点阵插值处理循环接缝。
- 交互：拨盘与时间带共享连续位置，松手时短程吸附，反抓可接管；收敛底栏切页动效。iPad 中等横窗分栏增加进入与退出阈值。
- 显示与数据：调整 EDR 高光控制，增加 Debug SDR 对照；改进来源标注、雷达与降水缺测处理。修正签名 IPA 导出路径和签名标志检测。

## 7.0.0（Android 7.0.0-Vernier + iOS 7.0.0）— 2026-12-10

> 状态：源码改造已完成并通过本地静态检查（`scripts/verify_project.py`）及 Android JVM 单测（34/34 通过）；**尚未进行**双端完整发版构建、Apple 签名、真机测试或在线付费 API 请求，详验证矩阵见 [HANDOFF.md](HANDOFF.md)。

- **iOS / iPadOS 父容器空间驱动布局与原生深化**：
  - 移除根视图 `onGeometryChange` 写 `@State` 尺寸反馈环，改由根 `GeometryReader` + 环境键 `LayoutTierAnchor` 与自定义 `VernierCockpitLayout` 根据可用空间实时重排，彻底解除 Stage Manager、分屏及自由窗口缩放时的异常裁切，并保持选中时段、城市、滚动位置与播放状态连续性，前景色调与 GPU 渲染生命周期解耦。
  - 引入按场景隔离的 `VernierSceneHost`、键盘快捷键 `VernierCommands`、`CoreHaptics`（`VernierHaptics.swift`）分档机械触感、`AppIntents`（`VernierAppIntents.swift`）、iOS 26 原生 `GlassEffectContainer` 液态玻璃形变及 iOS 17–25 降级路径；同时预置 `ios/WidgetExtension/VernierWidgets.swift` 与 `WeatherStore` App Group 快照通道（待独立扩展描述文件就绪后接入 `ios/project.yml`）。
- **真实 HDR / EDR 与 Atmosphere Engine 2.0（双端）**：
  - iOS：新增独立 `CAMetalLayer` 渲染层 `VernierMetalSkyView.swift`（`.rgba16Float`、`extendedLinearDisplayP3`、`wantsExtendedDynamicRangeContent = true`、三缓冲 uniform 与场景级 `window?.windowScene?.screen` EDR 检测）以及 `AtmosphereEngine2.metal`，实现 Rayleigh/Mie 散射、多层透射与自阴影云层、太阳核心/云层银边/云内闪电局部 EDR 高光、3D 月相星光及 Beer–Lambert 雾霾消光，UI 前景仪表保持稳定 SDR 对比度；新增 `AtmosphereClockController` 按活跃状态与热状态自适应调节帧率。
  - Android：新增 `AndroidDisplayHdrController.kt`（`COLOR_MODE_HDR`、API 34 `hdrSdrRatio`、API 35 `desiredHdrHeadroom`）、`AtmosphereScheduler.kt` 与 AGSL 2.0 `AtmosphericSkyShader.kt`；修正 `NowScreen.kt` 深色顶罩与 `LiveWeatherAtmosphereLayer` 的绘制层序，避免可读性渐变罩被不透明天空层遮挡。
- **和风天气 BYOK 与可扩展多数据源架构（双端）**：
  - 建立统一的 `Open-Meteo`（默认免配置）/ `和风天气 v7+v1`（用户 BYOK）/ `Hybrid` 补充切换架构，严格隔离 UI/渲染与供应商原始 JSON。
  - 实现专属 `https://*.qweatherapi.com` Host 校验、`X-QW-Api-Key` 与原生 Ed25519 JWT 签名鉴权、iOS `Keychain` 与 Android `AndroidKeyStore`（`noBackupFilesDir` AES-GCM + `android:allowBackup="false"`）加密存储、`WeatherRequestCoordinator`（单飞去重、城市午夜过期、401/403/429 熔断回退）及按模式/数据源隔离的本地缓存。
  - 新增设置页「气象数据源」管理面板（支持 Host/凭据增删改与单次实况连接测试）、预警/分钟降水/生活指数/太阳辐射与月相展示，保留 `refer` / `fxLink` / `metadata.attributions` 归因，缺失字段统一保持 `null`/`nil` 显示 `"—"` / `"待同步"`，严禁伪造数值。
- **版本号**：Android `7.0.0-Vernier`（`versionCode 27`）；iOS `7.0.0`（`CURRENT_PROJECT_VERSION 10`）。

## 6.2.1（Android 6.2.1 + iOS 1.4.1）— 2026-12-07

> 已发布：CI 双绿（Android run 47821283893 @ 6de9c2e / iOS run 47822334237 @ 6de9c2e），独立全分支复审 APPROVE（复审对象 de7e1eb；de7e1eb..6de9c2e 仅改 Android 测试文件，产品代码与复审对象一致）。签名 APK 已 apksigner 核验（v2/v3 通过，证书 `215bcb41…3E:83`，包 `com.vernierweather.app` / versionCode 26 / 6.2.1-Vernier / minSdk 26，hash `6c0dd153…20d` 与 CI SHA256SUMS 一致）；IPA hash `136e1dcb…cfc7c`（unsigned，1.4.1/build 9，MinimumOS 17.0，无 `_CodeSignature`）；远端资产 digest 已复核一致，Release 见 v6.2.1。QWeather 仅为架构预留，未启用；Open-Meteo 仍为默认唯一生产数据源。真机晴天可读性、真实 EDR 屏与 AGSL 真机渲染尚未验证。

- 晴天过曝修复（双端）：天空地平线停止点做亮度分级，白天文字区亮度压到 0.30 以下，深蓝天不再中段整片白；新增天空专用内容对比罩层，白字在最亮区域按决策模型目标 4.5:1 对比（渲染值贴着下限，真机待验），拨盘和文字本身不被罩层覆盖。
- iOS HDR/EDR 适配：用 `potentialEDRHeadroom` / `currentEDRHeadroom` 做真实能力探测，支持时仅抬升局部太阳高光，不把普通 LDR 冒充 HDR；不支持、NaN/Inf/负值时安全回落同等 LDR 语义；夜空与雨雪语义不变。
- 版本号：Android versionCode 26 / 6.2.1-Vernier；iOS 1.4.1 / build 9。沿用当前正式签名证书（21:5B:CB:41…3E:83），可覆盖安装 6.2.0；iOS 仍为 unsigned IPA，需自有证书重签。

## 6.2.0（Android 6.2.0 + iOS 1.4.0）— 2026-12-07

> 已发布：CI 双绿（Android run 47802093085 @ e735d48 / iOS run 47806654712 @ 805db2b），独立全分支复审 APPROVE。签名 APK 已 apksigner 核验（v2/v3 通过，证书 `215bcb41…3E:83`，包 `com.vernierweather.app` / versionCode 25 / 6.2.0-Vernier / minSdk 26，hash `e0659b1f…952` 与 CI SHA256SUMS 一致）；IPA hash `08314ce2…5d4f`（unsigned，1.4.0/build 8，MinimumOS 17.0，无 `_CodeSignature`）；远端资产 digest 已复核一致，Release 见 v6.2.0。QWeather 仅为架构预留，未启用；Open-Meteo 仍为默认唯一生产数据源。

- **自适应布局与物理天光 v2（双端）**：iPhone/iPad 动态窗口、四档布局与雷达空间预算更稳定；双端 WeatherRenderState、Metal/AGSL、粒子与动画时钟统一做有限数值守卫，未知/缺失数据不再生成伪造数值。
- **数据可靠性**：Android 修复 Open-Meteo 必填字段缺失时用默认值伪造、缓存临时文件竞态、过期 AQI 标为新鲜、城市快切旧请求覆盖； iOS 修复手动刷新/雷达任务取消不生效、城市摘要错误被吞、定位代际竞态、缓存文件名碰撞与保存失败被当作成功。
- **拨盘与手势**：转盘仍为视觉中心；Android 修复非法触摸中断后吸附锁定丢失、点阵语义；双端导航点击热区与雷达标题/推演区分一致。
- **CI 与发布完整性**： iOS 工作流实际运行 XCTest；Android 正式产物只生成发布资产校验和；unsigned 产物显式门禁，禁止误作正式包。
- **安装提示**：Android 仍使用当前正式证书（与 v6.1.4 相同），可覆盖升级 v6.1.4；从 v6.0.7 老证书升级仍需先卸载。iOS 仍为 unsigned IPA，不能直接装真机，需用自己的 Apple 证书重签。
- **已知限制**：Android 在 fontScale 1.3/2.0 下密集面板可能截断（已列为延期 P2）；iPhone Duo 分支继续保持关闭，未宣称完整适配。

## 6.1.4（Android 6.1.4 + iOS 1.3.1）— 2026-12-06

> 已发布：v6.1.3 的 Release 与 tag 已撤回（用户反馈顶栏三段式导航难看、定位偶发错区、空气质量读不出；Latest 曾回 v6.1.0）。本节 CI 双绿（Android run 47650174839 / iOS run 47650174811），签名 APK 已 apksigner 核验（v2/v3 通过，证书 `215bcb41…3E:83`，包 `com.vernierweather.app` / versionCode 24 / 6.1.4-Vernier，hash `0bb87f05…` 与 CI SHA256SUMS 一致），远端资产 digest 已复核一致，Release 见 v6.1.4。

- **导航回退到液态玻璃胶囊（双端）**：撤销图 2 整行三段选择器，恢复 v6.1.3 之前版本——iOS 顶部居中液态玻璃胶囊（`TopSegmentedGlassNav`，可点击切换、选中态滑动指示）+ 紧凑可展开胶囊（`FloatingNavigation`）；Android 恢复可展开的浮动玻璃胶囊 `MinimalBottomBar`（含刻度外环、磨砂与 BackHandler 收起）。v6.1.3 其余设计语言不变。
- **定位精度门（双端）**：只在定位 fix 新鲜（≤60s iOS / ≤90s Android）且精度 ≤200m 时显示区/路；旧缓存 fix（iOS 之前无新鲜度门、Android 24h fallback）不再产生区名，精度不足只显示经纬度。用来降低「静安区标成杨浦区」这类 stale-fix 误标风险；本次尚未完成该场景的真机复现验证，天气仍按经纬度查，不受影响。
- **空气质量读不出修复（双端）**：Open-Meteo 空气质量 API 不支持 `current=co,no2,so2,o3`（实测返回参数错误导致整单请求失败，AQI 为空），删除这四非法参数，只请求 `us_aqi,european_aqi,pm2_5,pm10`；CO/NO₂/SO₂/O₃ 字段保留可空、后续可经 hourly 补。AQI 恢复可读。
- **发版口径（已发布）**：仅推一个正式签名 release APK（新证书 `21:5B:CB:41…:3E:83`，需先卸载旧版；资产 `vernier-6.1.4-release.apk` / `Vernier-6.1.4-unsigned.ipa` / `SHA256SUMS`；IPA SHA-256 `c67c8dc9…`，unsigned，需 Apple secrets 自签）。

---

## 6.1.3（Android 6.1.3 + iOS 1.3.0）— 2026-12-06

> 【已撤回】本节为已发布的 v6.1.3 正式版（双端设计统一轮），Release 与 tag 均已删除（用户要求先撤下修复导航与定位问题），请勿下载：Android versionCode 23 / versionName 6.1.3-Vernier，iOS 1.3.0 build 6。v6.1.1 / v6.1.2 的 Release 已撤回，不再提供下载。

- **设计语言统一（对标图 2 扁平仪表语言）**：天气页上半区（图 1 的圆角卡片群）与下半区「环境传感」面板割裂，统一为图 2 的平面仪表语言——去掉大圆角嵌套卡与投影，改为无填充、发丝分隔、点阵数字与刻度尺；分区命名沿用图 2 词汇（`环境传感 · 实时传感`、`体感温度`、`紫外线`、`空气质量`、`海平面气压`、`能见度`、`露点温度`、`7 日预报`）。`天气详情`、`出行建议`、`24 小时逐时` 等模块只改容器与字号层级，业务顺序与阈值不变。
- **拨盘触觉与声音**：拨盘转动跨刻度时给分档触觉与短音反馈（press/边界/此刻锚点/午夜/普通刻度分级），尊重系统触觉与静音开关；双端对齐触发阈值。
- **湿度与海平面气压可见**：湿度在天气详情中展示，无数据时显示占位（`--` / `—`），不再用伪默认值 54/55 顶着空数据；海平面气压在天气详情与「环境传感」面板中可见（单位 `hPa`）。气象网格仍为 Open-Meteo 约 9–11 km 插值，不宣称路级气象。
- **接入更多 Open-Meteo 数据（双端）**：当前与逐时新增阵风（`wind_gusts_10m`）、云量、降雪、短波辐射；日尺度新增雨量、降雪量、降水时长、最大阵风；空气质量新增 CO/NO₂/SO₂/O₃（注：6.1.4 发现 Open-Meteo 不支持 `current=co/no2/so2/o3`，已删除这四参数，只保留 `us_aqi,european_aqi,pm2_5,pm10`，AQI 恢复可读）；传感区新增「阵风」「云量」两格，7 日展开区新增雨量/降雪/降水时长/最大阵风。新字段均为可空，缺数据时显示「待同步」，不伪造；旧缓存兼容。
- **iPad 雷达放大**：iPad 横屏雷达圆盘去掉 280pt 死钳，按可用高度与左列宽度等比放大（11″ 横屏约 440pt），与右侧工具卡片形成约 44:47 平衡；短窗（Stage Manager / 键盘遮挡）仍保留滚动兜底，不裁切。
- **Android 拨盘顶部修复**：顶部罩与安全余白加大（罩高 180→220dp、alpha 提升、顶内边距 18→24dp），拨盘不再贴状态栏边缘被矩形视口平切，滚动时不被弱罩透出平切。
- **iPad 台前调度修复（必修）**：窗口尺寸变化加 150ms 去抖 + 8pt 抖动忽略，四档布局滞回（compact 进 <540/出 >600 等），天幕 shader 固定 30Hz 上限并防竖纹（`proxy.size max(1,)`），天气页动画加 `isActive` 门控非当前页停跑，雷达点阵 30Hz，小窗宽 <360 时天幕静态帧；压缩到小窗后翻转、展开回全屏均应恢复可用，不再卡死。
- **路级精度说明（诚实口径）**：位置地名可精确到附近路段——Android 沿用系统 Geocoder + Nominatim + BigDataCloud 链路显示「区 · 路」，iOS 用 `CLGeocoder` 反查 `subLocality + thoroughfare` 并精定位（10m 级）；但天气数值本身仍来自 Open-Meteo 网格插值（约 9–11 km），App 不提供路级气象，界面只做地名级精确。
- **发版口径（本轮目标）**：仅推一个可安装的**正式签名** release APK（新证书 `21:5B:CB:41…:3E:83`，与 v6.0.7 老证书不同，**必须先卸载旧版**，不发送 debug/unsigned 包）；iOS 仍构建 **unsigned IPA**（无 `_CodeSignature`），需用 Apple secrets 自签后真机安装；本版已完成 CI（Android 47647446364 / iOS 47647446370 均 success）、新证书签名（apksigner 核验 215bcb…3E:83）、`SHA256SUMS` 与远端 digests 复核，Release 已撤回，仅保留代码与 CI 证据。

---

## 6.1.2（Android 6.1.2 + iOS 1.2.0 build 5）【未发布，Release 已撤回】

> 注：本节为复核后的修复底稿，Release 与 tag 已撤回（Latest 已回 v6.1.0），相关修复已并入 6.1.3/6.1.4，请勿按本节版本号下载。

- 撤回 v6.1.1（Release 与 tag 已删，v6.1.0 不动），本版为十路 Ultra 复核后的完整修复版，main 双端同源：Android `app/`，iOS `ios/`。
- iPad 台前调度压缩卡死（必修）：`onGeometryChange` 150ms 去抖 + 8pt 抖动忽略；`LayoutMetrics` 四档滞回（compact 进<540/出>600、medium <860/>900、standard/ultra <1100/>1140）；天幕 shader 固定 30Hz 上限、`proxy.size max(1,)` 防竖纹；天气页动画加 `isActive` 门控非当前页停跑；雷达点阵 30Hz；小窗宽<360 天幕静态帧。
- Android 拨盘顶部掐断：顶部罩 180→220dp、alpha 0.32→0.62/0.14→0.32，顶内边距 18→24dp，滚动时不被弱罩透出平切。
- 湿度：双端改为可空，删伪默认值 54/55（Android DTO/模型 `Int?`，UI 无数据显 `--`，湿热判断空值按 0）；iOS 原有 `nil → —` 保留。气象网格仍 9–11km，不宣称路级气象；路名显示保持零 key 逆地理链路。
- Android 长按时间轴 M1：横锁支配比 1.4→2.0，斜向滑动垂直优先；M2/M3 既有修复保留。
- iOS 城市搜索：最短 2 字→1 字，与 Android 对齐。
- 发版口径（已作废）：仅一个正式签名 release APK（versionCode 22，沿用新证书 21:5B…，需先卸载旧版覆盖）；IPA 为 unsigned 构建，仍需 Apple secrets 重签。本节**未实际发布**，以待发版节为准。


## 6.1.1（Android 6.1.1 + iOS 1.2.0 build 4）【未发布，Release 已撤回】

> 注：本节为单点签名修复的底稿，Release 已撤回，相关修复已并入 6.1.3/6.1.4。

- Android 6.1.1（versionCode 21）与 iOS 1.2.0 build 4 同步修复，`main` 双端同源：Android 在 `app/`，iOS 在 `ios/`。
- Android 拨盘顶部掐断：`NowScreen` 顶部安全余白从 8dp 增至 18dp，`safeDialSize` 高度扣减从 420dp 增至 460dp，上限 268dp→264dp，拨盘不再贴状态栏边缘被矩形视口平切；列表底部沿用 `navigationContentClearance` 防半切误以为 bug。
- iPad 雷达过小：`RadarPage.expandedInstrumentLayout` 去掉 280pt 死钳，改用 `metrics.leftCockpitWidth - 72` 且上限 520pt，右侧改用 `metrics.rightDeckWidth`（上限 520），`maxWidth` 1180→1240，原生玻璃/点阵/天光不变。
- 路级天气（零 key 默认）：Android 沿用系统 Geocoder + Nominatim + BigDataCloud 四级链路与 `fineLocationLabel = 区 · 路` 显示； iOS `LocationLookup` 精度从 `kCLLocationAccuracyKilometer` 改为 `kCLLocationAccuracyNearestTenMeters`，坐标从 2 位小数（≈1.1km）改为 4 位小数，新增系统 `CLGeocoder` 反查 `subLocality + thoroughfare`，≤200m 显示“附近”；Open-Meteo 天气仍为 9–11km 网格插值，不宣称路级气象。
- 发版口径（已作废）：仅推一个可安装的 release APK（无 debug 包）；IPA 构建方式不变，仍 unsigned，需 Apple secrets 重签。本节**未实际发布**，以待发版节为准。


## 6.1.0（含 iOS 1.2.0）

- Android 6.1.0（versionCode 20）与 iOS 1.2.0（build 3）同步发布，双端代码已合入 `main`：Android 在 `app/`，iOS 在 `ios/`。
- Android：彻底消除长按时间轴时的抖动；引入 Haze 1.6.10 通透毛玻璃；仪表动画接入动效开关，降水节律柱可点同步拨盘，顶栏增加天光压暗层。
- iOS/iPadOS：1:1 点阵大气面板与横屏仪表舱布局（四档响应，适配 iPad 横屏与 iPhone Duo）；点阵雷达、物理天光着色、Liquid Glass 与 scenePhase 自动刷新。
- 两个 workflow 都在 `main` 上运行：`build-apk.yml` 与 `build-ios.yml`。


- Android 6.0.8（versionCode 19）与 iOS 1.1.0（build 2）同步发布。
- Android 长按时间轴：按下期间的明暗配色与系统栏切换延后到释放/取消后应用，取消只收尾自己持有的手势，超时释放不再落入点击；新增取消后不影响新拖拽的单测。
- iOS 天空与点阵：恢复 Android 的天气视觉语言——昼/暮/蓝/夜天光配色与天气调制、点阵天气图案（VernierMatrix 与两份矩阵字体），布局适配 iPad 横屏与不同屏幕尺寸。
- iOS 原生玻璃：iOS 26 使用系统 Glass 玻璃效果，iOS 17–25 回退系统材质，并尊重系统减少透明度设置。

## 6.0.7

- 移除整宽底部遮罩，导航收起为左下角玻璃球。展开后只有当前标签带圆形衬底。
- 点击和横滑共用方向性切页过渡，三个页面共享天气背景。
- 更新导航触觉、雷达和城市的按压反馈、列表变化与时间轴过渡。
- 雷达预计算波形高度，拖动位置变化主要进入绘制阶段。
