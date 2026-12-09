import Foundation
import SwiftUI

private struct MatrixAtlas {
    let points: [CGPoint]
    let frameCount: Int
    let rate: Double
    let frames: [String: [UInt8]]

    /// Async loader: the 2.5MB VMA file is decoded on a background queue so the
    /// main thread never blocks on first frame. Header validation (VMA1) is unchanged.
    @MainActor static var shared: Self? = nil

    @MainActor private static var loadStarted = false

    @MainActor
    static func loadAsyncIfNeeded() {
        guard !loadStarted else { return }
        loadStarted = true
        Task.detached(priority: .userInitiated) {
            guard let url = Bundle.main.url(forResource: "VernierMatrix", withExtension: "vma"),
                  let data = try? Data(contentsOf: url, options: .mappedIfSafe) else {
                assertionFailure("VernierMatrix atlas resource missing; falling back to symbol")
                return
            }
            let atlas = Self.decode(Array(data))
            if atlas == nil {
                assertionFailure("VernierMatrix atlas decode failed; falling back to symbol")
            }
            await MainActor.run {
                MatrixAtlas.shared = atlas
            }
        }
    }

    /// Test-only synchronous loader (not used in production path).
    static func loadSyncForTest() -> Self? {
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
        return Self(points: points, frameCount: frameCount, rate: Double(rate), frames: frames)
    }

    struct Slice {
        let values: [UInt8]
        let first: Int
        let second: Int
        let fraction: Double
        var seamFirst: Int? = nil
        var seamFraction = 0.0

        func light(_ index: Int) -> Double {
            let a = Double(values[first + index])
            let b = Double(values[second + index])
            let sample = a + (b - a) * fraction
            if let seamFirst {
                return (sample + (Double(values[seamFirst + index]) - sample) * seamFraction) / 255
            }
            return sample / 255
        }
    }

    func sample(_ kind: AtmosphericKind, seconds: Double, animated: Bool) -> Slice? {
        guard let values = frames[kind.rawValue] else { return nil }
        if !animated { return Slice(values: values, first: 0, second: 0, fraction: 0) }
        let overlap = max(2, Int(rate * 0.66))
        let period = Double(frameCount - overlap)
        let phase = (seconds * rate).truncatingRemainder(dividingBy: period)
        let frame = phase + Double(overlap)
        let lower = min(frameCount - 1, Int(frame))
        let upper = min(frameCount - 1, lower + 1)
        var slice = Slice(values: values, first: (lower + 1) * points.count,
                          second: (upper + 1) * points.count, fraction: frame - Double(lower))
        let overlapIndex = phase - (period - Double(overlap))
        if overlapIndex > 0 {
            slice.seamFirst = (Int(overlapIndex) + 1) * points.count
            slice.seamFraction = overlapIndex / Double(overlap)
        }
        return slice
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
    @State private var prior: [Double] = []

    private var isPaused: Bool {
        !animate || scenePhase != .active || isLowPower
    }
    @State private var changedAt = Date.distantPast
    @State private var sweep = 1.0

    private var kind: AtmosphericKind { AtmosphericKind(reading) }

    // Poll until background decode publishes; show placeholder icon meanwhile.
    private func pollAtlas() async {
        MatrixAtlas.loadAsyncIfNeeded()
        while atlas == nil {
            try? await Task.sleep(nanoseconds: 100 * 1_000_000)
            await MainActor.run { atlas = MatrixAtlas.shared }
            if Task.isCancelled { break }
        }
    }

    var body: some View {
        if let atlas = atlas {
            TimelineView(.animation(minimumInterval: 1 / 30, paused: isPaused)) { clock in
                Canvas { context, size in
                    let radius = min(size.width, size.height) * 0.50
                    let pitch = radius * 0.0568
                    let center = CGPoint(x: size.width * 0.5, y: size.height * 0.5)
                    let position = playbackTime(clock.date)
                    let progress = animate ? blendProgress(clock.date) : 1
                    guard let target = atlas.sample(kind, seconds: position, animated: animate) else { return }
                    var paths = Array(repeating: Path(), count: 12)
                    let dark = scheme == .dark
                    let threshold = dark ? 0.12 : 0.14

                    for (i, point) in atlas.points.enumerated() {
                        let blend = min(1, max(0, progress * 1.4 - (Double(point.x) * sweep + 1) * 0.20))
                        var light = target.light(i)
                        if progress < 1, prior.indices.contains(i) { light = prior[i] + (light - prior[i]) * blend }
                        guard light > threshold else { continue }
                        let index = min(11, Int((light - threshold) * 12 / (1 - threshold)))
                        let level = (Double(index) + 0.5) / 12
                        let dot = pitch * (dark ? 0.22 + 0.55 * pow(level, 0.8184) : 0.21 + 0.51 * pow(level, 0.8296))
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
            }
            .onReceive(NotificationCenter.default.publisher(for: .NSProcessInfoPowerStateDidChange)) { _ in
                isLowPower = ProcessInfo.processInfo.isLowPowerModeEnabled
            }
            .onChange(of: reading.time) { old, new in sweep = new >= old ? 1 : -1 }
            .onChange(of: kind) { old, _ in
                guard animate else { prior = []; return }
                let now = Date()
                let progress = blendProgress(now)
                if let previous = atlas.sample(old, seconds: playbackTime(now), animated: true) {
                    prior = atlas.points.indices.map { index in
                        let target = previous.light(index)
                        guard prior.indices.contains(index), progress < 1 else { return target }
                        let blend = min(1, max(0, progress * 1.4 - (Double(atlas.points[index].x) * sweep + 1) * 0.20))
                        return prior[index] + (target - prior[index]) * blend
                    }
                }
                changedAt = now
            }
            .accessibilityHidden(true)
        } else {
            Image(systemName: reading.weather.symbol).font(.system(size: 68)).accessibilityHidden(true)
                .task { await pollAtlas() }
        }
    }

    private func blendProgress(_ date: Date) -> Double {
        min(1, max(0, date.timeIntervalSince(changedAt) / (scrubbing ? 0.16 : 0.36)))
    }

    private func playbackTime(_ date: Date) -> Double {
        // Phase-continuous accumulated playback time, not wall-clock epoch time,
        // so pausing/backgrounding cannot jump the animation phase.
        clock.elapsed(at: date)
    }
}
