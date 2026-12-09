package com.vernierweather.app.data.provider

import com.vernierweather.app.data.local.QWeatherHostValidator
import com.vernierweather.app.domain.model.AirQualitySnapshot
import com.vernierweather.app.domain.model.CityRecord
import com.vernierweather.app.domain.model.DailyWeatherSummary
import com.vernierweather.app.domain.model.HourlyWeatherSlot
import com.vernierweather.app.domain.model.LifestyleIndexItem
import com.vernierweather.app.domain.model.WeatherBundle
import kotlinx.coroutines.CancellationException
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
import java.time.LocalDate
import java.time.LocalTime
import java.time.OffsetDateTime
import java.time.ZoneId
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit
import java.util.Locale
import kotlin.math.roundToInt

/**
 * QWeather (和风天气) v7 / v1 API provider:
 * - Custom developer API Host (`https://{sub}.qweatherapi.com`, runtime-configured, NEVER hardcoded)
 * - Auth via header ONLY (`Authorization: Bearer <JWT>` or `X-QW-Api-Key: <key>`), NEVER in query string
 * - Endpoints:
 *   - GET /v7/weather/now
 *   - GET /v7/weather/72h (fallback /v7/weather/24h)
 *   - GET /v7/weather/7d
 *   - GET /airquality/v1/current/{lat}/{lon} (fallback /v7/air/now)
 *   - GET /weatheralert/v1/current/{lat}/{lon} (fallback /v7/warning/now)
 *   - GET /v7/minutely/5m
 *   - GET /v7/indices/1d
 *   - GET /geo/v2/city/lookup (stateless; no persistent GeoAPI caching)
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

class QWeatherHttpException(val statusCode: Int, message: String) : RuntimeException(message)

data class QWeatherConfig(
    val apiHost: String,
    val language: String = "zh",
    val useLocalTime: Boolean = false
) {
    val normalizedHost: String?
        get() = QWeatherHostValidator.validateAndNormalize(apiHost).getOrNull()

    val isValid: Boolean
        get() = normalizedHost != null
}

data class QWeatherSupplements(
    val airQuality: AirQualitySnapshot? = null,
    val alerts: List<WeatherAlertItem> = emptyList(),
    val alertsAttempted: Boolean = false,
    val alertsSucceeded: Boolean = false,
    val minutelySummary: String? = null,
    val minutely: List<MinutelyPrecipitationPoint> = emptyList(),
    val minutelyAttempted: Boolean = false,
    val minutelySucceeded: Boolean = false,
    val lifestyleIndices: List<LifestyleIndexItem> = emptyList(),
    val indicesAttempted: Boolean = false,
    val indicesSucceeded: Boolean = false,
    val attributions: List<String> = emptyList(),
    val authOrRateLimitStatus: Int? = null,
    val partialError: String? = null
) {
    val anySucceeded: Boolean
        get() = airQuality != null || alertsSucceeded || minutelySucceeded || indicesSucceeded
}

class QWeatherProvider(
    private val okHttp: OkHttpClient,
    private val config: QWeatherConfig? = null,
    private val authProvider: QWeatherAuthProvider? = null
) : WeatherProvider {

    private val json = Json { ignoreUnknownKeys = true }

    override val id: WeatherProviderId = WeatherProviderId.QWEATHER
    override val isConfigured: Boolean
        get() = config?.normalizedHost != null && authProvider != null

    override val capabilities: Set<WeatherProviderCapability> = setOf(
        WeatherProviderCapability.CURRENT,
        WeatherProviderCapability.HOURLY_FORECAST,
        WeatherProviderCapability.DAILY_FORECAST,
        WeatherProviderCapability.MINUTELY_PRECIPITATION,
        WeatherProviderCapability.AIR_QUALITY,
        WeatherProviderCapability.WEATHER_ALERTS,
        WeatherProviderCapability.ASTRONOMY,
        WeatherProviderCapability.LIFESTYLE_INDICES,
        WeatherProviderCapability.CITY_SEARCH
    )

    override suspend fun fetchWeather(
        city: CityRecord,
        previousAqiFallback: AirQualitySnapshot?
    ): WeatherProviderResult = coroutineScope {
        val (host, cfg, header) = requireCredentials()
        val location = formatLonLat(city)
        val lat = String.format(Locale.US, "%.2f", city.latitude)
        val lon = String.format(Locale.US, "%.2f", city.longitude)

        val nowDef = async {
            getV7Json<QWeatherV7NowResponseDto>(
                host,
                "/v7/weather/now",
                mapOf("location" to location, "lang" to cfg.language),
                header
            )
        }
        val hourlyDef = async {
            fetchHourly72hWithFallback(host, location, cfg.language, header)
        }
        val dailyDef = async {
            getV7Json<QWeatherV7DailyResponseDto>(
                host,
                "/v7/weather/7d",
                mapOf("location" to location, "lang" to cfg.language),
                header
            )
        }
        val airDef = async { fetchAirQualityWithFallback(host, lat, lon, location, cfg.language, header) }
        val alertDef = async { fetchAlertsWithFallback(host, lat, lon, location, cfg.language, header) }
        val minutelyDef = async {
            runCatchingNonAuth {
                getV7Json<QWeatherV7MinutelyResponseDto>(
                    host,
                    "/v7/minutely/5m",
                    mapOf("location" to location, "lang" to cfg.language),
                    header,
                    allowNoContent = true
                )
            }
        }
        val indicesDef = async {
            runCatchingNonAuth {
                getV7Json<QWeatherV7IndicesResponseDto>(
                    host,
                    "/v7/indices/1d",
                    mapOf("location" to location, "type" to "0", "lang" to cfg.language),
                    header,
                    allowNoContent = true
                )
            }
        }

        val nowDto = nowDef.await()
        val hourlyDto = hourlyDef.await()
        val dailyDto = dailyDef.await()
        val (airV1, airV7) = airDef.await()
        val (alertV1, alertV7) = alertDef.await()
        val minutelyDto = minutelyDef.await()
        val indicesDto = indicesDef.await()

        val mapped = QWeatherMapper.mapV7ToResult(
            city = city,
            nowResponse = nowDto,
            hourlyResponse = hourlyDto,
            dailyResponse = dailyDto,
            airV1 = airV1,
            airV7 = airV7,
            alertsV1 = alertV1,
            alertsV7 = alertV7,
            minutelyV7 = minutelyDto,
            indicesV7 = indicesDto
        )

        if (mapped.bundle.airQuality == null && previousAqiFallback != null) {
            mapped.copy(bundle = mapped.bundle.copy(airQuality = previousAqiFallback))
        } else {
            mapped
        }
    }

    /**
     * Lightweight supplement fetch for HYBRID_SUPPLEMENT mode (AQI, alerts, minutely, indices).
     */
    suspend fun fetchSupplements(city: CityRecord): QWeatherSupplements = coroutineScope {
        val (host, cfg, header) = requireCredentials()
        val location = formatLonLat(city)
        val lat = String.format(Locale.US, "%.2f", city.latitude)
        val lon = String.format(Locale.US, "%.2f", city.longitude)

        val airDef = async {
            runCatchingStatus { fetchAirQualityWithFallback(host, lat, lon, location, cfg.language, header) }
        }
        val alertDef = async {
            runCatchingStatus { fetchAlertsWithFallback(host, lat, lon, location, cfg.language, header) }
        }
        val minutelyDef = async {
            runCatchingStatus {
                getV7Json<QWeatherV7MinutelyResponseDto>(
                    host,
                    "/v7/minutely/5m",
                    mapOf("location" to location, "lang" to cfg.language),
                    header,
                    allowNoContent = true
                )
            }
        }
        val indicesDef = async {
            runCatchingStatus {
                getV7Json<QWeatherV7IndicesResponseDto>(
                    host,
                    "/v7/indices/1d",
                    mapOf("location" to location, "type" to "0", "lang" to cfg.language),
                    header,
                    allowNoContent = true
                )
            }
        }

        val airRes = airDef.await()
        val alertRes = alertDef.await()
        val minutelyRes = minutelyDef.await()
        val indicesRes = indicesDef.await()

        val nowEpoch = Instant.now().epochSecond
        val airSnap = airRes.value?.let { (v1, v7) -> QWeatherMapper.mapAirQuality(v1, v7, nowEpoch) }
        val alerts = alertRes.value?.let { (v1, v7) -> QWeatherMapper.mapAlerts(v1, v7) }.orEmpty()
        val (minutelySummary, minutelyPoints) = minutelyRes.value?.let { QWeatherMapper.mapMinutely(it) } ?: (null to emptyList())
        val indices = indicesRes.value?.let { QWeatherMapper.mapIndices(it) }.orEmpty()

        val authStatus = listOfNotNull(
            airRes.authOrRateLimitStatus,
            alertRes.authOrRateLimitStatus,
            minutelyRes.authOrRateLimitStatus,
            indicesRes.authOrRateLimitStatus
        ).firstOrNull()

        val partialErr = when {
            authStatus != null -> "和风天气增强数据受限 (HTTP $authStatus)"
            listOf(airRes, alertRes, minutelyRes, indicesRes).any { it.error != null } ->
                "部分和风天气增强字段暂时不可用"
            else -> null
        }

        val supplementAttributions = QWeatherMapper.collectAttributions(
            refers = listOfNotNull(
                airRes.value?.second?.refer,
                alertRes.value?.second?.refer,
                minutelyRes.value?.refer,
                indicesRes.value?.refer
            ),
            fxLinks = listOfNotNull(
                airRes.value?.second?.fxLink,
                alertRes.value?.second?.fxLink,
                minutelyRes.value?.fxLink,
                indicesRes.value?.fxLink
            ),
            extraAttributions = airRes.value?.first?.metadata?.attributions.orEmpty() +
                alertRes.value?.first?.metadata?.attributions.orEmpty()
        )

        QWeatherSupplements(
            airQuality = airSnap,
            alerts = alerts,
            alertsAttempted = true,
            alertsSucceeded = alertRes.value != null,
            minutelySummary = minutelySummary,
            minutely = minutelyPoints,
            minutelyAttempted = true,
            minutelySucceeded = minutelyRes.value != null,
            lifestyleIndices = indices,
            indicesAttempted = true,
            indicesSucceeded = indicesRes.value != null,
            attributions = supplementAttributions,
            authOrRateLimitStatus = authStatus,
            partialError = partialErr
        )
    }

    /**
     * Lightweight 1-call /v7/weather/now summary for Cities list / quota-friendly refresh.
     */
    override suspend fun fetchQuickSummary(city: CityRecord): WeatherBundle? {
        if (!isConfigured) return null
        return try {
            val (host, cfg, header) = requireCredentials()
            val location = formatLonLat(city)
            val nowDto = getV7Json<QWeatherV7NowResponseDto>(
                host,
                "/v7/weather/now",
                mapOf("location" to location, "lang" to cfg.language),
                header
            )
            QWeatherMapper.mapV7QuickSummary(city, nowDto)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Throwable) {
            null
        }
    }

    /**
     * Tests QWeather host + credentials with a single /v7/weather/now call.
     */
    suspend fun testConnection(city: CityRecord): ProviderConnectionTestResult {
        val cfg = config
        val host = cfg?.normalizedHost
        val auth = authProvider
        if (cfg == null || host == null || auth == null) {
            return ProviderConnectionTestResult(
                ok = false,
                httpStatus = null,
                latencyMs = 0L,
                message = "请先填写有效的 .qweatherapi.com Host 与凭据"
            )
        }

        val startNs = System.nanoTime()
        return try {
            val header = auth.currentAuthHeader()
            val location = formatLonLat(city)
            val resp = getV7Json<QWeatherV7NowResponseDto>(
                host,
                "/v7/weather/now",
                mapOf("location" to location, "lang" to cfg.language),
                header
            )
            val latencyMs = ((System.nanoTime() - startNs) / 1_000_000L).coerceAtLeast(1L)
            if (resp.now == null) {
                ProviderConnectionTestResult(
                    ok = false,
                    httpStatus = 200,
                    latencyMs = latencyMs,
                    message = "和风天气返回实况为空，请检查服务权限"
                )
            } else {
                ProviderConnectionTestResult(
                    ok = true,
                    httpStatus = 200,
                    latencyMs = latencyMs,
                    message = "连接成功 · ${resp.now.text ?: "实况"} ${resp.now.temp ?: "--"}°C (${latencyMs}ms)",
                    capabilities = capabilities.map { it.name }
                )
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: QWeatherHttpException) {
            val latencyMs = ((System.nanoTime() - startNs) / 1_000_000L).coerceAtLeast(0L)
            val msg = when (e.statusCode) {
                401 -> "认证失败 (401)：请检查 API Key 或 Ed25519 JWT 凭据"
                403 -> "访问被拒绝 (403)：请检查 API Host、项目权限或配额"
                429 -> "请求过于频繁 (429)：已触发限流，请稍后再试"
                else -> "和风天气返回异常 (HTTP ${e.statusCode})"
            }
            ProviderConnectionTestResult(
                ok = false,
                httpStatus = e.statusCode,
                latencyMs = latencyMs,
                message = msg
            )
        } catch (t: Throwable) {
            val latencyMs = ((System.nanoTime() - startNs) / 1_000_000L).coerceAtLeast(0L)
            ProviderConnectionTestResult(
                ok = false,
                httpStatus = null,
                latencyMs = latencyMs,
                message = t.message?.take(80)?.takeIf { it.isNotBlank() } ?: "网络连接失败，请检查网络与 Host 配置"
            )
        }
    }

    override suspend fun searchCities(query: String): List<CityRecord> {
        val clean = query.trim()
        if (clean.isEmpty() || !isConfigured) return emptyList()
        return try {
            val (host, cfg, header) = requireCredentials()
            val dto = getV7Json<QWeatherGeoLookupResponseDto>(
                host,
                "/geo/v2/city/lookup",
                mapOf("location" to clean, "lang" to cfg.language, "number" to "12"),
                header,
                allowNoContent = true
            )
            QWeatherMapper.mapGeoLookup(dto)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Throwable) {
            emptyList()
        }
    }

    private suspend fun requireCredentials(): Triple<String, QWeatherConfig, QWeatherAuthHeader> {
        val cfg = config ?: throw WeatherProviderNotConfiguredException(id)
        val host = cfg.normalizedHost ?: throw WeatherProviderNotConfiguredException(id)
        val auth = authProvider ?: throw WeatherProviderNotConfiguredException(id)
        return Triple(host, cfg, auth.currentAuthHeader())
    }

    private suspend fun fetchHourly72hWithFallback(
        host: String,
        location: String,
        lang: String,
        header: QWeatherAuthHeader
    ): QWeatherV7HourlyResponseDto {
        return try {
            getV7Json(
                host,
                "/v7/weather/72h",
                mapOf("location" to location, "lang" to lang),
                header
            )
        } catch (e: QWeatherHttpException) {
            if (e.statusCode == 403 || e.statusCode == 404) {
                getV7Json(
                    host,
                    "/v7/weather/24h",
                    mapOf("location" to location, "lang" to lang),
                    header
                )
            } else {
                throw e
            }
        }
    }

    private suspend fun fetchAirQualityWithFallback(
        host: String,
        lat: String,
        lon: String,
        location: String,
        lang: String,
        header: QWeatherAuthHeader
    ): Pair<QWeatherAirCurrentDto?, QWeatherV7AirNowResponseDto?> {
        val v1 = runCatchingNonAuth {
            getJson<QWeatherAirCurrentDto>(
                host,
                "/airquality/v1/current/$lat/$lon",
                mapOf("lang" to lang),
                header
            )
        }
        if (v1 != null) return v1 to null
        val v7 = runCatchingNonAuth {
            getV7Json<QWeatherV7AirNowResponseDto>(
                host,
                "/v7/air/now",
                mapOf("location" to location, "lang" to lang),
                header,
                allowNoContent = true
            )
        }
        return null to v7
    }

    private suspend fun fetchAlertsWithFallback(
        host: String,
        lat: String,
        lon: String,
        location: String,
        lang: String,
        header: QWeatherAuthHeader
    ): Pair<QWeatherAlertDto?, QWeatherV7WarningResponseDto?> {
        val v1 = runCatchingNonAuth {
            getJson<QWeatherAlertDto>(
                host,
                "/weatheralert/v1/current/$lat/$lon",
                mapOf("lang" to lang),
                header
            )
        }
        if (v1 != null) return v1 to null
        val v7 = runCatchingNonAuth {
            getV7Json<QWeatherV7WarningResponseDto>(
                host,
                "/v7/warning/now",
                mapOf("location" to location, "lang" to lang),
                header,
                allowNoContent = true
            )
        }
        return null to v7
    }

    private data class AttemptResult<T>(
        val value: T? = null,
        val authOrRateLimitStatus: Int? = null,
        val error: Throwable? = null
    )

    private suspend inline fun <T> runCatchingStatus(crossinline block: suspend () -> T?): AttemptResult<T> {
        return try {
            AttemptResult(value = block())
        } catch (e: CancellationException) {
            throw e
        } catch (e: QWeatherHttpException) {
            val blocked = if (e.statusCode == 401 || e.statusCode == 403 || e.statusCode == 429) e.statusCode else null
            AttemptResult(authOrRateLimitStatus = blocked, error = e)
        } catch (t: Throwable) {
            AttemptResult(error = t)
        }
    }

    private suspend inline fun <T> runCatchingNonAuth(crossinline block: suspend () -> T?): T? {
        return try {
            block()
        } catch (e: CancellationException) {
            throw e
        } catch (e: QWeatherHttpException) {
            if (e.statusCode == 401 || e.statusCode == 429) throw e
            null
        } catch (_: Throwable) {
            null
        }
    }

    private fun formatLonLat(city: CityRecord): String =
        String.format(Locale.US, "%.2f,%.2f", city.longitude, city.latitude)

    private suspend inline fun <reified T> getJson(
        host: String,
        path: String,
        query: Map<String, String>,
        auth: QWeatherAuthHeader
    ): T = withContext(Dispatchers.IO) {
        val body = executeGet(host, path, query, auth)
        json.decodeFromString<T>(body)
    }

    private suspend inline fun <reified T : QWeatherV7CodedResponse> getV7Json(
        host: String,
        path: String,
        query: Map<String, String>,
        auth: QWeatherAuthHeader,
        allowNoContent: Boolean = false
    ): T = withContext(Dispatchers.IO) {
        val body = executeGet(host, path, query, auth)
        val parsed = json.decodeFromString<T>(body)
        val code = parsed.code?.trim()
        if (!code.isNullOrEmpty() && code != "200") {
            if (allowNoContent && code == "204") {
                return@withContext parsed
            }
            val numeric = code.toIntOrNull() ?: 500
            throw QWeatherHttpException(numeric, "QWeather API code $code")
        }
        parsed
    }

    private fun executeGet(
        host: String,
        path: String,
        query: Map<String, String>,
        auth: QWeatherAuthHeader
    ): String {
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
            if (!resp.isSuccessful) {
                throw QWeatherHttpException(resp.code, "QWeather HTTP ${resp.code}")
            }
            return resp.body?.string() ?: throw IllegalStateException("QWeather empty response")
        }
    }
}

