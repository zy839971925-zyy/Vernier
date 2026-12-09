package com.vernierweather.app.data.provider

import androidx.compose.runtime.Immutable
import com.vernierweather.app.data.remote.OpenMeteoApi
import com.vernierweather.app.domain.model.AirQualitySnapshot
import com.vernierweather.app.domain.model.CityRecord
import com.vernierweather.app.domain.model.LifestyleIndexItem
import com.vernierweather.app.domain.model.WeatherBundle
import com.vernierweather.app.domain.model.WeatherDataSourceMode
import com.vernierweather.app.domain.model.WeatherRefreshPolicy
import com.vernierweather.app.domain.model.isFreshAt
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.Serializable
import java.time.Instant
import java.time.ZoneId
import java.util.concurrent.ConcurrentHashMap

@Serializable
enum class WeatherProviderId(val wireKey: String, val displayName: String) {
    OPEN_METEO("open_meteo", "Open-Meteo"),
    QWEATHER("qweather", "和风天气 (QWeather)")
}

enum class WeatherProviderCapability {
    CURRENT,
    HOURLY_FORECAST,
    DAILY_FORECAST,
    MINUTELY_PRECIPITATION,
    AIR_QUALITY,
    WEATHER_ALERTS,
    ASTRONOMY,
    LIFESTYLE_INDICES,
    CITY_SEARCH
}

@Immutable
@Serializable
data class WeatherFieldProvenance(
    val coreForecast: WeatherProviderId,
    val airQuality: WeatherProviderId? = null,
    val alerts: WeatherProviderId? = null,
    val minutely: WeatherProviderId? = null,
    val indices: WeatherProviderId? = null,
    val fallbackReason: String? = null
)

@Immutable
@Serializable
data class WeatherDataProvenance(
    val providerId: WeatherProviderId,
    val displayName: String,
    val attributions: List<String>,
    val fetchedAtEpochSeconds: Long,
    val validUntilEpochSeconds: Long? = null,
    val resolutionNote: String? = null,
    val fieldProvenance: WeatherFieldProvenance? = null
)

@Immutable
data class ProviderConnectionTestResult(
    val ok: Boolean,
    val httpStatus: Int? = null,
    val latencyMs: Long = 0L,
    val message: String,
    val capabilities: List<String> = emptyList()
)

@Immutable
@Serializable
data class WeatherAlertItem(
    val id: String,
    val headline: String,
    val severity: String? = null,
    val eventType: String? = null,
    val description: String? = null,
    val issuedEpochSeconds: Long? = null,
    val expiresEpochSeconds: Long? = null,
    val senderName: String? = null
)

@Immutable
@Serializable
data class MinutelyPrecipitationPoint(
    val epochSeconds: Long,
    val precipMm: Double,
    val type: String? = null
)

@Immutable
data class WeatherProviderResult(
    val bundle: WeatherBundle,
    val provenance: WeatherDataProvenance,
    val alerts: List<WeatherAlertItem> = emptyList(),
    val minutely: List<MinutelyPrecipitationPoint> = emptyList(),
    val lifestyleIndices: List<LifestyleIndexItem> = emptyList(),
    // Degrade signal: provider data is fresh in memory but could not be
    // persisted to this provider's cache namespace (see WeatherRepository).
    val cacheWriteFailed: Boolean = false
)

class WeatherProviderNotConfiguredException(val providerId: WeatherProviderId) :
    IllegalStateException("${providerId.displayName} is not configured")

/**
 * Type-safe weather data provider contract.
 * RainViewer radar & map tiles remain independent of forecast providers.
 */
interface WeatherProvider {
    val id: WeatherProviderId
    val capabilities: Set<WeatherProviderCapability>
    val isConfigured: Boolean

    suspend fun fetchWeather(city: CityRecord, previousAqiFallback: AirQualitySnapshot? = null): WeatherProviderResult
    suspend fun searchCities(query: String): List<CityRecord>
    suspend fun fetchQuickSummary(city: CityRecord): WeatherBundle? = null
}

/**
 * Default zero-config Open-Meteo provider preserving 100% existing behavior.
 */
