# 数据与隐私

## 权限与数据去向

- **Android**：联网（`INTERNET`）、网络状态、粗/精确定位（`ACCESS_COARSE_LOCATION` / `ACCESS_FINE_LOCATION`）。定位只有在用户授权后才读取；手选城市可独立使用，不依赖定位。
- **iOS**：定位由用户触发（`requestWhenInUseAuthorization` + `requestLocation`，15 秒超时）。坐标在持久化/请求前会做精度处理，但天气请求仍按实际经纬度发给服务。
- 请求天气/空气质量时把经纬度（或城市查询词）发给 Open-Meteo；地名反查把经纬度发给系统 Geocoder、Nominatim 或 BigDataCloud（Android 兜底）；雷达底图与瓦片请求包含瓦片坐标。网络服务可见客户端连接信息。

| 服务 | 使用内容 | 备注 |
| --- | --- | --- |
| [Open-Meteo](https://open-meteo.com/) | 天气、预报、空气质量；地理编码城市搜索 | 无需 API Key |
| [RainViewer](https://www.rainviewer.com/api.html) | 实况雷达时间轴与瓦片 | 未来时段为模型推演 |
| [Esri](https://www.esri.com/en-us/legal/terms/data-attributions) / [OpenStreetMap](https://www.openstreetmap.org/copyright) | 雷达底图（主/兜底） | 见各自瓦片与署名政策 |
| Android Geocoder / [Nominatim](https://operations.osmfoundation.org/policies/nominatim/) / [BigDataCloud](https://www.bigdatacloud.com/) / CoreLocation CLGeocoder | 经纬度反查地名 | 按设备与回退结果而定 |

## 定位精度与显示规则

- 只有定位新鲜（Android ≤90 秒、iOS ≤60 秒）且水平精度 ≤200 米时，才显示区县与路名；否则只显示城市或坐标。旧缓存定位不会再产生区名，避免跨区误标。
- 地名可以到路段，但气象数值仍是 Open-Meteo 约 9–11 km 网格插值。文档与界面不得宣称路级气象；未来降水「推演」不得描述为实况观测。
- 网格精度与实况的区分要在界面上可见（雷达页把实况与推演分开标注）。

## 本地存储

- Android：DataStore 存偏好，天气缓存存应用目录（`WeatherCacheStore`）；iOS 以内存缓存与系统缓存为主，底图/瓦片走 `URLCache`。
- 清除应用数据会移除设备上的本地缓存与设置。Android 当前 Manifest 启用了系统自动备份，备份行为取决于设备与系统策略。
- 当前应用不含账号/云同步功能；README 与 Release 不分发任何用户数据。

## 署名与使用条件

- 天气与空气质量数据 © **Open-Meteo**（CC BY 4.0 数据许可，服务条款另行适用）。
- 雷达数据 © **RainViewer**（公共接口有使用范围与署名要求，见其 API 文档）。
- 底图 © **Esri** 与 © **OpenStreetMap contributors**，按请求返回来源署名；OSM 瓦片与 Nominatim 有独立用量策略（[瓦片策略](https://operations.osmfoundation.org/policies/tiles/)、[Nominatim 策略](https://operations.osmfoundation.org/policies/nominatim/)）。
- 改动数据源、扩大分发规模或对外运营时，维护者应核对最新服务条款与界面署名。离线降级展示必须能与实况区分。
