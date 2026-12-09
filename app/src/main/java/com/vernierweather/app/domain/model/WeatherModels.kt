package com.vernierweather.app.domain.model

import androidx.compose.runtime.Immutable
import com.vernierweather.app.data.provider.MinutelyPrecipitationPoint
import com.vernierweather.app.data.provider.WeatherAlertItem
import com.vernierweather.app.data.provider.WeatherDataProvenance
import kotlinx.serialization.Serializable
import kotlin.math.asin
import kotlin.math.cos
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

enum class WeatherGlyphType {
    CLEAR_DAY,
    PARTLY_CLOUDY_DAY,
    OVERCAST,
    FOG_HAZE,
    LIGHT_RAIN,
    HEAVY_RAIN,
    THUNDERSTORM,
    SNOW,
    SLEET,
    WINDY_DUST,
    CLEAR_NIGHT,
    CLOUDY_NIGHT
}

enum class ThemePreference { SYSTEM, LIGHT, DARK }
enum class TypographyStyle { MATRIX, STANDARD }
enum class ColorMode { PHYSICAL_SKY, MONOCHROME }
enum class GlassLevel(val amount: Float) { SOLID(0f), SOFT(0.55f), CLEAR(1f) }
enum class TempUnit { CELSIUS, FAHRENHEIT }
enum class WindUnit { BEAUFORT, KMH, MS }
enum class AppTab { NOW, RADAR, CITIES }
enum class RadarLayerMode { LIVE_RADAR, FORECAST_GRID }
@Serializable
enum class WeatherDataSourceMode { OPEN_METEO_ONLY, QWEATHER_PRIMARY, HYBRID_SUPPLEMENT }
@Serializable
enum class QWeatherAuthMode { API_KEY, JWT_ED25519 }
@Serializable
enum class WeatherRefreshPolicy(val ttlSeconds: Long?) {
    MINUTES_15(15L * 60L),
    MINUTES_30(30L * 60L),
    MINUTES_60(60L * 60L),
    MANUAL_ONLY(null)
}

@Immutable
@Serializable
data class CityRecord(
    val id: String,
    val name: String,
    val admin1: String = "",
    val country: String = "中国",
    val latitude: Double,
    val longitude: Double,
    val timezone: String = "Asia/Shanghai",
    val isCurrentLocation: Boolean = false,
    val district: String = "",
    val street: String = ""
) {
    /** 精细区县/街道副标（如「徐汇区 · 衡山路」或「浦东新区」），无精细信息时为空串 */
    val fineLocationLabel: String
        get() = listOf(district, street)
            .map { it.trim() }
            .filter { it.isNotEmpty() && it != name }
            .distinct()
            .joinToString(" · ")

    fun isSameCityAs(other: CityRecord): Boolean {
        if (id == other.id) return true
        val n1 = normalizeCityName(name)
        val n2 = normalizeCityName(other.name)
        val distKm = haversineKm(latitude, longitude, other.latitude, other.longitude)
        if (n1.isNotEmpty() && n1 == n2 && distKm <= 65.0) return true
        return distKm <= 18.0 && (n1.isEmpty() || n2.isEmpty() || n1.contains(n2) || n2.contains(n1))
    }

    companion object {
        fun normalizeCityName(raw: String): String = raw.trim()
            .removeSuffix("特别行政区")
            .removeSuffix("自治州")
            .removeSuffix("地区")
            .removeSuffix("市")
            .lowercase()

        fun haversineKm(lat1: Double, lon1: Double, lat2: Double, lon2: Double): Double {
            val r = 6371.0
            val dLat = Math.toRadians(lat2 - lat1)
            val dLon = Math.toRadians(lon2 - lon1)
            val a = sin(dLat / 2).pow(2) +
                cos(Math.toRadians(lat1)) * cos(Math.toRadians(lat2)) * sin(dLon / 2).pow(2)
            return 2.0 * r * asin(sqrt(a.coerceIn(0.0, 1.0)))
        }
    }
}

/**
 * 城市列表自动去重：若定位城市与预设城市同城，优先保留 isCurrentLocation = true 且保留精细区/街信息
 */
fun List<CityRecord>.deduplicateCities(): List<CityRecord> {
    val result = ArrayList<CityRecord>(size)
    val ordered = sortedByDescending { it.isCurrentLocation }
    for (c in ordered) {
        val existingIdx = result.indexOfFirst { it.isSameCityAs(c) }
        if (existingIdx < 0) {
            result.add(c)
        } else {
            val ex = result[existingIdx]
            if (ex.district.isBlank() && c.district.isNotBlank()) {
                result[existingIdx] = ex.copy(district = c.district, street = c.street.ifBlank { ex.street })
            }
        }
    }
    return result
}

@Immutable
@Serializable
data class HourlyWeatherSlot(
    val epochSeconds: Long,
    val localHour: Int,
    val dayOffset: Int,
    val displayTime: String,
    val tempC: Double,
    val apparentTempC: Double,
    val dewPointC: Double? = null,
    val humidityPercent: Int?,
    val precipProbPercent: Int? = null,
    val precipMm: Double,
    val weatherCode: Int,
    val isDay: Boolean,
    val windSpeedKmh: Double,
    val windDirDeg: Int,
    val uvIndex: Double? = null,
    val visibilityMeters: Double? = null,
    val surfacePressureHpa: Double? = null,
    val windGustsKmh: Double? = null,
    val cloudCoverPercent: Int? = null,
    val snowfallMm: Double? = null,
    val shortwaveWm2: Double? = null,
    val precipType: String? = null
)

