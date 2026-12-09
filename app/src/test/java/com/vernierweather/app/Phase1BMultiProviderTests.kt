package com.vernierweather.app

import com.vernierweather.app.data.local.QWeatherHostValidator
import com.vernierweather.app.data.local.QWeatherStoredCredentials
import com.vernierweather.app.data.local.WeatherCacheFileStore
import com.vernierweather.app.data.provider.CompositeWeatherProvider
import com.vernierweather.app.data.provider.MockWeatherProvider
import com.vernierweather.app.data.provider.ProviderCircuitBreaker
import com.vernierweather.app.data.provider.QWeatherGeoLookupResponseDto
import com.vernierweather.app.data.provider.QWeatherJwtSigner
import com.vernierweather.app.data.provider.QWeatherMapper
import com.vernierweather.app.data.provider.QWeatherProvider
import com.vernierweather.app.data.provider.QWeatherV7AirNowResponseDto
import com.vernierweather.app.data.provider.QWeatherV7DailyResponseDto
import com.vernierweather.app.data.provider.QWeatherV7HourlyResponseDto
import com.vernierweather.app.data.provider.QWeatherV7IndicesResponseDto
import com.vernierweather.app.data.provider.QWeatherV7MinutelyResponseDto
import com.vernierweather.app.data.provider.QWeatherV7NowResponseDto
import com.vernierweather.app.data.provider.QWeatherV7WarningResponseDto
import com.vernierweather.app.data.provider.WeatherDataProvenance
import com.vernierweather.app.data.provider.WeatherProviderId
import com.vernierweather.app.data.provider.WeatherProviderResult
import com.vernierweather.app.data.provider.WeatherRequestCoordinator
import com.vernierweather.app.domain.model.CityRecord
import com.vernierweather.app.domain.model.DailyWeatherSummary
import com.vernierweather.app.domain.model.HourlyWeatherSlot
import com.vernierweather.app.domain.model.QWeatherAuthMode
import com.vernierweather.app.domain.model.WeatherBundle
import com.vernierweather.app.domain.model.WeatherDataSourceMode
import com.vernierweather.app.domain.model.WeatherRefreshPolicy
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import okhttp3.OkHttpClient
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.security.KeyPairGenerator
import java.security.Signature
import java.time.ZonedDateTime
import java.time.ZoneId
import java.util.Base64
import java.util.concurrent.atomic.AtomicInteger

class Phase1BMultiProviderTests {

    private val json = Json { ignoreUnknownKeys = true }

    @get:Rule
    val tempFolder: TemporaryFolder = TemporaryFolder()

    private val shanghai = CityRecord(
        id = "shanghai",
        name = "上海",
        admin1 = "上海市",
        country = "中国",
        latitude = 31.2222,
        longitude = 121.4581,
        timezone = "Asia/Shanghai"
    )

    private fun sampleBundle(
        cityId: String = "shanghai",
        fetchedAt: Long = 1_780_200_000L,
        timezoneId: String = "Asia/Shanghai",
        tempC: Double = 22.0
    ): WeatherBundle {
        val slot = HourlyWeatherSlot(
            epochSeconds = fetchedAt,
            localHour = 12,
            dayOffset = 0,
            displayTime = "12:00",
            tempC = tempC,
            apparentTempC = tempC,
            humidityPercent = 65,
            precipProbPercent = 10,
            precipMm = 0.0,
            weatherCode = 1,
            isDay = true,
            windSpeedKmh = 10.0,
            windDirDeg = 90,
            uvIndex = 3.0
        )
        return WeatherBundle(
            city = shanghai.copy(id = cityId, timezone = timezoneId),
            timezoneId = timezoneId,
            fetchedAtEpochSeconds = fetchedAt,
            currentEpochSeconds = fetchedAt,
            currentTempC = tempC,
            currentApparentC = tempC,
            currentHumidity = 65,
            currentPrecipMm = 0.0,
            currentWeatherCode = 1,
            currentIsDay = true,
            currentWindKmh = 10.0,
            currentWindDirDeg = 90,
            todayHighC = tempC + 4.0,
            todayLowC = tempC - 4.0,
            nowSlotIndex = 0,
            hourlySlots = listOf(slot),
            dailySummaries = listOf(
                DailyWeatherSummary(
                    dateEpochSeconds = fetchedAt,
                    dateLabel = "今日",
                    weatherCode = 1,
                    tempMaxC = tempC + 4.0,
                    tempMinC = tempC - 4.0,
                    precipProbMax = 20,
                    uvIndexMax = 6.0,
                    sunriseEpoch = fetchedAt - 20_000L,
                    sunsetEpoch = fetchedAt + 20_000L
                )
            )
        )
    }

