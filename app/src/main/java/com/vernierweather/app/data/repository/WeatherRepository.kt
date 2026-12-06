package com.vernierweather.app.data.repository

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Bitmap
import android.location.Geocoder
import android.location.LocationManager
import android.os.Build
import com.vernierweather.app.data.local.CityCatalog
import com.vernierweather.app.data.local.WeatherCacheStore
import com.vernierweather.app.data.remote.OpenMeteoApi
import com.vernierweather.app.data.remote.RadarBasemapRepository
import com.vernierweather.app.data.remote.RainViewerApi
import com.vernierweather.app.domain.model.CityRecord
import com.vernierweather.app.domain.model.HourlyWeatherSlot
import com.vernierweather.app.domain.model.RadarFrameSample
import com.vernierweather.app.domain.model.RadarTimeline
import com.vernierweather.app.domain.model.WeatherBundle
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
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
    private val cacheStore: WeatherCacheStore
) {

    fun loadCachedOnly(city: CityRecord): WeatherBundle? {
        val cached = cacheStore.loadBundle(city.id) ?: return null
        if (cached.fetchedAtEpochSeconds <= 0L) return null
        return cached.copy(isCachedOffline = !isCacheFresh(cached))
    }

    fun loadCachedOrFallback(city: CityRecord): WeatherBundle {
        val cached = cacheStore.loadBundle(city.id)
        if (cached != null) return cached.copy(isCachedOffline = !isCacheFresh(cached))
        return buildOfflineInitialSnapshot(city)
    }

    fun isCacheFresh(bundle: WeatherBundle): Boolean {
        val ageSeconds = Instant.now().epochSecond - bundle.fetchedAtEpochSeconds
        return bundle.fetchedAtEpochSeconds > 0L && ageSeconds in 0L until 15L * 60L
    }

    suspend fun getRadarBasemap(lat: Double, lon: Double, isDark: Boolean): Bitmap? =
        radarBasemapRepository.getBasemap(lat, lon, isDark)

    suspend fun refreshWeather(city: CityRecord): Result<WeatherBundle> = try {
        val bundle = coroutineScope {
            val forecastDeferred = async { openMeteoApi.fetchWeather(city) }
            val aqiDeferred = async { openMeteoApi.fetchAirQuality(city.latitude, city.longitude) }
            val freshAqi = aqiDeferred.await() ?: cacheStore.loadBundle(city.id)?.airQuality
            forecastDeferred.await().copy(airQuality = freshAqi)
        }
        withContext(Dispatchers.IO) {
            cacheStore.saveBundle(bundle)
        }
        Result.success(bundle)
    } catch (e: CancellationException) {
        throw e
    } catch (t: Throwable) {
        Result.failure(t)
    }

    suspend fun searchCities(query: String): List<CityRecord> {
        val localMatches = CityCatalog.searchLocal(query)
        val remoteMatches = openMeteoApi.searchCities(query)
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

    private fun buildOfflineInitialSnapshot(city: CityRecord): WeatherBundle {
        val zone = runCatching { ZoneId.of(city.timezone) }.getOrDefault(ZoneId.of("Asia/Shanghai"))
        val nowZdt = Instant.now().atZone(zone)
        val today = nowZdt.toLocalDate()
        val nowHour = nowZdt.truncatedTo(ChronoUnit.HOURS)
        val high = 19.0
        val low = 10.0

        val slots = (-6..42).map { offset ->
            val zdt = nowHour.plusHours(offset.toLong())
            val h = zdt.hour
            val isDay = h in 6..18
            val wmo = when {
                h in 17..20 -> 61
                h in 11..16 -> 2
                else -> 0
            }
            val factor = (1.0 - abs(h - 14) / 14.0).coerceIn(0.0, 1.0).pow(0.65)
            val t = low + (high - low) * factor
            HourlyWeatherSlot(
                epochSeconds = zdt.toEpochSecond(),
                localHour = h,
                dayOffset = ChronoUnit.DAYS.between(today, zdt.toLocalDate()).toInt(),
                displayTime = "%02d:00".format(Locale.US, h),
                tempC = t,
                apparentTempC = t - 1.0,
                dewPointC = t - 6.5,
                humidityPercent = if (wmo == 61) 76 else null,
                precipProbPercent = if (wmo == 61) 68 else 12,
                precipMm = if (wmo == 61) 1.4 else 0.0,
                weatherCode = wmo,
                isDay = isDay,
                windSpeedKmh = if (wmo == 61) 15.0 else 9.0,
                windDirDeg = 135,
                uvIndex = if (isDay) 4.0 else 0.0,
                visibilityMeters = if (wmo == 61) 8000.0 else 16000.0,
                surfacePressureHpa = 1016.0
            )
        }
        val nowSlot = slots[6]
        return WeatherBundle(
            city = city,
            timezoneId = zone.id,
            fetchedAtEpochSeconds = 0L,
            currentEpochSeconds = nowZdt.toEpochSecond(),
            currentTempC = nowSlot.tempC,
            currentApparentC = nowSlot.apparentTempC,
            currentHumidity = nowSlot.humidityPercent,
            currentPrecipMm = nowSlot.precipMm,
            currentWeatherCode = nowSlot.weatherCode,
            currentIsDay = nowSlot.isDay,
            currentWindKmh = nowSlot.windSpeedKmh,
            currentWindDirDeg = nowSlot.windDirDeg,
            currentPressureHpa = 1016.0,
            todayHighC = high,
            todayLowC = low,
            nowSlotIndex = 6,
            hourlySlots = slots,
            dailySummaries = emptyList(),
            airQuality = null,
            isCachedOffline = true
        )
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
