package com.vernierweather.app.ui.components

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.draw.clip
import androidx.compose.foundation.Canvas
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.vernierweather.app.data.provider.MinutelyPrecipitationPoint
import com.vernierweather.app.data.provider.WeatherAlertItem
import com.vernierweather.app.data.provider.WeatherDataProvenance
import com.vernierweather.app.data.provider.WeatherProviderId
import com.vernierweather.app.domain.model.AirQualitySnapshot
import com.vernierweather.app.domain.model.DailyWeatherSummary
import com.vernierweather.app.domain.model.HourlyWeatherSlot
import com.vernierweather.app.domain.model.LifestyleIndexItem
import com.vernierweather.app.domain.model.TempUnit
import com.vernierweather.app.domain.model.WeatherDataSourceMode
import com.vernierweather.app.domain.model.WmoWeatherMapper
import com.vernierweather.app.ui.theme.KonghouTheme
import com.vernierweather.app.ui.theme.LocalVernierEffects
import androidx.compose.animation.core.snap
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sin

private data class ResolvedSunState(
    val isDaylight: Boolean,
    val phase: String, // "day" | "predawn" | "postsunset"
    val progress: Float,
    val daylightMins: Int,
    val riseStr: String,
    val noonStr: String,
    val setStr: String,
    val moonPhaseName: String? = null,
    val moonriseStr: String? = null,
    val moonsetStr: String? = null
)

private fun resolveSunState(
    activeSlot: HourlyWeatherSlot,
    isNow: Boolean,
    dailySummaries: List<DailyWeatherSummary>,
    timezoneId: String
): ResolvedSunState? {
    if (dailySummaries.isEmpty()) return null
    val validSunDays = dailySummaries.filter {
        it.sunriseEpoch != null && it.sunsetEpoch != null && it.sunriseEpoch > 0L && it.sunsetEpoch > 0L
    }
    if (validSunDays.isEmpty()) return null
    val zone = runCatching { ZoneId.of(timezoneId) }.getOrDefault(ZoneId.of("Asia/Shanghai"))
    val nowSec = Instant.now().epochSecond
    val refEpoch = if (isNow && abs(nowSec - activeSlot.epochSeconds) < 3600L) nowSec else activeSlot.epochSeconds
    val refZdt = Instant.ofEpochSecond(refEpoch).atZone(zone)
    val refDate = refZdt.toLocalDate()
    val refMinOfDay = refZdt.hour * 60f + refZdt.minute + refZdt.second / 60f

    // 优先按目标城市当地日历日精确匹配 daily 记录，杜绝跨日/缓存时硬编码 dailies[0] 导致白天误显夜行轨迹
    var matchedExact = false
    val dayRec = validSunDays.firstOrNull { d ->
        val rise = d.sunriseEpoch ?: return@firstOrNull false
        val set = d.sunsetEpoch ?: return@firstOrNull false
        val midDate = Instant.ofEpochSecond((rise + set) / 2L).atZone(zone).toLocalDate()
        (midDate == refDate).also { if (it) matchedExact = true }
    } ?: validSunDays.first()

    val dayRiseEpoch = dayRec.sunriseEpoch ?: return null
    val daySetEpoch = dayRec.sunsetEpoch ?: return null
    val riseZdt = Instant.ofEpochSecond(dayRiseEpoch).atZone(zone)
    val setZdt = Instant.ofEpochSecond(daySetEpoch).atZone(zone)
    val riseMin = riseZdt.hour * 60f + riseZdt.minute + riseZdt.second / 60f
    var setMin = setZdt.hour * 60f + setZdt.minute + setZdt.second / 60f
    if (setMin <= riseMin) setMin += 1440f

    val dayDurMin = max(1f, setMin - riseMin)
    val noonMin = ((riseMin + dayDurMin * 0.5f).roundToInt() % 1440 + 1440) % 1440

    val isDaylight: Boolean
    val rawProg: Float
    if (matchedExact && daySetEpoch > dayRiseEpoch) {
        isDaylight = refEpoch in dayRiseEpoch..daySetEpoch
        rawProg = (refEpoch - dayRiseEpoch).toFloat() / (daySetEpoch - dayRiseEpoch).toFloat()
    } else {
        isDaylight = refMinOfDay in riseMin..setMin
        rawProg = (refMinOfDay - riseMin) / dayDurMin
    }

    val phase = when {
        isDaylight -> "day"
        rawProg < 0f -> "predawn"
        else -> "postsunset"
    }

    val moonriseStr = dayRec.moonriseEpoch?.takeIf { it > 0L }?.let { ep ->
        val mz = Instant.ofEpochSecond(ep).atZone(zone)
        "%02d:%02d".format(Locale.US, mz.hour, mz.minute)
    }
    val moonsetStr = dayRec.moonsetEpoch?.takeIf { it > 0L }?.let { ep ->
        val mz = Instant.ofEpochSecond(ep).atZone(zone)
        "%02d:%02d".format(Locale.US, mz.hour, mz.minute)
    }

    return ResolvedSunState(
        isDaylight = isDaylight,
        phase = phase,
        progress = rawProg.coerceIn(0f, 1f),
        daylightMins = dayDurMin.roundToInt(),
        riseStr = "%02d:%02d".format(Locale.US, riseZdt.hour, riseZdt.minute),
        noonStr = "%02d:%02d".format(Locale.US, noonMin / 60, noonMin % 60),
        setStr = "%02d:%02d".format(Locale.US, setZdt.hour, setZdt.minute),
        moonPhaseName = dayRec.moonPhaseName?.takeIf { it.isNotBlank() },
        moonriseStr = moonriseStr,
        moonsetStr = moonsetStr
    )
}

/**
 * 首屏之下的去卡片化精密仪器面板（与顶部表盘/时间带/点阵屏 100% 同源）：
 * 01 / 精密天体地平仪（180° 60 放射刻度 + 25 点内轨 + 游标针与点阵日轮 + 发丝地平线）
 * 02 / 2×3 开放式发丝传感阵（6 项专属物理微仪表 + KonghouMatrix 26sp 主读数，彻底消灭进度条）
 * 03 / 无框 7 日精密垂直刻度温差带（Micro-Tick Range Strip + 今日实心竖针游标）
 */
