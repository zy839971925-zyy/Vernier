package com.vernierweather.app.data.provider

import com.vernierweather.app.domain.model.AirQualitySnapshot
import com.vernierweather.app.domain.model.CityRecord
import com.vernierweather.app.domain.model.DailyWeatherSummary
import com.vernierweather.app.domain.model.HourlyWeatherSlot
import com.vernierweather.app.domain.model.WeatherBundle
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import okhttp3.HttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit
import java.util.Locale
import kotlin.math.roundToInt

/**
 * QWeather (和风天气) v1 API preparation verified against https://dev.qweather.com/docs/:
 * - Custom developer API Host (`https://{api-host}`, runtime-configured, NEVER hardcoded)
 * - Preferred Auth: `Authorization: Bearer <JWT>` (EdDSA/ES256 signed by backend token issuer)
 * - Secondary Auth: `X-QW-Api-Key: <key>` (injected at runtime only; NEVER embedded in source)
 * - Endpoints:
 *   - GET /weather/v1/current/{latitude}/{longitude}
 *   - GET /weather/v1/hourly/{latitude}/{longitude}?hours=72
 *   - GET /weather/v1/daily/{latitude}/{longitude}?days=7
 *   - GET /airquality/v1/current/{latitude}/{longitude}
 *   - GET /weatheralert/v1/current/{latitude}/{longitude}
 */
sealed interface QWeatherAuthHeader {
    val headerName: String
    val headerValue: String

    data class JwtBearer(val token: String) : QWeatherAuthHeader {
        override val headerName: String = "Authorization"
        override val headerValue: String = "Bearer $token"
    }

    data class ApiKey(val key: String) : QWeatherAuthHeader {
        override val headerName: String = "X-QW-Api-Key"
        override val headerValue: String = key
    }
}

fun interface QWeatherAuthProvider {
    suspend fun currentAuthHeader(): QWeatherAuthHeader
}

data class QWeatherConfig(
    val apiHost: String,
    val language: String = "zh",
    val useLocalTime: Boolean = false
) {
    val isValid: Boolean
        get() {
            val h = apiHost.trim()
            return h.isNotEmpty() && !h.contains("://") && !h.contains("/")
        }
}

class QWeatherProvider(
    private val okHttp: OkHttpClient,
    private val config: QWeatherConfig? = null,
    private val authProvider: QWeatherAuthProvider? = null
) : WeatherProvider {

    private val json = Json { ignoreUnknownKeys = true }

    override val id: WeatherProviderId = WeatherProviderId.QWEATHER
    override val isConfigured: Boolean
        get() = config != null && config.isValid && authProvider != null

    override val capabilities: Set<WeatherProviderCapability> = setOf(
        WeatherProviderCapability.CURRENT,
        WeatherProviderCapability.HOURLY_FORECAST,
        WeatherProviderCapability.DAILY_FORECAST,
        WeatherProviderCapability.AIR_QUALITY,
        WeatherProviderCapability.WEATHER_ALERTS,
        WeatherProviderCapability.ASTRONOMY
    )

    override suspend fun fetchWeather(
        city: CityRecord,
        previousAqiFallback: AirQualitySnapshot?
    ): WeatherProviderResult = coroutineScope {
        val cfg = config?.takeIf { it.isValid } ?: throw WeatherProviderNotConfiguredException(id)
        val auth = authProvider ?: throw WeatherProviderNotConfiguredException(id)
        val header = auth.currentAuthHeader()

        val lat = String.format(Locale.US, "%.2f", city.latitude)
        val lon = String.format(Locale.US, "%.2f", city.longitude)

        val currentDef = async {
            getJson<QWeatherCurrentDto>(
                cfg.apiHost,
                "/weather/v1/current/$lat/$lon",
                mapOf("lang" to cfg.language, "localTime" to cfg.useLocalTime.toString()),
                header
            )
        }
        val hourlyDef = async {
            getJson<QWeatherHourlyDto>(
                cfg.apiHost,
                "/weather/v1/hourly/$lat/$lon",
                mapOf("hours" to "72", "lang" to cfg.language),
                header
            )
        }
        val dailyDef = async {
            getJson<QWeatherDailyDto>(
                cfg.apiHost,
                "/weather/v1/daily/$lat/$lon",
                mapOf("days" to "7", "lang" to cfg.language),
                header
            )
        }
        val airDef = async {
            runCatching {
                getJson<QWeatherAirCurrentDto>(
                    cfg.apiHost,
                    "/airquality/v1/current/$lat/$lon",
                    mapOf("lang" to cfg.language),
                    header
                )
            }.getOrNull()
        }
        val alertDef = async {
            runCatching {
                getJson<QWeatherAlertDto>(
                    cfg.apiHost,
                    "/weatheralert/v1/current/$lat/$lon",
                    mapOf("lang" to cfg.language),
                    header
                )
            }.getOrNull()
        }

        val mapped = QWeatherMapper.mapToResult(
            city = city,
            current = currentDef.await(),
            hourly = hourlyDef.await(),
            daily = dailyDef.await(),
            air = airDef.await(),
            alerts = alertDef.await()
        )
        if (mapped.bundle.airQuality == null && previousAqiFallback != null) {
            mapped.copy(bundle = mapped.bundle.copy(airQuality = previousAqiFallback))
        } else {
            mapped
        }
    }

    override suspend fun searchCities(query: String): List<CityRecord> = emptyList()

    private suspend inline fun <reified T> getJson(
        host: String,
        path: String,
        query: Map<String, String>,
        auth: QWeatherAuthHeader
    ): T = withContext(Dispatchers.IO) {
        val urlBuilder = HttpUrl.Builder()
            .scheme("https")
            .host(host.trim())
            .encodedPath(path)
        for ((k, v) in query) urlBuilder.addQueryParameter(k, v)
        val req = Request.Builder()
            .url(urlBuilder.build())
            .header(auth.headerName, auth.headerValue)
            .header("Accept-Encoding", "gzip")
            .get()
            .build()
        okHttp.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) error("QWeather HTTP ${resp.code}")
            val body = resp.body?.string() ?: error("QWeather empty response")
            json.decodeFromString<T>(body)
        }
    }
}

