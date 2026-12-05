# 交互与视觉设计

Vernier 的界面以仪表为核心。大号点阵温度、环形指针和时间带呈现三个尺度：当前读数、日内相位和可浏览的时段。正文与小字使用常规系统字体，点阵集中在重点读数和天气图案上。

## 导航与切页

- 左下角的玻璃球显示当前标签，展开时球心保持在原位，胶囊向右延伸。
- 天气、雷达、城市按固定顺序排列。三个图标同轴居中，选中衬底是一枚移动的圆形玻璃。
- 选中先给出按压和触觉确认，衬底滑向所选图标，随后胶囊回到左下角。点击和横滑复用同一短距离页面转场和共享天光。
- 拖动拨盘与时间轴时优先保障读数跟手。天气和雷达的标签在高频拖动期间直接更新，松手后恢复过渡。
- 玻璃材质来自局部透明填色、曲面高光与描边。设置可调整透明度。背景覆盖整屏，系统导航区沿用同一底色。

## 后续验收关注点

真实观感受屏幕刷新率、设备系统动画设置与系统导航方式影响。优先看明暗主题下的对比度、快点时的中断、滚动时胶囊与正文重叠、拨盘跨午夜时的指针与读数同步，以及触觉的轻重层次。

图标源文件见 [Vernier icon catalog](../assets/vernier-icons/Vernier-Icon-Catalog.html)。

## 动效参考

- [Material Shared Axis](https://github.com/material-components/material-components-android/blob/master/docs/theming/Motion.md#shared-axis)
- [Android Compose 动效性能](https://github.com/android/skills/blob/main/jetpack-compose/jetpack-compose-performance/references/animation.md)
- [Emil Kowalski 动效审查](https://github.com/emilkowalski/skills/tree/main/skills/find-animation-opportunities)