@Composable
fun AtmosphericInstrumentSection(
    activeSlot: HourlyWeatherSlot,
    currentTempC: Double,
    timezoneId: String,
    dailySummaries: List<DailyWeatherSummary>,
    airQuality: AirQualitySnapshot?,
    tempUnit: TempUnit,
    isNow: Boolean = true,
    stepOffset: Int = 0,
    isScrubbing: Boolean = false,
    accentColor: Color = KonghouTheme.colors.signalAccent,
    modifier: Modifier = Modifier,
    lifestyleIndices: List<LifestyleIndexItem> = emptyList(),
    provenance: WeatherDataProvenance? = null,
    dataSourceMode: WeatherDataSourceMode = WeatherDataSourceMode.OPEN_METEO_ONLY,
    fetchedAtEpochSeconds: Long = 0L,
    isCachedOffline: Boolean = false
) {
    val colors = KonghouTheme.colors
    val motionEnabled = LocalVernierEffects.current.motionEnabled
    val settleStiffness = if (isScrubbing) 1600f else 460f

    val sunState = remember(activeSlot.epochSeconds, isNow, dailySummaries, timezoneId) {
        resolveSunState(activeSlot, isNow, dailySummaries, timezoneId)
    }

    Column(modifier = modifier.fillMaxWidth()) {
        // ==================== 01 / 精密天体地平仪 ====================
        if (sunState != null) {
            Spacer(modifier = Modifier.height(20.dp))

            val sunTitle = when {
                sunState.isDaylight -> "日行轨迹"
                sunState.phase == "predawn" -> "黎明待升"
                else -> "夜行轨迹"
            }
            val daylightMeta = "白昼 ${sunState.daylightMins / 60}h ${sunState.daylightMins % 60}m"
            val sunMeta = if (!sunState.moonPhaseName.isNullOrBlank()) {
                "$daylightMeta · ${sunState.moonPhaseName}"
            } else {
                daylightMeta
            }
            SectionSilkscreenHeader(
                title = sunTitle,
                meta = sunMeta
            )

            val animSunProg by animateFloatAsState(
                targetValue = sunState.progress,
                animationSpec = if (motionEnabled) spring(dampingRatio = Spring.DampingRatioNoBouncy, stiffness = settleStiffness) else snap(),
                label = "sunProg"
            )

            SolarHorizonCanvas(
                progress = animSunProg,
                isDaylight = sunState.isDaylight,
                phase = sunState.phase
            )

            Row(
                modifier = Modifier.fillMaxWidth().padding(top = 6.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "日出 ${sunState.riseStr}",
                    style = KonghouTheme.tabularNumberStyle.copy(
                        fontSize = 12.sp, fontWeight = FontWeight.Medium, color = colors.ink
                    )
                )
                Text(
                    text = "正午 ${sunState.noonStr}",
                    style = KonghouTheme.tabularNumberStyle.copy(fontSize = 11.sp, color = colors.sub)
                )
                Text(
                    text = "日落 ${sunState.setStr}",
                    style = KonghouTheme.tabularNumberStyle.copy(
                        fontSize = 12.sp, fontWeight = FontWeight.Medium, color = colors.ink
                    )
                )
            }
            if (!sunState.moonPhaseName.isNullOrBlank() || sunState.moonriseStr != null || sunState.moonsetStr != null) {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(top = 4.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = sunState.moonPhaseName?.let { "月相 $it" } ?: "",
                        style = KonghouTheme.tabularNumberStyle.copy(fontSize = 10.5.sp, color = colors.sub)
                    )
                    val moonTimes = listOfNotNull(
                        sunState.moonriseStr?.let { "月出 $it" },
                        sunState.moonsetStr?.let { "月落 $it" }
                    ).joinToString(" · ")
                    if (moonTimes.isNotEmpty()) {
                        Text(
                            text = moonTimes,
                            style = KonghouTheme.tabularNumberStyle.copy(fontSize = 10.5.sp, color = colors.sub)
                        )
                    }
                }
            }
            Spacer(modifier = Modifier.height(22.dp))
        }

        // ==================== 02 / 2×3 开放式发丝传感阵 ====================
        Spacer(modifier = Modifier.height(20.dp))

        val sensorMeta = when {
            isNow -> "实时传感"
            stepOffset > 0 -> "${activeSlot.displayTime} · +${stepOffset}h 预报"
            else -> "${activeSlot.displayTime} · ${stepOffset}h 回看"
        }
        SectionSilkscreenHeader(title = "环境传感", meta = sensorMeta)

        val rawFeelsDelta = (activeSlot.apparentTempC - activeSlot.tempC).toFloat()
        val feelsDiffInt = rawFeelsDelta.roundToInt()
        val feelsDisp = WmoWeatherMapper.formatTempNumber(activeSlot.apparentTempC, tempUnit)
        val feelsDeltaTag = when {
            feelsDiffInt > 0 -> "+${feelsDiffInt}°"
            feelsDiffInt < 0 -> "${feelsDiffInt}°"
            else -> "±0°"
        }
        val feelsNote = when {
            rawFeelsDelta <= -1.5f -> "风寒偏冷"
            rawFeelsDelta >= 1.5f -> "湿热偏暖"
            else -> "与实测温度接近"
        }

        val hasUv = activeSlot.uvIndex != null
        val uv = (activeSlot.uvIndex ?: 0.0).toFloat()
        val hasVis = activeSlot.visibilityMeters != null
        val visKm = ((activeSlot.visibilityMeters ?: 0.0) / 1000.0).toFloat()
        val visText = if (!hasVis) "—" else if (visKm >= 10f) "${visKm.roundToInt()}" else "%.1f".format(Locale.US, visKm)
        val hasDew = activeSlot.dewPointC != null
        val dewC = (activeSlot.dewPointC ?: 0.0).toFloat()
        val dewDisp = if (hasDew) WmoWeatherMapper.formatTempNumber(activeSlot.dewPointC!!, tempUnit) else null
        val dewZone = when {
            dewC < 10f -> "干爽"
            dewC < 16f -> "舒适"
            dewC < 21f -> "潮湿"
            else -> "闷热"
        }
        val pressureHpa = activeSlot.surfacePressureHpa?.toFloat() ?: 1013f
        val hasPressure = activeSlot.surfacePressureHpa != null
        val pressureInt = pressureHpa.roundToInt()
        val pressureNote = if (!hasPressure) "待同步" else when {
            pressureInt < 1005 -> "偏低 · 气旋趋近"
            pressureInt > 1020 -> "偏高 · 大气稳定"
            else -> "正常 · 气压平稳"
        }

        val animFeels by animateFloatAsState(
            targetValue = rawFeelsDelta,
            animationSpec = if (motionEnabled) spring(Spring.DampingRatioNoBouncy, settleStiffness) else snap(),
            label = "feels"
        )
        val animUv by animateFloatAsState(
            targetValue = uv,
            animationSpec = if (motionEnabled) spring(Spring.DampingRatioNoBouncy, if (isScrubbing) 1600f else 580f) else snap(),
            label = "uv"
        )
        val animAqi by animateFloatAsState(
            targetValue = (airQuality?.usAqi ?: 0).toFloat(),
            animationSpec = if (motionEnabled) spring(Spring.DampingRatioNoBouncy, settleStiffness) else snap(),
            label = "aqi"
        )
        val animPres by animateFloatAsState(
            targetValue = pressureHpa,
            animationSpec = if (motionEnabled) spring(Spring.DampingRatioNoBouncy, if (isScrubbing) 1600f else 340f) else snap(),
            label = "pres"
        )
        val animVis by animateFloatAsState(
            targetValue = visKm,
            animationSpec = if (motionEnabled) spring(Spring.DampingRatioNoBouncy, settleStiffness) else snap(),
            label = "vis"
        )
        val animDew by animateFloatAsState(
            targetValue = dewC,
            animationSpec = if (motionEnabled) spring(Spring.DampingRatioNoBouncy, settleStiffness) else snap(),
            label = "dew"
        )
        val gustsKmh = activeSlot.windGustsKmh?.toFloat()
        val cloudPctF = (activeSlot.cloudCoverPercent ?: 0).toFloat()
        val hasGusts = activeSlot.windGustsKmh != null
        val hasCloud = activeSlot.cloudCoverPercent != null
        val gustInt = gustsKmh?.roundToInt() ?: 0
        val gustNote = when {
            !hasGusts -> "待同步"
            gustInt < 20 -> "平缓"
            gustInt < 40 -> "一阵风"
            else -> "强劲阵风"
        }
        val cloudInt = activeSlot.cloudCoverPercent ?: 0
        val cloudNote = when {
            !hasCloud -> "待同步"
            cloudInt < 20 -> "晴空"
            cloudInt < 50 -> "多云"
            cloudInt < 80 -> "多云阴"
            else -> "云蔽天"
        }
        val animGust by animateFloatAsState(
            targetValue = gustsKmh ?: 0f,
            animationSpec = if (motionEnabled) spring(Spring.DampingRatioNoBouncy, settleStiffness) else snap(),
            label = "gust"
        )
        val animCloud by animateFloatAsState(
            targetValue = cloudPctF,
            animationSpec = if (motionEnabled) spring(Spring.DampingRatioNoBouncy, settleStiffness) else snap(),
            label = "cloud"
        )
        val hasSolar = activeSlot.shortwaveWm2 != null
        val solarWm2 = activeSlot.shortwaveWm2?.toFloat()
        val solarInt = solarWm2?.roundToInt() ?: 0
        val solarNote = when {
            !hasSolar -> "待同步"
            solarInt < 50 -> "微弱 · 夜间或厚云"
            solarInt < 300 -> "柔和 · 散射为主"
            solarInt < 700 -> "较强 · 晴朗日照"
            else -> "强烈 · 峰值辐照"
        }
        val animSolar by animateFloatAsState(
            targetValue = solarWm2 ?: 0f,
            animationSpec = if (motionEnabled) spring(Spring.DampingRatioNoBouncy, settleStiffness) else snap(),
            label = "solar"
        )
        val animPrecip by animateFloatAsState(
            targetValue = activeSlot.precipMm.toFloat(),
            animationSpec = if (motionEnabled) spring(Spring.DampingRatioNoBouncy, settleStiffness) else snap(),
            label = "precipSlot"
        )

        // Row 1: 体感温度 | 紫外线
        InstrumentGridRow {
            SensorCell(
                title = "体感温度",
                subTag = feelsDeltaTag,
                value = "${feelsDisp}°",
                unit = "",
                note = feelsNote,
                isRightCol = false,
                modifier = Modifier.weight(1f)
            ) { FeelsLikeVernierCanvas(deltaC = animFeels) }


            SensorCell(
                title = "紫外线",
                subTag = "",
                value = if (hasUv) (if (uv >= 11f) "11+" else "${uv.roundToInt()}") else "—",
                unit = if (hasUv) WmoWeatherMapper.uvLabelZh(activeSlot.uvIndex!!) else "",
                note = if (!hasUv) "待同步" else if (uv >= 6f) "午间减少直晒" else "日照强度适中",
                isRightCol = true,
                modifier = Modifier.weight(1f)
            ) { UvDotMatrixCanvas(uvVal = if (hasUv) animUv else null) }
        }

        // Row 2: 空气质量 | 海平面气压
        InstrumentGridRow {
            val aqiSubTag = airQuality?.let { aq ->
                listOfNotNull(
                    aq.aqiStandard?.takeIf { it.isNotBlank() },
                    "PM2.5 ${aq.pm25.roundToInt()}"
                ).joinToString(" · ")
            } ?: "PM2.5 --"
            val aqiUnit = airQuality?.primaryPollutant
                ?.takeIf { it.isNotBlank() }
                ?.let { "AQI · $it" }
                ?: "AQI"
            val aqiNote = airQuality?.let { aq ->
                val level = aq.aqiCategory?.takeIf { it.isNotBlank() }
                    ?: WmoWeatherMapper.aqiLabelZh(aq.usAqi)
                val pol = aq.primaryPollutant?.takeIf { it.isNotBlank() }?.let { " · 首要 $it" } ?: ""
                "$level$pol"
            } ?: "待同步"
            SensorCell(
                title = "空气质量",
                subTag = aqiSubTag,
                value = airQuality?.usAqi?.toString() ?: "--",
                unit = aqiUnit,
                note = aqiNote,
                isRightCol = false,
                modifier = Modifier.weight(1f)
            ) { AqiStepGaugeCanvas(aqiVal = if (airQuality != null) animAqi else null) }


            SensorCell(
                title = "海平面气压",
                subTag = "",
                value = if (hasPressure) "$pressureInt" else "--",
                unit = "hPa",
                note = pressureNote,
                isRightCol = true,
                modifier = Modifier.weight(1f)
            ) { BarometerScaleCanvas(hpa = if (hasPressure) animPres else null) }
        }

        // Row 3: 能见度 | 露点温度
        InstrumentGridRow {
            SensorCell(
                title = "能见度",
                subTag = "",
                value = visText,
                unit = if (hasVis) "km" else "",
                note = if (hasVis) WmoWeatherMapper.visibilityLabelZh(activeSlot.visibilityMeters!! / 1000.0) else "待同步",
                isRightCol = false,
                modifier = Modifier.weight(1f)
            ) { VisibilityOpticalCanvas(visKm = if (hasVis) animVis else null) }


            SensorCell(
                title = "露点温度",
                subTag = "",
                value = dewDisp?.let { "${it}°" } ?: "—",
                unit = "",
                note = if (hasDew) WmoWeatherMapper.dewPointLabelZh(activeSlot.dewPointC!!) else "待同步",
                isRightCol = true,
                modifier = Modifier.weight(1f)
            ) { DewPointZoneCanvas(dewC = if (hasDew) animDew else null) }
        }

        // Row 4: 阵风 | 云量
        InstrumentGridRow {
            SensorCell(
                title = "阵风",
                subTag = "",
                value = if (hasGusts) "${gustInt}" else "--",
                unit = "km/h",
                note = gustNote,
                isRightCol = false,
                modifier = Modifier.weight(1f)
            ) { GustScaleCanvas(gustKmh = if (hasGusts) animGust else null) }

            SensorCell(
                title = "云量",
                subTag = "",
                value = if (hasCloud) "${cloudInt}" else "--",
                unit = "%",
                note = cloudNote,
                isRightCol = true,
                modifier = Modifier.weight(1f)
            ) { CloudStepCanvas(cloudPct = if (hasCloud) animCloud else null) }
        }

        // Row 5: 太阳辐射 | 降水量
        InstrumentGridRow {
            SensorCell(
                title = "太阳辐射",
                subTag = "",
                value = if (hasSolar) "$solarInt" else "--",
                unit = if (hasSolar) "W/m²" else "",
                note = solarNote,
                isRightCol = false,
                modifier = Modifier.weight(1f)
            ) { SolarRadiationCanvas(wm2 = if (hasSolar) animSolar else null) }

            val precipTypeTag = activeSlot.precipType?.takeIf { it.isNotBlank() }?.let { raw ->
                when (raw.lowercase(Locale.US)) {
                    "rain" -> "降雨"
                    "snow" -> "降雪"
                    "sleet" -> "雨夹雪"
                    else -> raw
                }
            } ?: ""
            val precipNote = activeSlot.snowfallMm?.takeIf { it > 0.0 }?.let {
                "降雪 ${"%.1f".format(Locale.US, it)} cm"
            } ?: if (activeSlot.precipMm >= 0.1) "当前时段有降水" else "当前时段无降水"
            SensorCell(
                title = "降水量",
                subTag = precipTypeTag,
                value = "%.1f".format(Locale.US, activeSlot.precipMm),
                unit = "mm",
                note = precipNote,
                isRightCol = true,
                modifier = Modifier.weight(1f)
            ) { PrecipIntensityBarCanvas(precipMm = animPrecip) }
        }

        Spacer(modifier = Modifier.height(22.dp))

        // ==================== 7 日精密垂直刻度温差表（过滤昨日 + 降水概率微标 + 点击展开详情） ====================
        val todayIso = remember(timezoneId) {
            val z = runCatching { ZoneId.of(timezoneId) }.getOrDefault(ZoneId.of("Asia/Shanghai"))
            Instant.now().atZone(z).toLocalDate().format(DateTimeFormatter.ISO_LOCAL_DATE)
        }
        val upcomingDays = remember(dailySummaries, todayIso) {
            val filtered = dailySummaries.filter { d ->
                d.dateIso.isBlank() || d.dateIso >= todayIso
            }
            (if (filtered.isNotEmpty()) filtered else dailySummaries).take(7)
        }
        var expandedDayIso by remember { mutableStateOf<String?>(null) }

        if (upcomingDays.isNotEmpty()) {
            Spacer(modifier = Modifier.height(20.dp))

            val globalMin = remember(upcomingDays) { upcomingDays.minOf { it.tempMinC } }
            val globalMax = remember(upcomingDays) { upcomingDays.maxOf { it.tempMaxC } }
            val loAll = WmoWeatherMapper.formatTempNumber(globalMin, tempUnit)
            val hiAll = WmoWeatherMapper.formatTempNumber(globalMax, tempUnit)

            SectionSilkscreenHeader(title = "7 日预报", meta = "${loAll}° — ${hiAll}°")

            val zone = remember(timezoneId) {
                runCatching { ZoneId.of(timezoneId) }.getOrDefault(ZoneId.of("Asia/Shanghai"))
            }
            val activeDayIso = remember(activeSlot.epochSeconds, zone) {
                if (activeSlot.epochSeconds > 0L) {
                    Instant.ofEpochSecond(activeSlot.epochSeconds).atZone(zone)
                        .toLocalDate().format(DateTimeFormatter.ISO_LOCAL_DATE)
                } else todayIso
            }

            upcomingDays.forEach { day ->
                val isTodayRow = day.dateIso == todayIso || day.dateLabel == "今日"
                val isActiveDayRow = day.dateIso == activeDayIso || (activeDayIso == todayIso && isTodayRow)
                val lo = WmoWeatherMapper.formatTempNumber(day.tempMinC, tempUnit)
                val hi = WmoWeatherMapper.formatTempNumber(day.tempMaxC, tempUnit)
                val wx = WmoWeatherMapper.toChineseShortName(day.weatherCode, isDay = true)
                val rowKey = day.dateIso.ifBlank { day.dateLabel }
                val isExpanded = expandedDayIso == rowKey

                val dayGlyph = remember(day.weatherCode, day.windSpeedMaxKmh, day.precipSumMm) {
                    WmoWeatherMapper.toGlyphType(day.weatherCode, true, day.windSpeedMaxKmh ?: 0.0, day.precipSumMm ?: 0.0)
                }
                val rowBg by animateColorAsState(
                    targetValue = if (isExpanded) (if (colors.isPhysicalSky) colors.stripWell else colors.stripWell.copy(alpha = 0.78f)) else Color.Transparent,
                    label = "DayRowBg"
                )
                val rowCorner by animateDpAsState(
                    targetValue = if (isExpanded) 0.dp else 0.dp,
                    animationSpec = spring(0.82f, Spring.StiffnessMedium),
                    label = "DayRowCorner"
                )
                val rowPadH by animateDpAsState(
                    targetValue = if (isExpanded) 10.dp else 0.dp,
                    animationSpec = spring(0.82f, Spring.StiffnessMedium),
                    label = "DayRowPadH"
                )

                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = if (isExpanded) 3.dp else 0.dp)
                        .clip(RoundedCornerShape(rowCorner))
                        .background(rowBg)
                        .clickable { expandedDayIso = if (isExpanded) null else rowKey }
                        .padding(horizontal = rowPadH)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth().height(48.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = day.dateLabel,
                            fontSize = 13.5.sp,
                            fontWeight = if (isActiveDayRow) FontWeight.Bold else FontWeight.Normal,
                            color = colors.ink,
                            maxLines = 1,
                            softWrap = false,
                            modifier = Modifier.width(36.dp)
                        )
                        WeatherMicroIcon(
                            type = dayGlyph,
                            tint = colors.ink.copy(alpha = 0.86f),
                            accent = accentColor,
                            iconSize = 18.dp
                        )
                        Spacer(modifier = Modifier.width(7.dp))
                        Column(
                            modifier = Modifier.width(50.dp),
                            verticalArrangement = Arrangement.Center
                        ) {
                            Text(
                                text = wx,
                                fontSize = 12.sp,
                                color = colors.sub,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            val probMax = day.precipProbMax
                            if (probMax != null && probMax >= 20) {
                                Text(
                                    text = "${probMax}%",
                                    style = KonghouTheme.tabularNumberStyle.copy(
                                        fontSize = 9.5.sp,
                                        color = accentColor.copy(alpha = 0.88f)
                                    ),
                                    maxLines = 1
                                )
                            }
                        }
                        Text(
                            text = "${lo}°",
                            textAlign = TextAlign.End,
                            style = KonghouTheme.tabularNumberStyle.copy(fontSize = 13.sp, color = colors.sub),
                            maxLines = 1,
                            softWrap = false,
                            modifier = Modifier.width(28.dp)
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        MicroTickRangeStrip(
                            dayMin = day.tempMinC.toFloat(),
                            dayMax = day.tempMaxC.toFloat(),
                            globalMin = globalMin.toFloat(),
                            globalMax = globalMax.toFloat(),
                            currentTemp = if (isActiveDayRow) activeSlot.tempC.toFloat() else null,
                            isToday = isActiveDayRow,
                            modifier = Modifier.weight(1f).height(22.dp)
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            text = "${hi}°",
                            textAlign = TextAlign.End,
                            style = KonghouTheme.tabularNumberStyle.copy(
                                fontSize = 13.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = colors.ink
                            ),
                            maxLines = 1,
                            softWrap = false,
                            modifier = Modifier.width(28.dp)
                        )
                    }

                    AnimatedVisibility(
                        visible = isExpanded,
                        enter = expandVertically(spring(0.84f, Spring.StiffnessMedium)) + fadeIn(),
                        exit = shrinkVertically() + fadeOut()
                    ) {
                        val riseStr = day.sunriseEpoch?.takeIf { it > 0L }?.let { ep ->
                            val zdt = Instant.ofEpochSecond(ep).atZone(zone)
                            "%02d:%02d".format(Locale.US, zdt.hour, zdt.minute)
                        } ?: "--:--"
                        val setStr = day.sunsetEpoch?.takeIf { it > 0L }?.let { ep ->
                            val zdt = Instant.ofEpochSecond(ep).atZone(zone)
                            "%02d:%02d".format(Locale.US, zdt.hour, zdt.minute)
                        } ?: "--:--"
                        val pSum = day.precipSumMm
                        val pProb = day.precipProbMax
                        val rainStr = when {
                            pSum != null && pSum >= 0.1 && pProb != null ->
                                "降水 ${"%.1f".format(Locale.US, pSum)}mm (${pProb}%)"
                            pSum != null && pSum >= 0.1 ->
                                "降水 ${"%.1f".format(Locale.US, pSum)}mm"
                            pProb != null -> "降水概率 ${pProb}%"
                            pSum != null -> "降水 ${"%.1f".format(Locale.US, pSum)}mm"
                            else -> "降水 待同步"
                        }
                        val windStr = day.windSpeedMaxKmh?.let { "最大风 ${it.roundToInt()} km/h" } ?: "风速 待同步"
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(bottom = 11.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Text(
                                    text = rainStr,
                                    style = KonghouTheme.tabularNumberStyle.copy(fontSize = 11.sp, color = colors.ink.copy(alpha = 0.85f))
                                )
                                Text(
                                    text = windStr,
                                    style = KonghouTheme.tabularNumberStyle.copy(fontSize = 11.sp, color = colors.sub)
                                )
                            }
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Text(
                                    text = day.uvIndexMax?.let { "紫外线 ${it.roundToInt()} ${WmoWeatherMapper.uvLabelZh(it)}" } ?: "紫外线 待同步",
                                    style = KonghouTheme.tabularNumberStyle.copy(fontSize = 11.sp, color = colors.sub)
                                )
                                Text(
                                    text = "日出 $riseStr · 日落 $setStr",
                                    style = KonghouTheme.tabularNumberStyle.copy(fontSize = 11.sp, color = colors.sub)
                                )
                            }
                            val detailBits = mutableListOf<String>()
                            if (day.rainSumMm != null) detailBits += "雨量 ${"%.1f".format(Locale.US, day.rainSumMm)}mm"
                            if (day.snowfallSumMm != null) detailBits += "降雪 ${"%.1f".format(Locale.US, day.snowfallSumMm)}cm"
                            if (day.precipitationHours != null) detailBits += "降水 ${"%.1f".format(Locale.US, day.precipitationHours)}h"
                            if (detailBits.isNotEmpty() || day.windGustsMaxKmh != null) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween
                                ) {
                                    Text(
                                        text = detailBits.joinToString(" · ").ifBlank { "降水详情 待同步" },
                                        style = KonghouTheme.tabularNumberStyle.copy(fontSize = 11.sp, color = colors.sub)
                                    )
                                    Text(
                                        text = day.windGustsMaxKmh?.let { "最大阵风 ${"%.1f".format(Locale.US, it)} km/h" } ?: "阵风 待同步",
                                        style = KonghouTheme.tabularNumberStyle.copy(fontSize = 11.sp, color = colors.sub)
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }

        if (lifestyleIndices.isNotEmpty()) {
            Spacer(modifier = Modifier.height(22.dp))
            LifestyleIndicesStrip(indices = lifestyleIndices)
        }

        Spacer(modifier = Modifier.height(22.dp))
        DataProvenanceFooter(
            provenance = provenance,
            dataSourceMode = dataSourceMode,
            timezoneId = timezoneId,
            fetchedAtEpochSeconds = fetchedAtEpochSeconds,
            isCachedOffline = isCachedOffline
        )

        // 仪器面板底部丝印落款
        Spacer(modifier = Modifier.height(18.dp))
        Text(
            text = "VERNIER · METEOROLOGICAL INSTRUMENT · 120-DIV",
            modifier = Modifier.fillMaxWidth(),
            textAlign = TextAlign.Center,
            style = TextStyle(
                fontFamily = FontFamily.Monospace,
                fontSize = 9.5.sp,
                letterSpacing = 1.4.sp,
                color = colors.sub.copy(alpha = if (colors.isPhysicalSky) 0.56f else 0.42f)
            )
        )
    }
}

@Composable
private fun SectionSilkscreenHeader(title: String, meta: String) {
    val colors = KonghouTheme.colors
    Row(
        modifier = Modifier.fillMaxWidth().padding(bottom = 12.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = title,
            fontSize = 12.sp,
            fontWeight = FontWeight.SemiBold,
            letterSpacing = 0.6.sp,
            color = colors.ink.copy(alpha = 0.78f)
        )
        Text(
            text = meta,
            style = KonghouTheme.tabularNumberStyle.copy(
                fontSize = 11.sp,
                color = colors.sub.copy(alpha = 0.85f)
            )
        )
    }
}

@Composable
private fun InstrumentGridRow(
    content: @Composable androidx.compose.foundation.layout.RowScope.() -> Unit
) {
    Column(modifier = Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier.fillMaxWidth().height(IntrinsicSize.Min),
            content = content
        )
    }
}