    @Test
    fun hostValidatorNormalizesHttpsAndRejectsUnsafeInputs() {
        assertEquals("abc123.qweatherapi.com", QWeatherHostValidator.validateAndNormalize("  https://ABC123.QWeatherAPI.com/ \n").getOrThrow())
        assertEquals("dev.api.qweatherapi.com", QWeatherHostValidator.validateAndNormalize("dev.api.qweatherapi.com").getOrThrow())

        val invalidInputs = listOf(
            "",
            "   ",
            "http://abc.qweatherapi.com",
            "abc.qweatherapi.com/v7/weather/now",
            "abc.qweatherapi.com:443",
            "abc.qweatherapi.com?key=123",
            "abc.qweatherapi.com#frag",
            "user@abc.qweatherapi.com",
            "abc def.qweatherapi.com",
            "127.0.0.1",
            "localhost",
            "sub.localhost",
            "qweatherapi.com",
            ".qweatherapi.com",
            "evil.example.com",
            "qweatherapi.com.evil.com"
        )
        for (bad in invalidInputs) {
            assertTrue("Expected failure for '$bad'", QWeatherHostValidator.validateAndNormalize(bad).isFailure)
        }
    }

    @Test
    fun storedCredentialsToStringRedactsAllSecrets() {
        val creds = QWeatherStoredCredentials(
            apiKey = "secret-api-key-value",
            jwtKeyId = "kid-123",
            jwtProjectId = "proj-456",
            jwtPrivateKeyPem = "sensitive-pem-material"
        )
        val printed = creds.toString()
        assertEquals("QWeatherStoredCredentials(<redacted>)", printed)
        assertFalse(printed.contains("secret-api-key-value"))
        assertFalse(printed.contains("kid-123"))
        assertFalse(printed.contains("proj-456"))
        assertFalse(printed.contains("sensitive-pem-material"))
    }

    @Test
    fun ed25519MatchesRfc8032TestVectors() {
        // RFC 8032 Section 7.1 TV1 (empty message)
        val seed1 = hexToBytes("9d61b19deffd5a60ba844af492ec2cc44449c5697b326919703bac031cae7f60")
        val expectedPub1 = "d75a980182b10ab7d54bfed3c964073a0ee172f3daa62325af021a68f707511a"
        val expectedSig1 = "e5564300c360ac729086e2cc806e828a84877f1eb8e5d974d873e06522490155" +
            "5fb8821590a33bacc61e39701cf9b46bd25bf5f0595bbe24655141438e7a100b"
        assertEquals(expectedPub1, bytesToHex(QWeatherJwtSigner.derivePublicKey(seed1)))
        assertEquals(expectedSig1, bytesToHex(QWeatherJwtSigner.signEd25519(seed1, ByteArray(0))))

        // RFC 8032 Section 7.1 TV2 (1-byte message 0x72)
        val seed2 = hexToBytes("4ccd089b28ff96da9db6c346ec114e0f5b8a319f35aba624da8cf6ed4fb8a6fb")
        val expectedPub2 = "3d4017c3e843895a92b70aa74d1b7ebc9c982ccf2ec4968cc0cd55f12af4660c"
        val expectedSig2 = "92a009a9f0d4cab8720e820b5f642540a2b27b5416503f8fb3762223ebdb69da" +
            "085ac1e43e15996e458f3613d0f11d8c387b2eaeb4302aeeb00d291612bb0c00"
        assertEquals(expectedPub2, bytesToHex(QWeatherJwtSigner.derivePublicKey(seed2)))
        assertEquals(expectedSig2, bytesToHex(QWeatherJwtSigner.signEd25519(seed2, byteArrayOf(0x72))))
    }