// MARK: - QWeather v1 Official DTOs

@Serializable
data class QWeatherMetadataDto(
    val tag: String? = null,
    val attributions: List<String>? = null
)

@Serializable
data class QWeatherValueUnitDto(
    val value: Double? = null,
    val unit: String? = null
)

@Serializable
data class QWeatherConditionDto(
    val text: String? = null,
    val code: String? = null
)

@Serializable
data class QWeatherWindDirectionDto(
    val degree: Double? = null,
    val compass: String? = null
)

@Serializable
data class QWeatherWindDto(
    val direction: QWeatherWindDirectionDto? = null,
    val speed: QWeatherValueUnitDto? = null,
    val scale: Int? = null
)

@Serializable
data class QWeatherPrecipitationDto(
    val amount: QWeatherValueUnitDto? = null,
    val intensity: QWeatherValueUnitDto? = null,
    val probability: Double? = null,
    val type: String? = null
)

@Serializable
data class QWeatherCurrentDto(
    val metadata: QWeatherMetadataDto? = null,
    val validTime: String? = null,
    val condition: QWeatherConditionDto? = null,
    val temperature: QWeatherValueUnitDto? = null,
    val feelsLike: QWeatherValueUnitDto? = null,
    val humidity: Double? = null,
    val wind: QWeatherWindDto? = null,
    val windGust: QWeatherValueUnitDto? = null,
    val precipitation: QWeatherPrecipitationDto? = null,
    val pressure: QWeatherValueUnitDto? = null,
    val visibility: QWeatherValueUnitDto? = null,
    val dewPoint: QWeatherValueUnitDto? = null,
    val cloudCover: Double? = null,
    val uvIndex: Double? = null
)

@Serializable
data class QWeatherHourlyItemDto(
    val forecastTime: String? = null,
    val condition: QWeatherConditionDto? = null,
    val temperature: QWeatherValueUnitDto? = null,
    val feelsLike: QWeatherValueUnitDto? = null,
    val humidity: Double? = null,
    val wind: QWeatherWindDto? = null,
    val windGust: QWeatherValueUnitDto? = null,
    val precipitation: QWeatherPrecipitationDto? = null,
    val pressure: QWeatherValueUnitDto? = null,
    val visibility: QWeatherValueUnitDto? = null,
    val dewPoint: QWeatherValueUnitDto? = null,
    val cloudCover: Double? = null,
    val uvIndex: Double? = null
)

@Serializable
data class QWeatherHourlyDto(
    val metadata: QWeatherMetadataDto? = null,
    val hours: List<QWeatherHourlyItemDto> = emptyList()
)