@Immutable
@Serializable
data class DailyWeatherSummary(
    val dateEpochSeconds: Long,
    val dateIso: String = "",
    val dateLabel: String,
    val weatherCode: Int,
    val tempMaxC: Double,
    val tempMinC: Double,
    val precipProbMax: Int? = null,
    val uvIndexMax: Double? = null,
    val sunriseEpoch: Long? = null,
    val sunsetEpoch: Long? = null,
    val precipSumMm: Double? = null,
    val windSpeedMaxKmh: Double? = null,
    val rainSumMm: Double? = null,
    val snowfallSumMm: Double? = null,
    val precipitationHours: Double? = null,
    val windGustsMaxKmh: Double? = null,
    val moonPhaseName: String? = null,
    val moonriseEpoch: Long? = null,
    val moonsetEpoch: Long? = null
)

@Immutable
@Serializable
data class AirQualitySnapshot(
    val usAqi: Int,
    val europeanAqi: Int? = null,
    val pm25: Double,
    val pm10: Double,
    val updatedEpochSeconds: Long,
    val co: Double? = null,
    val no2: Double? = null,
    val so2: Double? = null,
    val o3: Double? = null,
    val aqiStandard: String? = null,
    val aqiCategory: String? = null,
    val primaryPollutant: String? = null
)

@Immutable
@Serializable
data class LifestyleIndexItem(
    val type: String,
    val name: String,
    val level: String,
    val category: String,
    val text: String
)

fun AirQualitySnapshot.isFreshAt(nowEpochSeconds: Long, maxAgeSeconds: Long = 30L * 60L): Boolean {
    if (updatedEpochSeconds <= 0L) return false
    val age = nowEpochSeconds - updatedEpochSeconds
    return age in 0L..maxAgeSeconds
}

@Immutable
@Serializable
data class WeatherBundle(
    val city: CityRecord,
    val timezoneId: String,
    val fetchedAtEpochSeconds: Long,
    val currentEpochSeconds: Long,
    val currentTempC: Double,
    val currentApparentC: Double,
    val currentHumidity: Int?,
    val currentPrecipMm: Double? = null,
    val currentWeatherCode: Int,
    val currentIsDay: Boolean,
    val currentWindKmh: Double? = null,
    val currentWindDirDeg: Int? = null,
    val currentPressureHpa: Double? = null,
    val currentWindGustsKmh: Double? = null,
    val currentCloudCoverPercent: Int? = null,
    val currentSnowfallMm: Double? = null,
    val todayHighC: Double? = null,
    val todayLowC: Double? = null,
    val nowSlotIndex: Int,
    val hourlySlots: List<HourlyWeatherSlot>,
    val dailySummaries: List<DailyWeatherSummary>,
    val airQuality: AirQualitySnapshot? = null,
    val isCachedOffline: Boolean = false,
    val minutelySummary: String? = null,
    val minutelyPrecipitation: List<MinutelyPrecipitationPoint> = emptyList(),
    val activeAlerts: List<WeatherAlertItem> = emptyList(),
    val lifestyleIndices: List<LifestyleIndexItem> = emptyList(),
    val provenance: WeatherDataProvenance? = null
)

@Immutable
data class RadarFrameSample(
    val epochSeconds: Long,
    val labelTime: String,
    val isForecast: Boolean,
    val intensities: FloatArray,
    val echo50kmMean: Float = 0f,
    val echo50kmPeak: Float = 0f,
    val maxRadiusKm: Float = 120f
) {
    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is RadarFrameSample) return false
        return epochSeconds == other.epochSeconds &&
            isForecast == other.isForecast &&
            maxRadiusKm == other.maxRadiusKm &&
            intensities.contentEquals(other.intensities)
    }

    override fun hashCode(): Int {
        var result = epochSeconds.hashCode()
        result = 31 * result + isForecast.hashCode()
        result = 31 * result + maxRadiusKm.hashCode()
        result = 31 * result + intensities.contentHashCode()
        return result
    }
}

@Immutable
data class RadarTimeline(
    val frames: List<RadarFrameSample>,
    val nowIndex: Int,
    val hasLivePast: Boolean,
    val isFallback: Boolean = false
)

@Immutable
data class UserPreferences(
    val theme: ThemePreference = ThemePreference.SYSTEM,
    val colorMode: ColorMode = ColorMode.PHYSICAL_SKY,
    val typographyStyle: TypographyStyle = TypographyStyle.MATRIX,
    val tempUnit: TempUnit = TempUnit.CELSIUS,
    val windUnit: WindUnit = WindUnit.BEAUFORT,
    val motionEnabled: Boolean = true,
    val glassLevel: GlassLevel = GlassLevel.SOFT,
    val ambientMotionEnabled: Boolean = true,
    val thunderFlashEnabled: Boolean = true,
    val hapticsEnabled: Boolean = true,
    val soundEnabled: Boolean = true,
    val activeCityId: String = "shanghai",
    val hasPromptedLocationOnce: Boolean = false,
    val dataSourceMode: WeatherDataSourceMode = WeatherDataSourceMode.OPEN_METEO_ONLY,
    val qweatherHost: String = "",
    val qweatherAuthMode: QWeatherAuthMode = QWeatherAuthMode.API_KEY,
    val refreshPolicy: WeatherRefreshPolicy = WeatherRefreshPolicy.MINUTES_15
)


/** Follow the live index only if live was selected. Otherwise retain the selected timestamp. */
internal fun WeatherBundle.selectionAfterRefresh(previous: WeatherBundle?, selected: Int): Int {
    if (previous == null || previous.city.id != city.id || selected == previous.nowSlotIndex) return nowSlotIndex
    val epoch = previous.hourlySlots.getOrNull(selected)?.epochSeconds ?: return nowSlotIndex
    return hourlySlots.indexOfFirst { it.epochSeconds == epoch }.takeIf { it >= 0 } ?: nowSlotIndex
}
