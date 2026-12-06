import AudioToolbox
import Foundation

/// Synthesized mechanical micro-clicks via the system sound service —
/// iOS parity with Android `KonghouSoundEngine` (48 kHz mono WAV → SoundPool).
///
/// Three one-shot system sounds are synthesized from the same recipes and
/// baked volumes as Android, written once to the temporary directory and
/// registered with `AudioServicesCreateSystemSoundID`:
/// - tick: 16 ms ratchet click (2.95 kHz + 5.8 kHz + high-passed noise),
///   baked peak ≈ Android 0.60 × 0.28
/// - now anchor: 32 ms warmer double-partial chime,
///   baked peak ≈ Android 0.75 × 0.48
/// - midnight: 42 ms low thud (155→340 Hz sweep + harmonics),
///   baked peak ≈ Android 0.89 × 0.58
/// Each click core decays within the 12–20 ms spec. `AudioServices` has no
/// audio session and no background mode: the hardware silent switch / silent
/// mode silences these sounds automatically, nothing plays in the background,
/// and no resident audio session exists to lag the UI. If registration fails
/// the sounds are simply skipped and haptics carry the feedback alone.
@MainActor
enum DialTickAudio {
    private static let sampleRate: Double = 48_000

    private enum Sound { case tick, now, midnight }

    private static var registered = false
    private static var tickID: SystemSoundID = 0
    private static var nowID: SystemSoundID = 0
    private static var midnightID: SystemSoundID = 0

    /// Register all three sounds now (launch) so the first dial tick never
    /// synthesizes + writes a WAV file on the caller's thread.
    static func prewarm() { ensureRegistered() }

    static func playTick() { play(.tick) }
    static func playNowAnchor() { play(.now) }
    static func playMidnight() { play(.midnight) }

    private static func play(_ sound: Sound) {
        ensureRegistered()
        let id: SystemSoundID
        switch sound {
        case .tick: id = tickID
        case .now: id = nowID
        case .midnight: id = midnightID
        }
        guard id != 0 else { return }
        AudioServicesPlaySystemSound(id)
    }

    private static func ensureRegistered() {
        guard !registered else { return }
        registered = true
        let directory = FileManager.default.temporaryDirectory
            .appendingPathComponent("vernier-dial", isDirectory: true)
        try? FileManager.default.createDirectory(at: directory, withIntermediateDirectories: true)
        // Baked peak = Android master peak × SoundPool volume; fade windows
        // are Android's per-sound values from KonghouSoundEngine.masterPcm.
        tickID = register(synthesizeTickRaw, name: "tick", peak: 0.60 * 0.28,
                          fadeInSec: 0.00035, fadeOutSec: 0.0030, in: directory)
        nowID = register(synthesizeNowAnchorRaw, name: "now-anchor", peak: 0.75 * 0.48,
                         fadeInSec: 0.0005, fadeOutSec: 0.0055, in: directory)
        midnightID = register(synthesizeMidnightThudRaw, name: "midnight", peak: 0.89 * 0.58,
                              fadeInSec: 0.0005, fadeOutSec: 0.0070, in: directory)
    }

    /// Master the raw recipe, write the WAV once, then create the one-shot
    /// system sound.
    private static func register(_ synthesize: () -> [Double], name: String, peak: Double,
                                 fadeInSec: Double, fadeOutSec: Double, in directory: URL) -> SystemSoundID {
        let file = directory.appendingPathComponent("vernier-dial-\(name).wav")
        let pcm = masterPcm(raw: synthesize(), fadeInSec: fadeInSec, fadeOutSec: fadeOutSec, targetPeak: peak)
        try? wavBytes(pcm: pcm).write(to: file, options: .atomic)
        var id: SystemSoundID = 0
        guard AudioServicesCreateSystemSoundID(file as CFURL, &id) == noErr else { return 0 }
        return id
    }

    // MARK: - Android recipe ports (KonghouSoundEngine, raw pre-master stage)

    private static func synthesizeTickRaw() -> [Double] {
        let n = Int((sampleRate * 0.016).rounded())
        var raw = [Double](repeating: 0, count: n)
        var rng = Mulberry32(seed: 4201)
        var prev = 0.0
        for i in 0..<n {
            let t = Double(i) / sampleRate
            let white = rng.nextDouble() * 2.0 - 1.0
            let hp = 0.5 * (white - prev); prev = white
            raw[i] = 0.50 * exp(-t / 0.0022) * sin(2.0 * .pi * 2950.0 * t)
                + 0.24 * exp(-t / 0.0010) * sin(2.0 * .pi * 5800.0 * t)
                + 0.28 * exp(-t / 0.00055) * hp
        }
        return raw
    }

