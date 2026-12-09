package com.vernierweather.app.domain.model

import java.util.Locale
import kotlin.math.roundToInt

object WmoWeatherMapper {

    fun toGlyphType(
        wmoCode: Int,
        isDay: Boolean,
        windSpeedKmh: Double = 0.0,
        precipMm: Double = 0.0
    ): WeatherGlyphType {
        if (windSpeedKmh >= 38.0 && wmoCode in 0..3) {
            return WeatherGlyphType.WINDY_DUST
        }
        return when (wmoCode) {
            0, 1 -> if (isDay) WeatherGlyphType.CLEAR_DAY else WeatherGlyphType.CLEAR_NIGHT
            2 -> if (isDay) WeatherGlyphType.PARTLY_CLOUDY_DAY else WeatherGlyphType.CLOUDY_NIGHT
            3 -> WeatherGlyphType.OVERCAST
            45, 48 -> WeatherGlyphType.FOG_HAZE
            51, 53, 55, 56, 57 -> WeatherGlyphType.LIGHT_RAIN
            61, 80 -> if (precipMm >= 4.0) WeatherGlyphType.HEAVY_RAIN else WeatherGlyphType.LIGHT_RAIN
            63, 65, 81, 82 -> WeatherGlyphType.HEAVY_RAIN
            66, 67 -> WeatherGlyphType.SLEET
            71, 73, 75, 77, 85, 86 -> WeatherGlyphType.SNOW
            95, 96, 99 -> WeatherGlyphType.THUNDERSTORM
            else -> if (isDay) WeatherGlyphType.PARTLY_CLOUDY_DAY else WeatherGlyphType.CLOUDY_NIGHT
        }
    }

    fun toChineseShortName(wmoCode: Int, isDay: Boolean): String = when (wmoCode) {
        0, 1 -> if (isDay) "晴" else "晴夜"
        2 -> if (isDay) "晴间多云" else "多云夜"
        3 -> "阴"
        45 -> "雾"
        48 -> "冻雾"
        51 -> "毛毛雨"
        53 -> "细雨"
        55 -> "浓毛毛雨"
        56, 57 -> "冻毛毛雨"
        61 -> "小雨"
        63 -> "中雨"
        65 -> "大雨"
        66, 67 -> "冻雨"
        71 -> "小雪"
        73 -> "中雪"
        75 -> "大雪"
        77 -> "米雪"
        80 -> "阵雨"
        81 -> "中阵雨"
        82 -> "强阵雨"
        85, 86 -> "阵雪"
        95 -> "雷阵雨"
        96, 99 -> "雷雨冰雹"
        else -> if (isDay) "多云" else "多云夜"
    }

    fun windDirectionZh(degrees: Int): String {
        val norm = ((degrees % 360) + 360) % 360
        return when {
            norm < 23 || norm >= 338 -> "北"
            norm < 68 -> "东北"
            norm < 113 -> "东"
            norm < 158 -> "东南"
            norm < 203 -> "南"
            norm < 248 -> "西南"
            norm < 293 -> "西"
            else -> "西北"
        }
    }

    fun toBeaufortScale(windKmh: Double): Int = when {
        windKmh < 1.0 -> 0
        windKmh < 6.0 -> 1
        windKmh < 12.0 -> 2
        windKmh < 20.0 -> 3
        windKmh < 29.0 -> 4
        windKmh < 39.0 -> 5
        windKmh < 50.0 -> 6
        windKmh < 62.0 -> 7
        windKmh < 75.0 -> 8
        windKmh < 89.0 -> 9
        windKmh < 103.0 -> 10
        windKmh < 118.0 -> 11
        else -> 12
    }

    fun formatWind(windKmh: Double, windDirDeg: Int, unit: WindUnit): String {
        val beaufort = toBeaufortScale(windKmh)
        if (beaufort == 0 && unit == WindUnit.BEAUFORT) return "静风"
        val dir = windDirectionZh(windDirDeg)
        return when (unit) {
            WindUnit.BEAUFORT -> "${dir}风 ${beaufort} 级"
            WindUnit.KMH -> "$dir ${windKmh.roundToInt()} km/h"
            WindUnit.MS -> "$dir ${"%.1f".format(Locale.US, windKmh / 3.6)} m/s"
        }
    }

    fun formatTempNumber(tempC: Double, unit: TempUnit): Int = when (unit) {
        TempUnit.CELSIUS -> tempC.roundToInt()
        TempUnit.FAHRENHEIT -> (tempC * 9.0 / 5.0 + 32.0).roundToInt()
    }

    fun aqiLabelZh(usAqi: Int): String = when {
        usAqi <= 50 -> "优"
        usAqi <= 100 -> "良"
        usAqi <= 150 -> "轻度污染"
        usAqi <= 200 -> "中度污染"
        usAqi <= 300 -> "重度污染"
        else -> "严重污染"
    }