    @Test
    fun jwtSignerProducesVerifiableEdDsaJwtAndCachesUntilExpiryMargin() {
        val kp = KeyPairGenerator.getInstance("Ed25519").generateKeyPair()
        val pkcs8Base64 = Base64.getEncoder().encodeToString(kp.private.encoded)
        val pem = buildString {
            appendLine("-----BEGIN " + "PRIVATE KEY-----")
            appendLine(pkcs8Base64)
            appendLine("-----END " + "PRIVATE KEY-----")
        }

        var fakeNow = 1_780_200_000L
        val signer = QWeatherJwtSigner(
            nowEpochSecondsProvider = { fakeNow },
            tokenTtlSeconds = 900L,
            clockSkewSeconds = 30L
        )

        val jwt1 = signer.signJwt("KEYID123", "PROJ456", pem)
        val parts = jwt1.split('.')
        assertEquals(3, parts.size)
        assertFalse(jwt1.contains("="))

        val headerText = Base64.getUrlDecoder().decode(parts[0]).decodeToString()
        val payloadText = Base64.getUrlDecoder().decode(parts[1]).decodeToString()
        assertEquals("{\"alg\":\"EdDSA\",\"kid\":\"KEYID123\"}", headerText)
        assertEquals("{\"sub\":\"PROJ456\",\"iat\":1780199970,\"exp\":1780200900}", payloadText)

        // Verify signature using JDK Ed25519 verifier
        val verifier = Signature.getInstance("Ed25519")
        verifier.initVerify(kp.public)
        verifier.update("${parts[0]}.${parts[1]}".encodeToByteArray())
        assertTrue(verifier.verify(Base64.getUrlDecoder().decode(parts[2])))

        // Cached while fakeNow < exp - 60 (1780200840)
        fakeNow = 1_780_200_839L
        assertEquals(jwt1, signer.signJwt("KEYID123", "PROJ456", pem))

        // Refreshed once fakeNow >= exp - 60
        fakeNow = 1_780_200_840L
        val jwt2 = signer.signJwt("KEYID123", "PROJ456", pem)
        assertNotEquals(jwt1, jwt2)
    }

