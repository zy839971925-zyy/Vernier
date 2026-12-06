package com.vernierweather.app.data.remote

import com.vernierweather.app.domain.model.AirQualitySnapshot
import com.vernierweather.app.domain.model.CityRecord
import com.vernierweather.app.domain.model.DailyWeatherSummary
import com.vernierweather.app.domain.model.HourlyWeatherSlot
import com.vernierweather.app.domain.model.WeatherBundle
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import okhttp3.OkHttpClient
import okhttp3.Request
import java.net.URLEncoder
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.TextStyle
import java.time.temporal.ChronoUnit
import java.util.Locale
import kotlin.math.cos

@Serializable
private data class ForecastResponseDto(
    val timezone: String = "Asia/Shanghai",
    val current: CurrentDto? = null,
    val hourly: HourlyDto? = null,
    val daily: DailyDto? = null
)

@Serializable
private data class CurrentDto(
    val time: Long = 0L,
    @SerialName("temperature_2m") val temperature2m: Double = 19.0,
    @SerialName("apparent_temperature") val apparentTemperature: Double = 18.0,
    @SerialName("relative_humidity_2m") val relativeHumidity2m: Int? = null,
    val precipitation: Double = 0.0,
    @SerialName("weather_code") val weatherCode: Int = 2,
    @SerialName("wind_speed_10m") val windSpeed10m: Double = 9.0,
    @SerialName("wind_direction_10m") val windDirection10m: Int = 135,
    @SerialName("surface_pressure") val surfacePressure: Double? = null,
    @SerialName("is_day") val isDay: Int = 1,
    @SerialName("wind_gusts_10m") val windGusts10m: Double? = null,
    @SerialName("cloud_cover") val cloudCover: Int? = null,
    val snowfall: Double? = null,
    @SerialName("shortwave_radiation") val shortwaveRadiation: Double? = null
)

@Serializable
private data class HourlyDto(
    val time: List<Long> = emptyList(),
    @SerialName("temperature_2m") val temperature2m: List<Double> = emptyList(),
    @SerialName("apparent_temperature") val apparentTemperature: List<Double> = emptyList(),
    @SerialName("dew_point_2m") val dewPoint2m: List<Double?> = emptyList(),
    @SerialName("relative_humidity_2m") val relativeHumidity2m: List<Int?> = emptyList(),
    @SerialName("precipitation_probability") val precipProb: List<Int?> = emptyList(),
    val precipitation: List<Double?> = emptyList(),
    @SerialName("weather_code") val weatherCode: List<Int> = emptyList(),
    @SerialName("wind_speed_10m") val windSpeed10m: List<Double> = emptyList(),
    @SerialName("wind_direction_10m") val windDirection10m: List<Int> = emptyList(),
    @SerialName("uv_index") val uvIndex: List<Double?> = emptyList(),
    val visibility: List<Double?> = emptyList(),
    @SerialName("surface_pressure") val surfacePressure: List<Double?> = emptyList(),
    @SerialName("is_day") val isDay: List<Int> = emptyList(),
    @SerialName("wind_gusts_10m") val windGusts10m: List<Double?> = emptyList(),
    @SerialName("cloud_cover") val cloudCover: List<Int?> = emptyList(),
    val snowfall: List<Double?> = emptyList(),
    @SerialName("shortwave_radiation") val shortwaveRadiation: List<Double?> = emptyList()
)

@Serializable
private data class DailyDto(
    val time: List<Long> = emptyList(),
    @SerialName("weather_code") val weatherCode: List<Int> = emptyList(),
    @SerialName("temperature_2m_max") val tempMax: List<Double> = emptyList(),
    @SerialName("temperature_2m_min") val tempMin: List<Double> = emptyList(),
    val sunrise: List<Long> = emptyList(),
    val sunset: List<Long> = emptyList(),
    @SerialName("uv_index_max") val uvIndexMax: List<Double?> = emptyList(),
    @SerialName("precipitation_probability_max") val precipProbMax: List<Int?> = emptyList(),
    @SerialName("precipitation_sum") val precipSum: List<Double?> = emptyList(),
    @SerialName("wind_speed_10m_max") val windSpeedMax: List<Double?> = emptyList(),
    @SerialName("rain_sum") val rainSum: List<Double?> = emptyList(),
    @SerialName("snowfall_sum") val snowfallSum: List<Double?> = emptyList(),
    @SerialName("precipitation_hours") val precipitationHours: List<Double?> = emptyList(),
    @SerialName("wind_gusts_10m_max") val windGustsMax: List<Double?> = emptyList()
)