class OpenMeteoWeatherProvider(
    private val api: OpenMeteoApi
) : WeatherProvider {
    override val id: WeatherProviderId = WeatherProviderId.OPEN_METEO
    override val isConfigured: Boolean = true
    override val capabilities: Set<WeatherProviderCapability> = setOf(
        WeatherProviderCapability.CURRENT,
        WeatherProviderCapability.HOURLY_FORECAST,
        WeatherProviderCapability.DAILY_FORECAST,
        WeatherProviderCapability.AIR_QUALITY,
        WeatherProviderCapability.ASTRONOMY,
        WeatherProviderCapability.CITY_SEARCH
    )

    override suspend fun fetchWeather(
        city: CityRecord,
        previousAqiFallback: AirQualitySnapshot?
    ): WeatherProviderResult = coroutineScope {
        val forecastDeferred = async { api.fetchWeather(city) }
        val aqiDeferred = async { api.fetchAirQuality(city.latitude, city.longitude) }
        val freshBundle = forecastDeferred.await()
        val freshAqi = aqiDeferred.await()
            ?: previousAqiFallback?.takeIf { it.isFreshAt(freshBundle.fetchedAtEpochSeconds) }
        val provenance = WeatherDataProvenance(
            providerId = WeatherProviderId.OPEN_METEO,
            displayName = WeatherProviderId.OPEN_METEO.displayName,
            attributions = listOf("https://open-meteo.com/"),
            fetchedAtEpochSeconds = freshBundle.fetchedAtEpochSeconds,
            validUntilEpochSeconds = freshBundle.fetchedAtEpochSeconds + 15L * 60L,
            resolutionNote = "Open-Meteo numerical weather model grid",
            fieldProvenance = WeatherFieldProvenance(
                coreForecast = WeatherProviderId.OPEN_METEO,
                airQuality = if (freshAqi != null) WeatherProviderId.OPEN_METEO else null
            )
        )
        val bundle = freshBundle.copy(
            airQuality = freshAqi,
            provenance = provenance
        )
        WeatherProviderResult(
            bundle = bundle,
            provenance = provenance
        )
    }

    override suspend fun searchCities(query: String): List<CityRecord> = api.searchCities(query)
}

/**
 * Circuit breaker for 401/403 auth/quota rejections and 429 rate-limit backoff.
 */
class ProviderCircuitBreaker(
    private val nowEpochSecondsProvider: () -> Long = { Instant.now().epochSecond }
) {
    private val lock = Any()
    private var openUntilEpochSeconds: Long = 0L
    private var lastBlockedStatusCode: Int? = null
    private var consecutiveRateLimits: Int = 0

    fun isOpen(): Boolean = synchronized(lock) {
        nowEpochSecondsProvider() < openUntilEpochSeconds
    }

    fun remainingSeconds(): Long = synchronized(lock) {
        (openUntilEpochSeconds - nowEpochSecondsProvider()).coerceAtLeast(0L)
    }

    fun lastBlockedStatus(): Int? = synchronized(lock) {
        if (nowEpochSecondsProvider() < openUntilEpochSeconds) lastBlockedStatusCode else null
    }

    fun recordSuccess() = synchronized(lock) {
        openUntilEpochSeconds = 0L
        lastBlockedStatusCode = null
        consecutiveRateLimits = 0
    }

    fun recordHttpStatus(statusCode: Int) = synchronized(lock) {
        val now = nowEpochSecondsProvider()
        when (statusCode) {
            401, 403 -> {
                lastBlockedStatusCode = statusCode
                openUntilEpochSeconds = now + AUTH_COOLDOWN_SECONDS
            }
            429 -> {
                consecutiveRateLimits += 1
                lastBlockedStatusCode = 429
                val backoff = when (consecutiveRateLimits) {
                    1 -> 60L
                    2 -> 120L
                    3 -> 300L
                    else -> AUTH_COOLDOWN_SECONDS
                }
                openUntilEpochSeconds = now + backoff
            }
        }
    }

    fun reset() = synchronized(lock) {
        openUntilEpochSeconds = 0L
        lastBlockedStatusCode = null
        consecutiveRateLimits = 0
    }

    private companion object {
        const val AUTH_COOLDOWN_SECONDS = 15L * 60L
    }
}

/**
 * Coordinates single-flight request deduplication, circuit-breaker backoff,
 * and timezone-aware midnight cache rollover validation.
 */