@Serializable
data class QWeatherAstroDto(
    val sunrise: String? = null,
    val sunset: String? = null,
    val moonrise: String? = null,
    val moonset: String? = null,
    val moonPhase: String? = null
)

@Serializable
data class QWeatherHalfDayDto(
    val condition: QWeatherConditionDto? = null,
    val precipitation: QWeatherPrecipitationDto? = null,
    val wind: QWeatherWindDto? = null,
    val windGustMax: QWeatherValueUnitDto? = null,
    val cloudCover: Double? = null,
    val humidity: Double? = null
)

@Serializable
data class QWeatherDailyItemDto(
    val forecastStartTime: String? = null,
    val astro: QWeatherAstroDto? = null,
    val temperatureMax: QWeatherValueUnitDto? = null,
    val temperatureMin: QWeatherValueUnitDto? = null,
    val uvIndexMax: Double? = null,
    val daytime: QWeatherHalfDayDto? = null,
    val nighttime: QWeatherHalfDayDto? = null
)

@Serializable
data class QWeatherDailyDto(
    val metadata: QWeatherMetadataDto? = null,
    val days: List<QWeatherDailyItemDto> = emptyList()
)

@Serializable
data class QWeatherAirIndexDto(
    val code: String? = null,
    val aqi: Double? = null
)

@Serializable
data class QWeatherPollutantDto(
    val code: String? = null,
    val concentration: QWeatherValueUnitDto? = null
)

@Serializable
data class QWeatherAirCurrentDto(
    val metadata: QWeatherMetadataDto? = null,
    val indexes: List<QWeatherAirIndexDto>? = null,
    val pollutants: List<QWeatherPollutantDto>? = null
)

@Serializable
data class QWeatherAlertItemDto(
    val id: String? = null,
    val headline: String? = null,
    val severity: String? = null,
    val eventType: QWeatherConditionDto? = null,
    val description: String? = null,
    val issuedTime: String? = null,
    val expireTime: String? = null,
    val senderName: String? = null
)

@Serializable
data class QWeatherAlertDto(
    val metadata: QWeatherMetadataDto? = null,
    val alerts: List<QWeatherAlertItemDto>? = null
)

object QWeatherMapper {