@Serializable
private data class AirQualityResponseDto(
    val current: AirQualityCurrentDto? = null
)

@Serializable
private data class AirQualityCurrentDto(
    val time: Long = 0L,
    @SerialName("us_aqi") val usAqi: Int? = null,
    @SerialName("european_aqi") val europeanAqi: Int? = null,
    @SerialName("pm2_5") val pm25: Double? = null,
    val pm10: Double? = null,
    val co: Double? = null,
    val no2: Double? = null,
    val so2: Double? = null,
    val o3: Double? = null
)

@Serializable
private data class GeocodingResponseDto(
    val results: List<GeocodingResultDto>? = null
)

@Serializable
private data class GeocodingResultDto(
    val id: Long = 0L,
    val name: String = "",
    val admin1: String? = null,
    val country: String? = null,
    @SerialName("country_code") val countryCode: String? = null,
    val latitude: Double = 0.0,
    val longitude: Double = 0.0,
    val timezone: String? = null,
    val population: Long? = null
)

@Serializable
private data class GridPointForecastDto(
    val hourly: GridHourlyDto? = null
)

@Serializable
private data class GridHourlyDto(
    val time: List<Long> = emptyList(),
    val precipitation: List<Double?> = emptyList(),
    @SerialName("precipitation_probability") val precipProb: List<Int?> = emptyList()
)

class OpenMeteoApi(private val client: OkHttpClient) {

    private val json = Json { ignoreUnknownKeys = true; coerceInputValues = true; isLenient = true }

    private fun resolveCityZone(apiTz: String?, city: CityRecord): ZoneId {
        if (!city.isCurrentLocation && city.country == "中国" && city.id != "hongkong" && city.id != "taipei") {
            return ZoneId.of("Asia/Shanghai")
        }
        return runCatching { apiTz?.let(ZoneId::of) }.getOrNull()
            ?: runCatching { ZoneId.of(city.timezone) }.getOrDefault(ZoneId.of("Asia/Shanghai"))
    }