class WeatherRequestCoordinator(
    private val nowEpochSecondsProvider: () -> Long = { Instant.now().epochSecond }
) {
    val circuitBreaker = ProviderCircuitBreaker(nowEpochSecondsProvider)

    private val dedupMutex = Mutex()
    private val inFlight = ConcurrentHashMap<String, Deferred<WeatherProviderResult>>()
    private val coordinatorScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    suspend fun execute(
        requestKey: String,
        block: suspend () -> WeatherProviderResult
    ): WeatherProviderResult {
        val deferred = dedupMutex.withLock {
            val existing = inFlight[requestKey]
            if (existing != null && existing.isActive) {
                existing
            } else {
                val created = coordinatorScope.async { block() }
                inFlight[requestKey] = created
                created.invokeOnCompletion {
                    inFlight.remove(requestKey, created)
                }
                created
            }
        }
        return deferred.await()
    }

    fun isCacheValid(
        bundle: WeatherBundle,
        refreshPolicy: WeatherRefreshPolicy,
        nowEpochSeconds: Long = nowEpochSecondsProvider()
    ): Boolean {
        if (bundle.fetchedAtEpochSeconds <= 0L || bundle.hourlySlots.isEmpty()) return false
        val zoneId = bundle.timezoneId.ifBlank { bundle.city.timezone }
        val zone = runCatching { ZoneId.of(zoneId) }.getOrDefault(ZoneId.of("Asia/Shanghai"))
        val fetchedDate = Instant.ofEpochSecond(bundle.fetchedAtEpochSeconds).atZone(zone).toLocalDate()
        val nowDate = Instant.ofEpochSecond(nowEpochSeconds).atZone(zone).toLocalDate()
        if (nowDate != fetchedDate) return false
        val ttl = refreshPolicy.ttlSeconds ?: return true
        val ageSeconds = nowEpochSeconds - bundle.fetchedAtEpochSeconds
        return ageSeconds in 0L until ttl
    }

    fun resetCircuitBreaker() {
        circuitBreaker.reset()
    }
}

/**
 * Multi-provider orchestrator supporting:
 * - OPEN_METEO_ONLY: default zero-config Open-Meteo
 * - QWEATHER_PRIMARY: QWeather full forecast with explicit Open-Meteo fallback on transient/auth failures
 * - HYBRID_SUPPLEMENT: Open-Meteo core forecast enriched with QWeather AQI/alerts/minutely/indices
 */
