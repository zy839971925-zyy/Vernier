package com.vernierweather.app.data.repository

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Bitmap
import android.location.Geocoder
import android.location.LocationManager
import android.os.Build
import com.vernierweather.app.data.local.CityCatalog
import com.vernierweather.app.data.local.QWeatherHostValidator
import com.vernierweather.app.data.local.SecureCredentialStore
import com.vernierweather.app.data.local.WeatherCacheStore
import com.vernierweather.app.data.provider.CompositeWeatherProvider
import com.vernierweather.app.data.provider.OpenMeteoWeatherProvider
import com.vernierweather.app.data.provider.ProviderConnectionTestResult
import com.vernierweather.app.data.provider.QWeatherAuthHeader
import com.vernierweather.app.data.provider.QWeatherAuthProvider
import com.vernierweather.app.data.provider.QWeatherConfig
import com.vernierweather.app.data.provider.QWeatherJwtSigner
import com.vernierweather.app.data.provider.QWeatherProvider
import com.vernierweather.app.data.provider.WeatherDataProvenance
import android.util.Log
import com.vernierweather.app.data.provider.WeatherProvider
import com.vernierweather.app.data.provider.WeatherProviderCapability
import com.vernierweather.app.data.provider.WeatherProviderId
import com.vernierweather.app.data.provider.WeatherProviderNotConfiguredException
import com.vernierweather.app.data.provider.WeatherRequestCoordinator
import com.vernierweather.app.domain.model.QWeatherAuthMode
import com.vernierweather.app.domain.model.WeatherDataSourceMode
import com.vernierweather.app.domain.model.WeatherRefreshPolicy
import com.vernierweather.app.domain.model.isFreshAt
import com.vernierweather.app.data.remote.OpenMeteoApi
import com.vernierweather.app.data.remote.RadarBasemapRepository
import com.vernierweather.app.data.remote.RainViewerApi
import com.vernierweather.app.domain.model.CityRecord
import com.vernierweather.app.domain.model.RadarFrameSample
import com.vernierweather.app.domain.model.RadarTimeline
import com.vernierweather.app.domain.model.WeatherBundle
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import java.time.Instant
import java.time.ZoneId
import java.time.temporal.ChronoUnit
import java.util.Locale
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.pow
import kotlin.math.sin

