# 交互与视觉设计

Vernier 的界面以仪表为核心：大号点阵温度、环形指针和时间带分别呈现当前读数、日内相位和可浏览时段。正文与小字用系统字体，点阵集中在重点读数和天气图案上。

## 长期有效的设计语言（图 2 仪表语言）

- **扁平仪表**：深色平面、细线分隔、点阵数字与刻度尺。天气页的圆角嵌套卡片群已并入同一语言：去掉大圆角嵌套与投影，改为无填充、发丝线分隔的仪表段；保留信息，用「标题 + 点阵数值 + 刻度 + 注脚」的四层结构表达。
- **分区命名**：`环境传感 · 实时传感`、`体感温度`、`紫外线`、`空气质量`（`PM2.5`）、`海平面气压`（`hPa`）、`能见度`（`km`）、`露点温度`、`7 日预报`。`天气详情`、`出行建议`、`24 小时逐时` 只改容器与字号层级，不改业务阈值与顺序。
- **色彩**：深色底 `#171E30` 系、弱线 `#1D2537`、强线 `#3F4654`、信号橙 `#FF5A36`（浅色模式信号色为 `#D9462F`，与暗色不混用）。文字与弱线的对比度以 WCAG AA 为下限，改色后重查。
- **圆角**：内容区零圆角 + 发丝分割；圆角只保留在导航玻璃、按钮和系统控件上。
- **间距**：段间距 20pt/dp 为基准，局部允许 4/8/12/16 的倍数；不要堆叠重复 Spacer 造成 40+ 的空段。

## 导航与切页

- **iOS**：顶部居中的液态玻璃胶囊（`TopSegmentedGlassNav`，选中态滑动指示），小窗时为可展开的紧凑胶囊（`FloatingNavigation`）。这是用户明确选定的形态，不要再改回整行三段选择器。
- **Android**：左下角可展开的浮动玻璃胶囊（`MinimalBottomBar`），球心保持在原位向右展开，选中后自动收回；含刻度外环、磨砂与 BackHandler 收起。签名与旧版一致。
- 三页固定顺序：天气、雷达、城市。点击和横滑复用同一短距离页面转场和共享天光；拖动拨盘与时间轴时优先保障读数跟手，高频拖动期间标签直接更新，松手后恢复过渡。
- 玻璃材质来自局部透明填色、曲面高光与描边；设置可调玻璃强度（Android `GlassLevel`，iOS 玻璃档位）。背景覆盖整屏，系统导航区沿用同一底色。

## 拨盘、触觉与声音

- 拨盘转动跨刻度时给分档触觉与短音（普通刻度 / 边界 / 此刻锚点 / 午夜），Android 与 iOS 对齐阈值与节流（约 33 ms 上限），并尊重系统触觉与静音开关（Android 尊重应用内开关与系统强度，iOS 尊重系统触觉）。
- 拨盘与时间轴共用连续位置，提交整数时段；点阵与天光按时段插值。

## 自适应布局与台前调度

- iOS 布局架构升级为纯父容器可用空间驱动：根 `GeometryReader` 读取当前可用尺寸与安全区后通过环境键 `LayoutTierAnchor` 向下分发，配合 `VernierCockpitLayout` 切换单/双栏座舱，彻底消除旧版 `onGeometryChange` 写 `@State` 引发的裁切与尺寸反馈环。
- Stage Manager、分屏、滑移与自由缩放均保持当前时段、滚动位置与城市连续性，且前景色调与 GPU `VernierMetalSkyView` 渲染循环完全解耦；`AtmosphereScheduler` / `AtmosphereClockController` 按活跃状态与热降级调节帧率，不依赖固定 30 FPS 锁帧。
- Android 拨盘顶部链路：顶罩与安全余白保证拨盘不贴状态栏边缘被矩形视口平切。

## 组件行为与状态

| 组件 | 使用规则 | 需避免 |
| --- | --- | --- |
| 拨盘与时间轴 | 拖动时优先保证读数跟手；快拖不重复发请求，松手后收平时间并更新数值 | 把拖动中间帧误认为已选时段 |
| 胶囊导航 | 点击即切换整页；选中后按当前形态收起，滑动切页与点击保持同一页面顺序 | 整行三段选择器、与内容争高对比度的导航 |
| 雷达控制 | “此刻”与“推演”分开标记，推演范围、覆盖半径和媒体控制必须与画面同步 | 把模型推演写成实况，或让推演时间条错位 |
| 城市与定位 | 定位只在用户触发时请求；精度或新鲜度不足时显示坐标并保留手选城市入口 | 用低精度缓存推断区/街，或以地名冒充天气精度 |
| 空白、离线与错误状态 | 优先显示缓存、更新时间；缺失字段用占位或“待同步”，不伪造数值 | 错误页覆盖已有内容、空数据自动生成默认读数 |

## 无障碍与未完成项

- Dynamic Type 大字号、Android 键盘焦点顺与 Canvas 读屏语义、iOS 全局焦点环等，设计审查已记录约束，但当前版本尚未完整落地；这些项见 [验收](QA.md) 的「未验证」清单，不得在文档中宣称为已完成。
- 触控目标尽量 ≥44pt/dp；状态不要只靠颜色（24 小时选中项同时有文字/刻度提示）。

## 参考实现位置

- Android：`MinimalBottomBar.kt`、`KonghouDial.kt`、`KonghouMotionTokens.kt`、`VernierEffects.kt`、`KonghouTheme.kt`
- iOS：`VernierApp.swift`、`VernierMaterials.swift`、`VernierHaptics.swift`、`LayoutMetrics.swift`、`WeatherPage.swift`、`WeatherGlanceWidgets.swift`
- 图标源文件见 [Vernier icon catalog](../assets/vernier-icons/Vernier-Icon-Catalog.html)

## 视觉令牌与文案

| 角色 | 约束 |
| --- | --- |
| 层级 | 温度和当前气象用点阵大字，状态说明用次级文字，注脚只保留单位与时间 |
| 间距 | 20pt/dp 为段基准，细节可用 4/8/12/16 的倍数；不要堆叠大空段 |
| 色彩 | 内容区深平面、细线分隔；信号橙只用于现在、风险和选中等必要状态，浅色和深色信号色不混用 |
| 文案 | 先说事实和时段，再说建议；实测字段写“此刻”，推演写“推演”，缺失时写“待同步” |
| 反馈 | 状态不能只靠颜色表达，选中或风险还要用文字、刻度或图标共同确认 |

## 动效参考

- [Material Shared Axis](https://github.com/material-components/material-components-android/blob/master/docs/theming/Motion.md#shared-axis)
- [Android Compose 动效性能](https://github.com/android/skills/blob/main/jetpack-compose/jetpack-compose-performance/references/animation.md)
- [Emil Kowalski 动效审查](https://github.com/emilkowalski/skills/tree/main/skills/find-animation-opportunities)