@Composable
private fun SensorCell(
    title: String,
    subTag: String,
    value: String,
    unit: String,
    note: String,
    isRightCol: Boolean,
    modifier: Modifier = Modifier,
    gauge: @Composable () -> Unit
) {
    val colors = KonghouTheme.colors
    Column(
        modifier = modifier.padding(
            start = if (isRightCol) 14.dp else 0.dp,
            end = if (isRightCol) 0.dp else 14.dp,
            top = 16.dp,
            bottom = 16.dp
        )
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = title,
                fontSize = 11.sp,
                color = colors.sub,
                maxLines = 1,
                softWrap = false
            )
            if (subTag.isNotEmpty()) {
                Text(
                    text = subTag,
                    style = TextStyle(
                        fontFamily = FontFamily.Monospace,
                        fontSize = 10.sp,
                        color = colors.sub.copy(alpha = 0.78f)
                    ),
                    maxLines = 1,
                    softWrap = false
                )
            }
        }

        Spacer(modifier = Modifier.height(7.dp))

        Row(
            verticalAlignment = Alignment.Bottom,
            horizontalArrangement = Arrangement.spacedBy(5.dp),
            modifier = Modifier.fillMaxWidth()
        ) {
            Text(
                text = value,
                style = KonghouTheme.typography.sensorValueStyle.copy(color = colors.ink),
                maxLines = 1,
                softWrap = false
            )
            if (unit.isNotEmpty()) {
                Text(
                    text = unit,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Medium,
                    color = colors.sub,
                    maxLines = 1,
                    softWrap = false,
                    modifier = Modifier.padding(bottom = 2.dp)
                )
            }
        }

        Spacer(modifier = Modifier.height(11.dp))
        gauge()
        Spacer(modifier = Modifier.height(7.dp))

        Text(
            text = note,
            fontSize = 11.sp,
            color = colors.sub.copy(alpha = 0.88f),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

/** 01 · 180° 放射短刻度精密天体地平仪 */
@Composable
private fun SolarHorizonCanvas(
    progress: Float,
    isDaylight: Boolean,
    phase: String
) {
    val colors = KonghouTheme.colors
    Canvas(modifier = Modifier.fillMaxWidth().height(112.dp)) {
        val cx = size.width * 0.5f
        val yH = size.height - 10.dp.toPx()
        val rOut = min(size.width * 0.5f - 14.dp.toPx(), yH - 12.dp.toPx()).coerceAtLeast(36f)
        val u = rOut / 92f
        val nTicks = 60
        val thetaS = PI.toFloat() * (1f + progress)
        val twoSig = 2f * 0.14f * 0.14f

        // 1. 180° 放射短刻度
        for (i in 0..nTicks) {
            val th = PI.toFloat() + (i.toFloat() / nTicks) * PI.toFloat()
            val dTh = abs(th - thetaS)
            if (isDaylight && dTh < 0.085f) continue

            val isMaj = i % 15 == 0
            val isMid = i % 5 == 0
            val baseLen = (if (isMaj) 12.5f else if (isMid) 8.5f else 5.5f) * u
            val baseW = (if (isMaj) 1.65f else if (isMid) 1.25f else 0.95f) * u
            val passed = isDaylight && th <= thetaS
            val g = if (isDaylight) exp(-(dTh * dTh) / twoSig) else 0f

            val strokeColor: Color
            val lw: Float
            val inR: Float
            if (passed) {
                val baseA = if (isMaj) 0.88f else if (isMid) 0.72f else 0.56f
                val alpha = (baseA + 0.22f * g).coerceIn(0f, 0.96f)
                lw = baseW + (0.42f + 0.35f * g) * u
                inR = rOut - baseLen - 2.2f * u * g
                strokeColor = colors.ink.copy(alpha = alpha)
            } else {
                val baseA = if (isMaj) 0.30f else if (isMid) 0.22f else 0.15f
                val alpha = if (isDaylight) (baseA + 0.16f * g).coerceIn(0f, 0.48f) else baseA * 0.82f
                lw = baseW
                inR = rOut - baseLen
                strokeColor = colors.rim.copy(alpha = alpha)
            }

            val ca = cos(th)
            val sa = sin(th)
            drawLine(
                color = strokeColor,
                start = Offset(cx + ca * inR, yH + sa * inR),
                end = Offset(cx + ca * rOut, yH + sa * rOut),
                strokeWidth = lw,
                cap = StrokeCap.Round
            )
        }

        // 2. 同心点阵内轨（25 颗微点）
        val rDot = rOut - 18f * u
        for (k in 0..24) {
            val phi = PI.toFloat() + (k / 24f) * PI.toFloat()
            if (isDaylight && abs(phi - thetaS) < 0.14f) continue
            val passed = isDaylight && phi <= thetaS
            drawCircle(
                color = if (passed) colors.ink.copy(alpha = 0.72f)
                else colors.rim.copy(alpha = if (isDaylight) 0.18f else 0.13f),
                radius = (if (passed) 1.15f else 0.85f) * u,
                center = Offset(cx + rDot * cos(phi), yH + rDot * sin(phi))
            )
        }

        // 3. 发丝地平线 + 三锚点
        drawLine(
            color = colors.ink.copy(alpha = 0.16f),
            start = Offset(0f, yH),
            end = Offset(size.width, yH),
            strokeWidth = 0.75.dp.toPx()
        )
        listOf(
            Triple(cx - rOut, 3.5f * u, 0.65f),
            Triple(cx, 2.5f * u, 0.36f),
            Triple(cx + rOut, 3.5f * u, 0.65f)
        ).forEach { (ax, topLen, al) ->
            drawLine(
                color = colors.ink.copy(alpha = al),
                start = Offset(ax, yH - topLen),
                end = Offset(ax, yH + 3.5f * u),
                strokeWidth = 1.1.dp.toPx()
            )
        }

        // 4. 白昼游标针 + 微型点阵日轮 / 夜间地平线停泊环
        if (isDaylight) {
            rotate(degrees = (progress - 0.5f) * 180f, pivot = Offset(cx, yH)) {
                val needlePath = Path().apply {
                    moveTo(cx - 2.2f * u, yH - (rOut + 3.5f * u))
                    lineTo(cx + 2.2f * u, yH - (rOut + 3.5f * u))
                    lineTo(cx + 1.4f * u, yH - (rOut - 3.5f * u))
                    lineTo(cx + 0.6f * u, yH - (rOut - 9.5f * u))
                    lineTo(cx - 0.6f * u, yH - (rOut - 9.5f * u))
                    lineTo(cx - 1.4f * u, yH - (rOut - 3.5f * u))
                    close()
                }
                drawPath(path = needlePath, color = colors.ink.copy(alpha = 0.96f))
            }

            val sx = cx + rDot * cos(thetaS)
            val sy = yH + rDot * sin(thetaS)
            if (!colors.isPhysicalSky) drawCircle(color = colors.surface, radius = 6.6f * u, center = Offset(sx, sy))
            drawCircle(color = colors.ink.copy(alpha = 0.96f), radius = 2.35f * u, center = Offset(sx, sy))
            for (j in 0 until 8) {
                val ang = j * (PI.toFloat() / 4f)
                drawCircle(
                    color = colors.signalAccent.copy(alpha = 0.88f),
                    radius = 0.88f * u,
                    center = Offset(sx + 4.8f * u * cos(ang), sy + 4.8f * u * sin(ang))
                )
            }
        } else {
            val nx = if (phase == "predawn") cx - rOut else cx + rOut
            if (!colors.isPhysicalSky) drawCircle(color = colors.surface, radius = 4.2f * u, center = Offset(nx, yH))
            drawCircle(
                color = colors.rim.copy(alpha = 0.72f),
                radius = 3.0f * u,
                center = Offset(nx, yH),
                style = Stroke(width = 1.35f * u)
            )
        }
    }
}

/** 02a · 体感温度：21 根中心零点双向密排竖线游标尺 */
@Composable
private fun FeelsLikeVernierCanvas(deltaC: Float) {
    val colors = KonghouTheme.colors
    Canvas(modifier = Modifier.fillMaxWidth().height(24.dp)) {
        val n = 21
        val c = 10
        val padX = 2.dp.toPx()
        val cy = size.height * 0.5f
        val step = (size.width - padX * 2f) / (n - 1)
        val u = (deltaC / 6f).coerceIn(-1f, 1f)
        val f = c + u * c
        val xNeedle = padX + f * step
        val moat = 2.4.dp.toPx()

        for (i in 0 until n) {
            val x = padX + i * step
            if (abs(x - xNeedle) < moat) continue
            val isZero = i == c
            val isAct = (u > 0f && i > c && i <= floor(f).toInt()) || (u < 0f && i < c && i >= kotlin.math.ceil(f).toInt())

            var lh = if (i == 5 || i == 15) 10.dp.toPx() else 7.5.dp.toPx()
            var lw = 1.2.dp.toPx()
            var alpha = if (i == 5 || i == 15) 0.24f else 0.15f

            if (isZero) {
                lh = 15.dp.toPx()
                lw = 1.45.dp.toPx()
                alpha = 0.44f
            } else if (isAct) {
                val p = abs(i - c) / max(abs(f - c), 1f)
                lh = (9f + 2.2f * p).dp.toPx()
                lw = 1.45.dp.toPx()
                alpha = 0.28f + 0.50f * p.pow(1.15f)
            }

            drawLine(
                color = colors.ink.copy(alpha = alpha),
                start = Offset(x, cy - lh * 0.5f),
                end = Offset(x, cy + lh * 0.5f),
                strokeWidth = lw,
                cap = StrokeCap.Round
            )
        }
        drawLine(
            color = colors.ink.copy(alpha = 0.96f),
            start = Offset(xNeedle, cy - 9.5.dp.toPx()),
            end = Offset(xNeedle, cy + 9.5.dp.toPx()),
            strokeWidth = 2.4.dp.toPx(),
            cap = StrokeCap.Round
        )
    }
}

/** 02b · 紫外线 UV：11 格精密点阵刻度列 + WHO 阈值微锚 */
@Composable
private fun UvDotMatrixCanvas(uvVal: Float?) {
    val colors = KonghouTheme.colors
    Canvas(modifier = Modifier.fillMaxWidth().height(24.dp)) {
        val uv = max(0f, uvVal ?: 0f)
        val hasUv = uvVal != null
        val rBase = 1.55.dp.toPx()
        val rMin = 1.85.dp.toPx()
        val rMax = 3.2.dp.toPx()
        val cy = size.height * 0.5f - 1.5.dp.toPx()
        val span = size.width - rMax * 2f
        val baseAlpha = if (colors.isDark) 0.16f else 0.14f

        for (i in 0 until 11) {
            val cx = rMax + (i / 10f) * span
            val t = i / 10f
            val fullTarget = rMin + (rMax - rMin) * t.pow(0.85f)
            val fullAlpha = (if (colors.isDark) 0.46f else 0.42f) + (if (colors.isDark) 0.50f else 0.54f) * t.pow(0.8f)

            val lvl = i + 1f
            val r: Float
            val alpha: Float
            when {
                !hasUv -> { r = rBase; alpha = baseAlpha }
                uv >= lvl -> { r = fullTarget; alpha = fullAlpha }
                uv > i -> {
                    val fr = uv - i
                    r = rBase + (fullTarget - rBase) * fr
                    alpha = baseAlpha + (fullAlpha - baseAlpha) * fr
                }
                else -> { r = rBase; alpha = baseAlpha }
            }

            drawCircle(color = colors.ink.copy(alpha = alpha), radius = r, center = Offset(cx, cy))

            if (hasUv && i == 10 && uv > 11f) {
                drawCircle(
                    color = colors.ink.copy(alpha = if (colors.isDark) 0.42f else 0.36f),
                    radius = rMax + 1.8.dp.toPx(),
                    center = Offset(cx, cy),
                    style = Stroke(width = 0.85.dp.toPx())
                )
            }
            if (i == 0 || i == 2 || i == 5 || i == 7 || i == 10) {
                drawLine(
                    color = colors.ink.copy(alpha = if (colors.isDark) 0.22f else 0.18f),
                    start = Offset(cx, size.height - 4.5.dp.toPx()),
                    end = Offset(cx, size.height - 2.dp.toPx()),
                    strokeWidth = 0.75.dp.toPx()
                )
            }
        }
    }
}

/** 02c · 空气质量 AQI：24 根 5 档阶梯高度垂直刻度阵列 + 实心游标针 */
@Composable
private fun AqiStepGaugeCanvas(aqiVal: Float?) {
    val colors = KonghouTheme.colors
    Canvas(modifier = Modifier.fillMaxWidth().height(24.dp)) {
        val v = max(0f, aqiVal ?: 0f)
        val pos = if (v <= 200f) v / 10f else 20f + 3f * ((v - 200f) / 300f).coerceIn(0f, 1f)
        val padX = 2.dp.toPx()
        val yBase = size.height - 3.5.dp.toPx()
        val dx = (size.width - padX * 2f) / 23f
        val xCur = padX + pos * dx
        val moat = 2.8.dp.toPx()

        fun heightPx(idx: Float): Float {
            val band = min(4, floor(idx / 5f).toInt())
            return (4.5f + 3.0f * (idx / 23f) + 1.5f * band).dp.toPx()
        }

        for (i in 0 until 24) {
            val x = padX + i * dx
            val bh = heightPx(i.toFloat())
            val active = aqiVal != null && i <= floor(pos).toInt()
            var alpha = if (active) (if (colors.isDark) 0.40f else 0.36f) + 0.34f * (i / 23f)
            else (if (colors.isDark) 0.16f else 0.14f)
            if (aqiVal != null && abs(x - xCur) < moat) alpha *= 0.32f

            drawLine(
                color = colors.ink.copy(alpha = alpha),
                start = Offset(x, yBase),
                end = Offset(x, yBase - bh),
                strokeWidth = 1.4.dp.toPx(),
                cap = StrokeCap.Round
            )
        }

        if (aqiVal != null) {
            val curTop = max(1.5.dp.toPx(), yBase - heightPx(pos.coerceIn(0f, 23f)) - 3.5.dp.toPx())
            drawLine(
                color = colors.ink.copy(alpha = 0.96f),
                start = Offset(xCur, yBase + 1.2.dp.toPx()),
                end = Offset(xCur, curTop),
                strokeWidth = 2.5.dp.toPx(),
                cap = StrokeCap.Round
            )
        }
    }
}

/** 02d · 海平面气压：1013 hPa 居中线性游标气压尺 + rotorCut 清槽锐针 */
@Composable
private fun BarometerScaleCanvas(hpa: Float?) {
    val colors = KonghouTheme.colors
    Canvas(modifier = Modifier.fillMaxWidth().height(24.dp)) {
        val padX = 3.dp.toPx()
        val len = size.width - padX * 2f
        val yBase = size.height - 4.5.dp.toPx()
        val u = if (hpa == null) 0f else if (hpa < 1013f) -((1013f - hpa) / 28f).coerceIn(0f, 1f) else ((hpa - 1013f) / 27f).coerceIn(0f, 1f)
        val xp = padX + ((u + 1f) * 0.5f) * len
        val xc = padX + len * 0.5f

        drawLine(
            color = colors.ink.copy(alpha = if (colors.isDark) 0.14f else 0.12f),
            start = Offset(padX, yBase),
            end = Offset(size.width - padX, yBase),
            strokeWidth = 0.65.dp.toPx()
        )

        val minSpan = min(xc, xp)
        val maxSpan = max(xc, xp)
        for (i in -12..12) {
            val x = padX + ((i + 12f) / 24f) * len
            val absI = abs(i)
            val inDelta = x in minSpan..maxSpan
            val th: Float
            val tw: Float
            val al: Float
            val botExt: Float
            when {
                i == 0 -> { th = 11.5.dp.toPx(); tw = 1.4.dp.toPx(); al = 0.56f; botExt = 1.5.dp.toPx() }
                absI % 4 == 0 -> { th = 8.2.dp.toPx(); tw = 1.1.dp.toPx(); al = if (inDelta) 0.50f else 0.28f; botExt = 0f }
                else -> { th = 5.dp.toPx(); tw = 0.9.dp.toPx(); al = if (inDelta) 0.42f else 0.18f; botExt = 0f }
            }
            drawLine(
                color = colors.ink.copy(alpha = al),
                start = Offset(x, yBase + botExt),
                end = Offset(x, yBase - th),
                strokeWidth = tw,
                cap = StrokeCap.Butt
            )
        }

        if (hpa == null) { /* 无数据不画指针 */ } else {
        // rotorCut 同底色清槽
        val cutW = 4.6.dp.toPx()
        if (!colors.isPhysicalSky) drawRect(
            color = colors.surface,
            topLeft = Offset(xp - cutW * 0.5f, 1.5.dp.toPx()),
            size = Size(cutW, size.height - 1.5.dp.toPx())
        )

        // 五边形锐角指针
        val hw = 0.85.dp.toPx()
        val needle = Path().apply {
            moveTo(xp, 2.5.dp.toPx())
            lineTo(xp + hw, 5.2.dp.toPx())
            lineTo(xp + hw, yBase + 2.dp.toPx())
            lineTo(xp - hw, yBase + 2.dp.toPx())
            lineTo(xp - hw, 5.2.dp.toPx())
            close()
        }
        drawPath(path = needle, color = colors.ink.copy(alpha = 0.96f))
        }
    }
}

/** 02e · 能见度：20 根光学视距指数衰减刻度阵 */
@Composable
private fun VisibilityOpticalCanvas(visKm: Float?) {
    val colors = KonghouTheme.colors
    Canvas(modifier = Modifier.fillMaxWidth().height(24.dp)) {
        val count = 20
        val maxKm = 20f
        val padX = 3.dp.toPx()
        val len = size.width - padX * 2f
        val yCenter = size.height * 0.5f + 1.5.dp.toPx()
        val deltaD = maxKm / count
        if (visKm == null) {
            for (k in 0 until count) {
                val x = padX + (k.toFloat() / (count - 1)) * len
                val barH = 7.dp.toPx()
                drawLine(
                    color = colors.ink.copy(alpha = 0.12f),
                    start = Offset(x, yCenter - barH * 0.5f),
                    end = Offset(x, yCenter + barH * 0.5f),
                    strokeWidth = 1.3.dp.toPx(),
                    cap = StrokeCap.Round
                )
            }
            return@Canvas
        }
        val v = max(0f, visKm)
        val vEff = max(v, 0.5f)
        val frontIdx = (floor(v / deltaD).toInt() - 1).coerceIn(0, count - 1)

        for (k in 0 until count) {
            val d = ((k + 1f) / count) * maxKm
            val x = padX + (k.toFloat() / (count - 1)) * len
            val alpha: Float
            val barH: Float
            if (d <= vEff) {
                alpha = 0.92f - 0.20f * (d / vEff).pow(1.6f)
                barH = 11.dp.toPx()
            } else {
                val over = (d - vEff) / deltaD
                alpha = 0.06f + 0.66f * exp(-0.65f * over)
                barH = (6.5f + 4.5f * exp(-0.45f * over)).dp.toPx()
            }
            drawLine(
                color = colors.ink.copy(alpha = alpha),
                start = Offset(x, yCenter - barH * 0.5f),
                end = Offset(x, yCenter + barH * 0.5f),
                strokeWidth = 1.3.dp.toPx(),
                cap = StrokeCap.Round
            )
            if (k == frontIdx && v > 0f) {
                drawCircle(
                    color = colors.ink.copy(alpha = 0.96f),
                    radius = 1.15.dp.toPx(),
                    center = Offset(x, yCenter - barH * 0.5f - 2.8.dp.toPx())
                )
            }
        }
    }
}

/** 02f · 露点温度：4 区间等距刻槽标尺 */
@Composable
private fun DewPointZoneCanvas(dewC: Float?) {
    val colors = KonghouTheme.colors
    Canvas(modifier = Modifier.fillMaxWidth().height(24.dp)) {
        val bounds = floatArrayOf(0f, 10f, 16f, 21f, 28f)
        val groups = 4
        val perGroup = 5
        val padX = 2.dp.toPx()
        val gap = 7.dp.toPx()
        val yBase = size.height - 4.dp.toPx()
        val moat = 2.2.dp.toPx()
        val wSeg = (size.width - padX * 2f - (groups - 1) * gap) / groups
        val sIn = wSeg / (perGroup - 1)
        if (dewC == null) {
            for (g in 0 until groups) {
                val xStart = padX + g * (wSeg + gap)
                drawLine(
                    color = colors.ink.copy(alpha = 0.10f),
                    start = Offset(xStart, yBase + 2.8.dp.toPx()),
                    end = Offset(xStart + wSeg, yBase + 2.8.dp.toPx()),
                    strokeWidth = 1.dp.toPx(),
                    cap = StrokeCap.Round
                )
                for (m in 0 until perGroup) {
                    val x = xStart + m * sIn
                    val lh = 7.5.dp.toPx()
                    drawLine(
                        color = colors.ink.copy(alpha = 0.14f),
                        start = Offset(x, yBase - lh),
                        end = Offset(x, yBase),
                        strokeWidth = 1.15.dp.toPx(),
                        cap = StrokeCap.Round
                    )
                }
            }
            return@Canvas
        }

        val td = dewC.coerceIn(bounds[0], bounds[groups])
        var gAct = groups - 1
        for (g in 0 until groups) {
            if (td <= bounds[g + 1]) { gAct = g; break }
        }
        val t = (td - bounds[gAct]) / (bounds[gAct + 1] - bounds[gAct])
        val xNeedle = padX + gAct * (wSeg + gap) + t * wSeg

        for (g in 0 until groups) {
            val xStart = padX + g * (wSeg + gap)
            val active = g == gAct
            drawLine(
                color = colors.ink.copy(alpha = if (active) 0.36f else 0.10f),
                start = Offset(xStart, yBase + 2.8.dp.toPx()),
                end = Offset(xStart + wSeg, yBase + 2.8.dp.toPx()),
                strokeWidth = 1.dp.toPx(),
                cap = StrokeCap.Round
            )
            for (m in 0 until perGroup) {
                val x = xStart + m * sIn
                if (abs(x - xNeedle) < moat) continue
                val lh = if (active) 11.dp.toPx() else 7.5.dp.toPx()
                val lw = if (active) 1.35.dp.toPx() else 1.15.dp.toPx()
                val al = if (!active) 0.14f else if (x < xNeedle) 0.44f else 0.24f
                drawLine(
                    color = colors.ink.copy(alpha = al),
                    start = Offset(x, yBase - lh),
                    end = Offset(x, yBase),
                    strokeWidth = lw,
                    cap = StrokeCap.Round
                )
            }
        }
        drawLine(
            color = colors.ink.copy(alpha = 0.96f),
            start = Offset(xNeedle, yBase - 16.5.dp.toPx()),
            end = Offset(xNeedle, yBase),
            strokeWidth = 2.4.dp.toPx(),
            cap = StrokeCap.Round
        )
    }
}

/** 03 · 7 日精密垂直刻度温差带（Micro-Tick Range Strip） */
/** 02g · 阵风：线性风尺 + 阈值刻 + 游标针 */
@Composable
private fun GustScaleCanvas(gustKmh: Float?) {
    val colors = KonghouTheme.colors
    Canvas(modifier = Modifier.fillMaxWidth().height(24.dp)) {
        val padX = 3.dp.toPx()
        val len = size.width - padX * 2f
        val yBase = size.height - 4.5.dp.toPx()
        val g = (gustKmh ?: 0f).coerceIn(0f, 100f)
        val xp = padX + (g / 100f) * len
        drawLine(
            color = colors.ink.copy(alpha = if (colors.isDark) 0.14f else 0.12f),
            start = Offset(padX, yBase),
            end = Offset(size.width - padX, yBase),
            strokeWidth = 0.65.dp.toPx()
        )
        for (i in 0..20) {
            val x = padX + (i / 20f) * len
            val isMaj = i % 5 == 0
            val inDelta = x <= xp
            val th = (if (isMaj) 8.2f else 5f).dp.toPx()
            drawLine(
                color = colors.ink.copy(alpha = if (inDelta) 0.50f else 0.22f),
                start = Offset(x, yBase),
                end = Offset(x, yBase - th),
                strokeWidth = (if (isMaj) 1.1f else 0.9f).dp.toPx(),
                cap = StrokeCap.Butt
            )
        }
        if (gustKmh != null) {
            val cutW = 4.6.dp.toPx()
            if (!colors.isPhysicalSky) drawRect(
                color = colors.surface,
                topLeft = Offset(xp - cutW * 0.5f, 1.5.dp.toPx()),
                size = Size(cutW, size.height - 1.5.dp.toPx())
            )
            val hw = 0.85.dp.toPx()
            val needle = Path().apply {
                moveTo(xp, 2.5.dp.toPx())
                lineTo(xp + hw, 5.2.dp.toPx())
                lineTo(xp + hw, yBase + 2.dp.toPx())
                lineTo(xp - hw, yBase + 2.dp.toPx())
                lineTo(xp - hw, 5.2.dp.toPx())
                close()
            }
            drawPath(path = needle, color = colors.ink.copy(alpha = 0.96f))
        }
    }
}

/** 02h · 云量：10 段阶级填充阶梯 */
@Composable
private fun CloudStepCanvas(cloudPct: Float?) {
    val colors = KonghouTheme.colors
    Canvas(modifier = Modifier.fillMaxWidth().height(24.dp)) {
        val count = 10
        val padX = 3.dp.toPx()
        val gap = 4.dp.toPx()
        val totalGap = gap * (count - 1)
        val wSeg = (size.width - padX * 2f - totalGap) / count
        val yBase = size.height - 4.dp.toPx()
        val maxH = 14.dp.toPx()
        val pct = (cloudPct ?: 0f).coerceIn(0f, 100f)
        val filled = (pct / 10f).toInt()
        for (k in 0 until count) {
            val x = padX + k * (wSeg + gap)
            val active = cloudPct != null && k < filled || cloudPct != null && k == filled && (pct % 10f) >= 5f
            val h = maxH * ((k + 1f) / count)
            drawLine(
                color = colors.ink.copy(alpha = if (active) 0.72f else 0.16f),
                start = Offset(x + wSeg * 0.5f, yBase),
                end = Offset(x + wSeg * 0.5f, yBase - h),
                strokeWidth = 1.8.dp.toPx(),
                cap = StrokeCap.Round
            )
        }
    }
}

@Composable
private fun MicroTickRangeStrip(
    dayMin: Float,
    dayMax: Float,
    globalMin: Float,
    globalMax: Float,
    currentTemp: Float?,
    isToday: Boolean,
    modifier: Modifier = Modifier
) {
    val colors = KonghouTheme.colors
    Canvas(modifier = modifier) {
        val pitch = 4.dp.toPx()
        val actW = 1.5.dp.toPx()
        val baseW = 1.0.dp.toPx()
        val moat = 2.6.dp.toPx()
        val count = floor((size.width - actW) / pitch).toInt() + 1
        if (count < 2) return@Canvas

        val usedW = (count - 1) * pitch + actW
        val offX = (size.width - usedW) * 0.5f
        val cy = size.height * 0.5f
        val span = (globalMax - globalMin).coerceAtLeast(1f)

        val uMin = ((dayMin - globalMin) / span).coerceIn(0f, 1f)
        val uMax = ((dayMax - globalMin) / span).coerceIn(0f, 1f)
        val iStart = (uMin * (count - 1)).roundToInt()
        var iEnd = (uMax * (count - 1)).roundToInt()
        if (iEnd == iStart && dayMax > dayMin) iEnd = (iStart + 1).coerceAtMost(count - 1)

        val curX = if (isToday && currentTemp != null) {
            val uCur = ((currentTemp - globalMin) / span).coerceIn(uMin, uMax)
            offX + actW * 0.5f + uCur * (count - 1) * pitch
        } else null

        for (i in 0 until count) {
            val x = offX + actW * 0.5f + i * pitch
            if (curX != null && abs(x - curX) < moat) continue
            val isAct = i in iStart..iEnd
            val halfH = if (isAct) 6.dp.toPx() else 3.dp.toPx()
            drawLine(
                color = colors.ink.copy(alpha = if (isAct) (if (isToday) 0.90f else 0.72f) else 0.16f),
                start = Offset(x, cy - halfH),
                end = Offset(x, cy + halfH),
                strokeWidth = if (isAct) actW else baseW,
                cap = StrokeCap.Butt
            )
        }

        if (curX != null) {
            drawLine(
                color = colors.ink,
                start = Offset(curX, cy - 9.5.dp.toPx()),
                end = Offset(curX, cy + 9.5.dp.toPx()),
                strokeWidth = 2.dp.toPx(),
                cap = StrokeCap.Butt
            )
        }
    }
}

/** 02i · 太阳短波辐射：12 阶光学辐照度标尺 */
@Composable
private fun SolarRadiationCanvas(wm2: Float?) {
    val colors = KonghouTheme.colors
    Canvas(modifier = Modifier.fillMaxWidth().height(24.dp)) {
        val count = 12
        val padX = 3.dp.toPx()
        val len = size.width - padX * 2f
        val yBase = size.height - 4.dp.toPx()
        val maxH = 14.dp.toPx()
        val v = (wm2 ?: 0f).coerceIn(0f, 1000f)
        val frac = v / 1000f
        val activeCount = (frac * count).roundToInt()

        for (i in 0 until count) {
            val x = padX + (i.toFloat() / (count - 1)) * len
            val active = wm2 != null && (i < activeCount || (v > 0f && i == 0))
            val h = (4.5f + (maxH - 4.5f) * ((i + 1f) / count)).dp.toPx().coerceAtMost(maxH)
            drawLine(
                color = colors.ink.copy(alpha = if (active) 0.78f else 0.16f),
                start = Offset(x, yBase),
                end = Offset(x, yBase - h),
                strokeWidth = 1.4.dp.toPx(),
                cap = StrokeCap.Round
            )
        }
        if (wm2 != null) {
            val xp = padX + frac * len
            drawCircle(
                color = colors.ink.copy(alpha = 0.96f),
                radius = 1.6.dp.toPx(),
                center = Offset(xp, 3.dp.toPx())
            )
        }
    }
}

/** 02j · 降水量强度刻尺 */
@Composable
private fun PrecipIntensityBarCanvas(precipMm: Float) {
    val colors = KonghouTheme.colors
    Canvas(modifier = Modifier.fillMaxWidth().height(24.dp)) {
        val count = 16
        val padX = 3.dp.toPx()
        val len = size.width - padX * 2f
        val yBase = size.height - 4.dp.toPx()
        val maxH = 14.dp.toPx()
        val frac = (precipMm / 12f).coerceIn(0f, 1f)
        val activeCount = (frac * count).roundToInt()

        drawLine(
            color = colors.ink.copy(alpha = 0.14f),
            start = Offset(padX, yBase),
            end = Offset(size.width - padX, yBase),
            strokeWidth = 0.65.dp.toPx()
        )
        for (i in 0 until count) {
            val x = padX + (i.toFloat() / (count - 1)) * len
            val active = precipMm >= 0.05f && (i < activeCount || i == 0)
            val h = if (active) maxH * (0.42f + 0.58f * (i.toFloat() / (count - 1))) else 5.dp.toPx()
            drawLine(
                color = if (active) colors.signalAccent.copy(alpha = 0.88f) else colors.ink.copy(alpha = 0.16f),
                start = Offset(x, yBase),
                end = Offset(x, yBase - h),
                strokeWidth = if (active) 1.7.dp.toPx() else 1.1.dp.toPx(),
                cap = StrokeCap.Round
            )
        }
    }
}

/**
 * 官方气象预警发丝条（非卡片化）：折叠态显示严重度圆点 + 标题，点击展开签发单位、事件类型、起止时间与正文。
 */
@Composable
fun WeatherAlertBanner(
    alerts: List<WeatherAlertItem>,
    timezoneId: String,
    accentColor: Color = KonghouTheme.colors.signalAccent,
    modifier: Modifier = Modifier
) {
    if (alerts.isEmpty()) return
    val colors = KonghouTheme.colors
    val motion = LocalVernierEffects.current.motionEnabled
    var expanded by remember(alerts.firstOrNull()?.id) { mutableStateOf(false) }
    val primary = alerts.first()
    val zone = remember(timezoneId) {
        runCatching { ZoneId.of(timezoneId) }.getOrDefault(ZoneId.of("Asia/Shanghai"))
    }
    val timeFormatter = remember { DateTimeFormatter.ofPattern("MM-dd HH:mm", Locale.US) }

    Column(
        modifier = modifier
            .fillMaxWidth()
            .background(colors.stripWell.copy(alpha = if (colors.isPhysicalSky) 0.42f else 0.62f))
            .border(0.5.dp, colors.hairline, RectangleShape)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clickable { expanded = !expanded }
                .padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Box(
                modifier = Modifier
                    .size(7.dp)
                    .clip(CircleShape)
                    .background(accentColor)
            )
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = primary.headline,
                    fontSize = 12.5.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = colors.ink,
                    maxLines = if (expanded) 2 else 1,
                    overflow = TextOverflow.Ellipsis
                )
                if (!expanded) {
                    val subBits = listOfNotNull(
                        primary.eventType?.takeIf { it.isNotBlank() },
                        primary.senderName?.takeIf { it.isNotBlank() },
                        if (alerts.size > 1) "共 ${alerts.size} 项预警" else null
                    )
                    if (subBits.isNotEmpty()) {
                        Text(
                            text = subBits.joinToString(" · "),
                            fontSize = 10.5.sp,
                            color = colors.sub,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }
            Text(
                text = if (expanded) "收起" else if (alerts.size > 1) "${alerts.size} 项 · 详情" else "详情",
                fontSize = 11.sp,
                fontWeight = FontWeight.Medium,
                color = accentColor
            )
        }

        AnimatedVisibility(
            visible = expanded,
            enter = if (motion) expandVertically() + fadeIn() else fadeIn(snap()),
            exit = if (motion) shrinkVertically() + fadeOut() else fadeOut(snap())
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = 12.dp, end = 12.dp, bottom = 12.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                alerts.forEachIndexed { idx, alert ->
                    if (idx > 0) {
                        Box(modifier = Modifier.fillMaxWidth().height(0.5.dp).background(colors.hairline))
                    }
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        if (idx > 0) {
                            Text(
                                text = alert.headline,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = colors.ink
                            )
                        }
                        val meta = listOfNotNull(
                            alert.senderName?.takeIf { it.isNotBlank() },
                            alert.eventType?.takeIf { it.isNotBlank() },
                            alert.severity?.takeIf { it.isNotBlank() }?.let { "级别 $it" }
                        )
                        if (meta.isNotEmpty()) {
                            Text(
                                text = meta.joinToString(" · "),
                                fontSize = 11.sp,
                                color = colors.sub
                            )
                        }
                        val issuedStr = alert.issuedEpochSeconds?.takeIf { it > 0L }?.let {
                            "发布 " + Instant.ofEpochSecond(it).atZone(zone).format(timeFormatter)
                        }
                        val expiresStr = alert.expiresEpochSeconds?.takeIf { it > 0L }?.let {
                            "有效至 " + Instant.ofEpochSecond(it).atZone(zone).format(timeFormatter)
                        }
                        val windowText = listOfNotNull(issuedStr, expiresStr).joinToString(" · ")
                        if (windowText.isNotEmpty()) {
                            Text(
                                text = windowText,
                                style = KonghouTheme.tabularNumberStyle.copy(fontSize = 10.5.sp, color = colors.sub)
                            )
                        }
                        if (!alert.description.isNullOrBlank()) {
                            Text(
                                text = alert.description.trim(),
                                fontSize = 11.5.sp,
                                color = colors.ink.copy(alpha = 0.88f),
                                lineHeight = 17.sp
                            )
                        }
                    }
                }
            }
        }
    }
}

