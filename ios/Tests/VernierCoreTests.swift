import CryptoKit
import SwiftUI
import XCTest
@testable import Vernier

final class VernierCoreTests: XCTestCase {

    func testLayoutMetricsHysteresisPreventsStageManagerFlapping() {
        let coldCompact = VernierLayoutMetrics.resolve(
            size: CGSize(width: 550, height: 850),
            hSizeClass: .compact,
            dynamicType: .large,
            previousTier: nil
        )
        XCTAssertEqual(coldCompact.tier, .compact)

        // Width 585 stays compact until >= 600pt
        let holdCompact = VernierLayoutMetrics.resolve(
            size: CGSize(width: 585, height: 850),
            hSizeClass: .compact,
            dynamicType: .large,
            previousTier: coldCompact.tier
        )
        XCTAssertEqual(holdCompact.tier, .compact)

        // Width 610 promotes to medium
        let medium = VernierLayoutMetrics.resolve(
            size: CGSize(width: 610, height: 850),
            hSizeClass: .regular,
            dynamicType: .large,
            previousTier: holdCompact.tier
        )
        XCTAssertEqual(medium.tier, .medium)

        // Dipping back to 550 stays medium until < 540pt
        let holdMedium = VernierLayoutMetrics.resolve(
            size: CGSize(width: 550, height: 850),
            hSizeClass: .compact,
            dynamicType: .large,
            previousTier: medium.tier
        )
        XCTAssertEqual(holdMedium.tier, .medium)

        // Narrow window dial never exceeds available width
        let narrow = VernierLayoutMetrics.resolve(
            size: CGSize(width: 320, height: 500),
            hSizeClass: .compact,
            dynamicType: .large,
            previousTier: nil
        )
        XCTAssertLessThanOrEqual(narrow.dialMaxDiameter, narrow.size.width)
    }

    func testFoldAndResizeLayoutBounds() {
        var previous: VernierLayoutTier? = nil
        for width in stride(from: 1366, through: 240, by: -2) {
            for height in [320, 600, 850, 1100] {
                let metrics = VernierLayoutMetrics.resolve(
                    size: CGSize(width: width, height: height), hSizeClass: .regular,
                    dynamicType: .large, previousTier: previous
                )
                previous = metrics.tier
                XCTAssertGreaterThan(metrics.dialMaxDiameter, 0)
                XCTAssertLessThanOrEqual(metrics.dialMaxDiameter, CGFloat(width))
                XCTAssertGreaterThanOrEqual(metrics.rightDeckWidth, 0)
            }
        }
        let folded = VernierLayoutMetrics.resolve(
            size: CGSize(width: 669, height: 951), hSizeClass: .regular,
            dynamicType: .large, hasActiveDivision: true, avoidsCenteredNavigation: true
        )
        XCTAssertTrue(folded.usesSplitColumns)
        XCTAssertFalse(folded.usesTopNavigation)
    }

    func testAtmosphereClockPreservesPhaseAcrossPauseAndResume() {
        let t0 = Date(timeIntervalSince1970: 1_700_000_000)
        var clock = AtmosphereClockState.running(at: t0)
        XCTAssertEqual(clock.elapsed(at: t0.addingTimeInterval(2.5)), 2.5, accuracy: 0.0001)

        // Pause at t0 + 2.5s; 60 seconds later elapsed must remain frozen at 2.5s
        clock.setPaused(true, at: t0.addingTimeInterval(2.5))
        XCTAssertEqual(clock.elapsed(at: t0.addingTimeInterval(62.5)), 2.5, accuracy: 0.0001)

        // Resume at t0 + 62.5s; 1.0s after resume elapsed must be 3.5s (zero jump)
        clock.setPaused(false, at: t0.addingTimeInterval(62.5))
        XCTAssertEqual(clock.elapsed(at: t0.addingTimeInterval(63.5)), 3.5, accuracy: 0.0001)
    }