    suspend fun fetchWeather(city: CityRecord): WeatherBundle = withContext(Dispatchers.IO) {
        val url = "https://api.open-meteo.com/v1/forecast" +
            "?latitude=${"%.4f".format(Locale.US, city.latitude)}" +
            "&longitude=${"%.4f".format(Locale.US, city.longitude)}" +
            "&current=temperature_2m,apparent_temperature,relative_humidity_2m,precipitation,weather_code,wind_speed_10m,wind_direction_10m,wind_gusts_10m,cloud_cover,snowfall,shortwave_radiation,surface_pressure,is_day" +
            "&hourly=temperature_2m,apparent_temperature,relative_humidity_2m,dew_point_2m,precipitation_probability,precipitation,weather_code,wind_speed_10m,wind_direction_10m,wind_gusts_10m,cloud_cover,snowfall,shortwave_radiation,uv_index,visibility,surface_pressure,is_day" +
            "&daily=weather_code,temperature_2m_max,temperature_2m_min,sunrise,sunset,uv_index_max,precipitation_probability_max,precipitation_sum,rain_sum,snowfall_sum,precipitation_hours,wind_speed_10m_max,wind_gusts_10m_max" +
            "&timezone=auto&timeformat=unixtime&past_days=1&forecast_days=7"

        val body = executeGet(url)
        val dto = json.decodeFromString<ForecastResponseDto>(body)
        val zoneId = resolveCityZone(dto.timezone, city)
        val nowInstant = Instant.now()
        val nowCityZdt = nowInstant.atZone(zoneId)
        val todayLocalDate = nowCityZdt.toLocalDate()
        val nowHourEpoch = nowCityZdt.truncatedTo(ChronoUnit.HOURS).toEpochSecond()

        val hourlyDto = dto.hourly ?: HourlyDto()
        val count = listOf(
            hourlyDto.time.size,
            hourlyDto.temperature2m.size,
            hourlyDto.weatherCode.size
        ).minOrNull() ?: 0

        val allSlots = ArrayList<HourlyWeatherSlot>(count)
        for (i in 0 until count) {
            val ep = hourlyDto.time[i]
            val zdt = Instant.ofEpochSecond(ep).atZone(zoneId)
            val dayOffset = ChronoUnit.DAYS.between(todayLocalDate, zdt.toLocalDate()).toInt()
            val tVal = hourlyDto.temperature2m.getOrElse(i) { 18.0 }
            allSlots.add(
                HourlyWeatherSlot(
                    epochSeconds = ep,
                    localHour = zdt.hour,
                    dayOffset = dayOffset,
                    displayTime = "%02d:00".format(Locale.US, zdt.hour),
                    tempC = tVal,
                    apparentTempC = hourlyDto.apparentTemperature.getOrElse(i) { tVal },
                    dewPointC = hourlyDto.dewPoint2m.getOrNull(i) ?: (tVal - 6.0),
                    humidityPercent = hourlyDto.relativeHumidity2m.getOrNull(i),
                    precipProbPercent = hourlyDto.precipProb.getOrNull(i) ?: 0,
                    precipMm = hourlyDto.precipitation.getOrNull(i) ?: 0.0,
                    weatherCode = hourlyDto.weatherCode.getOrElse(i) { 2 },
                    isDay = hourlyDto.isDay.getOrElse(i) { 1 } == 1,
                    windSpeedKmh = hourlyDto.windSpeed10m.getOrElse(i) { 8.0 },
                    windDirDeg = hourlyDto.windDirection10m.getOrElse(i) { 135 },
                    uvIndex = hourlyDto.uvIndex.getOrNull(i) ?: 0.0,
                    visibilityMeters = hourlyDto.visibility.getOrNull(i) ?: 15000.0,
                    surfacePressureHpa = hourlyDto.surfacePressure.getOrNull(i),
                    windGustsKmh = hourlyDto.windGusts10m.getOrNull(i),
                    cloudCoverPercent = hourlyDto.cloudCover.getOrNull(i),
                    snowfallMm = hourlyDto.snowfall.getOrNull(i),
                    shortwaveWm2 = hourlyDto.shortwaveRadiation.getOrNull(i)
                )
            )
        }

        val cur = dto.current ?: CurrentDto()
        val anchorHourEpoch = if (cur.time > 0L) {
            Instant.ofEpochSecond(cur.time).atZone(zoneId).truncatedTo(ChronoUnit.HOURS).toEpochSecond()
        } else {
            nowHourEpoch
        }
        val exactNowIdx = allSlots.indexOfFirst { it.epochSeconds >= anchorHourEpoch }.let {
            if (it >= 0) it else allSlots.lastIndex.coerceAtLeast(0)
        }
        val windowStart = (exactNowIdx - 6).coerceAtLeast(0)
        val windowEnd = (exactNowIdx + 48).coerceAtMost(allSlots.lastIndex.coerceAtLeast(0))
        val windowedSlots = if (allSlots.isNotEmpty()) {
            allSlots.subList(windowStart, windowEnd + 1).toList()
        } else {
            emptyList()
        }
        val relativeNowIdx = (exactNowIdx - windowStart).coerceIn(0, (windowedSlots.size - 1).coerceAtLeast(0))

        val dailyDto = dto.daily ?: DailyDto()
        val dailyCount = listOf(dailyDto.time.size, dailyDto.tempMax.size, dailyDto.tempMin.size).minOrNull() ?: 0
        val dailies = (0 until dailyCount).map { i ->
            val ep = dailyDto.time[i]
            val zdt = Instant.ofEpochSecond(ep).atZone(zoneId)
            val diff = ChronoUnit.DAYS.between(todayLocalDate, zdt.toLocalDate()).toInt()
            val label = when (diff) {
                0 -> "今日"
                1 -> "明日"
                else -> zdt.dayOfWeek.getDisplayName(TextStyle.SHORT, Locale.SIMPLIFIED_CHINESE)
            }
            DailyWeatherSummary(
                dateEpochSeconds = ep,
                dateIso = zdt.toLocalDate().format(DateTimeFormatter.ISO_LOCAL_DATE),
                dateLabel = label,
                weatherCode = dailyDto.weatherCode.getOrElse(i) { 2 },
                tempMaxC = dailyDto.tempMax[i],
                tempMinC = dailyDto.tempMin[i],
                precipProbMax = dailyDto.precipProbMax.getOrNull(i) ?: 0,
                uvIndexMax = dailyDto.uvIndexMax.getOrNull(i) ?: 0.0,
                sunriseEpoch = dailyDto.sunrise.getOrElse(i) { ep },
                sunsetEpoch = dailyDto.sunset.getOrElse(i) { ep },
                precipSumMm = dailyDto.precipSum.getOrNull(i) ?: 0.0,
                windSpeedMaxKmh = dailyDto.windSpeedMax.getOrNull(i) ?: 0.0,
                rainSumMm = dailyDto.rainSum.getOrNull(i),
                snowfallSumMm = dailyDto.snowfallSum.getOrNull(i),
                precipitationHours = dailyDto.precipitationHours.getOrNull(i),
                windGustsMaxKmh = dailyDto.windGustsMax.getOrNull(i)
            )
        }
        val todayDateIso = todayLocalDate.format(DateTimeFormatter.ISO_LOCAL_DATE)
        val todayDaily = dailies.firstOrNull { it.dateIso == todayDateIso } ?: dailies.firstOrNull()
        val high = todayDaily?.tempMaxC ?: cur.temperature2m
        val low = todayDaily?.tempMinC ?: cur.temperature2m

        WeatherBundle(
            city = city.copy(timezone = zoneId.id),
            timezoneId = zoneId.id,
            fetchedAtEpochSeconds = nowInstant.epochSecond,
            currentEpochSeconds = cur.time.takeIf { it > 0L } ?: nowInstant.epochSecond,
            currentTempC = cur.temperature2m,
            currentApparentC = cur.apparentTemperature,
            currentHumidity = cur.relativeHumidity2m,
            currentPrecipMm = cur.precipitation,
            currentWeatherCode = cur.weatherCode,
            currentIsDay = cur.isDay == 1,
            currentWindKmh = cur.windSpeed10m,
            currentWindDirDeg = cur.windDirection10m,
            currentPressureHpa = cur.surfacePressure,
            currentWindGustsKmh = cur.windGusts10m,
            currentCloudCoverPercent = cur.cloudCover,
            currentSnowfallMm = cur.snowfall,
            todayHighC = high,
            todayLowC = low,
            nowSlotIndex = relativeNowIdx,
            hourlySlots = windowedSlots,
            dailySummaries = dailies,
            airQuality = null,
            isCachedOffline = false
        )
    }