    fun mapToResult(
        city: CityRecord,
        current: QWeatherCurrentDto,
        hourly: QWeatherHourlyDto,
        daily: QWeatherDailyDto,
        air: QWeatherAirCurrentDto? = null,
        alerts: QWeatherAlertDto? = null,
        nowEpochSeconds: Long = Instant.now().epochSecond
    ): WeatherProviderResult {
        val zone = runCatching { ZoneId.of(city.timezone) }.getOrDefault(ZoneId.of("Asia/Shanghai"))
        val currentEpoch = required(parseIsoEpoch(current.validTime), "current.validTime")
        require(hourly.hours.isNotEmpty()) { "QWeather hourly forecast is empty" }
        require(daily.days.isNotEmpty()) { "QWeather daily forecast is empty" }
        val todayLocal = Instant.ofEpochSecond(currentEpoch).atZone(zone).toLocalDate()

        val dailySummaries = daily.days.mapIndexed { idx, d ->
            val startEpoch = required(parseIsoEpoch(d.forecastStartTime), "daily.forecastStartTime")
            val zdt = Instant.ofEpochSecond(startEpoch).atZone(zone)
            val iso = zdt.toLocalDate().format(DateTimeFormatter.ISO_LOCAL_DATE)
            val label = when (idx) {
                0 -> "今日"
                1 -> "明日"
                else -> "${zdt.monthValue}/${zdt.dayOfMonth}"
            }
            DailyWeatherSummary(
                dateEpochSeconds = startEpoch,
                dateIso = iso,
                dateLabel = label,
                weatherCode = required(mapQWeatherCodeToWmo(d.daytime?.condition?.code), "daily.condition"),
                tempMaxC = required(d.temperatureMax?.value, "daily.temperatureMax"),
                tempMinC = required(d.temperatureMin?.value, "daily.temperatureMin"),
                precipProbMax = (required(d.daytime?.precipitation?.probability, "daily.precipitation.probability") * 100.0).roundToInt(),
                uvIndexMax = required(d.uvIndexMax, "daily.uvIndexMax"),
                sunriseEpoch = required(parseIsoEpoch(d.astro?.sunrise), "daily.sunrise"),
                sunsetEpoch = required(parseIsoEpoch(d.astro?.sunset), "daily.sunset"),
                precipSumMm = required(d.daytime?.precipitation?.amount?.value, "daily.precipitation.amount"),
                windSpeedMaxKmh = required(convertSpeedToKmh(d.daytime?.wind?.speed), "daily.wind.speed"),
                rainSumMm = if (d.daytime?.precipitation?.type == "rain") d.daytime.precipitation.amount?.value else null,
                snowfallSumMm = if (d.daytime?.precipitation?.type == "snow") d.daytime.precipitation.amount?.value else null,
                precipitationHours = null,
                windGustsMaxKmh = convertSpeedToKmh(d.daytime?.windGustMax)
            )
        }

        val slots = hourly.hours.mapNotNull { h ->
            val ep = parseIsoEpoch(h.forecastTime) ?: return@mapNotNull null
            val zdt = Instant.ofEpochSecond(ep).atZone(zone)
            val isDay = inferIsDay(ep, dailySummaries, h.condition?.code)
            HourlyWeatherSlot(
                epochSeconds = ep,
                localHour = zdt.hour,
                dayOffset = ChronoUnit.DAYS.between(todayLocal, zdt.toLocalDate()).toInt(),
                displayTime = "%02d:00".format(Locale.US, zdt.hour),
                tempC = required(h.temperature?.value, "hourly.temperature"),
                apparentTempC = required(h.feelsLike?.value, "hourly.feelsLike"),
                dewPointC = required(h.dewPoint?.value, "hourly.dewPoint"),
                humidityPercent = h.humidity?.let { (it * 100.0).roundToInt() },
                precipProbPercent = (required(h.precipitation?.probability, "hourly.precipitation.probability") * 100.0).roundToInt(),
                precipMm = required(h.precipitation?.amount?.value, "hourly.precipitation.amount"),
                weatherCode = required(mapQWeatherCodeToWmo(h.condition?.code), "hourly.condition"),
                isDay = isDay,
                windSpeedKmh = required(convertSpeedToKmh(h.wind?.speed), "hourly.wind.speed"),
                windDirDeg = required(h.wind?.direction?.degree?.roundToInt(), "hourly.wind.direction"),
                uvIndex = required(h.uvIndex, "hourly.uvIndex"),
                visibilityMeters = required(h.visibility?.value, "hourly.visibility"),
                surfacePressureHpa = h.pressure?.value,
                windGustsKmh = convertSpeedToKmh(h.windGust),
                cloudCoverPercent = h.cloudCover?.let { (it * 100.0).roundToInt() },
                snowfallMm = if (h.precipitation?.type == "snow") h.precipitation.amount?.value else null,
                shortwaveWm2 = null
            )
        }

        require(slots.isNotEmpty()) { "QWeather has no valid hourly readings" }
        val nowSlotIndex = slots.indexOfLast { it.epochSeconds <= currentEpoch }.coerceAtLeast(0)
        val today = dailySummaries.first()
        val airSnap = air?.let { a ->
            val usAqi = a.indexes?.firstOrNull { it.code == "us-epa" }?.aqi?.roundToInt()
            val euAqi = a.indexes?.firstOrNull { it.code == "eu-eea" }?.aqi?.roundToInt()
            val pm25 = a.pollutants?.firstOrNull { it.code.equals("pm2p5", true) }?.concentration?.value
            val pm10 = a.pollutants?.firstOrNull { it.code.equals("pm10", true) }?.concentration?.value
            if (usAqi != null && pm25 != null && pm10 != null && euAqi != null) {
                AirQualitySnapshot(
                    usAqi = usAqi,
                    europeanAqi = euAqi,
                    pm25 = pm25,
                    pm10 = pm10,
                    updatedEpochSeconds = nowEpochSeconds,
                    co = a.pollutants?.firstOrNull { it.code.equals("co", true) }?.concentration?.value,
                    no2 = a.pollutants?.firstOrNull { it.code.equals("no2", true) }?.concentration?.value,
                    so2 = a.pollutants?.firstOrNull { it.code.equals("so2", true) }?.concentration?.value,
                    o3 = a.pollutants?.firstOrNull { it.code.equals("o3", true) }?.concentration?.value
                )
            } else null
        }

        val bundle = WeatherBundle(
            city = city,
            timezoneId = zone.id,
            fetchedAtEpochSeconds = nowEpochSeconds,
            currentEpochSeconds = currentEpoch,
            currentTempC = required(current.temperature?.value, "current.temperature"),
            currentApparentC = required(current.feelsLike?.value, "current.feelsLike"),
            currentHumidity = current.humidity?.let { (it * 100.0).roundToInt() },
            currentPrecipMm = required(current.precipitation?.amount?.value, "current.precipitation.amount"),
            currentWeatherCode = required(mapQWeatherCodeToWmo(current.condition?.code), "current.condition"),
            currentIsDay = inferIsDay(currentEpoch, dailySummaries, current.condition?.code),
            currentWindKmh = required(convertSpeedToKmh(current.wind?.speed), "current.wind.speed"),
            currentWindDirDeg = required(current.wind?.direction?.degree?.roundToInt(), "current.wind.direction"),
            currentPressureHpa = current.pressure?.value,
            currentWindGustsKmh = convertSpeedToKmh(current.windGust),
            currentCloudCoverPercent = current.cloudCover?.let { (it * 100.0).roundToInt() },
            currentSnowfallMm = if (current.precipitation?.type == "snow") current.precipitation.amount?.value else null,
            todayHighC = today.tempMaxC,
            todayLowC = today.tempMinC,
            nowSlotIndex = nowSlotIndex,
            hourlySlots = slots,
            dailySummaries = dailySummaries,
            airQuality = airSnap,
            isCachedOffline = false
        )

        val alertItems = alerts?.alerts.orEmpty().mapNotNull { a ->
            val hl = a.headline?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
            WeatherAlertItem(
                id = a.id ?: "${hl.hashCode()}",
                headline = hl,
                severity = a.severity,
                eventType = a.eventType?.text,
                description = a.description,
                issuedEpochSeconds = parseIsoEpoch(a.issuedTime),
                expiresEpochSeconds = parseIsoEpoch(a.expireTime),
                senderName = a.senderName
            )
        }

        val provenance = WeatherDataProvenance(
            providerId = WeatherProviderId.QWEATHER,
            displayName = WeatherProviderId.QWEATHER.displayName,
            attributions = current.metadata?.attributions ?: listOf("https://dev.qweather.com/"),
            fetchedAtEpochSeconds = nowEpochSeconds,
            validUntilEpochSeconds = nowEpochSeconds + 15L * 60L,
            resolutionNote = "QWeather; resolution depends on product and location"
        )

        return WeatherProviderResult(bundle = bundle, provenance = provenance, alerts = alertItems)
    }