    func testQWeatherOfficialFixtureDecodingAndUnconfiguredDefault() throws {
        let provider = QWeatherProvider()
        XCTAssertFalse(provider.isConfigured)

        let currentData = Data("""
        {
          "metadata": {"tag": "tag-1", "attributions": ["https://developer.qweather.com/attribution.html"]},
          "validTime": "2026-05-31T03:15:00Z",
          "condition": {"text": "少云", "code": "102"},
          "temperature": {"value": 31.7, "unit": "°C"},
          "feelsLike": {"value": 33.6, "unit": "°C"},
          "humidity": 0.69,
          "wind": {"direction": {"degree": 226, "compass": "sw"}, "speed": {"value": 5.0, "unit": "m/s"}, "scale": 3},
          "precipitation": {"amount": {"value": 0.0, "unit": "mm"}, "type": "none"},
          "pressure": {"value": 1001.5, "unit": "hPa"},
          "visibility": {"value": 29020, "unit": "m"},
          "cloudCover": 0.25,
          "uvIndex": 3
        }
        """.utf8)
        let hourlyData = Data("""
        { "metadata": {"attributions": ["Hourly · source B"]}, "hours": [{ "forecastTime": "2026-05-31T03:00:00Z", "condition": {"text": "雷阵雨", "code": "302"}, "temperature": {"value": 28.5, "unit": "°C"} }] }
        """.utf8)
        let dailyData = Data("""
        { "days": [{ "forecastStartTime": "2026-05-31T00:00:00Z", "temperatureMax": {"value": 32.0, "unit": "°C"}, "temperatureMin": {"value": 21.0, "unit": "°C"} }] }
        """.utf8)

        let decoder = JSONDecoder()
        let current = try decoder.decode(QWeatherCurrentResponse.self, from: currentData)
        let hourly = try decoder.decode(QWeatherHourlyResponse.self, from: hourlyData)
        let daily = try decoder.decode(QWeatherDailyResponse.self, from: dailyData)
        let bundle = try QWeatherMapper.mapToBundle(current: current, hourly: hourly, daily: daily)

        XCTAssertEqual(bundle.provenance.providerId, .qweather)
        XCTAssertEqual(bundle.forecast.current.temperature ?? 0, 31.7, accuracy: 0.01)
        XCTAssertTrue(bundle.provenance.attributions.contains("Hourly · source B"))
        var cached = bundle.forecast
        let encoder = JSONEncoder()
        let legacy = try decoder.decode(Forecast.self, from: encoder.encode(cached))
        XCTAssertNil(legacy.cachedProvenance)
        cached.cachedProvenance = .openMeteo(
            fetchedAt: cached.fetched,
            fieldProvenance: WeatherFieldProvenance(coreForecast: .openMeteo, fallbackReason: "fixture")
        )
        let restored = try decoder.decode(Forecast.self, from: encoder.encode(cached))
        XCTAssertEqual(restored.cachedProvenance?.providerId, .openMeteo)
        XCTAssertEqual(restored.cachedProvenance?.fieldProvenance?.fallbackReason, "fixture")
        XCTAssertEqual(bundle.forecast.current.humidity, 69)
        XCTAssertEqual(bundle.forecast.current.wind ?? 0, 18.0, accuracy: 0.01)
        XCTAssertEqual(bundle.forecast.current.code, 1)
        XCTAssertEqual(bundle.forecast.hours.first?.code, 95)
        XCTAssertNil(QWeatherMapper.mapQWeatherCodeToWMO("9999"))
    }
}

// MARK: - Sunny readability / EDR (regression: bright-day overexposure)

extension VernierCoreTests {
    private func makeSky(stops: [SkyRGB], sunElevation: Double) -> OpticalSky {
        let top = (stops[0].luminance + stops[1].luminance) / 2
        let bottom = (stops[3].luminance + stops[4].luminance) / 2
        let luminance = 0.28 * top + 0.44 * stops[2].luminance + 0.28 * bottom
        return OpticalSky(
            stops: stops,
            luminance: luminance,
            topLuminance: top,
            bottomLuminance: bottom,
            sunElevation: sunElevation,
            sunAnchor: CGPoint(x: 0.72, y: 0.30),
            cloudCover: 0,
            rainIntensity: 0,
            snowIntensity: 0,
            hazeIntensity: 0,
            isThunderstorm: false,
            accent: .blue,
            twilight: false,
            phase: sunElevation < -1 ? "星夜" : "白昼"
        )
    }

    private func assertFiniteNonNegative(_ stops: [SkyRGB]) {
        for stop in stops {
            for channel in [stop.r, stop.g, stop.b] {
                XCTAssertTrue(channel.isFinite, "sky channel must be finite")
                XCTAssertGreaterThanOrEqual(channel, 0, "sky channel must not be negative")
                XCTAssertLessThanOrEqual(channel, 1, "graded sky channel must stay in LDR range")
            }
        }
    }