// MARK: - QWeather v1 Official DTOs (preserved for backward test & endpoint compatibility)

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
data class QWeatherPrimaryPollutantDto(
    val code: String? = null,
    val name: String? = null,
    val fullName: String? = null
)

@Serializable
data class QWeatherAirIndexDto(
    val code: String? = null,
    val name: String? = null,
    val aqi: Double? = null,
    val category: String? = null,
    val primaryPollutant: QWeatherPrimaryPollutantDto? = null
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

// MARK: - QWeather v7 & GeoAPI v2 DTOs

interface QWeatherV7CodedResponse {
    val code: String?
}

@Serializable
data class QWeatherV7NowDto(
    val obsTime: String? = null,
    val temp: String? = null,
    val feelsLike: String? = null,
    val icon: String? = null,
    val text: String? = null,
    val wind360: String? = null,
    val windDir: String? = null,
    val windScale: String? = null,
    val windSpeed: String? = null,
    val humidity: String? = null,
    val precip: String? = null,
    val pressure: String? = null,
    val vis: String? = null,
    val cloud: String? = null,
    val dew: String? = null
)

@Serializable
data class QWeatherV7ReferDto(
    val sources: List<String> = emptyList(),
    val license: List<String> = emptyList()
)

@Serializable
data class QWeatherV7NowResponseDto(
    override val code: String? = null,
    val updateTime: String? = null,
    val fxLink: String? = null,
    val refer: QWeatherV7ReferDto? = null,
    val now: QWeatherV7NowDto? = null
) : QWeatherV7CodedResponse

@Serializable
data class QWeatherV7HourlyItemDto(
    val fxTime: String? = null,
    val temp: String? = null,
    val feelsLike: String? = null,
    val icon: String? = null,
    val text: String? = null,
    val wind360: String? = null,
    val windDir: String? = null,
    val windScale: String? = null,
    val windSpeed: String? = null,
    val humidity: String? = null,
    val pop: String? = null,
    val precip: String? = null,
    val pressure: String? = null,
    val vis: String? = null,
    val cloud: String? = null,
    val dew: String? = null,
    val uvIndex: String? = null
)

@Serializable
data class QWeatherV7HourlyResponseDto(
    override val code: String? = null,
    val updateTime: String? = null,
    val fxLink: String? = null,
    val refer: QWeatherV7ReferDto? = null,
    val hourly: List<QWeatherV7HourlyItemDto> = emptyList()
) : QWeatherV7CodedResponse

@Serializable
data class QWeatherV7DailyItemDto(
    val fxDate: String? = null,
    val sunrise: String? = null,
    val sunset: String? = null,
    val moonrise: String? = null,
    val moonset: String? = null,
    val moonPhase: String? = null,
    val tempMax: String? = null,
    val tempMin: String? = null,
    val iconDay: String? = null,
    val textDay: String? = null,
    val iconNight: String? = null,
    val textNight: String? = null,
    val wind360Day: String? = null,
    val windDirDay: String? = null,
    val windScaleDay: String? = null,
    val windSpeedDay: String? = null,
    val humidity: String? = null,
    val precip: String? = null,
    val pressure: String? = null,
    val vis: String? = null,
    val cloud: String? = null,
    val uvIndex: String? = null
)

@Serializable
data class QWeatherV7DailyResponseDto(
    override val code: String? = null,
    val updateTime: String? = null,
    val fxLink: String? = null,
    val refer: QWeatherV7ReferDto? = null,
    val daily: List<QWeatherV7DailyItemDto> = emptyList()
) : QWeatherV7CodedResponse

@Serializable
data class QWeatherV7AirNowDto(
    val pubTime: String? = null,
    val aqi: String? = null,
    val level: String? = null,
    val category: String? = null,
    val primary: String? = null,
    val pm10: String? = null,
    val pm2p5: String? = null,
    val no2: String? = null,
    val so2: String? = null,
    val co: String? = null,
    val o3: String? = null
)

@Serializable
data class QWeatherV7AirNowResponseDto(
    override val code: String? = null,
    val updateTime: String? = null,
    val fxLink: String? = null,
    val refer: QWeatherV7ReferDto? = null,
    val now: QWeatherV7AirNowDto? = null
) : QWeatherV7CodedResponse

@Serializable
data class QWeatherV7WarningItemDto(
    val id: String? = null,
    val sender: String? = null,
    val pubTime: String? = null,
    val title: String? = null,
    val startTime: String? = null,
    val endTime: String? = null,
    val status: String? = null,
    val level: String? = null,
    val severity: String? = null,
    val severityColor: String? = null,
    val type: String? = null,
    val typeName: String? = null,
    val text: String? = null
)

@Serializable
data class QWeatherV7WarningResponseDto(
    override val code: String? = null,
    val updateTime: String? = null,
    val fxLink: String? = null,
    val refer: QWeatherV7ReferDto? = null,
    val warning: List<QWeatherV7WarningItemDto>? = null
) : QWeatherV7CodedResponse

@Serializable
data class QWeatherV7MinutelyItemDto(
    val fxTime: String? = null,
    val precip: String? = null,
    val type: String? = null
)

@Serializable
data class QWeatherV7MinutelyResponseDto(
    override val code: String? = null,
    val updateTime: String? = null,
    val fxLink: String? = null,
    val refer: QWeatherV7ReferDto? = null,
    val summary: String? = null,
    val minutely: List<QWeatherV7MinutelyItemDto>? = null
) : QWeatherV7CodedResponse

@Serializable
data class QWeatherV7IndexItemDto(
    val date: String? = null,
    val type: String? = null,
    val name: String? = null,
    val level: String? = null,
    val category: String? = null,
    val text: String? = null
)

@Serializable
data class QWeatherV7IndicesResponseDto(
    override val code: String? = null,
    val updateTime: String? = null,
    val fxLink: String? = null,
    val refer: QWeatherV7ReferDto? = null,
    val daily: List<QWeatherV7IndexItemDto>? = null
) : QWeatherV7CodedResponse

@Serializable
data class QWeatherGeoLocationDto(
    val name: String? = null,
    val id: String? = null,
    val lat: String? = null,
    val lon: String? = null,
    val adm2: String? = null,
    val adm1: String? = null,
    val country: String? = null,
    val tz: String? = null
)

@Serializable
data class QWeatherGeoLookupResponseDto(
    override val code: String? = null,
    val location: List<QWeatherGeoLocationDto>? = null
) : QWeatherV7CodedResponse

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
                windGustsMaxKmh = convertSpeedToKmh(d.daytime?.windGustMax),
                moonPhaseName = d.astro?.moonPhase?.takeIf { it.isNotBlank() },
                moonriseEpoch = parseIsoEpoch(d.astro?.moonrise),
                moonsetEpoch = parseIsoEpoch(d.astro?.moonset)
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
                shortwaveWm2 = null,
                precipType = h.precipitation?.type?.takeIf { it.isNotBlank() && it != "none" }
            )
        }

        require(slots.isNotEmpty()) { "QWeather has no valid hourly readings" }
        val nowSlotIndex = slots.indexOfLast { it.epochSeconds <= currentEpoch }.coerceAtLeast(0)
        val today = dailySummaries.first()
        val airSnap = mapAirQuality(air, null, nowEpochSeconds)
        val alertItems = mapAlerts(alerts, null)

        val fieldProvenance = WeatherFieldProvenance(
            coreForecast = WeatherProviderId.QWEATHER,
            airQuality = if (airSnap != null) WeatherProviderId.QWEATHER else null,
            alerts = if (alerts != null) WeatherProviderId.QWEATHER else null
        )

        val provenance = WeatherDataProvenance(
            providerId = WeatherProviderId.QWEATHER,
            displayName = WeatherProviderId.QWEATHER.displayName,
            attributions = current.metadata?.attributions ?: listOf("https://dev.qweather.com/"),
            fetchedAtEpochSeconds = nowEpochSeconds,
            validUntilEpochSeconds = nowEpochSeconds + 15L * 60L,
            resolutionNote = "QWeather; resolution depends on product and location",
            fieldProvenance = fieldProvenance
        )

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
            isCachedOffline = false,
            activeAlerts = alertItems,
            provenance = provenance
        )

        return WeatherProviderResult(bundle = bundle, provenance = provenance, alerts = alertItems)
    }

    fun mapV7ToResult(
        city: CityRecord,
        nowResponse: QWeatherV7NowResponseDto,
        hourlyResponse: QWeatherV7HourlyResponseDto,
        dailyResponse: QWeatherV7DailyResponseDto,
        airV1: QWeatherAirCurrentDto? = null,
        airV7: QWeatherV7AirNowResponseDto? = null,
        alertsV1: QWeatherAlertDto? = null,
        alertsV7: QWeatherV7WarningResponseDto? = null,
        minutelyV7: QWeatherV7MinutelyResponseDto? = null,
        indicesV7: QWeatherV7IndicesResponseDto? = null,
        nowEpochSeconds: Long = Instant.now().epochSecond
    ): WeatherProviderResult {
        val now = required(nowResponse.now, "v7.now")
        require(hourlyResponse.hourly.isNotEmpty()) { "QWeather v7 hourly forecast is empty" }
        require(dailyResponse.daily.isNotEmpty()) { "QWeather v7 daily forecast is empty" }

        val zone = runCatching { ZoneId.of(city.timezone) }.getOrDefault(ZoneId.of("Asia/Shanghai"))
        val currentEpoch = parseIsoEpoch(now.obsTime ?: nowResponse.updateTime) ?: nowEpochSeconds
        val todayLocal = Instant.ofEpochSecond(currentEpoch).atZone(zone).toLocalDate()

        val hourlyPopByDate = HashMap<String, Int>()
        for (h in hourlyResponse.hourly) {
            val ep = parseIsoEpoch(h.fxTime) ?: continue
            val pop = h.pop?.toDoubleOrNull()?.roundToInt() ?: continue
            val dateIso = Instant.ofEpochSecond(ep).atZone(zone).toLocalDate().format(DateTimeFormatter.ISO_LOCAL_DATE)
            val prev = hourlyPopByDate[dateIso]
            if (prev == null || pop > prev) {
                hourlyPopByDate[dateIso] = pop
            }
        }

        val dailySummaries = dailyResponse.daily.mapIndexed { idx, d ->
            val dateStr = required(d.fxDate?.takeIf { it.isNotBlank() }, "v7.daily.fxDate")
            val localDate = LocalDate.parse(dateStr, DateTimeFormatter.ISO_LOCAL_DATE)
            val startEpoch = localDate.atStartOfDay(zone).toEpochSecond()
            val label = when (idx) {
                0 -> "今日"
                1 -> "明日"
                else -> "${localDate.monthValue}/${localDate.dayOfMonth}"
            }
            val uvMax = d.uvIndex?.toDoubleOrNull()
            val precipSum = d.precip?.toDoubleOrNull()
            val wmo = required(mapQWeatherCodeToWmo(d.iconDay), "v7.daily.iconDay")
            val precipKind = precipSum?.let { inferPrecipType(wmo, it) }

            DailyWeatherSummary(
                dateEpochSeconds = startEpoch,
                dateIso = dateStr,
                dateLabel = label,
                weatherCode = wmo,
                tempMaxC = required(d.tempMax?.toDoubleOrNull(), "v7.daily.tempMax"),
                tempMinC = required(d.tempMin?.toDoubleOrNull(), "v7.daily.tempMin"),
                precipProbMax = hourlyPopByDate[dateStr],
                uvIndexMax = uvMax,
                sunriseEpoch = parseLocalTimeEpoch(localDate, d.sunrise, zone),
                sunsetEpoch = parseLocalTimeEpoch(localDate, d.sunset, zone),
                precipSumMm = precipSum,
                windSpeedMaxKmh = d.windSpeedDay?.toDoubleOrNull(),
                rainSumMm = if (precipKind == "rain") precipSum else null,
                snowfallSumMm = if (precipKind == "snow") precipSum else null,
                precipitationHours = null,
                windGustsMaxKmh = null,
                moonPhaseName = d.moonPhase?.takeIf { it.isNotBlank() },
                moonriseEpoch = parseLocalTimeEpoch(localDate, d.moonrise, zone),
                moonsetEpoch = parseLocalTimeEpoch(localDate, d.moonset, zone)
            )
        }

        val slots = hourlyResponse.hourly.mapNotNull { h ->
            val ep = parseIsoEpoch(h.fxTime) ?: return@mapNotNull null
            val zdt = Instant.ofEpochSecond(ep).atZone(zone)
            val isDay = inferIsDay(ep, dailySummaries, h.icon)
            val tempC = required(h.temp?.toDoubleOrNull(), "v7.hourly.temp")
            val humidityPct = h.humidity?.toDoubleOrNull()?.roundToInt()
            val windKmh = required(h.windSpeed?.toDoubleOrNull(), "v7.hourly.windSpeed")
            val precipMm = h.precip?.toDoubleOrNull() ?: 0.0
            val wmo = required(mapQWeatherCodeToWmo(h.icon), "v7.hourly.icon")
            val pType = inferPrecipType(wmo, precipMm)

            val apparent = h.feelsLike?.toDoubleOrNull()
                ?: computeApparentTempC(tempC, humidityPct, windKmh)
            val dew = h.dew?.toDoubleOrNull()
            val uv = h.uvIndex?.toDoubleOrNull()
            val visMeters = h.vis?.toDoubleOrNull()?.let { it * 1000.0 }

            HourlyWeatherSlot(
                epochSeconds = ep,
                localHour = zdt.hour,
                dayOffset = ChronoUnit.DAYS.between(todayLocal, zdt.toLocalDate()).toInt(),
                displayTime = "%02d:00".format(Locale.US, zdt.hour),
                tempC = tempC,
                apparentTempC = apparent,
                dewPointC = dew,
                humidityPercent = humidityPct,
                precipProbPercent = h.pop?.toDoubleOrNull()?.roundToInt(),
                precipMm = precipMm,
                weatherCode = wmo,
                isDay = isDay,
                windSpeedKmh = windKmh,
                windDirDeg = required(h.wind360?.toDoubleOrNull()?.roundToInt(), "v7.hourly.wind360"),
                uvIndex = uv,
                visibilityMeters = visMeters,
                surfacePressureHpa = h.pressure?.toDoubleOrNull(),
                windGustsKmh = null,
                cloudCoverPercent = h.cloud?.toDoubleOrNull()?.roundToInt(),
                snowfallMm = if (pType == "snow") precipMm else null,
                shortwaveWm2 = null,
                precipType = pType
            )
        }

        require(slots.isNotEmpty()) { "QWeather v7 has no valid hourly readings" }
        val nowSlotIndex = slots.indexOfLast { it.epochSeconds <= currentEpoch }.coerceAtLeast(0)
        val today = dailySummaries.first()

        val airSnap = mapAirQuality(airV1, airV7, nowEpochSeconds)
        val alertItems = mapAlerts(alertsV1, alertsV7)
        val (minutelySummary, minutelyPoints) = minutelyV7?.let { mapMinutely(it) } ?: (null to emptyList())
        val indices = indicesV7?.let { mapIndices(it) }.orEmpty()

        val fieldProvenance = WeatherFieldProvenance(
            coreForecast = WeatherProviderId.QWEATHER,
            airQuality = if (airSnap != null) WeatherProviderId.QWEATHER else null,
            alerts = if (alertsV1 != null || alertsV7 != null) WeatherProviderId.QWEATHER else null,
            minutely = if (minutelyV7 != null) WeatherProviderId.QWEATHER else null,
            indices = if (indicesV7 != null) WeatherProviderId.QWEATHER else null
        )

        val collectedAttributions = collectAttributions(
            refers = listOfNotNull(
                nowResponse.refer,
                hourlyResponse.refer,
                dailyResponse.refer,
                airV7?.refer,
                alertsV7?.refer,
                minutelyV7?.refer,
                indicesV7?.refer
            ),
            fxLinks = listOfNotNull(
                nowResponse.fxLink,
                hourlyResponse.fxLink,
                dailyResponse.fxLink,
                airV7?.fxLink,
                alertsV7?.fxLink,
                minutelyV7?.fxLink,
                indicesV7?.fxLink
            ),
            extraAttributions = airV1?.metadata?.attributions.orEmpty() +
                alertsV1?.metadata?.attributions.orEmpty()
        )

        val provenance = WeatherDataProvenance(
            providerId = WeatherProviderId.QWEATHER,
            displayName = WeatherProviderId.QWEATHER.displayName,
            attributions = collectedAttributions,
            fetchedAtEpochSeconds = nowEpochSeconds,
            validUntilEpochSeconds = nowEpochSeconds + 15L * 60L,
            resolutionNote = "QWeather v7; resolution depends on product and location",
            fieldProvenance = fieldProvenance
        )

        val nowTemp = required(now.temp?.toDoubleOrNull(), "v7.now.temp")
        val nowPrecip = now.precip?.toDoubleOrNull()
        val nowWmo = required(mapQWeatherCodeToWmo(now.icon), "v7.now.icon")

        val bundle = WeatherBundle(
            city = city,
            timezoneId = zone.id,
            fetchedAtEpochSeconds = nowEpochSeconds,
            currentEpochSeconds = currentEpoch,
            currentTempC = nowTemp,
            currentApparentC = required(now.feelsLike?.toDoubleOrNull(), "v7.now.feelsLike"),
            currentHumidity = now.humidity?.toDoubleOrNull()?.roundToInt(),
            currentPrecipMm = nowPrecip,
            currentWeatherCode = nowWmo,
            currentIsDay = inferIsDay(currentEpoch, dailySummaries, now.icon),
            currentWindKmh = now.windSpeed?.toDoubleOrNull(),
            currentWindDirDeg = now.wind360?.toDoubleOrNull()?.roundToInt(),
            currentPressureHpa = now.pressure?.toDoubleOrNull(),
            currentWindGustsKmh = null,
            currentCloudCoverPercent = now.cloud?.toDoubleOrNull()?.roundToInt(),
            currentSnowfallMm = if (nowPrecip != null && inferPrecipType(nowWmo, nowPrecip) == "snow") nowPrecip else null,
            todayHighC = today.tempMaxC,
            todayLowC = today.tempMinC,
            nowSlotIndex = nowSlotIndex,
            hourlySlots = slots,
            dailySummaries = dailySummaries,
            airQuality = airSnap,
            isCachedOffline = false,
            minutelySummary = minutelySummary,
            minutelyPrecipitation = minutelyPoints,
            activeAlerts = alertItems,
            lifestyleIndices = indices,
            provenance = provenance
        )

        return WeatherProviderResult(
            bundle = bundle,
            provenance = provenance,
            alerts = alertItems,
            minutely = minutelyPoints,
            lifestyleIndices = indices
        )
    }

    fun mapV7QuickSummary(
        city: CityRecord,
        nowResponse: QWeatherV7NowResponseDto,
        nowEpochSeconds: Long = Instant.now().epochSecond
    ): WeatherBundle? {
        val now = nowResponse.now ?: return null
        val tempC = now.temp?.toDoubleOrNull() ?: return null
        val wmo = mapQWeatherCodeToWmo(now.icon) ?: return null
        val zone = runCatching { ZoneId.of(city.timezone) }.getOrDefault(ZoneId.of("Asia/Shanghai"))
        val currentEpoch = parseIsoEpoch(now.obsTime ?: nowResponse.updateTime) ?: nowEpochSeconds
        val provenance = WeatherDataProvenance(
            providerId = WeatherProviderId.QWEATHER,
            displayName = WeatherProviderId.QWEATHER.displayName,
            attributions = collectAttributions(
                refers = listOfNotNull(nowResponse.refer),
                fxLinks = listOfNotNull(nowResponse.fxLink)
            ),
            fetchedAtEpochSeconds = nowEpochSeconds,
            validUntilEpochSeconds = nowEpochSeconds + 15L * 60L,
            resolutionNote = "QWeather v7 quick summary",
            fieldProvenance = WeatherFieldProvenance(coreForecast = WeatherProviderId.QWEATHER)
        )
        return WeatherBundle(
            city = city,
            timezoneId = zone.id,
            fetchedAtEpochSeconds = nowEpochSeconds,
            currentEpochSeconds = currentEpoch,
            currentTempC = tempC,
            currentApparentC = now.feelsLike?.toDoubleOrNull() ?: tempC,
            currentHumidity = now.humidity?.toDoubleOrNull()?.roundToInt(),
            currentPrecipMm = now.precip?.toDoubleOrNull(),
            currentWeatherCode = wmo,
            currentIsDay = inferIsDay(currentEpoch, emptyList(), now.icon),
            currentWindKmh = now.windSpeed?.toDoubleOrNull(),
            currentWindDirDeg = now.wind360?.toDoubleOrNull()?.roundToInt(),
            currentPressureHpa = now.pressure?.toDoubleOrNull(),
            currentCloudCoverPercent = now.cloud?.toDoubleOrNull()?.roundToInt(),
            todayHighC = null,
            todayLowC = null,
            nowSlotIndex = 0,
            hourlySlots = emptyList(),
            dailySummaries = emptyList(),
            provenance = provenance
        )
    }

    fun mapAirQuality(
        airV1: QWeatherAirCurrentDto?,
        airV7: QWeatherV7AirNowResponseDto?,
        nowEpochSeconds: Long = Instant.now().epochSecond
    ): AirQualitySnapshot? {
        airV1?.let { a ->
            val primaryIdx = a.indexes?.firstOrNull { it.code.equals("us-epa", ignoreCase = true) }
                ?: a.indexes?.firstOrNull { it.code.equals("cn-mee", ignoreCase = true) }
                ?: a.indexes?.firstOrNull { it.code.equals("qaqi", ignoreCase = true) }
                ?: a.indexes?.firstOrNull()
            val euIdx = a.indexes?.firstOrNull { it.code.equals("eu-eea", ignoreCase = true) }?.aqi?.roundToInt()
            val aqiVal = primaryIdx?.aqi?.roundToInt()
            val pm25 = a.pollutants?.firstOrNull { it.code.equals("pm2p5", true) }?.concentration?.value
            val pm10 = a.pollutants?.firstOrNull { it.code.equals("pm10", true) }?.concentration?.value
            if (aqiVal != null && pm25 != null && pm10 != null) {
                return AirQualitySnapshot(
                    usAqi = aqiVal,
                    europeanAqi = euIdx,
                    pm25 = pm25,
                    pm10 = pm10,
                    updatedEpochSeconds = nowEpochSeconds,
                    co = a.pollutants.firstOrNull { it.code.equals("co", true) }?.concentration?.value,
                    no2 = a.pollutants.firstOrNull { it.code.equals("no2", true) }?.concentration?.value,
                    so2 = a.pollutants.firstOrNull { it.code.equals("so2", true) }?.concentration?.value,
                    o3 = a.pollutants.firstOrNull { it.code.equals("o3", true) }?.concentration?.value,
                    aqiStandard = primaryIdx.code,
                    aqiCategory = primaryIdx.category?.takeIf { it.isNotBlank() },
                    primaryPollutant = primaryIdx.primaryPollutant?.let { it.name ?: it.code }
                )
            }
        }

        val v7Now = airV7?.now ?: return null
        val aqi = v7Now.aqi?.toDoubleOrNull()?.roundToInt() ?: return null
        val pm25 = v7Now.pm2p5?.toDoubleOrNull() ?: return null
        val pm10 = v7Now.pm10?.toDoubleOrNull() ?: return null
        return AirQualitySnapshot(
            usAqi = aqi,
            europeanAqi = null,
            pm25 = pm25,
            pm10 = pm10,
            updatedEpochSeconds = parseIsoEpoch(v7Now.pubTime ?: airV7.updateTime) ?: nowEpochSeconds,
            co = v7Now.co?.toDoubleOrNull(),
            no2 = v7Now.no2?.toDoubleOrNull(),
            so2 = v7Now.so2?.toDoubleOrNull(),
            o3 = v7Now.o3?.toDoubleOrNull(),
            aqiStandard = "CN-MEE",
            aqiCategory = v7Now.category?.takeIf { it.isNotBlank() },
            primaryPollutant = v7Now.primary?.takeIf { it.isNotBlank() && !it.equals("NA", ignoreCase = true) }
        )
    }

    fun mapAlerts(
        alertsV1: QWeatherAlertDto?,
        alertsV7: QWeatherV7WarningResponseDto?
    ): List<WeatherAlertItem> {
        val v1Items = alertsV1?.alerts.orEmpty().mapNotNull { a ->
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
        if (v1Items.isNotEmpty() || alertsV1 != null) return v1Items

        return alertsV7?.warning.orEmpty().mapNotNull { w ->
            val hl = w.title?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
            WeatherAlertItem(
                id = w.id ?: "${hl.hashCode()}",
                headline = hl,
                severity = w.severity ?: w.level ?: w.severityColor,
                eventType = w.typeName,
                description = w.text,
                issuedEpochSeconds = parseIsoEpoch(w.pubTime ?: w.startTime),
                expiresEpochSeconds = parseIsoEpoch(w.endTime),
                senderName = w.sender
            )
        }
    }

    fun mapMinutely(dto: QWeatherV7MinutelyResponseDto): Pair<String?, List<MinutelyPrecipitationPoint>> {
        val summary = dto.summary?.takeIf { it.isNotBlank() }
        val points = dto.minutely.orEmpty().mapNotNull { m ->
            val ep = parseIsoEpoch(m.fxTime) ?: return@mapNotNull null
            val p = m.precip?.toDoubleOrNull() ?: return@mapNotNull null
            MinutelyPrecipitationPoint(
                epochSeconds = ep,
                precipMm = p,
                type = m.type?.takeIf { it.isNotBlank() }
            )
        }
        return summary to points
    }

    fun mapIndices(dto: QWeatherV7IndicesResponseDto): List<LifestyleIndexItem> {
        return dto.daily.orEmpty().mapNotNull { item ->
            val name = item.name?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
            LifestyleIndexItem(
                type = item.type.orEmpty(),
                name = name,
                level = item.level.orEmpty(),
                category = item.category.orEmpty(),
                text = item.text.orEmpty()
            )
        }
    }

    fun mapGeoLookup(dto: QWeatherGeoLookupResponseDto): List<CityRecord> {
        return dto.location.orEmpty().mapNotNull { loc ->
            val name = loc.name?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
            val lat = loc.lat?.toDoubleOrNull() ?: return@mapNotNull null
            val lon = loc.lon?.toDoubleOrNull() ?: return@mapNotNull null
            val locId = loc.id?.takeIf { it.isNotBlank() } ?: "${name}_${lat}_${lon}"
            CityRecord(
                id = "qw_$locId",
                name = name,
                admin1 = loc.adm1.orEmpty(),
                country = loc.country.orEmpty().ifBlank { "中国" },
                latitude = lat,
                longitude = lon,
                timezone = loc.tz.orEmpty().ifBlank { "Asia/Shanghai" },
                district = loc.adm2?.takeIf { it.isNotBlank() && it != name }.orEmpty()
            )
        }
    }

    // Current Android domain uses non-null measurements. Reject incomplete provider
    // records rather than fabricate numbers.
    private fun <T : Any> required(value: T?, field: String): T {
        require(value != null && (value !is Double || value.isFinite())) {
            "QWeather missing or invalid required field: $field"
        }
        return value
    }

    fun mapQWeatherCodeToWmo(code: String?): Int? {
        val n = code?.toIntOrNull() ?: return null
        return when (n) {
            100, 150, 900, 901 -> 0
            102 -> 1
            101, 103, 151, 152, 153 -> 2
            104, 154 -> 3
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

    private fun computeApparentTempC(tempC: Double, humidityPercent: Int?, windSpeedKmh: Double): Double {
        val rh = (humidityPercent ?: return tempC).coerceIn(0, 100)
        val e = (rh / 100.0) * 6.105 * kotlin.math.exp((17.27 * tempC) / (237.7 + tempC))
        val wsMs = (windSpeedKmh / 3.6).coerceAtLeast(0.0)
        return ((tempC + 0.33 * e - 0.70 * wsMs - 4.00) * 10.0).roundToInt() / 10.0
    }

    private fun inferPrecipType(wmoCode: Int, precipMm: Double): String? {
        if (precipMm <= 0.0) return null
        return when (wmoCode) {
            66, 67 -> "sleet"
            71, 73, 75, 77, 85, 86 -> "snow"
            51, 53, 55, 56, 57, 61, 63, 65, 80, 81, 82, 95, 96, 99 -> "rain"
            else -> null
        }
    }

    fun collectAttributions(
        refers: List<QWeatherV7ReferDto> = emptyList(),
        fxLinks: List<String> = emptyList(),
        extraAttributions: List<String> = emptyList()
    ): List<String> {
        val merged = buildList {
            for (r in refers) {
                for (s in r.sources) if (s.isNotBlank()) add(s.trim())
                for (l in r.license) if (l.isNotBlank()) add(l.trim())
            }
            for (extra in extraAttributions) {
                if (extra.isNotBlank()) add(extra.trim())
            }
            for (link in fxLinks) {
                if (link.isNotBlank() && link.startsWith("https://")) add(link.trim())
            }
            add("https://dev.qweather.com/")
        }
        return merged.distinct()
    }

    private fun inferIsDay(epochSec: Long, days: List<DailyWeatherSummary>, code: String?): Boolean {
        val n = code?.toIntOrNull()
        if (n != null && (n in 150..154 || n == 350 || n == 351 || n == 456 || n == 457)) return false
        val match = days.firstOrNull {
            val rise = it.sunriseEpoch
            val set = it.sunsetEpoch
            rise != null && set != null && rise > 0L && set > 0L && kotlin.math.abs(rise - epochSec) < 86_400L
        }
        if (match != null) {
            val rise = match.sunriseEpoch!!
            val set = match.sunsetEpoch!!
            return epochSec in rise until set
        }
        return true
    }

    private fun parseIsoEpoch(raw: String?): Long? {
        if (raw.isNullOrBlank()) return null
        return runCatching { OffsetDateTime.parse(raw).toEpochSecond() }
            .getOrElse { runCatching { Instant.parse(raw).epochSecond }.getOrNull() }
    }

    private fun parseLocalTimeEpoch(date: LocalDate, hhmm: String?, zone: ZoneId): Long? {
        if (hhmm.isNullOrBlank()) return null
        return runCatching {
            val lt = LocalTime.parse(hhmm.trim(), DateTimeFormatter.ofPattern("H:mm"))
            ZonedDateTime.of(date, lt, zone).toEpochSecond()
        }.getOrNull()
    }
}