    // Current Android domain uses non-null measurements. Reject incomplete provider
    // records rather than fabricate numbers. QWeather stays opt-in/unconfigured.
    private fun <T : Any> required(value: T?, field: String): T {
        require(value != null && (value !is Double || value.isFinite())) {
            "QWeather missing or invalid required field: $field"
        }
        return value
    }

    fun mapQWeatherCodeToWmo(code: String?): Int? {
        val n = code?.toIntOrNull() ?: return null
        return when (n) {
            100, 150 -> 0
            102 -> 1
            101, 103, 151, 152, 153 -> 2
            104 -> 3
            302, 303, 304 -> 95
            309 -> 51
            300, 305, 350 -> 61
            301, 306, 307, 308, 310, 311, 312, 314, 315, 316, 317, 318, 351, 399 -> 65
            313 -> 66
            404, 405, 406, 456 -> 67
            400, 401, 402, 403, 407, 408, 409, 410, 457, 499 -> 73
            500, 501, 502, 503, 504, 507, 508, 509, 510, 511, 512, 513, 514, 515 -> 45
            else -> null
        }
    }

    fun convertSpeedToKmh(speed: QWeatherValueUnitDto?): Double? {
        val v = speed?.value ?: return null
        return when (speed.unit?.lowercase(Locale.US)) {
            "m/s", "mps" -> v * 3.6
            "km/h", "kmh", "kph" -> v
            else -> null
        }
    }

    private fun inferIsDay(epochSec: Long, days: List<DailyWeatherSummary>, code: String?): Boolean {
        val n = code?.toIntOrNull()
        if (n != null && (n in 150..153 || n == 350 || n == 351 || n == 456 || n == 457)) return false
        val match = days.firstOrNull { it.sunriseEpoch > 0L && it.sunsetEpoch > 0L && kotlin.math.abs(it.sunriseEpoch - epochSec) < 86_400L }
        if (match != null) return epochSec in match.sunriseEpoch until match.sunsetEpoch
        return true
    }

    private fun parseIsoEpoch(raw: String?): Long? {
        if (raw.isNullOrBlank()) return null
        return runCatching { Instant.parse(raw).epochSecond }.getOrNull()
    }
}
