import Foundation
import SwiftUI

struct MatrixAtlas: Sendable {
    let reflected: [Int]
    let points: [CGPoint]
    let frameCount: Int
    let rate: Double
    let frames: [String: [UInt8]]

    // One decode for all views, including simultaneous windows. A corrupt atlas
    // leaves the static symbol visible, without a permanent 100 ms polling loop.
    @MainActor static let loading = Task.detached(priority: .userInitiated) {
        MatrixAtlas.loadBundled()
    }

    static func loadBundled() -> Self? {
        guard let url = Bundle.main.url(forResource: "VernierMatrix", withExtension: "vma"),
              let data = try? Data(contentsOf: url, options: .mappedIfSafe) else { return nil }
        return Self.decode(Array(data))
    }

    private static func decode(_ bytes: [UInt8]) -> Self? {
        guard bytes.count >= 12, Array(bytes[0..<4]) == Array("VMA1".utf8) else { return nil }
        var offset = 4
        func short() -> Int {
            let value = Int(bytes[offset]) * 256 + Int(bytes[offset + 1])
            offset += 2
            return value
        }
        let count = short(), frameCount = short(), rate = short(), kinds = short()
        guard (1...1024).contains(count), (4...1200).contains(frameCount), (1...120).contains(rate),
              kinds == 12, offset + count * 4 <= bytes.count else { return nil }
        var points: [CGPoint] = []
        for _ in 0..<count {
            let x = Int16(bitPattern: UInt16(short()))
            let y = Int16(bitPattern: UInt16(short()))
            points.append(CGPoint(x: Double(x) / 10000, y: Double(y) / 10000))
        }
        var frames: [String: [UInt8]] = [:]
        let frameBytes = (frameCount + 1) * count
        for _ in 0..<kinds {
            guard offset + 2 <= bytes.count else { return nil }
            let length = short()
            guard length > 0, offset + length + frameBytes <= bytes.count,
                  let name = String(bytes: bytes[offset..<(offset + length)], encoding: .utf8) else { return nil }
            offset += length
            frames[name] = Array(bytes[offset..<(offset + frameBytes)])
            offset += frameBytes
        }
        guard offset == bytes.count else { return nil }
        // Reflect luminance indices, not point positions. The grid never moves.
        var reflected = Array(points.indices)
        var row = 0
        while row < count {
            var end = row
            while end + 1 < count && points[end + 1].y == points[row].y { end += 1 }
            for i in row...end {
                let mirror = row + end - i
                if abs(points[mirror].x + points[i].x) < 0.0002 { reflected[i] = mirror }
            }
            row = end + 1
        }
        return Self(reflected: reflected, points: points, frameCount: frameCount, rate: Double(rate), frames: frames)
    }

    struct Slice {
        let values: [UInt8]
        let first: Int
        let second: Int
        let fraction: Double
        var seamFirst: Int? = nil
        var seamSecond = 0
        var seamSubframe = 0.0
        var seamFraction = 0.0

        func light(_ index: Int) -> Double {
            let a = Double(values[first + index])
            let b = Double(values[second + index])
            let sample = a + (b - a) * fraction
            if let seamFirst {
                let c = Double(values[seamFirst + index])
                let d = Double(values[seamSecond + index])
                let incoming = c + (d - c) * seamSubframe
                return (sample + (incoming - sample) * seamFraction) / 255
            }
            return sample / 255
        }
    }

    func sample(_ kind: AtmosphericKind, seconds: Double, animated: Bool) -> Slice? {
        guard let values = frames[kind.rawValue] else { return nil }
        if !animated { return Slice(values: values, first: 0, second: 0, fraction: 0) }
        let overlap = min(frameCount / 2, max(2, Int(rate * 0.66)))
        let period = Double(frameCount - overlap)
        let rawFrame = seconds * rate
        let phase = (rawFrame.isFinite ? max(0, rawFrame) : 0).truncatingRemainder(dividingBy: period)
        let frame = phase + Double(overlap)
        let lower = min(frameCount - 1, Int(frame))
        let upper = min(frameCount - 1, lower + 1)
        var slice = Slice(values: values, first: (lower + 1) * points.count,
                          second: (upper + 1) * points.count, fraction: frame - Double(lower))
        let overlapIndex = phase - (period - Double(overlap))
        if overlapIndex > 0 {
            let base = Int(overlapIndex)
            slice.seamFirst = (base + 1) * points.count
            slice.seamSecond = (base + 2) * points.count
            slice.seamSubframe = overlapIndex - Double(base)
            let t = overlapIndex / Double(overlap)
            slice.seamFraction = t * t * (3 - 2 * t)
        }
        return slice
    }
}

private struct MatrixFace: Equatable {
    let kind: AtmosphericKind
    let mirror: Bool

    init(_ reading: Reading) {
        kind = AtmosphericKind(reading)
        // The exported VMA uses a 135° source wind (moving left).
        switch kind {
        case .snow, .sleet, .lightRain, .heavyRain, .thunderstorm, .windyDust:
            let from = reading.windDirection ?? 0
            mirror = (reading.wind ?? 0) > 0.5 && -sin(from * .pi / 180) > 0.04
        default: mirror = false
        }
    }
}

struct FlowingWeatherMatrix: View {
    let reading: Reading
    let animate: Bool
    let scrubbing: Bool
    @State private var atlas: MatrixAtlas? = nil
    @Environment(\.colorScheme) private var scheme
    @Environment(\.scenePhase) private var scenePhase
    @State private var clock = AtmosphereClockState.running()
    @State private var isLowPower = ProcessInfo.processInfo.isLowPowerModeEnabled
    @State private var thermal = ProcessInfo.processInfo.thermalState
    @Environment(\.accessibilityReduceMotion) private var reduceMotion
    @Environment(\.accessibilityDimFlashingLights) private var dimFlashes
    @AppStorage("vernier.thunderFlash") private var thunderFlash = true
    @State private var prior: [Double] = []

