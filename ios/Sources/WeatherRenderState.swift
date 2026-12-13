import CoreGraphics
import Foundation

/// Type-safe physical atmospheric render contract decoupled from raw weather DTOs.
/// Mirrors Android `WeatherRenderState` so both platforms respond consistently to
/// meteorological parameters while using native GPU pipelines (Metal vs AGSL/Canvas).
enum WeatherPrecipitationKind: Int, Equatable, Hashable, Sendable {
    case none = 0
    case drizzle = 1
    case rain = 2
    case heavyRain = 3
    case snow = 4
    case sleet = 5
}

struct WeatherRenderState: Equatable, Sendable {
    let kind: AtmosphericKind
    let solarElevationDeg: Double
    let solarAzimuthNorm: Double
    let dayWeight: Double
    let twilightWeight: Double
    let nightWeight: Double
    /// Synodic lunar phase in [0, 1): 0.0 = new moon, 0.25 = first quarter, 0.5 = full moon, 0.75 = last quarter.
    let lunarPhase: Double
    /// Visible moon intensity in [0, 1], attenuated by daylight and dense cloud cover.
    let moonVisibility: Double
    /// Total cloud fraction in [0, 1] (uses live cloudCover % when present, else WMO model fallback).
    let cloudCover: Double
    /// 0 = broken cumulus, 1 = continuous overcast stratus deck.
    let stratusRatio: Double
    /// Signed horizontal wind advection factor in [-1, 1] derived from wind speed & direction.
    let windVectorX: Double
    let windSpeedKmh: Double
    let precipitationKind: WeatherPrecipitationKind
    let precipitationIntensity: Double
    /// Beer-Lambert optical haze/fog extinction in [0, 1] from visibility and fog/dust state.
    let hazeExtinction: Double
    /// Dust/aerosol intensity in [0, 1] for windy dust advection.
    let dustIntensity: Double
    /// Thunderstorm intensity in [0, 1]; gated to 0 when user disables thunder flashes or Reduce Motion is on.
    let thunderstormIntensity: Double
    /// Deterministic seed in [0, 1) derived from city/time for reproducible procedural clouds & particles.
    let deterministicSeed: Double

