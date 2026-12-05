# 技术架构

Vernier 使用单 Activity、Jetpack Compose 和 Material 3。Android 正式包名为 `com.vernierweather.app`，仍保留部分 `Konghou` 内部类名与资源名，以维持现有调用关系。

| 路径（相对于 `app/src/main/java/com/vernierweather/app`） | 职责 |
| --- | --- |
| `KonghouApp.kt`、`MainActivity.kt` | 装配依赖、处理权限、主题入口、三页切换、系统栏 |
| `ui/WeatherViewModel.kt` | 以 StateFlow 管理天气、城市、时段、雷达与设置 |
| `data/repository/WeatherRepository.kt` | 获取天气和雷达数据、组装界面模型、缓存和降级 |
| `data/remote/` | Open-Meteo API、RainViewer API、雷达底图 |
| `data/location/`、`data/local/` | Android 定位、地名回退、城市目录、DataStore、应用目录天气缓存 |
| `domain/` | 领域模型、天气码映射、雷达研判 |
| `core/feedback/` | 连续拨盘坐标、刻度吸附、声触反馈 |
| `core/optics/`、`core/matrix/` | 物理天空色彩与天气点阵 |
| `ui/components/`、`ui/theme/` | Canvas、绘制缓存、共享背景、玻璃与仪表组件 |
| `widget/` | Glance 小组件和后台刷新 |

## 数据与状态

```mermaid
flowchart LR
    A["城市或系统定位"] --> B["WeatherViewModel"]
    B --> C["WeatherRepository"]
    C --> D["网络与本地缓存"]
    D --> C
    C --> B
    B --> E["Compose 与小组件"]
```

天气、空气质量、地理底图和雷达的刷新各有独立状态。天气缓存按城市存储；从实况和预报组装雷达时间轴，实况缺失时允许仅展示推演，网络不可用时进入降级。未来雷达图是模型降水的空间表达，不能当作实况观测。

## 绘制和交互

- `MainActivity` 持有共享天空背景，页面容器在其上进行方向性过渡。每个标签页以稳定键保存页面状态。
- `MinimalBottomBar` 把胶囊宽度与图标位置交给布局，把透明度和选中玻璃交给绘制。主内容可滚到悬浮导航下方，末尾留有安全滚动距离。
- `DialPhysicsController` 分离连续位置与已提交时段。拨盘、时间带、点阵、天空同步读取相应状态；`TabSwipe` 让已经消费位移的子组件优先处理手势。
- 雷达波形在帧数据变化时预计算高度，拨盘的逐帧值通过 `snapshotFlow` 推进绘制位置。回放按帧间时间插值。
- 产品内动效、环境动效、玻璃强度、声效与触觉可独立调节，相关状态写入 DataStore。

## 常用修改入口

新增设置应同步更新领域偏好、DataStore、ViewModel 与 `SettingsSheet`。调整天气图案优先改 `core/matrix` 和相关资源；调整天气卡主要在 `ui/now` 与 `ui/components`。更换数据源时维护缓存契约，并更新应用内署名及数据文档。