    @Test
    fun qweatherV7FixturesMapAccuratelyAndRejectIncompletePayloads() {
        val nowJson = """
            {
              "code": "200",
              "updateTime": "2026-05-31T11:15+08:00",
              "fxLink": "https://www.qweather.com/weather/shanghai-101020100.html",
              "refer": {
                "sources": ["QWeather", "CMA"],
                "license": ["QWeather Data License"]
              },
              "now": {
                "obsTime": "2026-05-31T11:10+08:00",
                "temp": "29",
                "feelsLike": "31",
                "icon": "101",
                "text": "多云",
                "wind360": "135",
                "windSpeed": "18",
                "humidity": "68",
                "precip": "0.0",
                "pressure": "1008",
                "vis": "16",
                "cloud": "45",
                "dew": "22"
              }
            }
        """.trimIndent()
        val hourlyJson = """
            {
              "code": "200",
              "hourly": [
                {
                  "fxTime": "2026-05-31T12:00+08:00",
                  "temp": "30",
                  "icon": "305",
                  "wind360": "140",
                  "windSpeed": "20",
                  "humidity": "75",
                  "pop": "80",
                  "precip": "1.5",
                  "pressure": "1007",
                  "cloud": "85",
                  "dew": "24"
                }
              ]
            }
        """.trimIndent()
        val dailyJson = """
            {
              "code": "200",
              "daily": [
                {
                  "fxDate": "2026-05-31",
                  "sunrise": "04:52",
                  "sunset": "18:55",
                  "moonrise": "15:10",
                  "moonset": "02:30",
                  "moonPhase": "盈凸月",
                  "tempMax": "31",
                  "tempMin": "21",
                  "iconDay": "305",
                  "windSpeedDay": "22",
                  "precip": "3.2",
                  "vis": "14",
                  "uvIndex": "7"
                }
              ]
            }
        """.trimIndent()
        val airV7Json = """
            {
              "code": "200",
              "now": {
                "pubTime": "2026-05-31T11:00+08:00",
                "aqi": "42",
                "category": "优",
                "primary": "NA",
                "pm10": "28",
                "pm2p5": "14",
                "no2": "16",
                "so2": "5",
                "co": "0.5",
                "o3": "92"
              }
            }
        """.trimIndent()
        val warningV7Json = """
            {
              "code": "200",
              "warning": [
                {
                  "id": "w1",
                  "sender": "上海中心气象台",
                  "pubTime": "2026-05-31T10:30+08:00",
                  "title": "大风蓝色预警",
                  "severity": "Minor",
                  "typeName": "大风",
                  "text": "预计未来24小时阵风7-8级"
                }
              ]
            }
        """.trimIndent()
        val minutelyJson = """
            {
              "code": "200",
              "summary": "未来两小时有阵雨",
              "minutely": [
                {"fxTime": "2026-05-31T11:20+08:00", "precip": "0.3", "type": "rain"}
              ]
            }
        """.trimIndent()
        val indicesJson = """
            {
              "code": "200",
              "daily": [
                {"date": "2026-05-31", "type": "3", "name": "穿衣指数", "level": "6", "category": "炎热", "text": "建议穿短袖"}
              ]
            }
        """.trimIndent()
        val geoJson = """
            {
              "code": "200",
              "location": [
                {"name": "浦东", "id": "101020600", "lat": "31.24", "lon": "121.56", "adm2": "上海", "adm1": "上海市", "country": "中国", "tz": "Asia/Shanghai"}
              ]
            }
        """.trimIndent()

        val result = QWeatherMapper.mapV7ToResult(
            city = shanghai,
            nowResponse = json.decodeFromString<QWeatherV7NowResponseDto>(nowJson),
            hourlyResponse = json.decodeFromString<QWeatherV7HourlyResponseDto>(hourlyJson),
            dailyResponse = json.decodeFromString<QWeatherV7DailyResponseDto>(dailyJson),
            airV7 = json.decodeFromString<QWeatherV7AirNowResponseDto>(airV7Json),
            alertsV7 = json.decodeFromString<QWeatherV7WarningResponseDto>(warningV7Json),
            minutelyV7 = json.decodeFromString<QWeatherV7MinutelyResponseDto>(minutelyJson),
            indicesV7 = json.decodeFromString<QWeatherV7IndicesResponseDto>(indicesJson),
            nowEpochSeconds = 1_780_200_000L
        )

        assertEquals(WeatherProviderId.QWEATHER, result.provenance.providerId)
        assertEquals(29.0, result.bundle.currentTempC, 0.01)
        assertEquals(2, result.bundle.currentWeatherCode) // 101 -> 2
        assertEquals(61, result.bundle.hourlySlots.first().weatherCode) // 305 -> 61
        assertEquals("rain", result.bundle.hourlySlots.first().precipType)
        assertEquals("盈凸月", result.bundle.dailySummaries.first().moonPhaseName)
        assertNotNull(result.bundle.dailySummaries.first().moonriseEpoch)
        assertNotNull(result.bundle.dailySummaries.first().moonsetEpoch)
        assertEquals(42, result.bundle.airQuality?.usAqi)
        assertEquals("CN-MEE", result.bundle.airQuality?.aqiStandard)
        assertEquals("优", result.bundle.airQuality?.aqiCategory)
        assertEquals("未来两小时有阵雨", result.bundle.minutelySummary)
        assertEquals(1, result.bundle.minutelyPrecipitation.size)
        assertEquals(1, result.bundle.activeAlerts.size)
        assertEquals("大风蓝色预警", result.bundle.activeAlerts.first().headline)
        assertEquals(1, result.bundle.lifestyleIndices.size)
        assertEquals("穿衣指数", result.bundle.lifestyleIndices.first().name)
        assertEquals(null, result.bundle.airQuality?.europeanAqi)
        assertTrue(result.provenance.attributions.contains("QWeather"))
        assertTrue(result.provenance.attributions.contains("QWeather Data License"))
        assertTrue(result.provenance.attributions.contains("https://www.qweather.com/weather/shanghai-101020100.html"))

        val geoCities = QWeatherMapper.mapGeoLookup(json.decodeFromString<QWeatherGeoLookupResponseDto>(geoJson))
        assertEquals(1, geoCities.size)
        assertEquals("浦东", geoCities.first().name)
        assertEquals("上海", geoCities.first().district)

        val incomplete = runCatching {
            QWeatherMapper.mapV7ToResult(
                city = shanghai,
                nowResponse = json.decodeFromString<QWeatherV7NowResponseDto>(nowJson.replace("\"temp\": \"29\",", "")),
                hourlyResponse = json.decodeFromString<QWeatherV7HourlyResponseDto>(hourlyJson),
                dailyResponse = json.decodeFromString<QWeatherV7DailyResponseDto>(dailyJson)
            )
        }
        assertTrue(incomplete.isFailure)
    }

