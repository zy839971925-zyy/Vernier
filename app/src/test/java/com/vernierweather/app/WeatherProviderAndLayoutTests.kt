package com.vernierweather.app

import com.vernierweather.app.data.repository.mergeRadarFrames
import com.vernierweather.app.domain.model.RadarFrameSample
import com.vernierweather.app.domain.RadarSummaryEngine
import com.vernierweather.app.core.optics.AtmosphereDemand
import com.vernierweather.app.core.optics.AtmosphereScheduler
import com.vernierweather.app.core.optics.AtmosphericOpticsEngine
import com.vernierweather.app.core.optics.HdrCapabilityResolver
import com.vernierweather.app.core.optics.StormFlashTimeline
import com.vernierweather.app.core.optics.WeatherPrecipitationKind
import com.vernierweather.app.core.optics.WeatherRenderState
import com.vernierweather.app.data.provider.QWeatherAirCurrentDto
import com.vernierweather.app.data.provider.QWeatherAlertDto
import com.vernierweather.app.data.provider.QWeatherCurrentDto
import com.vernierweather.app.data.provider.QWeatherDailyDto
import com.vernierweather.app.data.provider.QWeatherHourlyDto
import com.vernierweather.app.data.provider.QWeatherMapper
import com.vernierweather.app.data.provider.QWeatherProvider
import com.vernierweather.app.data.provider.WeatherProviderId
import com.vernierweather.app.domain.model.CityRecord
import com.vernierweather.app.domain.model.HourlyWeatherSlot
import com.vernierweather.app.domain.model.WeatherGlyphType
import com.vernierweather.app.data.local.WeatherCacheFileStore
import com.vernierweather.app.data.remote.AirQualityResponseDto
import com.vernierweather.app.data.remote.toSnapshotOrNull
import com.vernierweather.app.data.repository.isBundleRenderable
import com.vernierweather.app.domain.model.AirQualitySnapshot
import com.vernierweather.app.domain.model.DailyWeatherSummary
import com.vernierweather.app.domain.model.WeatherBundle
import com.vernierweather.app.domain.model.isFreshAt
import com.vernierweather.app.ui.theme.VernierAndroidLayoutTier
import com.vernierweather.app.ui.theme.VernierWindowLayout
import kotlinx.serialization.json.Json
import okhttp3.OkHttpClient
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class WeatherProviderAndLayoutTests {
    @Test
    fun unavailableRadarTilesAreNotAcceptedAsDryFrames() {
        val client = OkHttpClient.Builder().addInterceptor { chain ->
            val meta = chain.request().url.encodedPath.endsWith("weather-maps.json")
            val json = """{"host":"https://example.invalid","radar":{"past":[{"time":9000,"path":"/past"}]}}"""
            okhttp3.Response.Builder().request(chain.request()).protocol(okhttp3.Protocol.HTTP_1_1)
                .code(if (meta) 200 else 503).message("fixture")
                .body((if (meta) json else "unavailable").toResponseBody()).build()
        }.build()
        val samples = kotlinx.coroutines.runBlocking {
            com.vernierweather.app.data.remote.RainViewerApi(client)
                .fetchPastRadarFrames(31.23, 121.47, java.time.ZoneId.of("Asia/Shanghai"))
        }
        assertTrue(samples.isEmpty())
    }

    @Test
    fun missingOrTimeShiftedGridCellDoesNotBecomeDry() {
        val json = (0..24).joinToString(",", "[", "]") { i ->
            val first = if (i == 2) "null" else "0.0"
            val secondTime = if (i == 3) 12700 else 12600
            """{"hourly":{"time":[9000,$secondTime,16200],"precipitation":[$first,0.0,0.0]}}"""
        }
        val client = OkHttpClient.Builder().addInterceptor { chain ->
            okhttp3.Response.Builder().request(chain.request()).protocol(okhttp3.Protocol.HTTP_1_1)
                .code(200).message("fixture").body(json.toResponseBody()).build()
        }.build()
        val frames = kotlinx.coroutines.runBlocking {
            com.vernierweather.app.data.remote.OpenMeteoApi(client).fetchForecastPrecipGrid(31.23, 121.47)
        }
        assertEquals(listOf(16200L), frames.map { it.first })
        assertTrue(frames.single().second.all { it == 0f })
    }

    @Test
    fun neitherRadarSourceAvailableIsNotADryOrRainyObservation() {
        val missing = mergeRadarFrames(emptyList(), emptyList())
        assertTrue(missing.frames.isEmpty())
        assertTrue(!missing.hasLivePast && missing.isFallback && missing.nowIndex == 0)
        val dry = RadarFrameSample(9000L, "10:00", false, FloatArray(900))
        val measured = mergeRadarFrames(listOf(dry), emptyList())
        assertEquals(listOf(dry), measured.frames)
        assertTrue(measured.hasLivePast && !measured.isFallback)
    }

    @Test
    fun forecastOnlyAndMixedFramesNeverInventLiveTrends() {
        val dry = RadarFrameSample(9000L, "10:00", false, FloatArray(900))
        val near = dry.copy(epochSeconds = 9600L, isForecast = true)
        val wet = near.copy(epochSeconds = 12600L, labelTime = "11:00", intensities = FloatArray(900) { 0.8f })
        val forecast = mergeRadarFrames(emptyList(), listOf(wet))
        assertEquals(listOf(wet), forecast.frames)
        assertTrue(!forecast.hasLivePast)
        val mixed = mergeRadarFrames(listOf(dry), listOf(near, wet))
        assertEquals(listOf(dry, wet), mixed.frames)
        assertEquals(0, mixed.nowIndex)
        val summary = RadarSummaryEngine.summarize(mixed.frames, 1)
        assertTrue(summary.contains("预报") && !summary.contains("正移入"))
    }


    private val json = Json { ignoreUnknownKeys = true }

    private val shanghai = CityRecord(
        id = "shanghai",
        name = "上海",
        admin1 = "上海市",
        country = "中国",
        latitude = 31.2222,
        longitude = 121.4581,
        timezone = "Asia/Shanghai"
    )

    @Test
    fun qweatherProviderDefaultsToUnconfiguredWithoutSecrets() {
        val provider = QWeatherProvider(okHttp = OkHttpClient())
        assertFalse(provider.isConfigured)
        assertEquals(WeatherProviderId.QWEATHER, provider.id)
    }

    @Test
    fun qweatherOfficialV1FixtureMapsAccuratelyAndHandlesMissingFields() {
        val currentJson = """
            {
              "metadata": {"tag": "t1", "attributions": ["https://developer.qweather.com/attribution.html"]},
              "validTime": "2026-05-31T03:15:00Z",
              "condition": {"text": "少云", "code": "102"},
              "temperature": {"value": 31.7, "unit": "°C"},
              "feelsLike": {"value": 33.6, "unit": "°C"},
              "humidity": 0.69,
              "wind": {"direction": {"degree": 226, "compass": "sw"}, "speed": {"value": 5.0, "unit": "m/s"}, "scale": 3},
              "windGust": {"value": 8.0, "unit": "m/s"},
              "precipitation": {"amount": {"value": 0.0, "unit": "mm"}, "type": "none"},
              "pressure": {"value": 1001.5, "unit": "hPa"},
              "visibility": {"value": 29020, "unit": "m"},
              "cloudCover": 0.25,
              "uvIndex": 3
            }
        """.trimIndent()

        val hourlyJson = """
            {
              "hours": [
                {
                  "forecastTime": "2026-05-31T03:00:00Z",
                  "condition": {"text": "雷阵雨", "code": "302"},
                  "temperature": {"value": 28.5, "unit": "°C"},
                  "feelsLike": {"value": 30.1, "unit": "°C"},
                  "humidity": 0.82,
                  "wind": {"direction": {"degree": 180, "compass": "s"}, "speed": {"value": 6.0, "unit": "m/s"}},
                  "precipitation": {"amount": {"value": 4.2, "unit": "mm"}, "probability": 0.75, "type": "rain"},
                  "cloudCover": 0.90,
                  "dewPoint": {"value": 24.0, "unit": "°C"},
                  "visibility": {"value": 8000, "unit": "m"},
                  "uvIndex": 2
                }
              ]
            }
        """.trimIndent()

        val dailyJson = """
            {
              "days": [
                {
                  "forecastStartTime": "2026-05-31T00:00:00Z",
                  "astro": {"sunrise": "2026-05-30T20:52:00Z", "sunset": "2026-05-31T10:55:00Z"},
                  "temperatureMax": {"value": 32.0, "unit": "°C"},
                  "temperatureMin": {"value": 21.0, "unit": "°C"},
                  "uvIndexMax": 7,
                  "daytime": {
                    "condition": {"text": "小雨", "code": "305"},
                    "wind": {"speed": {"value": 6, "unit": "m/s"}},
                    "precipitation": {"amount": {"value": 1.2, "unit": "mm"}, "probability": 0.64, "type": "rain"}
                  }
                }
              ]
            }
        """.trimIndent()

        val airJson = """
            {
              "indexes": [{"code": "us-epa", "aqi": 48}, {"code": "eu-eea", "aqi": 20}],
              "pollutants": [{"code": "pm2p5", "concentration": {"value": 11.4, "unit": "μg/m3"}}, {"code": "pm10", "concentration": {"value": 21.0, "unit": "μg/m3"}}]
            }
        """.trimIndent()

        val alertJson = """
            {
              "alerts": [{"id": "a1", "headline": "雷电黄色预警", "severity": "moderate"}]
            }
        """.trimIndent()

        val result = QWeatherMapper.mapToResult(
            city = shanghai,
            current = json.decodeFromString<QWeatherCurrentDto>(currentJson),
            hourly = json.decodeFromString<QWeatherHourlyDto>(hourlyJson),
            daily = json.decodeFromString<QWeatherDailyDto>(dailyJson),
            air = json.decodeFromString<QWeatherAirCurrentDto>(airJson),
            alerts = json.decodeFromString<QWeatherAlertDto>(alertJson),
            nowEpochSeconds = 1_780_200_000L
        )

        assertEquals(WeatherProviderId.QWEATHER, result.provenance.providerId)
        assertEquals(31.7, result.bundle.currentTempC, 0.01)
        assertEquals(69, result.bundle.currentHumidity)
        assertEquals(18.0, result.bundle.currentWindKmh!!, 0.01) // 5.0 m/s * 3.6
        assertEquals(1, result.bundle.currentWeatherCode)       // 102 -> WMO 1
        assertEquals(95, result.bundle.hourlySlots.first().weatherCode) // 302 -> WMO 95
        assertEquals(48, result.bundle.airQuality?.usAqi)
        assertEquals(1, result.alerts.size)
        assertEquals("雷电黄色预警", result.alerts.first().headline)
        assertNull(QWeatherMapper.mapQWeatherCodeToWmo("9999"))
        val partial = runCatching {
            QWeatherMapper.mapToResult(
                city = shanghai,
                current = json.decodeFromString<QWeatherCurrentDto>(currentJson),
                hourly = json.decodeFromString<QWeatherHourlyDto>(hourlyJson.replace("\"dewPoint\": {\"value\": 24.0, \"unit\": \"°C\"},", "")),
                daily = json.decodeFromString<QWeatherDailyDto>(dailyJson)
            )
        }
        assertTrue("Incomplete weather must not become a fake measurement", partial.isFailure)
        assertNull(QWeatherMapper.convertSpeedToKmh(null))
    }

    @Test
    fun providerCacheKeysAreStrictlyIsolated() {
        val openMeteoKey = "${WeatherProviderId.OPEN_METEO.wireKey}_shanghai"
        val qweatherKey = "${WeatherProviderId.QWEATHER.wireKey}_shanghai"
        assertNotEquals(openMeteoKey, qweatherKey)
    }

    @Test
    fun weatherRenderStateComputesExtinctionLunarPhaseAndThunderGate() {
        val slot = HourlyWeatherSlot(
            epochSeconds = 1_780_200_000L,
            localHour = 22,
            dayOffset = 0,
            displayTime = "22:00",
            tempC = 22.0,
            apparentTempC = 22.0,
            humidityPercent = 88,
            precipProbPercent = 80,
            precipMm = 8.5,
            weatherCode = 95,
            isDay = false,
            windSpeedKmh = 36.0,
            windDirDeg = 90,
            uvIndex = 0.0,
            visibilityMeters = 900.0,
            cloudCoverPercent = 92
        )
        val sky = AtmosphericOpticsEngine.evaluateSky(
            lat = shanghai.latitude,
            lon = shanghai.longitude,
            epochSeconds = slot.epochSeconds,
            glyphType = WeatherGlyphType.THUNDERSTORM,
            overrideSolarElevDeg = -20.0
        )
        val gatedOff = WeatherRenderState.resolve(shanghai, slot, WeatherGlyphType.THUNDERSTORM, sky, allowThunderFlash = false)
        val gatedOn = WeatherRenderState.resolve(shanghai, slot, WeatherGlyphType.THUNDERSTORM, sky, allowThunderFlash = true)

        assertEquals(0f, gatedOff.thunderstormIntensity, 0.001f)
        assertEquals(1f, gatedOn.thunderstormIntensity, 0.001f)
        assertEquals(WeatherPrecipitationKind.HEAVY_RAIN, gatedOn.precipitationKind)
        assertTrue("Low visibility (<1km) must raise Beer-Lambert extinction", gatedOn.hazeExtinction > 0.7f)
        assertTrue("Lunar phase must be normalized in [0, 1)", gatedOn.lunarPhase in 0f..1f)
    }

    @Test
    fun androidWindowLayoutHysteresisPreventsBreakpointFlapping() {
        val coldCompact = VernierWindowLayout.resolve(590f, 820f, previousTier = null)
        assertEquals(VernierAndroidLayoutTier.COMPACT, coldCompact.tier)

        // Crossing 600dp slightly to 610dp stays COMPACT until >= 620dp
        val insideBand = VernierWindowLayout.resolve(610f, 820f, previousTier = coldCompact.tier)
        assertEquals(VernierAndroidLayoutTier.COMPACT, insideBand.tier)

        // Crossing 625dp promotes to MEDIUM
        val promoted = VernierWindowLayout.resolve(625f, 820f, previousTier = insideBand.tier)
        assertEquals(VernierAndroidLayoutTier.MEDIUM, promoted.tier)

        // Dipping back to 595dp stays MEDIUM until < 580dp
        val staysMedium = VernierWindowLayout.resolve(595f, 820f, previousTier = promoted.tier)
        assertEquals(VernierAndroidLayoutTier.MEDIUM, staysMedium.tier)

        // Ultra-wide tablet enables split cockpit with bounded dial
        val ultra = VernierWindowLayout.resolve(1280f, 800f, previousTier = staysMedium.tier)
        assertEquals(VernierAndroidLayoutTier.ULTRA, ultra.tier)
        assertTrue(ultra.usesSplitColumns)
        assertTrue(ultra.dialMaxDiameterDp.value in 172f..360f)
    }


    @get:Rule
    val tempFolder: TemporaryFolder = TemporaryFolder()

    private fun sampleBundle(
        cityId: String = "shanghai",
        slotsEmpty: Boolean = false,
        fetchedAt: Long = 1_780_200_000L
    ): WeatherBundle {
        val slot = HourlyWeatherSlot(
            epochSeconds = 1_780_200_000L, localHour = 22, dayOffset = 0, displayTime = "22:00",
            tempC = 22.0, apparentTempC = 23.0, humidityPercent = 80, precipProbPercent = 40,
            precipMm = 0.2, weatherCode = 1, isDay = false, windSpeedKmh = 10.0, windDirDeg = 90,
            uvIndex = 0.0
        )
        return WeatherBundle(
            city = shanghai.copy(id = cityId),
            timezoneId = "Asia/Shanghai",
            fetchedAtEpochSeconds = fetchedAt,
            currentEpochSeconds = 1_780_200_000L,
            currentTempC = 22.0, currentApparentC = 23.0, currentHumidity = 80,
            currentPrecipMm = 0.2, currentWeatherCode = 1, currentIsDay = false,
            currentWindKmh = 10.0, currentWindDirDeg = 90,
            todayHighC = 27.0, todayLowC = 17.0, nowSlotIndex = 0,
            hourlySlots = if (slotsEmpty) emptyList() else listOf(slot),
            dailySummaries = listOf(
                DailyWeatherSummary(
                    dateEpochSeconds = 1_780_200_000L, dateLabel = "TI",
                    weatherCode = 1, tempMaxC = 27.0, tempMinC = 17.0,
                    precipProbMax = 60, uvIndexMax = 5.0,
                    sunriseEpoch = 1_780_190_000L, sunsetEpoch = 1_780_240_000L
                )
            )
        )
    }

    @Test
    fun airQualityMissingFieldNeverBecomesZeroAqi() {
        val full = "{" +
            "\"us_aqi\": 167, \"european_aqi\": 89, \"pm2_5\": 12.3, \"pm10\": 45.6, \"time\": 1780200000}"
        val parsed = json.decodeFromString<AirQualityResponseDto>("{\"current\": " + full + "}").current!!
        val snap = parsed.toSnapshotOrNull()
        assertTrue("Fully populated AQ must map", snap != null)
        assertEquals(167, snap!!.usAqi)
        assertEquals(89, snap.europeanAqi)
        assertEquals(12.3, snap.pm25, 0.001)
        // Missing european_aqi must yield null, never a fabricated 0.
        val missingEu = json.decodeFromString<AirQualityResponseDto>(
            "{\"current\": {\"us_aqi\": 167, \"pm2_5\": 12.3, \"pm10\": 45.6, \"time\": 1780200000}}"
        ).current!!
        assertNull("Missing european_aqi must not fabricate 0", missingEu.toSnapshotOrNull())
        val missingPm = json.decodeFromString<AirQualityResponseDto>(
            "{\"current\": {\"us_aqi\": 167, \"european_aqi\": 89, \"pm2_5\": 12.3, \"time\": 1780200000}}"
        ).current!!
        assertNull("Missing pm10 must not fabricate 0.0", missingPm.toSnapshotOrNull())
        val missingUs = json.decodeFromString<AirQualityResponseDto>(
            "{\"current\": {\"european_aqi\": 89, \"pm2_5\": 12.3, \"pm10\": 45.6, \"time\": 1780200000}}"
        ).current!!
        assertNull("Missing us_aqi must be null", missingUs.toSnapshotOrNull())
    }

    @Test
    fun loadCachedOnlyDiscardsEmptySlotsBundles() {
        assertFalse("Empty hourly payload is not renderable", isBundleRenderable(sampleBundle(slotsEmpty = true)))
        assertFalse("Un-stamped bundle is not renderable", isBundleRenderable(sampleBundle(fetchedAt = 0L)))
        assertFalse("Null is not renderable", isBundleRenderable(null))
        assertTrue("Stamped non-empty bundle is renderable", isBundleRenderable(sampleBundle()))
        // Round-trip through the file cache: an empty-slots snapshot read back
        // must still be rejected by the renderable gate.
        val store = WeatherCacheFileStore(File(tempFolder.root, "cache"))
        assertTrue(store.saveBundle(sampleBundle(slotsEmpty = true)))
        val readBack = store.loadBundle("shanghai", WeatherProviderId.OPEN_METEO)
        assertTrue(readBack != null && readBack.hourlySlots.isEmpty())
        assertFalse(isBundleRenderable(readBack))
    }

    @Test
    fun previousAqiFallbackAgeGateIsThirtyMinutes() {
        val base = 1_780_200_000L
        val snap = AirQualitySnapshot(usAqi = 50, europeanAqi = 30, pm25 = 10.0, pm10 = 20.0, updatedEpochSeconds = base)
        assertTrue("Exactly 30 min is still fresh", snap.isFreshAt(base + 30 * 60))
        assertTrue("29 min is fresh", snap.isFreshAt(base + 29 * 60))
        assertFalse("31 min is stale and must not be reused", snap.isFreshAt(base + 31 * 60))
        assertFalse(
            "Zero epoch is never fresh",
            AirQualitySnapshot(usAqi = 5, pm25 = 1.0, pm10 = 2.0, updatedEpochSeconds = 0L).isFreshAt(base)
        )
        assertFalse("Future-dated snapshot is not fresh", snap.isFreshAt(base - 1))
    }

    @Test
    fun cacheKeyHasNoTrailingSpaceAndRoundTrips() {
        val dir = File(tempFolder.root, "cache2")
        val store = WeatherCacheFileStore(dir)
        val key = store.cacheKey(WeatherProviderId.OPEN_METEO, "shanghai")
        assertFalse("Key must not end with a space", key.endsWith(" "))
        assertEquals("open_meteo_shanghai", key)
        assertTrue(store.saveBundle(sampleBundle()))
        val loaded = store.loadBundle("shanghai", WeatherProviderId.OPEN_METEO)
        assertTrue(loaded != null && isBundleRenderable(loaded))
        assertTrue(dir.listFiles { f -> f.name.endsWith(".tmp") }?.isEmpty() == true)
    }

    @Test
    fun corruptScopedCacheFallsBackToLegacyFile() {
        val dir = File(tempFolder.root, "cache3")
        val store = WeatherCacheFileStore(dir)
        val json = kotlinx.serialization.json.Json { ignoreUnknownKeys = true; encodeDefaults = true }
        val legacy = File(dir, "shanghai.json")
        legacy.writeText(json.encodeToString(sampleBundle()))
        File(dir, "open_meteo_shanghai.json").writeText("not-json{{{")
        val loaded = store.loadBundle("shanghai", WeatherProviderId.OPEN_METEO)
        assertTrue("Corrupt scoped file must fall back to legacy", loaded != null && isBundleRenderable(loaded))
    }

    @Test
    fun legacySpacedFileMigratesToFixedKey() {
        val dir = File(tempFolder.root, "cache4")
        val store = WeatherCacheFileStore(dir)
        val json = kotlinx.serialization.json.Json { ignoreUnknownKeys = true; encodeDefaults = true }
        val spaced = File(dir, "open_meteo_shanghai .json")
        spaced.writeText(json.encodeToString(sampleBundle()))
        val loaded = store.loadBundle("shanghai", WeatherProviderId.OPEN_METEO)
        assertTrue(loaded != null && isBundleRenderable(loaded))
        assertTrue("Spaced file must migrate to the fixed key", File(dir, "open_meteo_shanghai.json").exists())
    }

    @Test
    fun brightDaySkyKeepsFiniteStopsAndHasReadableContentScrim() {
        val sky = AtmosphericOpticsEngine.evaluateSky(
            lat = 31.2222,
            lon = 121.4581,
            epochSeconds = 1_780_200_000L,
            glyphType = WeatherGlyphType.PARTLY_CLOUDY_DAY,
            overrideSolarElevDeg = 60.0
        )

        assertEquals(5, sky.stops.size)
        sky.stops.forEach { stop ->
            assertEquals("Sky stop must be opaque ARGB", 0xFFL, ((stop ushr 24) and 0xFF).toLong())
            val lum = AtmosphericOpticsEngine.relativeLuminanceArgb(stop)
            assertTrue(lum.isFinite() && lum >= 0.0 && lum <= 1.0)
        }
        assertTrue("Day sky should be bright but not overexposed", sky.bottomLuminance > 0.30f && sky.bottomLuminance <= 0.62f)
        assertTrue("The engine must expose a non-zero content scrim on bright skies", sky.contentScrimAlphaBottom >= 0.30f)
        assertTrue("Bright-sky content contrast must meet the 4.5:1 body-text target", sky.contentContrastRatio >= 4.5f)
    }

    @Test
    fun clearDaySkyKeepsReadableContentContrast() {
        val sky = AtmosphericOpticsEngine.evaluateSky(
            lat = 31.2222,
            lon = 121.4581,
            epochSeconds = 1_780_200_000L,
            glyphType = WeatherGlyphType.CLEAR_DAY,
            overrideSolarElevDeg = 60.0
        )

        sky.stops.forEach { stop ->
            assertEquals("Sky stop must be opaque ARGB", 0xFFL, ((stop ushr 24) and 0xFF).toLong())
            val lum = AtmosphericOpticsEngine.relativeLuminanceArgb(stop)
            assertTrue(lum.isFinite() && lum >= 0.0 && lum <= 1.0)
        }
        assertTrue("Clear-day sky should stay below near-white", sky.bottomLuminance <= 0.62f)
        assertTrue("Clear-day content contrast must meet the 4.5:1 body-text target", sky.contentContrastRatio >= 4.5f)
    }

    @Test
    fun nightSkyDoesNotTriggerSunnyScrimOrDarkInk() {
        val sky = AtmosphericOpticsEngine.evaluateSky(
            lat = 31.2222,
            lon = 121.4581,
            epochSeconds = 1_780_200_000L,
            glyphType = WeatherGlyphType.CLEAR_NIGHT,
            overrideSolarElevDeg = -20.0
        )

        sky.stops.forEach { stop ->
            assertEquals("Sky stop must be opaque ARGB", 0xFFL, ((stop ushr 24) and 0xFF).toLong())
            val lum = AtmosphericOpticsEngine.relativeLuminanceArgb(stop)
            assertTrue(lum.isFinite() && lum >= 0.0)
        }
        assertEquals(0f, sky.contentScrimAlphaTop, 0f)
        assertEquals(0f, sky.contentScrimAlphaMid, 0f)
        assertEquals(0f, sky.contentScrimAlphaBottom, 0f)
        assertTrue(sky.contentUsesLightInk)
        assertTrue(sky.contentContrastRatio >= 4.0f)
    }

    @Test
    fun layoutDialStaysInsideEveryGridCellDuringResize() {
        var previous: VernierAndroidLayoutTier? = null
        for (width in (1366 downTo 200 step 2) + (200..1366 step 2)) {
            for (height in listOf(320f, 600f, 850f, 1100f)) {
                val layout = VernierWindowLayout.resolve(width.toFloat(), height, previous)
                previous = layout.tier
                val available = width - 2 * layout.horizontalPaddingDp.value
                val cellWidth = if (layout.usesSplitColumns) (available - 24f) / 2f else available
                assertTrue(layout.dialMaxDiameterDp.value > 0f)
                assertTrue(layout.dialMaxDiameterDp.value <= cellWidth)
            }
        }
    }

    @Test
    fun hdrCapabilityResolverFallsBackToSdrOnGuards() {
        assertEquals(1.0f, HdrCapabilityResolver.resolveHdrHeadroom(35, true, 2.5f, isPowerSave = true, thermalStatus = 0), 0.0001f)
        assertEquals(1.0f, HdrCapabilityResolver.resolveHdrHeadroom(35, false, 2.5f, isPowerSave = false, thermalStatus = 0), 0.0001f)
        assertEquals(1.0f, HdrCapabilityResolver.resolveHdrHeadroom(33, true, 2.5f, isPowerSave = false, thermalStatus = 0), 0.0001f)
        assertEquals(1.0f, HdrCapabilityResolver.resolveHdrHeadroom(34, true, 1.14f, isPowerSave = false, thermalStatus = 0), 0.0001f)
        assertEquals(1.0f, HdrCapabilityResolver.resolveHdrHeadroom(34, true, Float.NaN, isPowerSave = false, thermalStatus = 0), 0.0001f)
        assertEquals(1.0f, HdrCapabilityResolver.resolveHdrHeadroom(34, true, Float.POSITIVE_INFINITY, isPowerSave = false, thermalStatus = 0), 0.0001f)
        assertEquals(1.0f, HdrCapabilityResolver.resolveHdrHeadroom(35, true, 2.5f, isPowerSave = false, thermalStatus = 4), 0.0001f)
        assertEquals(1.0f, HdrCapabilityResolver.resolveHdrHeadroom(35, true, 2.5f, isPowerSave = false, thermalStatus = 5), 0.0001f)
    }

    @Test
    fun hdrCapabilityResolverCapsByThermalAndUiSafetyLimit() {
        assertEquals(2.4f, HdrCapabilityResolver.resolveHdrHeadroom(34, true, 4.0f, isPowerSave = false, thermalStatus = 0), 0.0001f)
        assertEquals(1.85f, HdrCapabilityResolver.resolveHdrHeadroom(34, true, 1.85f, isPowerSave = false, thermalStatus = 1), 0.0001f)
        assertEquals(1.5f, HdrCapabilityResolver.resolveHdrHeadroom(35, true, 2.4f, isPowerSave = false, thermalStatus = 3), 0.0001f)
        assertEquals(1.3f, HdrCapabilityResolver.resolveHdrHeadroom(35, true, 1.3f, isPowerSave = false, thermalStatus = 3), 0.0001f)
    }

    @Test
    fun stormFlashTimelineIsNonPeriodicBoundedAndMultiStroke() {
        val seedA = 0.27
        val seedB = 0.73
        assertNotEquals(
            StormFlashTimeline.strikeTimeSec(0L, seedA),
            StormFlashTimeline.strikeTimeSec(0L, seedB),
            0.0001
        )

        val gaps = mutableListOf<Double>()
        for (k in 0L until 30L) {
            val t0 = StormFlashTimeline.strikeTimeSec(k, seedA)
            val t1 = StormFlashTimeline.strikeTimeSec(k + 1L, seedA)
            val gap = t1 - t0
            assertTrue("Inter-strike gap $gap must be in [4.8, 13.5]", gap in 4.8..13.5)
            gaps.add((gap * 100.0).toInt() / 100.0)
        }
        assertTrue("Intervals must be non-periodic across strikes", gaps.toSet().size > 5)

        // Multi-stroke behavior around strike 0
        val onset = StormFlashTimeline.strikeTimeSec(0L, seedA)
        val primary = StormFlashTimeline.sample(onset + 0.025, seedA)
        assertTrue("Primary stroke must light clouds", primary.cloudGlow > 0.5f)
        assertTrue("Primary stroke must reveal lightning fork", primary.forkAlpha > 0.4f)
        assertTrue(primary.forkSeed in 0f..1f)

        // Quiet period strictly between strike 0 and strike 1
        val quiet = StormFlashTimeline.sample(onset + 2.0, seedA)
        assertEquals(0f, quiet.cloudGlow, 0.0001f)
        assertEquals(0f, quiet.forkAlpha, 0.0001f)

        // Guard against negative or non-finite elapsed time
        val neg = StormFlashTimeline.sample(-1.0, seedA)
        val nan = StormFlashTimeline.sample(Double.NaN, seedA)
        assertEquals(0f, neg.cloudGlow, 0f)
        assertEquals(0f, nan.cloudGlow, 0f)
        assertEquals(0f, nan.forkAlpha, 0f)
    }

    @Test
    fun atmosphereFrameBudgetAdaptsToDemandThermalAndFreezeGuards() {
        assertEquals(AtmosphereDemand.STORM, AtmosphereScheduler.resolveDemand(WeatherGlyphType.THUNDERSTORM, motionEnabled = true, isPaused = false))
        assertEquals(AtmosphereDemand.ACTIVE_PRECIP, AtmosphereScheduler.resolveDemand(WeatherGlyphType.HEAVY_RAIN, motionEnabled = true, isPaused = false))
        assertEquals(AtmosphereDemand.ACTIVE_PRECIP, AtmosphereScheduler.resolveDemand(WeatherGlyphType.SNOW, motionEnabled = true, isPaused = false))
        assertEquals(AtmosphereDemand.CALM, AtmosphereScheduler.resolveDemand(WeatherGlyphType.CLEAR_DAY, motionEnabled = true, isPaused = false))
        assertEquals(AtmosphereDemand.FROZEN, AtmosphereScheduler.resolveDemand(WeatherGlyphType.THUNDERSTORM, motionEnabled = false, isPaused = false))
        assertEquals(AtmosphereDemand.FROZEN, AtmosphereScheduler.resolveDemand(WeatherGlyphType.HEAVY_RAIN, motionEnabled = true, isPaused = true))

        val stormNominal = AtmosphereScheduler.computeFrameBudget(AtmosphereDemand.STORM, thermalStatus = 0, isPowerSaveMode = false, isPaused = false)
        assertFalse(stormNominal.isFrozen)
        assertEquals(16_666_666L, stormNominal.minIntervalNanos)

        val precipLightThermal = AtmosphereScheduler.computeFrameBudget(AtmosphereDemand.ACTIVE_PRECIP, thermalStatus = 1, isPowerSaveMode = false, isPaused = false)
        assertFalse(precipLightThermal.isFrozen)
        assertEquals(16_666_666L, precipLightThermal.minIntervalNanos)

        val calmNominal = AtmosphereScheduler.computeFrameBudget(AtmosphereDemand.CALM, thermalStatus = 0, isPowerSaveMode = false, isPaused = false)
        assertFalse(calmNominal.isFrozen)
        assertEquals(32_000_000L, calmNominal.minIntervalNanos)

        val stormModerateThermal = AtmosphereScheduler.computeFrameBudget(AtmosphereDemand.STORM, thermalStatus = 2, isPowerSaveMode = false, isPaused = false)
        assertFalse(stormModerateThermal.isFrozen)
        assertEquals(32_000_000L, stormModerateThermal.minIntervalNanos)

        val stormSevereThermal = AtmosphereScheduler.computeFrameBudget(AtmosphereDemand.STORM, thermalStatus = 3, isPowerSaveMode = false, isPaused = false)
        assertFalse(stormSevereThermal.isFrozen)
        assertEquals(50_000_000L, stormSevereThermal.minIntervalNanos)

        val powerSaveFrozen = AtmosphereScheduler.computeFrameBudget(AtmosphereDemand.STORM, thermalStatus = 0, isPowerSaveMode = true, isPaused = false)
        assertTrue(powerSaveFrozen.isFrozen)

        val pausedFrozen = AtmosphereScheduler.computeFrameBudget(AtmosphereDemand.ACTIVE_PRECIP, thermalStatus = 0, isPowerSaveMode = false, isPaused = true)
        assertTrue(pausedFrozen.isFrozen)
    }
}