class WeatherRepository(
    private val openMeteoApi: OpenMeteoApi,
    private val rainViewerApi: RainViewerApi,
    private val radarBasemapRepository: RadarBasemapRepository,
    private val cacheStore: WeatherCacheStore,
    private val weatherProvider: WeatherProvider = OpenMeteoWeatherProvider(openMeteoApi),
    private val okHttpClient: OkHttpClient? = null,
    private val credentialStore: SecureCredentialStore? = null,
    private val jwtSigner: QWeatherJwtSigner = QWeatherJwtSigner(),
    private val coordinator: WeatherRequestCoordinator = WeatherRequestCoordinator()
) {
    private val configLock = Any()
    private val openMeteoProvider = OpenMeteoWeatherProvider(openMeteoApi)

    @Volatile
    private var dataSourceMode: WeatherDataSourceMode = WeatherDataSourceMode.OPEN_METEO_ONLY

    @Volatile
    private var qweatherHost: String = ""

    @Volatile
    private var qweatherAuthMode: QWeatherAuthMode = QWeatherAuthMode.API_KEY

    @Volatile
    private var refreshPolicy: WeatherRefreshPolicy = WeatherRefreshPolicy.MINUTES_15

    @Volatile
    private var activeCompositeProvider: WeatherProvider = weatherProvider

    @Volatile
    private var hasDynamicConfig: Boolean = false

    @Volatile
    var lastProvenance: WeatherDataProvenance? = null
        private set

    @Volatile
    var lastCacheWriteFailed: Boolean = false
        private set

    val activeProviderId: WeatherProviderId
        get() = activeCompositeProvider.id

    val activeDataSourceMode: WeatherDataSourceMode
        get() = dataSourceMode

    fun updateDataSource(
        mode: WeatherDataSourceMode,
        qweatherHost: String,
        authMode: QWeatherAuthMode,
        refreshPolicy: WeatherRefreshPolicy
    ) = synchronized(configLock) {
        val normalizedHost = QWeatherHostValidator.validateAndNormalize(qweatherHost).getOrElse { qweatherHost.trim() }
        val configChanged = dataSourceMode != mode ||
            this.qweatherHost != normalizedHost ||
            qweatherAuthMode != authMode
        this.dataSourceMode = mode
        this.qweatherHost = normalizedHost
        this.qweatherAuthMode = authMode
        this.refreshPolicy = refreshPolicy
        this.hasDynamicConfig = true
        if (configChanged) {
            jwtSigner.invalidate()
            coordinator.resetCircuitBreaker()
        }
        rebuildProviderLocked()
    }

    fun resetQWeatherAuthState() = synchronized(configLock) {
        jwtSigner.invalidate()
        coordinator.resetCircuitBreaker()
        if (hasDynamicConfig) {
            rebuildProviderLocked()
        }
    }

    private fun rebuildProviderLocked() {
        val qw = buildQWeatherProvider(qweatherHost, qweatherAuthMode)
        activeCompositeProvider = CompositeWeatherProvider(
            openMeteo = openMeteoProvider,
            qweather = qw,
            mode = dataSourceMode,
            circuitBreaker = coordinator.circuitBreaker
        )
    }

    private fun buildQWeatherProvider(host: String, authMode: QWeatherAuthMode): QWeatherProvider? {
        val http = okHttpClient ?: return null
        val credsStore = credentialStore ?: return null
        val validatedHost = QWeatherHostValidator.validateAndNormalize(host).getOrNull() ?: return QWeatherProvider(http)
        val creds = credsStore.load()
        val hasCreds = when (authMode) {
            QWeatherAuthMode.API_KEY -> creds.hasApiKey()
            QWeatherAuthMode.JWT_ED25519 -> creds.hasJwtCredentials()
        }
        if (!hasCreds) return QWeatherProvider(http, config = QWeatherConfig(apiHost = validatedHost), authProvider = null)

        val authProvider = QWeatherAuthProvider {
            val latest = credsStore.load()
            when (authMode) {
                QWeatherAuthMode.API_KEY -> {
                    val key = latest.apiKey.trim()
                    if (key.isEmpty()) throw WeatherProviderNotConfiguredException(WeatherProviderId.QWEATHER)
                    QWeatherAuthHeader.ApiKey(key)
                }
                QWeatherAuthMode.JWT_ED25519 -> {
                    if (!latest.hasJwtCredentials()) {
                        throw WeatherProviderNotConfiguredException(WeatherProviderId.QWEATHER)
                    }
                    val token = jwtSigner.signJwt(
                        keyId = latest.jwtKeyId,
                        projectId = latest.jwtProjectId,
                        privateKeyPem = latest.jwtPrivateKeyPem
                    )
                    QWeatherAuthHeader.JwtBearer(token)
                }
            }
        }
        return QWeatherProvider(
            okHttp = http,
            config = QWeatherConfig(apiHost = validatedHost),
            authProvider = authProvider
        )
    }

    suspend fun testQWeatherConnection(city: CityRecord): ProviderConnectionTestResult {
        val hostResult = QWeatherHostValidator.validateAndNormalize(qweatherHost)
        val validHost = hostResult.getOrElse { err ->
            return ProviderConnectionTestResult(
                ok = false,
                httpStatus = null,
                latencyMs = 0L,
                message = err.message ?: "请填写有效的 .qweatherapi.com API Host"
            )
        }
        val qw = buildQWeatherProvider(validHost, qweatherAuthMode)
            ?: return ProviderConnectionTestResult(
                ok = false,
                httpStatus = null,
                latencyMs = 0L,
                message = "安全凭据组件未就绪"
            )
        val result = qw.testConnection(city)
        if (result.ok) {
            coordinator.resetCircuitBreaker()
        }
        return result
    }

    suspend fun fetchQuickSummary(city: CityRecord): WeatherBundle? =
        activeCompositeProvider.fetchQuickSummary(city)

    fun loadCachedOnly(city: CityRecord): WeatherBundle? {
        val providerId = activeCompositeProvider.id
        val mode = dataSourceMode
        val cached = cacheStore.loadBundle(city.id, providerId, mode) ?: return null
        if (!isBundleRenderable(cached)) return null
        return cached.copy(isCachedOffline = !isCacheFresh(cached))
    }

    fun isCacheFresh(bundle: WeatherBundle): Boolean =
        coordinator.isCacheValid(bundle, refreshPolicy)

    suspend fun getRadarBasemap(lat: Double, lon: Double, isDark: Boolean): Bitmap? =
        radarBasemapRepository.getBasemap(lat, lon, isDark)

    suspend fun refreshWeather(city: CityRecord): Result<WeatherBundle> = try {
        val provider = activeCompositeProvider
        val mode = dataSourceMode
        // Cache JSON read belongs on IO (never the main thread) and only a
        // fresh (<= 30 min) AQI snapshot may be reused as the fallback.
        val previousAqi = withContext(Dispatchers.IO) {
            runCatching { cacheStore.loadBundle(city.id, provider.id, mode)?.airQuality }
                .getOrNull()
                ?.takeIf { it.isFreshAt(Instant.now().epochSecond) }
        }
        val requestKey = "${provider.id.wireKey}:${mode.name}:${city.id}"
        val providerResult = coordinator.execute(requestKey) {
            provider.fetchWeather(city, previousAqiFallback = previousAqi)
        }
        val bundle = providerResult.bundle.copy(
            provenance = providerResult.bundle.provenance ?: providerResult.provenance
        )
        lastProvenance = providerResult.provenance
        val savedOk = withContext(Dispatchers.IO) {
            cacheStore.saveBundle(bundle, provider.id, mode)
        }
        lastCacheWriteFailed = !savedOk
        if (!savedOk) {
            Log.w(
                "WeatherRepository",
                "cache save failed for ${provider.id} (${mode.name}) ${city.id}; serving fresh data uncached"
            )
        }
        Result.success(bundle)
    } catch (e: CancellationException) {
        throw e
    } catch (t: Throwable) {
        Result.failure(t)
    }

    suspend fun searchCities(query: String): List<CityRecord> {
        val provider = activeCompositeProvider
        val localMatches = CityCatalog.searchLocal(query)
        val canSearchRemote = provider.isConfigured &&
            WeatherProviderCapability.CITY_SEARCH in provider.capabilities
        val remoteMatches = if (canSearchRemote) provider.searchCities(query) else emptyList()
        val merged = LinkedHashMap<String, CityRecord>()
        for (c in localMatches) merged["${c.name}_${c.admin1}_${c.country}"] = c
        for (c in remoteMatches) {
            val key = "${c.name}_${c.admin1}_${c.country}"
            if (!merged.containsKey(key)) merged[key] = c
        }
        return merged.values.take(12)
    }

    /**
     * 统一并发拉取「过去 1h 实况 + 【此刻】锚点 + 未来 6h 降水推演」连续时间轴：
     * - 实况与预报并发拉取，互不阻塞
     * - 自动按时间戳拼接，nowIndex 锁定实况末帧（打开雷达默认停在此刻，往右直接滑看未来 6h）
     */
    suspend fun fetchUnifiedRadarTimeline(city: CityRecord): RadarTimeline = coroutineScope {
        val zone = runCatching { ZoneId.of(city.timezone) }.getOrDefault(ZoneId.of("Asia/Shanghai"))
        val maxRadiusKm = RadarBasemapRepository.maxRadiusKmForLat(city.latitude)

        val liveDeferred = async {
            try {
                rainViewerApi.fetchPastRadarFrames(city.latitude, city.longitude, zone, maxFrames = 6)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Throwable) {
                emptyList()
            }
        }
        val forecastDeferred = async {
            try {
                openMeteoApi.fetchForecastPrecipGrid(city.latitude, city.longitude)
                    .map { (ep, grid, rMax) ->
                        val zdt = Instant.ofEpochSecond(ep).atZone(zone)
                        val (m50, p50) = RainViewerApi.compute50kmStats(grid, rMax)
                        RadarFrameSample(
                            epochSeconds = ep,
                            labelTime = "%02d:%02d".format(Locale.US, zdt.hour, zdt.minute),
                            isForecast = true,
                            intensities = grid,
                            echo50kmMean = m50,
                            echo50kmPeak = p50,
                            maxRadiusKm = rMax
                        )
                    }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Throwable) {
                emptyList()
            }
        }

        val liveFrames = liveDeferred.await()
        val forecastFrames = forecastDeferred.await()

        if (liveFrames.isNotEmpty()) {
            val liveLastEpoch = liveFrames.last().epochSeconds
            // 仅拼接严格晚于实况末帧的未来预报帧，避免时刻倒退
            val futureFrames = forecastFrames.filter { it.epochSeconds > liveLastEpoch + 600L }
            val combined = liveFrames + futureFrames
            RadarTimeline(
                frames = combined,
                nowIndex = liveFrames.lastIndex,
                hasLivePast = true,
                isFallback = false
            )
        } else if (forecastFrames.isNotEmpty()) {
            RadarTimeline(
                frames = forecastFrames,
                nowIndex = 0,
                hasLivePast = false,
                isFallback = true
            )
        } else {
            val fallback = buildOfflineRadarFallback(zone, maxRadiusKm)
            RadarTimeline(
                frames = fallback,
                nowIndex = 0,
                hasLivePast = false,
                isFallback = true
            )
        }
    }

    private fun buildOfflineRadarFallback(zone: ZoneId, maxRadiusKm: Float): List<RadarFrameSample> {
        val now = Instant.now().atZone(zone).truncatedTo(ChronoUnit.HOURS)
        return (0 until 6).map { i ->
            val t = now.plusHours(i.toLong())
            val grid = FloatArray(30 * 30) { idx ->
                val gx = idx % 30
                val gy = idx / 30
                val x = gx * 10f
                val y = gy * 10f
                val shift = i * 16f
                val a = exp(-(((x - (44f + shift)) * 0.014f + (y - 113f) * 0.005f).pow(2) +
                    ((y - 113f) * 0.019f - (x - (44f + shift)) * 0.009f).pow(2))) * 0.85f
                val b = sin(x * 0.08f + y * 0.05f) * cos(y * 0.09f - x * 0.03f) * 0.1f
                (a + b).coerceIn(0f, 1f).let { if (it < 0.25f) 0f else it }
            }
            val (m50, p50) = RainViewerApi.compute50kmStats(grid, maxRadiusKm)
            RadarFrameSample(
                epochSeconds = t.toEpochSecond(),
                labelTime = "%02d:%02d".format(Locale.US, t.hour, t.minute),
                isForecast = true,
                intensities = grid,
                echo50kmMean = m50,
                echo50kmPeak = p50,
                maxRadiusKm = maxRadiusKm
            )
        }
    }
}