    static func resolve(
        city: City,
        reading: Reading,
        sky: OpticalSky,
        allowThunderFlash: Bool = true
    ) -> WeatherRenderState {
        let kind = AtmosphericKind(reading)
        let sun = finite(sky.sunElevation, fallback: 0.0)
        let dayWeight = clampUnit(smoothstep(-4.0, 12.0, sun))
        let nightWeight = clampUnit(1.0 - smoothstep(-10.0, -2.0, sun))
        let twilightWeight = clampUnit(smoothstep(-9.0, -1.0, sun) * (1.0 - smoothstep(2.0, 14.0, sun)))

        // Prefer real meteorological cloud cover when provided by the active weather provider.
        let cloudFromReading = finiteOptional(reading.cloudCover.map { Double($0) }).map { min(1.0, max(0.0, $0 / 100.0)) }
        let skyCloud = clampUnit(sky.cloudCover)
        let effectiveCloud = clampUnit(cloudFromReading.map { max($0, skyCloud * 0.55) } ?? skyCloud)

        let stratusRatio: Double = {
            switch kind {
            case .overcast, .fogHaze: return 0.92
            case .lightRain, .heavyRain, .sleet, .thunderstorm: return 0.85
            case .snow: return 0.78
            case .partlyCloudyDay, .cloudyNight: return 0.32
            case .windyDust: return 0.55
            case .clearDay, .clearNight: return 0.15
            }
        }()

        // Wind advection vector (km/h + meteorological bearing).
        // Meteorological direction is where the wind comes FROM, so the
        // advection vector points opposite (-sin), matching Android.
        let windSpeed = max(0.0, finiteOptional(reading.wind) ?? 0.0)
        let windMag = min(1.0, windSpeed / 45.0)
        let windVectorX = clamp(finiteOptional(reading.windDirection).map { -sin($0 * .pi / 180.0) * windMag } ?? 0.0, -1.0, 1.0)

        // Precipitation classification & continuous intensity.
        let precipKind: WeatherPrecipitationKind = {
            switch kind {
            case .lightRain:
                return (reading.code.map { (51...57).contains($0) } ?? false) ? .drizzle : .rain
            case .heavyRain, .thunderstorm: return .heavyRain
            case .snow: return .snow
            case .sleet: return .sleet
            default: return .none
            }
        }()
        let rawRain = max(0.0, finiteOptional(reading.rain) ?? 0.0)
        let rawSnow = max(0.0, finiteOptional(reading.snowfall) ?? 0.0)
        let precipIntensity: Double = {
            switch precipKind {
            case .none: return 0.0
            case .drizzle: return min(1.0, max(0.28, rawRain / 2.5))
            case .rain: return min(1.0, max(0.45, rawRain / 6.0))
            case .heavyRain: return min(1.0, max(0.75, rawRain / 12.0))
            case .snow: return min(1.0, max(0.42, max(rawSnow, rawRain) / 4.0))
            case .sleet: return min(1.0, max(0.60, rawRain / 8.0))
            }
        }()

        // Beer-Lambert atmospheric transmittance from visibility (meters) + fog/dust state.
        let visibilityExtinction: Double = {
            guard let vis = finiteOptional(reading.visibility), vis > 0 else { return 0.0 }
            // Reference clear-air visibility 16 km -> extinction ~0; < 1 km -> extinction ~0.92.
            let km = vis / 1000.0
            return min(0.95, max(0.0, 1.0 - exp(-2.2 / max(0.4, km))))
        }()
        let hazeExtinction = clampUnit(max(finite(sky.hazeIntensity, fallback: 0.0), visibilityExtinction))
        let dustIntensity = kind == .windyDust ? min(1.0, max(0.45, windMag)) : 0.0

        // Astronomical lunar phase approximation (synodic period = 29.53058867 days from J2000 new moon).
        let lunarPhase = approximateLunarPhase(date: reading.time)
        let moonVisibility = clampUnit(nightWeight * (1.0 - effectiveCloud * 0.72) * (1.0 - hazeExtinction * 0.45))

        // Normalized horizontal sun anchor in [0.16, 0.84].
        let solarAzimuthNorm = clamp(finite(sky.sunAnchor.x, fallback: 0.5), 0.0, 1.0)

        // Deterministic seed from location & day so procedural clouds remain coherent.
        let seedRaw = sin(finite(city.latitude, fallback: 0.0) * 12.9898 + finite(city.longitude, fallback: 0.0) * 78.233) * 43758.5453
        let deterministicSeed = finite(seedRaw, fallback: 0.0) - floor(finite(seedRaw, fallback: 0.0))

        let thunder = (kind == .thunderstorm && allowThunderFlash) ? 1.0 : 0.0

        return WeatherRenderState(
            kind: kind,
            solarElevationDeg: sun,
            solarAzimuthNorm: solarAzimuthNorm,
            dayWeight: dayWeight,
            twilightWeight: twilightWeight,
            nightWeight: nightWeight,
            lunarPhase: lunarPhase,
            moonVisibility: moonVisibility,
            cloudCover: effectiveCloud,
            stratusRatio: stratusRatio,
            windVectorX: windVectorX,
            windSpeedKmh: windSpeed,
            precipitationKind: precipKind,
            precipitationIntensity: clampUnit(precipIntensity),
            hazeExtinction: hazeExtinction,
            dustIntensity: dustIntensity,
            thunderstormIntensity: thunder,
            deterministicSeed: clampUnit(deterministicSeed)
        )
    }

    /// Computes approximate synodic lunar phase in [0, 1) using J2000 reference new moon (2000-01-06 18:14 UTC).
    static func approximateLunarPhase(date: Date) -> Double {
        let referenceNewMoon: TimeInterval = 947_182_440.0 // 2000-01-06T18:14:00Z
        let synodicMonth: TimeInterval = 29.53058867 * 86_400.0
        let elapsed = date.timeIntervalSince1970 - referenceNewMoon
        let cycles = elapsed / synodicMonth
        let phase = cycles - floor(cycles)
        return phase < 0 ? phase + 1.0 : phase
    }

    private static func smoothstep(_ edge0: Double, _ edge1: Double, _ x: Double) -> Double {
        let safeX = finite(x, fallback: edge0)
        let t = min(1.0, max(0.0, (safeX - edge0) / (edge1 - edge0)))
        return t * t * (3.0 - 2.0 * t)
    }

    private static func finite(_ value: Double, fallback: Double) -> Double {
        value.isFinite ? value : fallback
    }

    private static func finiteOptional(_ value: Double?) -> Double? {
        guard let value, value.isFinite else { return nil }
        return value
    }

    private static func clampUnit(_ value: Double) -> Double {
        min(1.0, max(0.0, finite(value, fallback: 0.0)))
    }

    private static func clamp(_ value: Double, _ lower: Double, _ upper: Double) -> Double {
        min(upper, max(lower, finite(value, fallback: lower)))
    }
}

/// Phase-continuous animation clock that accumulates elapsed time only while running,
/// preventing visual jumps after backgrounding, low-power freeze, or Stage Manager resize.
struct AtmosphereClockState: Equatable, Sendable {
    private(set) var accumulatedSeconds: Double = 0.0
    private(set) var lastResumeDate: Date? = nil
    private(set) var isPaused: Bool = false