/**
 * 未来 2 小时 5 分钟步长临近降水微柱带（明确区分于 RainViewer 实况雷达回波）。
 */
@Composable
fun MinutelyPrecipStrip(
    summary: String?,
    points: List<MinutelyPrecipitationPoint>,
    timezoneId: String,
    accentColor: Color = KonghouTheme.colors.signalAccent,
    modifier: Modifier = Modifier
) {
    if (points.isEmpty()) return
    val colors = KonghouTheme.colors
    val bars = remember(points) { points.take(24) }
    val peakMm = remember(bars) { bars.maxOfOrNull { it.precipMm } ?: 0.0 }
    val zone = remember(timezoneId) {
        runCatching { ZoneId.of(timezoneId) }.getOrDefault(ZoneId.of("Asia/Shanghai"))
    }
    val startLabel = remember(bars, zone) {
        val ep = bars.firstOrNull()?.epochSeconds ?: 0L
        if (ep > 0L) {
            val zdt = Instant.ofEpochSecond(ep).atZone(zone)
            "%02d:%02d".format(Locale.US, zdt.hour, zdt.minute)
        } else "此刻"
    }
    val endLabel = remember(bars, zone) {
        val ep = bars.lastOrNull()?.epochSeconds ?: 0L
        if (ep > 0L) {
            val zdt = Instant.ofEpochSecond(ep).atZone(zone)
            "%02d:%02d".format(Locale.US, zdt.hour, zdt.minute)
        } else "+2h"
    }

    Column(modifier = modifier.fillMaxWidth()) {
        WeatherInstrumentHeader(
            title = "分钟级临近预报 · 未来 2 小时",
            meta = if (peakMm >= 0.01) {
                "峰值 ${"%.2f".format(Locale.US, peakMm)} mm/5m · 5 分钟步长"
            } else {
                "5 分钟步长 · 非雷达回波"
            }
        )
        if (!summary.isNullOrBlank()) {
            Row(
                modifier = Modifier.fillMaxWidth().padding(bottom = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Box(
                    modifier = Modifier
                        .size(5.dp)
                        .clip(CircleShape)
                        .background(if (peakMm >= 0.05) accentColor else colors.sub.copy(alpha = 0.5f))
                )
                Text(
                    text = summary,
                    fontSize = 12.sp,
                    color = colors.ink,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }

        val scaleMax = max(1.0, peakMm).toFloat()
        Canvas(modifier = Modifier.fillMaxWidth().height(42.dp)) {
            val yBase = size.height - 2.dp.toPx()
            val maxBarH = size.height - 6.dp.toPx()
            val padX = 2.dp.toPx()
            val usableW = size.width - padX * 2f
            val n = bars.size
            val step = if (n > 1) usableW / (n - 1) else usableW

            drawLine(
                color = colors.hairline,
                start = Offset(padX, yBase),
                end = Offset(size.width - padX, yBase),
                strokeWidth = 0.65.dp.toPx()
            )
            bars.forEachIndexed { idx, pt ->
                val x = padX + idx * step
                val v = pt.precipMm.toFloat().coerceAtLeast(0f)
                if (v > 0.005f) {
                    val barH = ((v / scaleMax) * maxBarH).coerceIn(3.dp.toPx(), maxBarH)
                    drawLine(
                        color = accentColor.copy(alpha = 0.90f),
                        start = Offset(x, yBase),
                        end = Offset(x, yBase - barH),
                        strokeWidth = 2.2.dp.toPx(),
                        cap = StrokeCap.Round
                    )
                } else {
                    drawLine(
                        color = colors.ink.copy(alpha = 0.16f),
                        start = Offset(x, yBase),
                        end = Offset(x, yBase - 2.5.dp.toPx()),
                        strokeWidth = 1.dp.toPx(),
                        cap = StrokeCap.Round
                    )
                }
            }
        }

        Row(
            modifier = Modifier.fillMaxWidth().padding(top = 6.dp),
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text(text = startLabel, style = KonghouTheme.tabularNumberStyle.copy(fontSize = 10.sp, color = colors.sub))
            Text(text = "+30m", style = KonghouTheme.tabularNumberStyle.copy(fontSize = 10.sp, color = colors.sub))
            Text(text = "+1h", style = KonghouTheme.tabularNumberStyle.copy(fontSize = 10.sp, color = colors.sub))
            Text(text = "+1h30m", style = KonghouTheme.tabularNumberStyle.copy(fontSize = 10.sp, color = colors.sub))
            Text(text = endLabel, style = KonghouTheme.tabularNumberStyle.copy(fontSize = 10.sp, color = colors.sub))
        }
    }
}

/** 生活指数紧凑发丝行（仅在有数据时显示） */
@Composable
private fun LifestyleIndicesStrip(
    indices: List<LifestyleIndexItem>,
    modifier: Modifier = Modifier
) {
    if (indices.isEmpty()) return
    val colors = KonghouTheme.colors
    var expandedType by remember { mutableStateOf<String?>(null) }

    Column(modifier = modifier.fillMaxWidth()) {
        SectionSilkscreenHeader(title = "生活指数", meta = "${indices.size} 项参考")
        indices.forEachIndexed { idx, item ->
            val key = "${item.type}_${item.name}"
            val isExpanded = expandedType == key
            if (idx > 0) {
                Box(modifier = Modifier.fillMaxWidth().height(0.5.dp).background(colors.hairline))
            }
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable { expandedType = if (isExpanded) null else key }
                    .padding(vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(3.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = item.name,
                        fontSize = 12.5.sp,
                        fontWeight = FontWeight.Medium,
                        color = colors.ink,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f).padding(end = 8.dp)
                    )
                    val tag = listOfNotNull(
                        item.category.takeIf { it.isNotBlank() },
                        item.level.takeIf { it.isNotBlank() }?.let { "Lv.$it" }
                    ).joinToString(" · ")
                    if (tag.isNotEmpty()) {
                        Text(
                            text = tag,
                            style = TextStyle(
                                fontFamily = FontFamily.Monospace,
                                fontSize = 10.5.sp,
                                color = colors.sub
                            ),
                            maxLines = 1,
                            softWrap = false
                        )
                    }
                }
                if (item.text.isNotBlank()) {
                    Text(
                        text = item.text,
                        fontSize = 11.sp,
                        color = colors.sub.copy(alpha = 0.90f),
                        maxLines = if (isExpanded) 5 else 1,
                        overflow = TextOverflow.Ellipsis,
                        lineHeight = 16.sp
                    )
                }
            }
        }
    }
}

/** 克制的数据溯源页脚：当前数据源、回退说明、更新时间与官方归属链接 */
@Composable
private fun DataProvenanceFooter(
    provenance: WeatherDataProvenance?,
    dataSourceMode: WeatherDataSourceMode,
    timezoneId: String,
    fetchedAtEpochSeconds: Long,
    isCachedOffline: Boolean,
    modifier: Modifier = Modifier
) {
    val colors = KonghouTheme.colors
    val uriHandler = LocalUriHandler.current
    val effectiveFetched = provenance?.fetchedAtEpochSeconds?.takeIf { it > 0L } ?: fetchedAtEpochSeconds
    val updateStr = remember(effectiveFetched, timezoneId, isCachedOffline) {
        if (effectiveFetched <= 0L) {
            "待同步"
        } else {
            val zone = runCatching { ZoneId.of(timezoneId) }.getOrDefault(ZoneId.of("Asia/Shanghai"))
            val zdt = Instant.ofEpochSecond(effectiveFetched).atZone(zone)
            val hhmm = "%02d:%02d".format(Locale.US, zdt.hour, zdt.minute)
            if (isCachedOffline) "缓存 $hhmm" else "更新 $hhmm"
        }
    }
    val providerLabel = when {
        dataSourceMode == WeatherDataSourceMode.HYBRID_SUPPLEMENT -> "混合补充"
        provenance?.providerId == WeatherProviderId.QWEATHER -> "和风天气"
        dataSourceMode == WeatherDataSourceMode.QWEATHER_PRIMARY &&
            !provenance?.fieldProvenance?.fallbackReason.isNullOrBlank() -> "Open-Meteo (已回退)"
        else -> "Open-Meteo"
    }
    val fallbackReason = provenance?.fieldProvenance?.fallbackReason

    Column(
        modifier = modifier
            .fillMaxWidth()
            .border(0.5.dp, colors.hairline, RectangleShape)
            .padding(horizontal = 10.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(3.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = "数据源 · $providerLabel",
                fontSize = 10.5.sp,
                fontWeight = FontWeight.Medium,
                color = colors.ink.copy(alpha = 0.85f)
            )
            Text(
                text = updateStr,
                style = KonghouTheme.tabularNumberStyle.copy(fontSize = 10.5.sp, color = colors.sub)
            )
        }
        if (!fallbackReason.isNullOrBlank()) {
            Text(
                text = fallbackReason,
                fontSize = 10.5.sp,
                color = colors.signalAccent,
                lineHeight = 14.sp
            )
        }
        val attributions = provenance?.attributions.orEmpty()
        if (attributions.isNotEmpty()) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                attributions.forEach { attr ->
                    Text(
                        text = attr,
                        style = TextStyle(
                            fontFamily = FontFamily.Monospace,
                            fontSize = 9.5.sp,
                            color = colors.sub.copy(alpha = 0.78f)
                        ),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier
                            .weight(1f, fill = false)
                            .clickable(enabled = attr.startsWith("https://")) {
                                runCatching { uriHandler.openUri(attr) }
                            }
                    )
                }
            }
        }
    }
}