    func testSunnyDaySkyStaysReadableForWhiteInk() {
        // Pre-fix daylight stops: deep-blue zenith but a blown-out horizon.
        let rawDaylight = [
            SkyRGB(0.29, 0.46, 0.64),
            SkyRGB(0.42, 0.58, 0.74),
            SkyRGB(0.57, 0.70, 0.82),
            SkyRGB(0.71, 0.79, 0.87),
            SkyRGB(0.80, 0.85, 0.90),
        ]
        XCTAssertGreaterThan(rawDaylight[4].luminance, 0.55,
                             "fixture must reproduce the overexposed horizon")

        let gradedStops = SkyPalette.gradeSkyStops(
            rawDaylight, dynamicRange: .sdrFallback, sunElevation: 45)
        assertFiniteNonNegative(gradedStops)

        let sky = makeSky(stops: gradedStops, sunElevation: 45)
        XCTAssertTrue(sky.topNeedsLightInk, "sunny grade must keep light ink")
        XCTAssertTrue(sky.recommendedDark, "deep-blue sunny sky must keep the dark shell")
        XCTAssertLessThanOrEqual(sky.worstTextLuminance,
                                 VernierDynamicRange.textZoneMaxLuminance + 0.02,
                                 "no text-zone stop may blow out to white")
        XCTAssertGreaterThanOrEqual(sky.whiteTextContrast, 3.0,
                                    "white ink must clear the 3:1 regression floor")
        XCTAssertGreaterThan(sky.contrastScrimIntensity, 0.02,
                             "bright daylight must lift sky-only contrast")
        XCTAssertLessThanOrEqual(sky.contrastScrimIntensity, 0.55)
        XCTAssertGreaterThanOrEqual(
            sky.whiteTextContrastAfterScrim(sky.contrastScrimIntensity), 4.5)
        // The jump from zenith to horizon must not read as deep-blue to white.
        XCTAssertLessThan(sky.worstTextLuminance - sky.topLuminance, 0.20)
    }

    func testNightSkyDoesNotTriggerScrimOrFalseDaylightGrade() {
        let nightStops = [
            SkyRGB(0.05, 0.08, 0.13),
            SkyRGB(0.07, 0.10, 0.16),
            SkyRGB(0.09, 0.13, 0.20),
            SkyRGB(0.11, 0.15, 0.23),
            SkyRGB(0.13, 0.18, 0.26),
        ]
        let graded = SkyPalette.gradeSkyStops(
            nightStops, dynamicRange: .sdrFallback, sunElevation: -24)
        assertFiniteNonNegative(graded)
        for (original, result) in zip(nightStops, graded) {
            XCTAssertEqual(original.r, result.r, accuracy: 0.001)
            XCTAssertEqual(original.g, result.g, accuracy: 0.001)
            XCTAssertEqual(original.b, result.b, accuracy: 0.001)
        }

        let sky = makeSky(stops: graded, sunElevation: -24)
        XCTAssertTrue(sky.recommendedDark, "night must keep light ink")
        XCTAssertEqual(sky.contrastScrimIntensity, 0, accuracy: 0.001,
                       "night must not be over-darkened by the day scrim")
        XCTAssertGreaterThan(sky.whiteTextContrast, 7.0)
    }

    func testSurfaceRequestDoesNotGrantHighlightHeadroom() {
        XCTAssertTrue(VernierDynamicRange.mayRequestEDR(potential: 3, lowPower: false, thermal: .nominal))
        XCTAssertFalse(VernierDynamicRange.resolve(potentialHeadroom: 3, currentHeadroom: 1).supportsEDR)
        XCTAssertTrue(VernierDynamicRange.resolve(potentialHeadroom: 3, currentHeadroom: 2).supportsEDR)
        XCTAssertFalse(VernierDynamicRange.mayRequestEDR(potential: 3, lowPower: true, thermal: .nominal))
        XCTAssertFalse(VernierDynamicRange.mayRequestEDR(potential: 3, lowPower: false, thermal: .critical))
        XCTAssertFalse(VernierDynamicRange.mayRequestEDR(potential: .infinity, lowPower: false, thermal: .nominal))
    }

    func testEDRUnavailableFallsBackToSafeSDR() {
        for (potential, current) in [
            (1.0, 1.0), (1.2, 1.0), (2.0, 1.0),
            (Double.nan, 2.0), (2.0, Double.nan),
            (Double.infinity, 2.0), (-1.0, -1.0),
        ] {
            let range = VernierDynamicRange.resolve(
                potentialHeadroom: potential, currentHeadroom: current)
            XCTAssertFalse(range.supportsEDR)
            XCTAssertEqual(range.mode, .sdrFallback)
            XCTAssertEqual(range.highlightPeak, 1.0)
            XCTAssertEqual(range.textZoneMaxLuminance, 0.30)
        }
    }