    private static func synthesizeNowAnchorRaw() -> [Double] {
        let n = Int((sampleRate * 0.032).rounded())
        var raw = [Double](repeating: 0, count: n)
        for i in 0..<n {
            let t = Double(i) / sampleRate
            let t2 = t - 0.0018
            let fifth = t2 >= 0.0 ? exp(-t2 / 0.0050) * sin(2.0 * .pi * 1108.73 * t2) : 0.0
            raw[i] = 0.56 * exp(-t / 0.0068) * sin(2.0 * .pi * 740.0 * t)
                + 0.22 * exp(-t / 0.0030) * sin(2.0 * .pi * 1480.0 * t)
                + 0.16 * fifth
        }
        return raw
    }

    private static func synthesizeMidnightThudRaw() -> [Double] {
        let n = Int((sampleRate * 0.042).rounded())
        var raw = [Double](repeating: 0, count: n)
        let tauP = 0.0045
        for i in 0..<n {
            let t = Double(i) / sampleRate
            let phase = 2.0 * .pi * (155.0 * t + 185.0 * tauP * (1.0 - exp(-t / tauP)))
            raw[i] = 0.68 * exp(-t / 0.0095) * sin(phase)
                + 0.24 * exp(-t / 0.0052) * sin(2.0 * .pi * 310.0 * t)
                + 0.16 * exp(-t / 0.0032) * sin(2.0 * .pi * 465.0 * t)
        }
        return raw
    }

    /// Half-Hann start/end fades + windowed DC removal + peak normalize —
    /// same mastering chain as Android `masterPcm` (0 DC pop) with the
    /// per-sound fade windows passed by the caller.
    private static func masterPcm(raw: [Double], fadeInSec: Double, fadeOutSec: Double, targetPeak: Double) -> [Double] {
        let n = raw.count
        let durSec = Double(n) / sampleRate
        var win = [Double](repeating: 0, count: n)
        var y = [Double](repeating: 0, count: n)
        var wSum = 0.0
        var ySum = 0.0
        for i in 0..<n {
            let t = Double(i) / sampleRate
            var w = 1.0
            if fadeInSec > 0, t < fadeInSec {
                w *= 0.5 * (1.0 - cos(.pi * t / fadeInSec))
            }
            let rem = durSec - t
            if fadeOutSec > 0, rem < fadeOutSec {
                w *= 0.5 * (1.0 - cos(.pi * max(0.0, rem) / fadeOutSec))
            }
            if i == 0 || i == n - 1 { w = 0.0 }
            win[i] = w
            y[i] = raw[i] * w
            wSum += w
            ySum += y[i]
        }
        let dc = wSum > 1e-9 ? ySum / wSum : 0.0
        var peak = 0.0
        for i in 0..<n {
            y[i] -= dc * win[i]
            peak = max(peak, abs(y[i]))
        }
        let gain = peak > 1e-9 ? targetPeak / peak : 1.0
        return y.map { $0 * gain }
    }

    private static func wavBytes(pcm: [Double]) -> Data {
        var data = Data()
        func appendLE<T>(_ value: T) where T: FixedWidthInteger {
            var v = value.littleEndian
            withUnsafeBytes(of: &v) { data.append(contentsOf: $0) }
        }
        func appendFourCC(_ s: String) { data.append(Data(s.utf8)) }
        let dataSize = pcm.count * 2
        appendFourCC("RIFF")
        appendLE(UInt32(36 + dataSize))
        appendFourCC("WAVE")
        appendFourCC("fmt ")
        appendLE(UInt32(16))
        appendLE(UInt16(1))
        appendLE(UInt16(1))
        appendLE(UInt32(sampleRate))
        appendLE(UInt32(Int(sampleRate) * 2))
        appendLE(UInt16(2))
        appendLE(UInt16(16))
        appendFourCC("data")
        appendLE(UInt32(dataSize))
        for sample in pcm {
            let s = min(1.0, max(-1.0, sample))
            appendLE(Int16((s * Double(Int16.max)).rounded()))
        }
        return data
    }
}

// MARK: - Helpers

private struct Mulberry32 {
    private var a: UInt32
    init(seed: UInt32) { a = seed }
    mutating func nextDouble() -> Double {
        a = a &+ 0x6D2B79F5
        var t = (a ^ (a >> 15)) &* (1 | a)
        t = (t &+ ((t ^ (t >> 7)) &* (61 | t))) ^ t
        return Double((t ^ (t >> 14)) & 0xFFFFFFFF) / 4294967296.0
    }
}