    mutating func setPaused(_ paused: Bool, at now: Date = .now) {
        if paused == isPaused { return }
        if paused {
            if let resumed = lastResumeDate {
                accumulatedSeconds += max(0.0, now.timeIntervalSince(resumed))
            }
            lastResumeDate = nil
            isPaused = true
        } else {
            lastResumeDate = now
            isPaused = false
        }
    }

    func elapsed(at date: Date) -> Double {
        if isPaused { return accumulatedSeconds }
        guard let resumed = lastResumeDate else { return accumulatedSeconds }
        return accumulatedSeconds + max(0.0, date.timeIntervalSince(resumed))
    }

    static func running(at now: Date = .now) -> AtmosphereClockState {
        AtmosphereClockState(accumulatedSeconds: 0.0, lastResumeDate: now, isPaused: false)
    }
}

/// Instantaneous lightning sample driven by `StormFlashTimeline`.
struct StormFlashSample: Equatable, Sendable {
    let cloudGlow: Double
    let forkAlpha: Double
    let forkSeed: Double

    static let zero = StormFlashSample(cloudGlow: 0.0, forkAlpha: 0.0, forkSeed: 0.0)
}

/// Deterministic, non-periodic stochastic lightning generator.
///
/// Uses jittered storm cells (`cellPeriod = 9.15s`, `jitterRange = 4.35s`) so
/// consecutive inter-flash intervals vary organically across `[4.8s, 13.5s]`
/// based on flash index + city seed, avoiding a robotic fixed-period strobe.
/// Each flash models a double/triple return-stroke Gaussian decay.
struct StormFlashTimeline: Sendable {
    private static let firstFlashOffset: Double = 2.4
    private static let cellPeriod: Double = 9.15
    private static let jitterRange: Double = 4.35 // 9.15 - 4.35 = 4.80s min, 9.15 + 4.35 = 13.50s max
    private static let flashWindow: Double = 0.68

    func sample(elapsed: Double, seed: Double) -> StormFlashSample {
        Self.sample(elapsed: elapsed, seed: seed)
    }

    static func strikeTime(index: Int, seed: Double) -> Double {
        let safeIndex = max(0, index)
        let safeSeed = seed.isFinite ? (seed - floor(seed)) : 0.0
        let h0 = deterministicHash(index: safeIndex, salt: 11.7, seed: safeSeed)
        return firstFlashOffset + Double(safeIndex) * cellPeriod + jitterRange * h0
    }

    static func sample(elapsed: Double, seed: Double) -> StormFlashSample {
        guard elapsed.isFinite, elapsed >= 0.0 else { return .zero }
        let safeSeed = seed.isFinite ? (seed - floor(seed)) : 0.0
        let shifted = elapsed - firstFlashOffset
        guard shifted >= 0.0 else { return .zero }

        let baseCell = Int(floor(shifted / cellPeriod))
        let candidateStart = max(0, baseCell - 1)
        let candidateEnd = baseCell + 1

        var maxGlow = 0.0
        var maxFork = 0.0
        var activeForkSeed = 0.0

        for idx in candidateStart...candidateEnd {
            let flashStart = strikeTime(index: idx, seed: safeSeed)
            let dt = elapsed - flashStart
            guard dt >= 0.0 && dt <= flashWindow else { continue }

            let h1 = deterministicHash(index: idx, salt: 37.3, seed: safeSeed)
            let h2 = deterministicHash(index: idx, salt: 73.9, seed: safeSeed)

            // Double / triple return-stroke Gaussian envelope
            let t1 = 0.055
            let t2 = 0.165 + 0.045 * h1
            let t3 = 0.310 + 0.060 * h2

            let stroke1 = 0.85 * exp(-pow((dt - t1) / 0.028, 2.0))
            let stroke2 = (0.50 + 0.22 * h1) * exp(-pow((dt - t2) / 0.036, 2.0))
            let stroke3 = (h2 > 0.38) ? (0.34 * h2 * exp(-pow((dt - t3) / 0.045, 2.0))) : 0.0
            let afterglow = 0.20 * exp(-pow((dt - 0.14) / 0.13, 2.0))
            let glow = min(0.95, stroke1 + stroke2 + stroke3 + afterglow)

            // Tighter fork visibility peaking on first two return strokes
            let fork1 = 0.56 * exp(-pow((dt - t1) / 0.022, 2.0))
            let fork2 = 0.32 * exp(-pow((dt - t2) / 0.020, 2.0))
            let fork = min(0.62, (fork1 + fork2) * (0.65 + 0.35 * h2))

            if glow > maxGlow {
                maxGlow = glow
            }
            if fork > maxFork {
                maxFork = fork
                activeForkSeed = Double(idx) * 1.6180339 + deterministicHash(index: idx, salt: 91.1, seed: safeSeed)
            }
        }

        return StormFlashSample(cloudGlow: maxGlow, forkAlpha: maxFork, forkSeed: activeForkSeed)
    }