    func testEDRSupportedKeepsTextZoneSafeWhileAllowingBoundedHighlight() {
        let range = VernierDynamicRange.resolve(potentialHeadroom: 2.4, currentHeadroom: 1.8)
        XCTAssertTrue(range.supportsEDR)
        XCTAssertEqual(range.mode, .edrHighlights)
        XCTAssertGreaterThan(range.highlightPeak, 1.0)
        XCTAssertLessThanOrEqual(range.highlightPeak, 2.4)
        XCTAssertEqual(range.textZoneMaxLuminance, 0.30,
                       "EDR headroom belongs to sun highlights, never to text background")

        let rawDaylight = [
            SkyRGB(0.29, 0.46, 0.64),
            SkyRGB(0.42, 0.58, 0.74),
            SkyRGB(0.57, 0.70, 0.82),
            SkyRGB(0.71, 0.79, 0.87),
            SkyRGB(0.80, 0.85, 0.90),
        ]
        let graded = SkyPalette.gradeSkyStops(rawDaylight, dynamicRange: range, sunElevation: 45)
        assertFiniteNonNegative(graded)
        let sky = makeSky(stops: graded, sunElevation: 45)
        XCTAssertLessThanOrEqual(sky.worstTextLuminance,
                                 VernierDynamicRange.textZoneMaxLuminance + 0.02)
    }

    // MARK: - Vernier 7.0 Targeted Regression Tests

    func testQWeatherHostValidatorEnforcesOfficialHttpsDomain() {
        switch QWeatherHostValidator.validateAndNormalize("https://AbC123.re.qweatherapi.com/") {
        case .success(let host):
            XCTAssertEqual(host, "abc123.re.qweatherapi.com")
        case .failure(let error):
            XCTFail("Expected normalized valid host, got \(error)")
        }

        let invalidInputs = [
            "",
            "http://abc123.qweatherapi.com",
            "abc123.qweatherapi.com:8443",
            "abc123.qweatherapi.com/v7/weather/now",
            "user@abc123.qweatherapi.com",
            "127.0.0.1",
            "localhost",
            "qweatherapi.com",
            "evil.example.com"
        ]
        for input in invalidInputs {
            if case .success(let accepted) = QWeatherHostValidator.validateAndNormalize(input) {
                XCTFail("Host validator must reject '\(input)', accepted '\(accepted)'")
            }
        }
    }

    func testQWeatherEd25519JwtSignsAndRedactsSecrets() throws {
        let ephemeral = Curve25519.Signing.PrivateKey()
        let pkcs8Prefix = Data([
            0x30, 0x2E, 0x02, 0x01, 0x00,
            0x30, 0x05, 0x06, 0x03, 0x2B, 0x65, 0x70,
            0x04, 0x22, 0x04, 0x20
        ])
        let der = pkcs8Prefix + ephemeral.rawRepresentation
        let pemHeader = "-----BEGIN " + "PRIVATE KEY-----"
        let pemFooter = "-----END " + "PRIVATE KEY-----"
        let pem = "\(pemHeader)\n\(der.base64EncodedString())\n\(pemFooter)"

        let signer = try QWeatherJWTSigner(keyId: "KID-TEST-1", projectId: "PROJ-TEST-9", privateKeyPem: pem)
        XCTAssertFalse(signer.description.contains(ephemeral.rawRepresentation.base64EncodedString()))

        let token = try signer.sign(now: Date(timeIntervalSince1970: 1_780_200_000))
        let parts = token.split(separator: ".")
        XCTAssertEqual(parts.count, 3)

        let signingInput = Data("\(parts[0]).\(parts[1])".utf8)
        let sigBase64 = String(parts[2])
            .replacingOccurrences(of: "-", with: "+")
            .replacingOccurrences(of: "_", with: "/")
        let paddedSig = sigBase64 + String(repeating: "=", count: (4 - sigBase64.count % 4) % 4)
        let sigData = try XCTUnwrap(Data(base64Encoded: paddedSig))
        XCTAssertTrue(ephemeral.publicKey.isValidSignature(sigData, for: signingInput))

        let authHeader = QWeatherAuthHeader.apiKey("super-secret-key-should-not-leak")
        XCTAssertFalse(authHeader.description.contains("super-secret-key-should-not-leak"))
    }