/**
 * A cached bundle is only worth rendering when it carries a stamped hourly
 * payload; empty or un-stamped snapshots are treated as no cache so the UI
 * shows its retry state instead of a blank page.
 */
internal fun isBundleRenderable(bundle: WeatherBundle?): Boolean =
    bundle != null && bundle.fetchedAtEpochSeconds > 0L && bundle.hourlySlots.isNotEmpty()

object LocationHelper {
    @SuppressLint("MissingPermission")
    suspend fun resolveCurrentCity(context: Context): CityRecord? = withContext(Dispatchers.IO) {
        try {
            val lm = context.getSystemService(Context.LOCATION_SERVICE) as? LocationManager
                ?: return@withContext null
            val providers = listOf(
                LocationManager.NETWORK_PROVIDER,
                LocationManager.GPS_PROVIDER,
                LocationManager.PASSIVE_PROVIDER
            )
            val bestLoc = providers.mapNotNull { p ->
                runCatching { lm.getLastKnownLocation(p) }.getOrNull()
            }.maxByOrNull { it.time } ?: return@withContext null

            val lat = bestLoc.latitude
            val lon = bestLoc.longitude
            val nearest = CityCatalog.nearestCity(lat, lon)
            var resolvedName = nearest?.name ?: "当前位置"
            var admin = nearest?.admin1 ?: ""

            if (Geocoder.isPresent() && Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) {
                @Suppress("DEPRECATION")
                val addr = runCatching {
                    Geocoder(context, Locale.SIMPLIFIED_CHINESE).getFromLocation(lat, lon, 1)?.firstOrNull()
                }.getOrNull()
                if (addr != null) {
                    resolvedName = addr.locality ?: addr.subAdminArea ?: addr.adminArea ?: resolvedName
                    admin = addr.adminArea ?: admin
                }
            }

            CityRecord(
                id = "current_loc",
                name = resolvedName.removeSuffix("市"),
                admin1 = admin,
                country = "中国",
                latitude = lat,
                longitude = lon,
                timezone = "Asia/Shanghai",
                isCurrentLocation = true
            )
        } catch (e: CancellationException) {
            throw e
        } catch (_: Throwable) {
            null
        }
    }
}
