# 更新记录

## 6.1.2（Android 6.1.2 + iOS 1.2.0 build 5）

- 撤回 v6.1.1（Release 与 tag 已删，v6.1.0 不动），本版为十路 Ultra 复核后的完整修复版，main 双端同源：Android `app/`，iOS `ios/`。
- iPad 台前调度压缩卡死（必修）：`onGeometryChange` 150ms 去抖 + 8pt 抖动忽略；`LayoutMetrics` 四档滞回（compact 进<540/出>600、medium <860/>900、standard/ultra <1100/>1140）；天幕 shader 固定 30Hz 上限、`proxy.size max(1,)` 防竖纹；天气页动画加 `isActive` 门控非当前页停跑；雷达点阵 30Hz；小窗宽<360 天幕静态帧。
- Android 拨盘顶部掐断：顶部罩 180→220dp、alpha 0.32→0.62/0.14→0.32，顶内边距 18→24dp，滚动时不被弱罩透出平切。
- 湿度：双端改为可空，删伪默认值 54/55（Android DTO/模型 `Int?`，UI 无数据显 `--`，湿热判断空值按 0）；iOS 原有 `nil → —` 保留。气象网格仍 9–11km，不宣称路级气象；路名显示保持零 key 逆地理链路。
- Android 长按时间轴 M1：横锁支配比 1.4→2.0，斜向滑动垂直优先；M2/M3 既有修复保留。
- iOS 城市搜索：最短 2 字→1 字，与 Android 对齐。
- 发版口径：仅一个正式签名 release APK（versionCode 22，沿用新证书 21:5B…，需先卸载旧版覆盖）；IPA 为 unsigned 构建，仍需 Apple secrets 重签。


## 6.1.1（Android 6.1.1 + iOS 1.2.0 build 4）

- Android 6.1.1（versionCode 21）与 iOS 1.2.0 build 4 同步修复，`main` 双端同源：Android 在 `app/`，iOS 在 `ios/`。
- Android 拨盘顶部掐断：`NowScreen` 顶部安全余白从 8dp 增至 18dp，`safeDialSize` 高度扣减从 420dp 增至 460dp，上限 268dp→264dp，拨盘不再贴状态栏边缘被矩形视口平切；列表底部沿用 `navigationContentClearance` 防半切误以为 bug。
- iPad 雷达过小：`RadarPage.expandedInstrumentLayout` 去掉 280pt 死钳，改用 `metrics.leftCockpitWidth - 72` 且上限 520pt，右侧改用 `metrics.rightDeckWidth`（上限 520），`maxWidth` 1180→1240，原生玻璃/点阵/天光不变。
- 路级天气（零 key 默认）：Android 沿用系统 Geocoder + Nominatim + BigDataCloud 四级链路与 `fineLocationLabel = 区 · 路` 显示； iOS `LocationLookup` 精度从 `kCLLocationAccuracyKilometer` 改为 `kCLLocationAccuracyNearestTenMeters`，坐标从 2 位小数（≈1.1km）改为 4 位小数，新增系统 `CLGeocoder` 反查 `subLocality + thoroughfare`，≤200m 显示“附近”；Open-Meteo 天气仍为 9–11km 网格插值，不宣称路级气象。
- 发版口径：仅推一个可安装的 release APK（无 debug 包）；IPA 构建方式不变，仍 unsigned，需 Apple secrets 重签。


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