    func testQWeatherV7MapperPreservesNullsAndMapsRichMetrics() throws {
        let nowData = Data("""
        {
          "code": "200",
          "updateTime": "2026-06-01T12:05+08:00",
          "now": {
            "obsTime": "2026-06-01T12:00+08:00",
            "temp": "26.4",
            "feelsLike": "28.1",
            "icon": "101",
            "text": "多云",
            "wind360": "135",
            "windSpeed": "14",
            "humidity": "62",
            "precip": "0.0",
            "pressure": "1008",
            "vis": "18",
            "cloud": "45",
            "dew": "17"
          }
        }
        """.utf8)
        let hourlyData = Data("""
        {
          "code": "200",
          "hourly": [
            {
              "fxTime": "2026-06-01T13:00+08:00",
              "temp": "27.0",
              "icon": "305",
              "wind360": "140",
              "windSpeed": "16",
              "humidity": "68",
              "pop": "55",
              "precip": "1.2",
              "pressure": "1007",
              "cloud": "75"
            }
          ]
        }
        """.utf8)
        let dailyData = Data("""
        {
          "code": "200",
          "daily": [
            {
              "fxDate": "2026-06-01",
              "sunrise": "04:50",
              "sunset": "18:55",
              "moonPhase": "盈凸月",
              "tempMax": "29",
              "tempMin": "20",
              "iconDay": "101",
              "uvIndex": "7"
            }
          ]
        }
        """.utf8)
        let minutelyData = Data("""
        {
          "code": "200",
          "summary": "未来两小时无降水",
          "minutely": [
            { "fxTime": "2026-06-01T12:05+08:00", "precip": "0.0", "type": "rain" }
          ]
        }
        """.utf8)

        let decoder = JSONDecoder()
        let bundle = try QWeatherV7Mapper.mapToBundle(
            now: try decoder.decode(QWeatherV7NowResponse.self, from: nowData),
            hourly: try decoder.decode(QWeatherV7HourlyResponse.self, from: hourlyData),
            daily: try decoder.decode(QWeatherV7DailyResponse.self, from: dailyData),
            minutely: try decoder.decode(QWeatherV7MinutelyResponse.self, from: minutelyData),
            timezoneIdentifier: "Asia/Shanghai"
        )
        XCTAssertEqual(bundle.forecast.current.visibility ?? 0, 18_000, accuracy: 0.1)
        XCTAssertNil(bundle.forecast.hours.first?.visibility, "Missing hourly visibility must stay nil")
        XCTAssertNil(bundle.forecast.hours.first?.dewPoint, "Missing hourly dewPoint must stay nil")
        XCTAssertEqual(bundle.forecast.days.first?.moonPhaseName, "盈凸月")
        XCTAssertEqual(bundle.forecast.minutelySummary, "未来两小时无降水")
        XCTAssertEqual(bundle.minutely.count, 1)
    }

    func testDynamicRangeThermalAndLowPowerFallbackAndStormTimeline() {
        let lowPower = VernierDynamicRange.resolve(
            potentialHeadroom: 3.0,
            currentHeadroom: 2.5,
            isLowPower: true,
            thermalState: .nominal
        )
        XCTAssertFalse(lowPower.supportsEDR)
        XCTAssertEqual(lowPower.highlightPeak, 1.0)

        let seriousThermal = VernierDynamicRange.resolve(
            potentialHeadroom: 3.0,
            currentHeadroom: 2.8,
            isLowPower: false,
            thermalState: .serious
        )
        XCTAssertTrue(seriousThermal.supportsEDR)
        XCTAssertLessThanOrEqual(seriousThermal.highlightPeak, 1.8)

        let gap1 = StormFlashTimeline.strikeTime(index: 1, seed: 0.42) - StormFlashTimeline.strikeTime(index: 0, seed: 0.42)
        let gap2 = StormFlashTimeline.strikeTime(index: 2, seed: 0.42) - StormFlashTimeline.strikeTime(index: 1, seed: 0.42)
        XCTAssertGreaterThanOrEqual(gap1, 4.8)
        XCTAssertLessThanOrEqual(gap1, 13.5)
        XCTAssertNotEqual(gap1, gap2)

        let wideMetrics = VernierLayoutMetrics.resolve(
            size: CGSize(width: 820, height: 1180),
            safeAreaInsets: EdgeInsets(top: 24, leading: 20, bottom: 20, trailing: 20),
            hSizeClass: .regular,
            dynamicType: .large
        )
        XCTAssertLessThan(wideMetrics.usableWidth, 820)
        XCTAssertLessThanOrEqual(wideMetrics.dialMaxDiameter, wideMetrics.usableWidth)
    }
}