    private static func deterministicHash(index: Int, salt: Double, seed: Double) -> Double {
        let x = sin(Double(index) * 127.1 + seed * 311.7 + salt * 74.7) * 43758.5453123
        return x - floor(x)
    }
}

/// Adaptive frame-rate and render-resolution tier derived from weather activity,
/// thermal state, Low Power Mode, and explicit pause guards.
enum AtmosphereRenderDemand: Equatable, Sendable {
    case frozen
    case calm
    case activePrecipitation
    case storm

    var preferredFPS: Int {
        switch self {
        case .frozen: return 0
        case .calm: return 24
        case .activePrecipitation: return 45
        case .storm: return 60
        }
    }

    /// Backing-store resolution multiplier in `[0.55, 1.0]`.
    var resolutionScale: Double {
        switch self {
        case .frozen: return 0.55
        case .calm: return 0.75
        case .activePrecipitation: return 0.90
        case .storm: return 1.0
        }
    }

    /// Interval for SwiftUI `TimelineView` particle updates.
    var particleInterval: Double {
        switch self {
        case .frozen: return 1.0 / 24.0
        case .calm: return 1.0 / 24.0
        case .activePrecipitation: return 1.0 / 45.0
        case .storm: return 1.0 / 60.0
        }
    }

    static func resolve(
        renderState: WeatherRenderState?,
        isPaused: Bool,
        isLowPower: Bool = ProcessInfo.processInfo.isLowPowerModeEnabled,
        thermalState: ProcessInfo.ThermalState = ProcessInfo.processInfo.thermalState
    ) -> AtmosphereRenderDemand {
        if isPaused || isLowPower || thermalState == .critical {
            return .frozen
        }
        if thermalState == .serious {
            return .calm
        }

        let base: AtmosphereRenderDemand
        if let state = renderState {
            if state.thunderstormIntensity > 0.01 {
                base = .storm
            } else if state.precipitationKind != .none || state.dustIntensity > 0.1 {
                base = .activePrecipitation
            } else {
                base = .calm
            }
        } else {
            base = .calm
        }

        if thermalState == .fair && base == .storm {
            return .activePrecipitation
        }
        return base
    }
}

/// Shared main-actor clock controller keeping the Metal sky shader and the
/// SwiftUI `WeatherAtmosphere` particle canvas in lockstep phase.
@MainActor
final class AtmosphereClockController {
    static let shared = AtmosphereClockController()

    private(set) var clock: AtmosphereClockState
    private(set) var lastSampledElapsed: Double
    private var pose: WeatherTransport?
    private var transportedUntil = 0.0
    private var stationSeed: Double?

    init(clock: AtmosphereClockState = .running()) {
        self.clock = clock
        self.lastSampledElapsed = clock.elapsed(at: .now)
    }

    var isPaused: Bool { clock.isPaused }

    func setPaused(_ paused: Bool, at now: Date = .now) {
        clock.setPaused(paused, at: now)
        lastSampledElapsed = clock.elapsed(at: now)
    }

    func elapsed(at date: Date = .now) -> Double {
        let value = clock.elapsed(at: date)
        lastSampledElapsed = value
        return value
    }

    /// Both display links sample the same scene. Ignore duplicate/out-of-order
    /// timestamps instead of integrating the Metal and Canvas intervals twice.
    func transport(at date: Date, state: WeatherRenderState?, staticTarget: Bool = false) -> WeatherTransport {
        let elapsed = clock.elapsed(at: date)
        let target = WeatherForcing(state)
        if let pose, stationSeed == state?.deterministicSeed {
            if staticTarget {
                let held = WeatherTransport(flow: target, east: pose.east, down: pose.down)
                self.pose = held
                transportedUntil = max(elapsed, transportedUntil)
                return held
            }
            guard elapsed > transportedUntil else { return pose }
            let dt = min(0.05, elapsed - transportedUntil)
            transportedUntil = elapsed
            let next = pose.step(dt, toward: target)
            self.pose = next
            return next
        }
        stationSeed = state?.deterministicSeed
        transportedUntil = elapsed
        let initial = WeatherTransport(flow: target)
        pose = initial
        return initial
    }

    func stormFlash(at date: Date = .now, seed: Double, intensity: Double) -> StormFlashSample {
        guard !clock.isPaused, intensity.isFinite, intensity > 0.01 else {
            return .zero
        }
        let t = elapsed(at: date)
        let sample = StormFlashTimeline.sample(elapsed: t, seed: seed)
        let scale = min(1.0, max(0.0, intensity))
        return StormFlashSample(
            cloudGlow: sample.cloudGlow * scale,
            forkAlpha: sample.forkAlpha * scale,
            forkSeed: sample.forkSeed
        )
    }
}