    suspend fun fetchAirQuality(lat: Double, lon: Double): AirQualitySnapshot? = withContext(Dispatchers.IO) {
        try {
            val url = "https://air-quality-api.open-meteo.com/v1/air-quality" +
                "?latitude=${"%.4f".format(Locale.US, lat)}" +
                "&longitude=${"%.4f".format(Locale.US, lon)}" +
                "&current=us_aqi,european_aqi,pm2_5,pm10,co,no2,so2,o3&timezone=auto&timeformat=unixtime"
            val body = executeGet(url)
            val dto = json.decodeFromString<AirQualityResponseDto>(body).current ?: return@withContext null
            AirQualitySnapshot(
                usAqi = dto.usAqi ?: return@withContext null,
                europeanAqi = dto.europeanAqi ?: 0,
                pm25 = dto.pm25 ?: 0.0,
                pm10 = dto.pm10 ?: 0.0,
                updatedEpochSeconds = dto.time,
                co = dto.co,
                no2 = dto.no2,
                so2 = dto.so2,
                o3 = dto.o3
            )
        } catch (e: CancellationException) {
            throw e
        } catch (_: Throwable) {
            null
        }
    }

    suspend fun searchCities(query: String): List<CityRecord> = withContext(Dispatchers.IO) {
        val trimmed = query.trim()
        if (trimmed.length < 2) return@withContext emptyList()
        try {
            val encoded = URLEncoder.encode(trimmed, "UTF-8")
            val url = "https://geocoding-api.open-meteo.com/v1/search?name=$encoded&language=zh&count=10"
            val body = executeGet(url)
            val dto = json.decodeFromString<GeocodingResponseDto>(body)
            dto.results.orEmpty()
                .sortedByDescending { it.population ?: 0L }
                .map { r ->
                    val tz = if (r.countryCode.equals("CN", ignoreCase = true)) "Asia/Shanghai"
                    else (r.timezone ?: "Asia/Shanghai")
                    CityRecord(
                        id = "om_${r.id}",
                        name = r.name,
                        admin1 = r.admin1.orEmpty(),
                        country = r.country.orEmpty(),
                        latitude = r.latitude,
                        longitude = r.longitude,
                        timezone = tz
                    )
                }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Throwable) {
            emptyList()
        }
    }