    private var animationAllowed: Bool {
        animate && !reduceMotion && !(kind == .thunderstorm && (dimFlashes || !thunderFlash))
    }

    private var isPaused: Bool {
        !animationAllowed || scenePhase != .active || isLowPower || thermal == .critical
    }
    @State private var changedAt: Double?
    @State private var blendDuration = 0.36
    @State private var lastReadingTime: Date?
    @State private var sweep = 1.0

    private var kind: AtmosphericKind { AtmosphericKind(reading) }

    /// The twelve optical transfer levels do not depend on frame time or scale.
    private static let sizes: [[Double]] = [false, true].map { night in
        (0..<12).map { index in
            let level = (Double(index) + 0.5) / 12
            return night ? 0.22 + 0.55 * pow(level, 0.8184) : 0.21 + 0.51 * pow(level, 0.8296)
        }
    }

    private static func wave(progress: Double, x: Double, sweep: Double) -> Double {
        let t = min(1.0, max(0.0, progress * 1.4 - (x * sweep + 1) * 0.20))
        return t * t * (3 - 2 * t)
    }

    var body: some View {
        if let atlas = atlas {
            let face = MatrixFace(reading)
            let interval = thermal == .serious ? 1.0 / 18.0 : 1.0 / 30.0
            TimelineView(.animation(minimumInterval: interval, paused: isPaused)) { clock in
                Canvas { context, size in
                    let radius = min(size.width, size.height) * 0.50
                    let pitch = radius * 0.0568
                    let center = CGPoint(x: size.width * 0.5, y: size.height * 0.5)
                    let position = playbackTime(clock.date)
                    let progress = blendProgress(clock.date)
                    guard let target = atlas.sample(face.kind, seconds: position, animated: animationAllowed) else { return }
                    var paths = Array(repeating: Path(), count: 12)
                    let dark = scheme == .dark
                    let threshold = dark ? 0.12 : 0.14

                    for (i, point) in atlas.points.enumerated() {
                        var light = target.light(face.mirror ? atlas.reflected[i] : i)
                        if progress < 1, prior.indices.contains(i) {
                            let blend = Self.wave(progress: progress, x: Double(point.x), sweep: sweep)
                            light = prior[i] + (light - prior[i]) * blend
                        }
                        guard light > threshold else { continue }
                        let index = min(11, Int((light - threshold) * 12 / (1 - threshold)))
                        let dot = pitch * CGFloat(Self.sizes[dark ? 1 : 0][index])
                        paths[index].addEllipse(in: CGRect(x: center.x + point.x * radius - dot / 2,
                                                           y: center.y + point.y * radius - dot / 2,
                                                           width: dot, height: dot))
                    }
                    for (index, path) in paths.enumerated() where !path.isEmpty {
                        let level = (Double(index) + 0.5) / 12
                        let strength = dark ? 0.06 + 0.94 * pow(level, 1.4256) : 0.08 + 0.90 * pow(level, 1.281)
                        context.fill(path, with: .color(Color.primary.opacity(strength)))
                    }
                }
            }
            .onChange(of: isPaused, initial: true) { _, nowPaused in
                clock.setPaused(nowPaused, at: .now)
                if !animationAllowed {
                    changedAt = nil
                    prior = []
                }
            }
            .onReceive(NotificationCenter.default.publisher(for: .NSProcessInfoPowerStateDidChange)) { _ in
                isLowPower = ProcessInfo.processInfo.isLowPowerModeEnabled
            }
            .onReceive(NotificationCenter.default.publisher(for: ProcessInfo.thermalStateDidChangeNotification)) { _ in
                thermal = ProcessInfo.processInfo.thermalState
            }
            .onChange(of: face) { old, _ in
                guard !isPaused else { prior = []; changedAt = nil; return }
                let now = Date()
                let progress = blendProgress(now)
                if let previous = atlas.sample(old.kind, seconds: playbackTime(now), animated: true) {
                    prior = atlas.points.indices.map { index in
                        let target = previous.light(old.mirror ? atlas.reflected[index] : index)
                        guard prior.indices.contains(index), progress < 1 else { return target }
                        let blend = Self.wave(progress: progress, x: Double(atlas.points[index].x), sweep: sweep)
                        return prior[index] + (target - prior[index]) * blend
                    }
                }
                // Sample the old transition before switching direction. A release or reversal
                // must not change a morph's time base halfway through it.
                sweep = reading.time >= (lastReadingTime ?? reading.time) ? 1 : -1
                blendDuration = scrubbing ? 0.16 : 0.36
                changedAt = playbackTime(now)
            }
            .onChange(of: reading.time, initial: true) { _, time in lastReadingTime = time }
            .accessibilityHidden(true)
        } else {
            Image(systemName: reading.weather.symbol).font(.system(size: 68)).accessibilityHidden(true)
                .task {
                    let result = await MatrixAtlas.loading.value
                    guard !Task.isCancelled else { return }
                    atlas = result
                }
        }
    }

    private func blendProgress(_ date: Date) -> Double {
        guard animationAllowed, let changedAt else { return 1 }
        return min(1, max(0, (playbackTime(date) - changedAt) / blendDuration))
    }

    private func playbackTime(_ date: Date) -> Double {
        // Phase-continuous accumulated playback time, not wall-clock epoch time,
        // so pausing/backgrounding cannot jump the animation phase.
        clock.elapsed(at: date)
    }
}
