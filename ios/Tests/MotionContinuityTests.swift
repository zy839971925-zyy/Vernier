import Foundation
import XCTest
@testable import Vernier

final class MotionContinuityTests: XCTestCase {
    func testTransportIsContinuousOnSimultaneousWindAndPhaseReversal() {
        let rain = WeatherForcing(wind: 1, kind: .heavyRain, intensity: 0.95)
        let snow = WeatherForcing(wind: -1, kind: .snow, intensity: 0.41)
        let a = WeatherTransport(flow: rain).step(3600, toward: rain)
        let b = a.step(1.0 / 60, toward: snow)
        XCTAssertEqual(a.east, 3600, accuracy: 1e-8)
        XCTAssertTrue(b.east > a.east && b.east <= a.east + 1.0 / 60)
        XCTAssertTrue(b.flow.snow > 0 && b.flow.rain > 0)
        XCTAssertEqual(b.flow.snow + b.flow.rain, 1, accuracy: 1e-9)
        let expected = a.step(0.6, toward: snow)
        for fps in [20, 30, 60, 90, 120] {
            var x = a
            for _ in 0..<(fps * 3 / 5) { x = x.step(1.0 / Double(fps), toward: snow) }
            XCTAssertEqual(x.east, expected.east, accuracy: 1e-8)
            XCTAssertEqual(x.down, expected.down, accuracy: 1e-8)
            XCTAssertEqual(x.flow.wind, expected.flow.wind, accuracy: 1e-8)
        }
        XCTAssertEqual(a, a.step(.nan, toward: snow))
        XCTAssertEqual(a, a.step(0, toward: snow))
    }

    func testAtlasJoinsFractionalIncomingFramesOnBothSidesOfTheSeam() throws {
        let atlas = try XCTUnwrap(MatrixAtlas.loadBundled())
        let overlap = min(atlas.frameCount / 2, max(2, Int(atlas.rate * 0.66)))
        let period = Double(atlas.frameCount - overlap) / atlas.rate
        for kind in [AtmosphericKind.snow, .heavyRain, .thunderstorm, .clearDay] {
            let left = try XCTUnwrap(atlas.sample(kind, seconds: period - 0.000001, animated: true))
            let right = try XCTUnwrap(atlas.sample(kind, seconds: period, animated: true))
            for i in atlas.points.indices {
                XCTAssertLessThan(abs(left.light(i) - right.light(i)), 0.0005)
            }
        }
    }

    func testReleaseHasADeadBandAndNoExtraHours() {
        let t = Date(timeIntervalSince1970: 1_000)
        var drag = InstrumentDrag()
        drag.record(position: 23, at: t)
        drag.record(position: 23.38, at: t.addingTimeInterval(0.016))
        XCTAssertEqual(drag.target(position: 23.38, detent: 23, last: 48, at: t.addingTimeInterval(0.02)), 24)
        XCTAssertEqual(drag.target(position: 23.38, detent: 23, last: 48, at: t.addingTimeInterval(0.2)), 23)
        XCTAssertEqual(drag.target(position: 23.38, detent: 23, last: 23, at: t.addingTimeInterval(0.02)), 23)
        XCTAssertEqual(InstrumentDrag.detent(23.53, from: 23, last: 48), 23)
        XCTAssertEqual(InstrumentDrag.detent(23.47, from: 24, last: 48), 24)
    }

    func testSharedSnapLandsExactlyAndCanBeRegrabbedWithoutAJump() {
        let start = Date(timeIntervalSince1970: 1_000)
        for v in [-28.0, -1.0, 0.0, 12.0, 28.0] {
            let snap = InstrumentSnap(start: start, from: 23.38, target: 24, velocity: v)
            var previous = snap.from
            for k in 0...72 {
                let value = snap.position(at: start.addingTimeInterval(Double(k) / 240.0))
                XCTAssertGreaterThanOrEqual(value, previous)
                XCTAssertLessThanOrEqual(value, 24)
                previous = value
            }
            XCTAssertEqual(previous, 24)
            let grabbed = snap.position(at: start.addingTimeInterval(0.08))
            let next = InstrumentSnap(start: start, from: grabbed, target: 23, velocity: -2)
            XCTAssertEqual(next.position(at: start), grabbed)
        }
    }

    func testMediumWindowHoldsItsColumnsUntilTheExitThreshold() {
        var previous: Bool? = nil
        for (width, expected) in [(750, true), (719, true), (721, true), (702, false),
                                   (719, false), (725, false), (740, true)] {
            let metrics = VernierLayoutMetrics.resolve(
                size: CGSize(width: CGFloat(width), height: 600), hSizeClass: .regular, dynamicType: .large,
                previousTier: .medium, previousSplit: previous
            )
            XCTAssertEqual(metrics.usesSplitColumns, expected)
            if expected { XCTAssertGreaterThanOrEqual(metrics.rightDeckWidth, 260) }
            previous = metrics.usesSplitColumns
        }
    }
}
