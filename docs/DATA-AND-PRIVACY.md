# 数据与隐私

## 数据去向

应用可在用户授权后读取 Android 系统提供的大致或精确位置。手选城市可独立使用。为请求对应地点的数据，应用会把经纬度或地名发送给相关服务；地图和雷达请求还会包含瓦片坐标，网络服务可看到客户端连接信息。

| 服务 | 使用内容 |
| --- | --- |
| [Open-Meteo](https://open-meteo.com/) | 以经纬度获取天气和空气质量，以查询词获取地名匹配 |
| [RainViewer](https://www.rainviewer.com/api.html) | 实况雷达时间轴和瓦片 |
| [Esri](https://www.esri.com/en-us/legal/terms/data-attributions) 与 [OpenStreetMap](https://www.openstreetmap.org/copyright) | 雷达底图及回退 |
| Android Geocoder、[Nominatim](https://operations.osmfoundation.org/policies/nominatim/) 与 [BigDataCloud](https://www.bigdatacloud.com/) | 用经纬度反查位置名称，具体路径视设备与回退结果而定 |

保存城市和设置使用 DataStore，天气数据存于应用目录，地图数据可使用磁盘缓存。清除应用数据会移除应用在设备上保存的这些内容。当前 Manifest 启用了 Android Backup，系统备份行为取决于设备、账号配置和系统策略。

## 署名和使用条件

- Weather and air-quality data by **Open-Meteo**。服务条款与 [CC BY 4.0 数据许可](https://creativecommons.org/licenses/by/4.0/) 分开适用。应用对数据有本地计算、筛选与可视化。
- Radar data by **RainViewer**。公共接口有使用范围和署名要求，见其 API 文档。
- Basemap credits **Esri** and **© OpenStreetMap contributors**，视请求返回来源而定。OpenStreetMap 公共瓦片与地理编码服务有独立用量策略。见 [瓦片策略](https://operations.osmfoundation.org/policies/tiles/) 和 [Nominatim 策略](https://operations.osmfoundation.org/policies/nominatim/)。
- 改动服务、扩大分发规模或对外运营时，维护者应核对最新服务条款和现有界面署名。未来降水推演和离线降级展示应始终能与实况区分。