class CompositeWeatherProvider(
    private val openMeteo: WeatherProvider,
    private val qweather: QWeatherProvider? = null,
    private val mode: WeatherDataSourceMode = WeatherDataSourceMode.OPEN_METEO_ONLY,
    private val circuitBreaker: ProviderCircuitBreaker? = null
) : WeatherProvider {

    override val id: WeatherProviderId
        get() = when (mode) {
            WeatherDataSourceMode.QWEATHER_PRIMARY -> WeatherProviderId.QWEATHER
            WeatherDataSourceMode.OPEN_METEO_ONLY,
            WeatherDataSourceMode.HYBRID_SUPPLEMENT -> WeatherProviderId.OPEN_METEO
        }

    override val isConfigured: Boolean
        get() = when (mode) {
            WeatherDataSourceMode.OPEN_METEO_ONLY -> openMeteo.isConfigured
            WeatherDataSourceMode.QWEATHER_PRIMARY -> qweather?.isConfigured == true
            WeatherDataSourceMode.HYBRID_SUPPLEMENT -> openMeteo.isConfigured
        }

    override val capabilities: Set<WeatherProviderCapability>
        get() = when (mode) {
            WeatherDataSourceMode.OPEN_METEO_ONLY -> openMeteo.capabilities
            WeatherDataSourceMode.QWEATHER_PRIMARY ->
                if (qweather?.isConfigured == true) qweather.capabilities else openMeteo.capabilities
            WeatherDataSourceMode.HYBRID_SUPPLEMENT ->
                openMeteo.capabilities + (if (qweather?.isConfigured == true) qweather.capabilities else emptySet())
        }

    override suspend fun fetchWeather(
        city: CityRecord,
        previousAqiFallback: AirQualitySnapshot?
    ): WeatherProviderResult = when (mode) {
        WeatherDataSourceMode.OPEN_METEO_ONLY -> fetchOpenMeteoWithProvenance(city, previousAqiFallback, fallbackReason = null)
        WeatherDataSourceMode.QWEATHER_PRIMARY -> fetchQWeatherPrimary(city, previousAqiFallback)
        WeatherDataSourceMode.HYBRID_SUPPLEMENT -> fetchHybridSupplement(city, previousAqiFallback)
    }

    private suspend fun fetchOpenMeteoWithProvenance(
        city: CityRecord,
        previousAqiFallback: AirQualitySnapshot?,
        fallbackReason: String?
    ): WeatherProviderResult {
        val omResult = openMeteo.fetchWeather(city, previousAqiFallback)
        val fieldProv = (omResult.provenance.fieldProvenance ?: WeatherFieldProvenance(
            coreForecast = WeatherProviderId.OPEN_METEO,
            airQuality = if (omResult.bundle.airQuality != null) WeatherProviderId.OPEN_METEO else null
        )).copy(fallbackReason = fallbackReason)
        val prov = omResult.provenance.copy(
            fieldProvenance = fieldProv,
            resolutionNote = if (fallbackReason != null) {
                "${omResult.provenance.resolutionNote ?: "Open-Meteo"} · $fallbackReason"
            } else {
                omResult.provenance.resolutionNote
            }
        )
        return omResult.copy(
            bundle = omResult.bundle.copy(provenance = prov),
            provenance = prov
        )
    }

    private suspend fun fetchQWeatherPrimary(
        city: CityRecord,
        previousAqiFallback: AirQualitySnapshot?
    ): WeatherProviderResult {
        val qw = qweather
        if (qw == null || !qw.isConfigured) {
            return fetchOpenMeteoWithProvenance(
                city = city,
                previousAqiFallback = previousAqiFallback,
                fallbackReason = "和风天气未配置凭据，已回退至 Open-Meteo"
            )
        }
        if (circuitBreaker?.isOpen() == true) {
            val code = circuitBreaker.lastBlockedStatus()
            val reason = if (code != null) {
                "和风天气熔断保护中（HTTP $code，${circuitBreaker.remainingSeconds()}s 后重试），已回退至 Open-Meteo"
            } else {
                "和风天气熔断保护中（${circuitBreaker.remainingSeconds()}s 后重试），已回退至 Open-Meteo"
            }
            return fetchOpenMeteoWithProvenance(city, previousAqiFallback, reason)
        }

        return try {
            val res = qw.fetchWeather(city, previousAqiFallback)
            circuitBreaker?.recordSuccess()
            val fp = res.provenance.fieldProvenance ?: WeatherFieldProvenance(
                coreForecast = WeatherProviderId.QWEATHER,
                airQuality = if (res.bundle.airQuality != null) WeatherProviderId.QWEATHER else null,
                alerts = WeatherProviderId.QWEATHER,
                minutely = if (res.minutely.isNotEmpty() || res.bundle.minutelySummary != null) WeatherProviderId.QWEATHER else null,
                indices = if (res.lifestyleIndices.isNotEmpty()) WeatherProviderId.QWEATHER else null
            )
            val prov = res.provenance.copy(fieldProvenance = fp)
            val bundle = res.bundle.copy(
                provenance = prov,
                activeAlerts = res.alerts,
                minutelyPrecipitation = res.minutely,
                lifestyleIndices = res.lifestyleIndices
            )
            res.copy(bundle = bundle, provenance = prov)
        } catch (e: CancellationException) {
            throw e
        } catch (e: QWeatherHttpException) {
            circuitBreaker?.recordHttpStatus(e.statusCode)
            fetchOpenMeteoWithProvenance(
                city = city,
                previousAqiFallback = previousAqiFallback,
                fallbackReason = "和风天气请求失败 (HTTP ${e.statusCode})，已自动回退至 Open-Meteo"
            )
        } catch (_: Throwable) {
            fetchOpenMeteoWithProvenance(
                city = city,
                previousAqiFallback = previousAqiFallback,
                fallbackReason = "和风天气请求暂时不可用，已自动回退至 Open-Meteo"
            )
        }
    }

    private suspend fun fetchHybridSupplement(
        city: CityRecord,
        previousAqiFallback: AirQualitySnapshot?
    ): WeatherProviderResult = coroutineScope {
        val qw = qweather
        val omDeferred = async { openMeteo.fetchWeather(city, previousAqiFallback) }
        val supplementDeferred = async {
            if (qw == null || !qw.isConfigured) {
                null to "和风天气未配置，仅使用 Open-Meteo"
            } else if (circuitBreaker?.isOpen() == true) {
                val code = circuitBreaker.lastBlockedStatus()
                null to "和风天气增强数据熔断中${code?.let { " (HTTP $it)" } ?: ""}"
            } else {
                try {
                    val sup = qw.fetchSupplements(city)
                    if (sup.authOrRateLimitStatus != null) {
                        circuitBreaker?.recordHttpStatus(sup.authOrRateLimitStatus)
                    } else if (sup.anySucceeded) {
                        circuitBreaker?.recordSuccess()
                    }
                    sup to sup.partialError
                } catch (e: CancellationException) {
                    throw e
                } catch (e: QWeatherHttpException) {
                    circuitBreaker?.recordHttpStatus(e.statusCode)
                    null to "和风天气增强请求失败 (HTTP ${e.statusCode})"
                } catch (_: Throwable) {
                    null to "和风天气增强请求暂时不可用"
                }
            }
        }

        val omResult = omDeferred.await()
        val (sup, supFallback) = supplementDeferred.await()

        val mergedAqi = sup?.airQuality ?: omResult.bundle.airQuality
        val aqiProvider = when {
            sup?.airQuality != null -> WeatherProviderId.QWEATHER
            omResult.bundle.airQuality != null -> WeatherProviderId.OPEN_METEO
            else -> null
        }
        val alerts = sup?.alerts.orEmpty()
        val minutely = sup?.minutely.orEmpty()
        val minutelySummary = sup?.minutelySummary
        val indices = sup?.lifestyleIndices.orEmpty()

        val fieldProv = WeatherFieldProvenance(
            coreForecast = WeatherProviderId.OPEN_METEO,
            airQuality = aqiProvider,
            alerts = if (sup?.alertsAttempted == true && sup.alertsSucceeded) WeatherProviderId.QWEATHER else null,
            minutely = if (sup?.minutelyAttempted == true && sup.minutelySucceeded) WeatherProviderId.QWEATHER else null,
            indices = if (sup?.indicesAttempted == true && sup.indicesSucceeded) WeatherProviderId.QWEATHER else null,
            fallbackReason = supFallback
        )
        val attributions = (omResult.provenance.attributions + sup?.attributions.orEmpty()).distinct()
        val prov = omResult.provenance.copy(
            displayName = if (sup?.anySucceeded == true) {
                "Open-Meteo + 和风天气"
            } else {
                omResult.provenance.displayName
            },
            attributions = attributions,
            resolutionNote = if (sup?.anySucceeded == true) {
                "Open-Meteo 主预报 · 和风天气实况增强"
            } else {
                omResult.provenance.resolutionNote
            },
            fieldProvenance = fieldProv
        )
        val mergedBundle = omResult.bundle.copy(
            airQuality = mergedAqi,
            minutelySummary = minutelySummary,
            minutelyPrecipitation = minutely,
            activeAlerts = alerts,
            lifestyleIndices = indices,
            provenance = prov
        )
        WeatherProviderResult(
            bundle = mergedBundle,
            provenance = prov,
            alerts = alerts,
            minutely = minutely,
            lifestyleIndices = indices
        )
    }

    override suspend fun searchCities(query: String): List<CityRecord> {
        val qw = qweather?.takeIf { it.isConfigured }
        return when (mode) {
            WeatherDataSourceMode.OPEN_METEO_ONLY -> openMeteo.searchCities(query)
            WeatherDataSourceMode.QWEATHER_PRIMARY -> {
                val qwResults = if (qw != null && circuitBreaker?.isOpen() != true) {
                    runCatching { qw.searchCities(query) }.getOrDefault(emptyList())
                } else emptyList()
                if (qwResults.isNotEmpty()) qwResults else openMeteo.searchCities(query)
            }
            WeatherDataSourceMode.HYBRID_SUPPLEMENT -> coroutineScope {
                val omDef = async { runCatching { openMeteo.searchCities(query) }.getOrDefault(emptyList()) }
                val qwDef = async {
                    if (qw != null && circuitBreaker?.isOpen() != true) {
                        runCatching { qw.searchCities(query) }.getOrDefault(emptyList())
                    } else emptyList()
                }
                val combined = qwDef.await() + omDef.await()
                val out = ArrayList<CityRecord>(combined.size)
                for (c in combined) {
                    if (out.none { it.isSameCityAs(c) }) out.add(c)
                }
                out
            }
        }
    }

    override suspend fun fetchQuickSummary(city: CityRecord): WeatherBundle? {
        if (mode == WeatherDataSourceMode.QWEATHER_PRIMARY && qweather?.isConfigured == true && circuitBreaker?.isOpen() != true) {
            val summary = qweather.fetchQuickSummary(city)
            if (summary != null) return summary
        }
        return null
    }
}

/**
 * Deterministic mock provider for unit tests, provider switching, and cache isolation checks.
 */
class MockWeatherProvider(
    override val id: WeatherProviderId = WeatherProviderId.OPEN_METEO,
    override val capabilities: Set<WeatherProviderCapability> = setOf(
        WeatherProviderCapability.CURRENT,
        WeatherProviderCapability.HOURLY_FORECAST,
        WeatherProviderCapability.DAILY_FORECAST
    ),
    private val resultFactory: (CityRecord) -> WeatherProviderResult
) : WeatherProvider {
    override val isConfigured: Boolean = true

    override suspend fun fetchWeather(
        city: CityRecord,
        previousAqiFallback: AirQualitySnapshot?
    ): WeatherProviderResult = resultFactory(city)

    override suspend fun searchCities(query: String): List<CityRecord> = emptyList()
}