    @Test
    fun compositeProviderFallsBackExplicitlyAndCoordinatorDeduplicatesAndRollsMidnight() = runBlocking {
        val omBundle = sampleBundle(tempC = 25.0)
        val openMeteoMock = MockWeatherProvider(WeatherProviderId.OPEN_METEO) {
            WeatherProviderResult(
                bundle = omBundle,
                provenance = WeatherDataProvenance(
                    providerId = WeatherProviderId.OPEN_METEO,
                    displayName = "Open-Meteo",
                    attributions = listOf("https://open-meteo.com/"),
                    fetchedAtEpochSeconds = omBundle.fetchedAtEpochSeconds
                )
            )
        }
        val unconfiguredQw = QWeatherProvider(OkHttpClient())
        val compositePrimary = CompositeWeatherProvider(
            openMeteo = openMeteoMock,
            qweather = unconfiguredQw,
            mode = WeatherDataSourceMode.QWEATHER_PRIMARY
        )
        val fallbackRes = compositePrimary.fetchWeather(shanghai)
        assertEquals(WeatherProviderId.OPEN_METEO, fallbackRes.provenance.fieldProvenance?.coreForecast)
        assertNotNull(fallbackRes.provenance.fieldProvenance?.fallbackReason)

        // Single-flight dedup check
        var fakeNow = ZonedDateTime.of(2026, 5, 31, 23, 55, 0, 0, ZoneId.of("Asia/Shanghai")).toEpochSecond()
        val coordinator = WeatherRequestCoordinator { fakeNow }
        val callCounter = AtomicInteger(0)
        val deferreds = (1..5).map {
            async {
                coordinator.execute("open_meteo:OPEN_METEO_ONLY:shanghai") {
                    callCounter.incrementAndGet()
                    delay(40)
                    fallbackRes
                }
            }
        }
        val results = deferreds.awaitAll()
        assertEquals(5, results.size)
        assertEquals(1, callCounter.get())

        // Midnight rollover check in city timezone
        val preMidnight = ZonedDateTime.of(2026, 5, 31, 23, 55, 0, 0, ZoneId.of("Asia/Shanghai")).toEpochSecond()
        val postMidnight = ZonedDateTime.of(2026, 6, 1, 0, 1, 0, 0, ZoneId.of("Asia/Shanghai")).toEpochSecond()
        val bundle = sampleBundle(fetchedAt = preMidnight, timezoneId = "Asia/Shanghai")
        assertTrue(coordinator.isCacheValid(bundle, WeatherRefreshPolicy.MINUTES_15, nowEpochSeconds = preMidnight + 120))
        assertFalse(coordinator.isCacheValid(bundle, WeatherRefreshPolicy.MINUTES_15, nowEpochSeconds = postMidnight))
        assertFalse(coordinator.isCacheValid(bundle, WeatherRefreshPolicy.MANUAL_ONLY, nowEpochSeconds = postMidnight))

        // Circuit breaker 401/403 and 429 backoff
        val cb = ProviderCircuitBreaker { fakeNow }
        assertFalse(cb.isOpen())
        cb.recordHttpStatus(429)
        assertTrue(cb.isOpen())
        assertEquals(60L, cb.remainingSeconds())
        cb.recordHttpStatus(429)
        assertEquals(120L, cb.remainingSeconds())
        cb.recordHttpStatus(401)
        assertEquals(900L, cb.remainingSeconds())
        assertEquals(401, cb.lastBlockedStatus())
        cb.recordSuccess()
        assertFalse(cb.isOpen())
    }