    /**
     * 5×5 地理对齐预报降水网格（与 z=7 雷达圆盘 R_max 严格同尺度），
     * 含降水概率门控与 4 阶雨量量化，消除旧版 3×3 糊成灰块的问题
     */
    suspend fun fetchForecastPrecipGrid(
        centerLat: Double,
        centerLon: Double
    ): List<Triple<Long, FloatArray, Float>> = withContext(Dispatchers.IO) {
        val maxRadiusKm = RadarBasemapRepository.maxRadiusKmForLat(centerLat)
        val halfDegLat = (maxRadiusKm / 111.32).coerceIn(0.35, 1.45)
        val cosLat = cos(Math.toRadians(centerLat.coerceIn(-80.0, 80.0))).coerceAtLeast(0.2)
        val halfDegLon = (maxRadiusKm / (111.32 * cosLat)).coerceIn(0.35, 2.2)

        val steps = doubleArrayOf(1.0, 0.5, 0.0, -0.5, -1.0) // gy=0 北 -> gy=29 南
        val lats = ArrayList<String>(25)
        val lons = ArrayList<String>(25)
        for (sy in steps) {
            val lat = (centerLat + sy * halfDegLat).coerceIn(-89.9, 89.9)
            for (sx in doubleArrayOf(-1.0, -0.5, 0.0, 0.5, 1.0)) {
                var lon = centerLon + sx * halfDegLon
                if (lon > 180.0) lon -= 360.0
                if (lon < -180.0) lon += 360.0
                lats.add("%.4f".format(Locale.US, lat))
                lons.add("%.4f".format(Locale.US, lon))
            }
        }
        val url = "https://api.open-meteo.com/v1/forecast" +
            "?latitude=${lats.joinToString(",")}" +
            "&longitude=${lons.joinToString(",")}" +
            "&hourly=precipitation,precipitation_probability&forecast_hours=6&timezone=auto&timeformat=unixtime"
        val body = executeGet(url)
        val gridDtos = json.decodeFromString<List<GridPointForecastDto>>(body)
        if (gridDtos.size != 25) return@withContext emptyList()
        val times = gridDtos[12].hourly?.time.orEmpty()
        val frames = ArrayList<Triple<Long, FloatArray, Float>>(times.size)

        for (tIdx in times.indices) {
            val coarse = FloatArray(25) { pIdx ->
                val mm = gridDtos[pIdx].hourly?.precipitation?.getOrNull(tIdx) ?: 0.0
                val prob = gridDtos[pIdx].hourly?.precipProb?.getOrNull(tIdx) ?: 0
                // 严格门控：低概率且几乎无实测雨量时归零，避免满屏虚灰雾
                if (mm < 0.08 && prob < 35) {
                    0f
                } else {
                    val mmTier = when {
                        mm >= 8.0 -> 0.92f
                        mm >= 3.0 -> 0.68f
                        mm >= 0.8 -> 0.44f
                        mm >= 0.1 -> 0.24f
                        else -> 0f
                    }
                    val probTier = if (prob >= 45) ((prob - 35) / 65f) * 0.36f else 0f
                    maxOf(mmTier, probTier).coerceIn(0f, 1f)
                }
            }
            val dense = FloatArray(30 * 30)
            for (gy in 0 until 30) {
                val fy = (gy / 29f) * 4f
                val y0 = fy.toInt().coerceIn(0, 3)
                val ty = fy - y0
                for (gx in 0 until 30) {
                    val fx = (gx / 29f) * 4f
                    val x0 = fx.toInt().coerceIn(0, 3)
                    val tx = fx - x0
                    val v00 = coarse[y0 * 5 + x0]
                    val v10 = coarse[y0 * 5 + x0 + 1]
                    val v01 = coarse[(y0 + 1) * 5 + x0]
                    val v11 = coarse[(y0 + 1) * 5 + x0 + 1]
                    val top = v00 + (v10 - v00) * tx
                    val bot = v01 + (v11 - v01) * tx
                    val interp = (top + (bot - top) * ty).coerceIn(0f, 1f)
                    dense[gy * 30 + gx] = if (interp < 0.14f) 0f else interp
                }
            }
            frames.add(Triple(times[tIdx], dense, maxRadiusKm))
        }
        frames
    }

    private fun executeGet(url: String): String {
        val req = Request.Builder()
            .url(url)
            .header("Accept", "application/json")
            .build()
        client.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) error("HTTP ${resp.code} from $url")
            return resp.body?.string() ?: error("Empty body from $url")
        }
    }
}
