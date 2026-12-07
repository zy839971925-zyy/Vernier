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
        { "hours": [{ "forecastTime": "2026-05-31T03:00:00Z", "condition": {"text": "雷阵雨", "code": "302"}, "temperature": {"value": 28.5, "unit": "°C"} }] }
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
        XCTAssertEqual(bundle.forecast.current.humidity, 69)
        XCTAssertEqual(bundle.forecast.current.wind ?? 0, 18.0, accuracy: 0.01)
        XCTAssertEqual(bundle.forecast.current.code, 1)
        XCTAssertEqual(bundle.forecast.hours.first?.code, 95)
        XCTAssertNil(QWeatherMapper.mapQWeatherCodeToWMO("9999"))
    }
}