    @Test
    fun cacheStoreIsolatesByProviderAndMode() {
        val dir = File(tempFolder.root, "mode_cache")
        val store = WeatherCacheFileStore(dir)
        val bOpen = sampleBundle(tempC = 21.0)
        val bHybrid = sampleBundle(tempC = 22.0)
        val bQw = sampleBundle(tempC = 23.0)

        assertTrue(store.saveBundle(bOpen, WeatherProviderId.OPEN_METEO, WeatherDataSourceMode.OPEN_METEO_ONLY))
        assertTrue(store.saveBundle(bHybrid, WeatherProviderId.OPEN_METEO, WeatherDataSourceMode.HYBRID_SUPPLEMENT))
        assertTrue(store.saveBundle(bQw, WeatherProviderId.QWEATHER, WeatherDataSourceMode.QWEATHER_PRIMARY))

        assertEquals(21.0, store.loadBundle("shanghai", WeatherProviderId.OPEN_METEO, WeatherDataSourceMode.OPEN_METEO_ONLY)!!.currentTempC, 0.01)
        assertEquals(22.0, store.loadBundle("shanghai", WeatherProviderId.OPEN_METEO, WeatherDataSourceMode.HYBRID_SUPPLEMENT)!!.currentTempC, 0.01)
        assertEquals(23.0, store.loadBundle("shanghai", WeatherProviderId.QWEATHER, WeatherDataSourceMode.QWEATHER_PRIMARY)!!.currentTempC, 0.01)
    }

    @Test
    fun hybridModePreservesOpenMeteoCoreAndReportsSupplementFallbackWithoutFabricatingNulls() = runBlocking {
        val baseBundle = sampleBundle(tempC = 24.5)
        val openMeteoMock = MockWeatherProvider(WeatherProviderId.OPEN_METEO) {
            WeatherProviderResult(
                bundle = baseBundle,
                provenance = WeatherDataProvenance(
                    providerId = WeatherProviderId.OPEN_METEO,
                    displayName = "Open-Meteo",
                    attributions = listOf("https://open-meteo.com/"),
                    fetchedAtEpochSeconds = baseBundle.fetchedAtEpochSeconds
                )
            )
        }
        val unconfiguredQw = QWeatherProvider(OkHttpClient())
        val hybrid = CompositeWeatherProvider(
            openMeteo = openMeteoMock,
            qweather = unconfiguredQw,
            mode = WeatherDataSourceMode.HYBRID_SUPPLEMENT
        )
        val res = hybrid.fetchWeather(shanghai)
        assertEquals(WeatherProviderId.OPEN_METEO, res.provenance.fieldProvenance?.coreForecast)
        assertNotNull(res.provenance.fieldProvenance?.fallbackReason)
        assertEquals(24.5, res.bundle.currentTempC, 0.01)
        assertTrue(res.bundle.activeAlerts.isEmpty())
        assertTrue(res.bundle.minutelyPrecipitation.isEmpty())
        assertTrue(res.bundle.lifestyleIndices.isEmpty())
        assertEquals(null, res.bundle.hourlySlots.first().shortwaveWm2)
        assertEquals(null, res.bundle.dailySummaries.first().moonPhaseName)
    }

