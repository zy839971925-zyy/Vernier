package com.vernierweather.app.data.local

import com.vernierweather.app.domain.model.CityRecord

/**
 * 内置高频中文及海外城市目录：
 * 1. 解决 Open-Meteo Geocoding API 单字符无返回、以及“东京/纽约”等中文别名检索错配问题。
 * 2. 保证冷启动与离线状态下，手选城市与联想搜索 100% 即时可用。
 */
object CityCatalog {

    val defaultCities: List<CityRecord> = listOf(
        CityRecord("shanghai", "上海", "上海市", "中国", 31.2304, 121.4737, "Asia/Shanghai"),
        CityRecord("hangzhou", "杭州", "浙江省", "中国", 30.2741, 120.1551, "Asia/Shanghai"),
        CityRecord("chengdu", "成都", "四川省", "中国", 30.5728, 104.0668, "Asia/Shanghai")
    )

    data class BuiltInEntry(
        val record: CityRecord,
        val aliases: List<String>
    )

    val builtInDirectory: List<BuiltInEntry> = listOf(
        BuiltInEntry(CityRecord("shanghai", "上海", "上海市", "中国", 31.2304, 121.4737, "Asia/Shanghai"), listOf("sh", "shanghai", "沪")),
        BuiltInEntry(CityRecord("beijing", "北京", "北京市", "中国", 39.9042, 116.4074, "Asia/Shanghai"), listOf("bj", "beijing", "京")),
        BuiltInEntry(CityRecord("guangzhou", "广州", "广东省", "中国", 23.1291, 113.2644, "Asia/Shanghai"), listOf("gz", "guangzhou", "穗")),
        BuiltInEntry(CityRecord("shenzhen", "深圳", "广东省", "中国", 22.5431, 114.0579, "Asia/Shanghai"), listOf("sz", "shenzhen")),
        BuiltInEntry(CityRecord("hangzhou", "杭州", "浙江省", "中国", 30.2741, 120.1551, "Asia/Shanghai"), listOf("hz", "hangzhou", "杭")),
        BuiltInEntry(CityRecord("nanjing", "南京", "江苏省", "中国", 32.0603, 118.7969, "Asia/Shanghai"), listOf("nj", "nanjing")),
        BuiltInEntry(CityRecord("suzhou", "苏州", "江苏省", "中国", 31.2989, 120.5853, "Asia/Shanghai"), listOf("suzhou")),
        BuiltInEntry(CityRecord("chengdu", "成都", "四川省", "中国", 30.5728, 104.0668, "Asia/Shanghai"), listOf("cd", "chengdu")),
        BuiltInEntry(CityRecord("chongqing", "重庆", "重庆市", "中国", 29.5630, 106.5516, "Asia/Shanghai"), listOf("cq", "chongqing")),
        BuiltInEntry(CityRecord("wuhan", "武汉", "湖北省", "中国", 30.5928, 114.3055, "Asia/Shanghai"), listOf("wh", "wuhan")),
        BuiltInEntry(CityRecord("xian", "西安", "陕西省", "中国", 34.3416, 108.9398, "Asia/Shanghai"), listOf("xa", "xian", "xi'an")),
        BuiltInEntry(CityRecord("tianjin", "天津", "天津市", "中国", 39.0842, 117.2009, "Asia/Shanghai"), listOf("tj", "tianjin")),
        BuiltInEntry(CityRecord("changsha", "长沙", "湖南省", "中国", 28.2282, 112.9388, "Asia/Shanghai"), listOf("cs", "changsha")),
        BuiltInEntry(CityRecord("qingdao", "青岛", "山东省", "中国", 36.0671, 120.3826, "Asia/Shanghai"), listOf("qd", "qingdao")),
        BuiltInEntry(CityRecord("xiamen", "厦门", "福建省", "中国", 24.4798, 118.0894, "Asia/Shanghai"), listOf("xm", "xiamen")),
        BuiltInEntry(CityRecord("kunming", "昆明", "云南省", "中国", 25.0389, 102.7183, "Asia/Shanghai"), listOf("km", "kunming")),
        BuiltInEntry(CityRecord("harbin", "哈尔滨", "黑龙江省", "中国", 45.8038, 126.5349, "Asia/Shanghai"), listOf("heb", "harbin")),
        BuiltInEntry(CityRecord("shenyang", "沈阳", "辽宁省", "中国", 41.8057, 123.4315, "Asia/Shanghai"), listOf("sy", "shenyang")),
        BuiltInEntry(CityRecord("dalian", "大连", "辽宁省", "中国", 38.9140, 121.6147, "Asia/Shanghai"), listOf("dl", "dalian")),
        BuiltInEntry(CityRecord("zhengzhou", "郑州", "河南省", "中国", 34.7466, 113.6253, "Asia/Shanghai"), listOf("zz", "zhengzhou")),
        BuiltInEntry(CityRecord("jinan", "济南", "山东省", "中国", 36.6512, 117.1201, "Asia/Shanghai"), listOf("jn", "jinan")),
        BuiltInEntry(CityRecord("hefei", "合肥", "安徽省", "中国", 31.8206, 117.2272, "Asia/Shanghai"), listOf("hf", "hefei")),
        BuiltInEntry(CityRecord("fuzhou", "福州", "福建省", "中国", 26.0745, 119.2965, "Asia/Shanghai"), listOf("fz", "fuzhou")),
        BuiltInEntry(CityRecord("ningbo", "宁波", "浙江省", "中国", 29.8683, 121.5440, "Asia/Shanghai"), listOf("nb", "ningbo")),
        BuiltInEntry(CityRecord("sanya", "三亚", "海南省", "中国", 18.2528, 109.5119, "Asia/Shanghai"), listOf("sanya")),
        BuiltInEntry(CityRecord("haikou", "海口", "海南省", "中国", 20.0440, 110.1999, "Asia/Shanghai"), listOf("haikou")),
        BuiltInEntry(CityRecord("lhasa", "拉萨", "西藏", "中国", 29.6500, 91.1000, "Asia/Shanghai"), listOf("lhasa")),
        BuiltInEntry(CityRecord("urumqi", "乌鲁木齐", "新疆", "中国", 43.8256, 87.6168, "Asia/Shanghai"), listOf("urumqi")),
        BuiltInEntry(CityRecord("hongkong", "香港", "香港", "中国", 22.3193, 114.1694, "Asia/Hong_Kong"), listOf("hk", "hong kong")),
        BuiltInEntry(CityRecord("taipei", "台北", "台湾", "中国", 25.0330, 121.5654, "Asia/Taipei"), listOf("taipei")),
        // 常见海外城市（修复 Open-Meteo Geocoding 中文名错配/无结果）
        BuiltInEntry(CityRecord("tokyo", "东京", "东京都", "日本", 35.6762, 139.6503, "Asia/Tokyo"), listOf("tokyo", "dongjing")),
        BuiltInEntry(CityRecord("osaka", "大阪", "大阪府", "日本", 34.6937, 135.5023, "Asia/Tokyo"), listOf("osaka", "daban")),
        BuiltInEntry(CityRecord("kyoto", "京都", "京都府", "日本", 35.0116, 135.7681, "Asia/Tokyo"), listOf("kyoto")),
        BuiltInEntry(CityRecord("seoul", "首尔", "首尔特别市", "韩国", 37.5665, 126.9780, "Asia/Seoul"), listOf("seoul", "shouer")),
        BuiltInEntry(CityRecord("singapore", "新加坡", "新加坡", "新加坡", 1.3521, 103.8198, "Asia/Singapore"), listOf("sg", "singapore")),
        BuiltInEntry(CityRecord("london", "伦敦", "大伦敦", "英国", 51.5072, -0.1276, "Europe/London"), listOf("london", "lundun")),
        BuiltInEntry(CityRecord("paris", "巴黎", "法兰西岛", "法国", 48.8566, 2.3522, "Europe/Paris"), listOf("paris", "bali")),
        BuiltInEntry(CityRecord("newyork", "纽约", "纽约州", "美国", 40.7128, -74.0060, "America/New_York"), listOf("ny", "nyc", "new york", "niuyue")),
        BuiltInEntry(CityRecord("sanfrancisco", "旧金山", "加利福尼亚州", "美国", 37.7749, -122.4194, "America/Los_Angeles"), listOf("sf", "san francisco")),
        BuiltInEntry(CityRecord("sydney", "悉尼", "新南威尔士州", "澳大利亚", -33.8688, 151.2093, "Australia/Sydney"), listOf("sydney", "xini"))
    )

    fun searchLocal(query: String): List<CityRecord> {
        val q = query.trim().lowercase()
        if (q.isEmpty()) return emptyList()
        return builtInDirectory
            .filter { entry ->
                entry.record.name.lowercase().contains(q) ||
                    entry.record.admin1.lowercase().contains(q) ||
                    entry.record.country.lowercase().contains(q) ||
                    entry.aliases.any { it.contains(q) }
            }
            .map { it.record }
    }

    fun nearestCity(lat: Double, lon: Double): CityRecord? {
        var best: CityRecord? = null
        var bestDist = Double.MAX_VALUE
        for (entry in builtInDirectory) {
            val dLat = entry.record.latitude - lat
            val dLon = entry.record.longitude - lon
            val distSq = dLat * dLat + dLon * dLon
            if (distSq < bestDist) {
                bestDist = distSq
                best = entry.record
            }
        }
        return if (bestDist < 0.8) best else null
    }
}