    fun uvLabelZh(uv: Double): String = when {
        uv < 3.0 -> "弱"
        uv < 6.0 -> "中等"
        uv < 8.0 -> "强"
        uv < 11.0 -> "甚强"
        else -> "极强"
    }

    fun dewPointLabelZh(dewC: Double): String = when {
        dewC < 10.0 -> "空气干爽"
        dewC < 16.0 -> "湿润舒适"
        dewC < 20.0 -> "略感潮湿"
        else -> "闷热潮湿"
    }

    fun visibilityLabelZh(visKm: Double): String = when {
        visKm >= 15.0 -> "通透极佳"
        visKm >= 8.0 -> "清晰良好"
        visKm >= 3.0 -> "轻度朦胧"
        else -> "浓雾受限"
    }

    /**
     * 内嵌于时间带顶栏的极简一行趋势研判（彻底与右侧“体感 xx°”解耦，不重复复述体感温差）：
     * 返回 Pair(文案, 是否高优告警/降水态)
     */
    fun buildInstrumentNote(
        slot: HourlyWeatherSlot,
        todayHighC: Double?,
        todayLowC: Double?,
        unit: TempUnit,
        upcomingSlots: List<HourlyWeatherSlot> = emptyList(),
        aqi: AirQualitySnapshot? = null
    ): Pair<String, Boolean> {
        val tempDisp = formatTempNumber(slot.tempC, unit)
        val beaufort = toBeaufortScale(slot.windSpeedKmh)
        val swing = if (todayHighC != null && todayLowC != null) (todayHighC - todayLowC).roundToInt() else null
        fun precipCode(code: Int) = code in 51..67 || code in 71..77 || code in 80..86 || code in 95..99
        fun dayPrefix(next: HourlyWeatherSlot) = when (next.dayOffset) {
            slot.dayOffset -> ""
            0 -> "今日 "
            1 -> "明日 "
            2 -> "后日 "
            else -> "${next.dayOffset - slot.dayOffset} 天后 "
        }
        val isRainingNow = slot.precipMm >= 0.1 || precipCode(slot.weatherCode)

        if (slot.weatherCode in 95..99) return "局地伴有雷电与阵风，留意躲避" to true
        if (slot.tempC <= 1.0 && ((slot.precipProbPercent ?: 0) >= 35 || slot.weatherCode == 48)) {
            return "近地面 ${tempDisp}°，路面留意结冰" to true
        }
        if (slot.weatherCode in 45..48) return "能见度偏低，路面多雾留意行车" to true

        if (isRainingNow && upcomingSlots.isNotEmpty()) {
            val stopSlot = upcomingSlots.take(12).firstOrNull {
                it.precipMm < 0.1 && (it.precipProbPercent ?: 0) < 35 && !precipCode(it.weatherCode)
            }
            return if (stopSlot != null) {
                "降水预计 ${dayPrefix(stopSlot)}${stopSlot.displayTime} 前后停歇" to true
            } else {
                "未来数小时持续有雨，外出备伞" to true
            }
        }

        val upcomingRain = upcomingSlots.take(12).firstOrNull {
            (it.precipProbPercent ?: 0) >= 45 || it.precipMm >= 0.2
        }
        if (upcomingRain != null) {
            val change = if (precipCode(upcomingRain.weatherCode)) {
                "可能转" + toChineseShortName(upcomingRain.weatherCode, upcomingRain.isDay)
            } else "有降水可能"
            return "${dayPrefix(upcomingRain)}${upcomingRain.displayTime} 前后${change}，建议带伞" to true
        }

        if (aqi != null && aqi.usAqi > 100) {
            return "空气${aqiLabelZh(aqi.usAqi)}（AQI ${aqi.usAqi}），减少户外剧烈活动" to true
        }
        if (slot.tempC <= 12.0 && beaufort >= 4) {
            return "${windDirectionZh(slot.windDirDeg)}风 ${beaufort} 级，外出注意防风" to false
        }
        if (slot.tempC >= 28.0 && (slot.humidityPercent ?: 0) >= 70) {
            return "湿热明显，外出注意防暑补水" to false
        }
        if ((slot.uvIndex ?: 0.0) >= 7.0 && slot.isDay) return "紫外线较强，午间注意防晒" to false
        if (swing != null && swing >= 10) return "日温差 ${swing}°，早晚留意添衣" to false
        if (upcomingSlots.isEmpty()) return "暂无后续逐时数据" to false
        return (if (slot.isDay) "未来 12 小时天气平稳，适宜出行" else "夜间天气平稳，无明显降水") to false
    }
}