    @Test
    fun qweatherV7MissingOptionalFieldsRemainNullInsteadOfFabricated() {
        val nowPartialJson = """
            {
              "code": "200",
              "updateTime": "2026-05-31T11:15+08:00",
              "refer": {"sources": ["QWeather"], "license": ["BY-NC"]},
              "now": {
                "obsTime": "2026-05-31T11:10+08:00",
                "temp": "26",
                "feelsLike": "27",
                "icon": "100"
              }
            }
        """.trimIndent()
        val hourlyPartialJson = """
            {
              "code": "200",
              "hourly": [
                {
                  "fxTime": "2026-05-31T12:00+08:00",
                  "temp": "27",
                  "icon": "100",
                  "wind360": "90",
                  "windSpeed": "12"
                }
              ]
            }
        """.trimIndent()
        val dailyPartialJson = """
            {
              "code": "200",
              "daily": [
                {
                  "fxDate": "2026-05-31",
                  "tempMax": "30",
                  "tempMin": "20",
                  "iconDay": "100"
                }
              ]
            }
        """.trimIndent()

        val result = QWeatherMapper.mapV7ToResult(
            city = shanghai,
            nowResponse = json.decodeFromString<QWeatherV7NowResponseDto>(nowPartialJson),
            hourlyResponse = json.decodeFromString<QWeatherV7HourlyResponseDto>(hourlyPartialJson),
            dailyResponse = json.decodeFromString<QWeatherV7DailyResponseDto>(dailyPartialJson),
            nowEpochSeconds = 1_780_200_000L
        )

        val slot = result.bundle.hourlySlots.first()
        assertEquals(null, slot.dewPointC)
        assertEquals(null, slot.uvIndex)
        assertEquals(null, slot.visibilityMeters)
        assertEquals(null, slot.precipProbPercent)
        val day = result.bundle.dailySummaries.first()
        assertEquals(null, day.sunriseEpoch)
        assertEquals(null, day.sunsetEpoch)
        assertEquals(null, day.uvIndexMax)
        assertEquals(null, day.precipProbMax)
        assertEquals(null, day.windSpeedMaxKmh)
        assertTrue(result.provenance.attributions.contains("BY-NC"))

        val quick = QWeatherMapper.mapV7QuickSummary(
            city = shanghai,
            nowResponse = json.decodeFromString<QWeatherV7NowResponseDto>(nowPartialJson),
            nowEpochSeconds = 1_780_200_000L
        )
        assertNotNull(quick)
        assertEquals(null, quick!!.todayHighC)
        assertEquals(null, quick.todayLowC)
        assertEquals(null, quick.currentWindKmh)
        assertEquals(null, quick.currentPrecipMm)
        assertTrue(quick.provenance!!.attributions.contains("QWeather"))
    }

    private fun hexToBytes(hex: String): ByteArray {
        val clean = hex.trim()
        return ByteArray(clean.length / 2) { i ->
            clean.substring(i * 2, i * 2 + 2).toInt(16).toByte()
        }
    }

    private fun bytesToHex(bytes: ByteArray): String =
        bytes.joinToString("") { "%02x".format(it) }
}
