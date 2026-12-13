import SwiftUI
#if canImport(UIKit)
import UIKit
#endif

enum AtmosphericKind: String {
    case clearDay = "CLEAR_DAY", partlyCloudyDay = "PARTLY_CLOUDY_DAY", overcast = "OVERCAST"
    case fogHaze = "FOG_HAZE", lightRain = "LIGHT_RAIN", heavyRain = "HEAVY_RAIN"
    case thunderstorm = "THUNDERSTORM", snow = "SNOW", sleet = "SLEET", windyDust = "WINDY_DUST"
    case clearNight = "CLEAR_NIGHT", cloudyNight = "CLOUDY_NIGHT"

    init(_ reading: Reading) {
        let code = reading.code ?? 2
        if (reading.wind ?? 0) >= 38 && (0...3).contains(code) { self = .windyDust; return }
        switch code {
        case 0, 1: self = reading.day ? .clearDay : .clearNight
        case 2: self = reading.day ? .partlyCloudyDay : .cloudyNight
        case 3: self = .overcast
        case 45, 48: self = .fogHaze
        case 51, 53, 55, 56, 57: self = .lightRain
        case 61, 80: self = (reading.rain ?? 0) >= 4 ? .heavyRain : .lightRain
        case 63, 65, 81, 82: self = .heavyRain
        case 66, 67: self = .sleet
        case 71, 73, 75, 77, 85, 86: self = .snow
        case 95, 96, 99: self = .thunderstorm
        default:
            // Unknown WMO code: keep a conservative fallback but make the gap visible.
            if ProcessInfo.processInfo.environment["VERNIER_LOG_ATMOSPHERE"] != nil {
                print("[SkyPalette] Unknown WMO code \(code), using day/night fallback")
            }
            self = reading.day ? .partlyCloudyDay : .cloudyNight
        }
    }
}

struct SkyRGB: Equatable, Sendable {
    var r: Double
    var g: Double
    var b: Double

    init(_ r: Double, _ g: Double, _ b: Double) {
        self.r = r
        self.g = g
        self.b = b
    }

    init(hex: UInt32) {
        self.init(Double((hex >> 16) & 255) / 255, Double((hex >> 8) & 255) / 255, Double(hex & 255) / 255)
    }

    var color: Color { Color(.sRGB, red: r, green: g, blue: b) }
    var luma: Double { 0.2126 * r + 0.7152 * g + 0.0722 * b }
    var luminance: Double {
        func linear(_ c: Double) -> Double { c <= 0.04045 ? c / 12.92 : pow((c + 0.055) / 1.055, 2.4) }
        return 0.2126 * linear(r) + 0.7152 * linear(g) + 0.0722 * linear(b)
    }

    func map(_ transform: (Double) -> Double) -> Self { .init(transform(r), transform(g), transform(b)) }
    func mix(_ other: Self, _ t: Double) -> Self { self * (1 - t) + other * t }

    static func + (a: Self, b: Self) -> Self { .init(a.r + b.r, a.g + b.g, a.b + b.b) }
    static func * (a: Self, weight: Double) -> Self { a.map { $0 * weight } }
    static func * (a: Self, b: Self) -> Self { .init(a.r * b.r, a.g * b.g, a.b * b.b) }
}

private struct SkyWeather {
    let desaturation: Double
    let dim: Double
    let cloud: Double
    let target: SkyRGB
    let night: SkyRGB
    let accent: SkyRGB

    init(_ desat: Double, _ dim: Double, _ cloud: Double, _ r: Double, _ g: Double, _ b: Double,
         _ nr: Double, _ ng: Double, _ nb: Double, _ hex: UInt32) {
        desaturation = desat
        self.dim = dim
        self.cloud = cloud
        target = SkyRGB(r, g, b)
        night = SkyRGB(nr, ng, nb)
        accent = SkyRGB(hex: hex)
    }
}


/// Bounded dynamic-range intent for the physical sky.
///
/// This is deliberately conservative: the sky gradient is always graded to a
/// luminance that remains readable behind white instrument ink, while only a
/// *real* EDR display may receive a bounded highlight peak. An LDR display
/// never gets a fabricated HDR peak; it uses the same safe gradient semantics.
struct VernierDynamicRange: Equatable, Sendable {
    enum Mode: Equatable, Sendable {
        case sdrFallback
        case edrHighlights
    }

    /// White instrument ink must stay readable in text zones even on bright days.
    static let textZoneMaxLuminance: Double = 0.30
    /// EDR is only used when the display has real headroom above SDR white.
    static let minimumPotentialHeadroom: Double = 1.5
    static let minimumCurrentHeadroom: Double = 1.2
    static let maximumHighlightPeak: Double = 4.0
    static let nominalHighlightPeakCap: Double = 3.5
    static let seriousThermalHighlightPeakCap: Double = 1.8

    let potentialHeadroom: Double
    let currentHeadroom: Double
    let supportsEDR: Bool
    let highlightPeak: Double

    var mode: Mode { supportsEDR ? .edrHighlights : .sdrFallback }
    var textZoneMaxLuminance: Double { Self.textZoneMaxLuminance }

    static var sdrFallback: Self {
        Self(potentialHeadroom: 1.0, currentHeadroom: 1.0, supportsEDR: false, highlightPeak: 1.0)
    }

    /// An EDR-capable surface can be requested before the display grants current headroom.
    /// A request alone must not authorize any value above SDR white.
    static func mayRequestEDR(potential: Double, lowPower: Bool, thermal: ProcessInfo.ThermalState) -> Bool {
        potential.isFinite && potential >= minimumPotentialHeadroom && !lowPower && thermal != .critical
    }

    static func resolve(potentialHeadroom: Double, currentHeadroom: Double) -> Self {
        resolve(
            potentialHeadroom: potentialHeadroom,
            currentHeadroom: currentHeadroom,
            isLowPower: false,
            thermalState: .nominal
        )
    }

    static func resolve(
        potentialHeadroom: Double,
        currentHeadroom: Double,
        thermalState: ProcessInfo.ThermalState
    ) -> Self {
        resolve(
            potentialHeadroom: potentialHeadroom,
            currentHeadroom: currentHeadroom,
            isLowPower: false,
            thermalState: thermalState
        )
    }

    static func resolve(
        potentialHeadroom: Double,
        currentHeadroom: Double,
        isLowPower: Bool,
        thermalState: ProcessInfo.ThermalState = .nominal
    ) -> Self {
        guard !isLowPower, thermalState != .critical else {
            return .sdrFallback
        }
        let potential = potentialHeadroom.isFinite ? max(0, potentialHeadroom) : 1.0
        let current = currentHeadroom.isFinite ? max(0, currentHeadroom) : 1.0
        guard potential >= minimumPotentialHeadroom, current >= minimumCurrentHeadroom else {
            return .sdrFallback
        }
        let thermalCap = thermalState == .serious ? seriousThermalHighlightPeakCap : nominalHighlightPeakCap
        let cap = min(maximumHighlightPeak, thermalCap)
        let peak = min(cap, max(1.0, current))
        return Self(
            potentialHeadroom: potential,
            currentHeadroom: current,
            supportsEDR: true,
            highlightPeak: peak
        )
    }

#if canImport(UIKit)
    /// Scene-local EDR resolution reading the screen hosting `window`.
    @MainActor
    static func current(for window: UIWindow?) -> Self {
        guard #available(iOS 16.0, *),
              let screen = window?.windowScene?.screen else {
            return .sdrFallback
        }
        let processInfo = ProcessInfo.processInfo
        return resolve(
            potentialHeadroom: Double(screen.potentialEDRHeadroom),
            currentHeadroom: Double(screen.currentEDRHeadroom),
            isLowPower: processInfo.isLowPowerModeEnabled,
            thermalState: processInfo.thermalState
        )
    }
#endif

    /// Legacy helper for non-view contexts; iterates active foreground `UIWindowScene`s.
    @MainActor
    static func current() -> Self {
#if canImport(UIKit)
        guard #available(iOS 16.0, *) else { return .sdrFallback }
        let scenes = UIApplication.shared.connectedScenes.compactMap { $0 as? UIWindowScene }
        let foregroundScene = scenes.first { $0.activationState == .foregroundActive }
            ?? scenes.first { $0.activationState == .foregroundInactive }
        guard let screen = foregroundScene?.screen else { return .sdrFallback }
        let processInfo = ProcessInfo.processInfo
        return resolve(
            potentialHeadroom: Double(screen.potentialEDRHeadroom),
            currentHeadroom: Double(screen.currentEDRHeadroom),
            isLowPower: processInfo.isLowPowerModeEnabled,
            thermalState: processInfo.thermalState
        )
#else
        return .sdrFallback
#endif
    }
}

struct OpticalSky: Equatable {
    let stops: [SkyRGB]
    let luminance: Double
    let topLuminance: Double
    let bottomLuminance: Double
    let sunElevation: Double
    let sunAnchor: CGPoint
    let cloudCover: Double
    let rainIntensity: Double
    let snowIntensity: Double
    let hazeIntensity: Double
    let isThunderstorm: Bool
    let accent: Color
    let twilight: Bool
    let phase: String

    /// Mid-tone dead zone protection: top sky below 0.48 luminance uses light ink + top scrim.
    var topNeedsLightInk: Bool { topLuminance < 0.48 }

    /// Luminance behind the main instrument text. Uses the actual stops, not
    /// the frame's summary fields, so a bright horizon cannot be hidden by a
    /// still-deep zenith.
    var contentLuminance: Double {
        let mid = stops.count > 2 ? stops[2].luminance : max(topLuminance, bottomLuminance)
        return 0.30 * topLuminance + 0.40 * mid + 0.30 * bottomLuminance
    }

    /// Worst luminance among the vertical band that carries white ink.
    var worstTextLuminance: Double {
        let mid = stops.count > 2 ? stops[2].luminance : 0
        return max(topLuminance, max(mid, bottomLuminance))
    }

    /// Whether the sky/scene should use the dark shell with light ink.
    /// After daylight grading this stays `true` for the deep-blue sunny sky;
    /// only a genuinely bright graded sky moves to dark ink.
    var recommendedDark: Bool {
        if sunElevation < -1, topLuminance < 0.24 { return true }
        if contentLuminance < 0.34 { return true }
        if contentLuminance > 0.46 { return false }
        return topNeedsLightInk
    }

    /// White ink contrast against the worst text-zone luminance.
    var whiteTextContrast: Double {
        Self.luminanceContrast(foregroundLuminance: 1.0, backgroundLuminance: worstTextLuminance)
    }

    static func luminanceContrast(foregroundLuminance: Double, backgroundLuminance: Double) -> Double {
        let fg = foregroundLuminance.isFinite ? min(1, max(0, foregroundLuminance)) : 0
        let bg = backgroundLuminance.isFinite ? min(1, max(0, backgroundLuminance)) : 0
        return (max(fg, bg) + 0.05) / (min(fg, bg) + 0.05)
    }

    /// Contrast after a deep-navy sky scrim. The scrim is a sky-only layer;
    /// it never draws over the instrument itself.
    func whiteTextContrastAfterScrim(_ intensity: Double) -> Double {
        let amount = intensity.isFinite ? min(0.65, max(0, intensity)) : 0
        let effectiveBackground = worstTextLuminance * (1 - amount) + 0.03 * amount
        return Self.luminanceContrast(foregroundLuminance: 1.0, backgroundLuminance: effectiveBackground)
    }

    /// 0 for night skies; a bounded lift for bright day skies that solves for
    /// an effective background luminance of 0.18 (~4.5:1 white-ink contrast)
    /// instead of a fixed percentage, so night remains un-scrimmed.
    var contrastScrimIntensity: Double {
        guard recommendedDark else { return 0.10 }
        let worst = worstTextLuminance
        let target: Double = 0.18
        let scrimLuminance: Double = 0.03
        guard worst > target else { return 0 }
        let amount = (worst - target) / max(0.001, worst - scrimLuminance)
        return min(0.55, max(0, amount))
    }

    var zenithRGB: SkyRGB { stops.first ?? SkyRGB(0.29, 0.46, 0.64) }
    var midRGB: SkyRGB { stops.count > 2 ? stops[2] : zenithRGB }
    var horizonRGB: SkyRGB { stops.count > 4 ? stops[4] : midRGB }
    var sunGlowRGB: SkyRGB {
        twilight ? SkyRGB(1.0, 0.78, 0.56) : SkyRGB(1.0, 0.93, 0.80)
    }

    func gradient(toward next: Self, fraction: Double) -> LinearGradient {
        // Guard: never trap on a short/degenerate stop array.
        guard stops.count >= 6, next.stops.count >= 6 else {
            let fallback = SkyRGB(0.29, 0.46, 0.64)
            let a: Color = (stops.first ?? fallback).color
            let b: Color = (stops.last ?? fallback).color
            return LinearGradient(colors: [a, b], startPoint: .top, endPoint: .bottom)
        }
        let locations = [0.0, 0.22, 0.46, 0.68, 0.86, 1.0]
        let colors = locations.indices.map { i in
            Gradient.Stop(color: stops[i].mix(next.stops[i], fraction).color, location: locations[i])
        }
        return LinearGradient(stops: colors, startPoint: .top, endPoint: .bottom)
    }

    func interpolated(toward next: Self, fraction: Double) -> OpticalSky {
        let t = min(1, max(0, fraction))
        guard t > 0.0001 else { return self }
        guard t < 0.9999 else { return next }
        let mixedStops = zip(stops, next.stops).map { $0.mix($1, t) }
        return OpticalSky(
            stops: mixedStops,
            luminance: luminance + (next.luminance - luminance) * t,
            topLuminance: topLuminance + (next.topLuminance - topLuminance) * t,
            bottomLuminance: bottomLuminance + (next.bottomLuminance - bottomLuminance) * t,
            sunElevation: sunElevation + (next.sunElevation - sunElevation) * t,
            sunAnchor: CGPoint(
                x: sunAnchor.x + (next.sunAnchor.x - sunAnchor.x) * t,
                y: sunAnchor.y + (next.sunAnchor.y - sunAnchor.y) * t
            ),
            cloudCover: cloudCover + (next.cloudCover - cloudCover) * t,
            rainIntensity: rainIntensity + (next.rainIntensity - rainIntensity) * t,
            snowIntensity: snowIntensity + (next.snowIntensity - snowIntensity) * t,
            hazeIntensity: hazeIntensity + (next.hazeIntensity - hazeIntensity) * t,
            isThunderstorm: t < 0.5 ? isThunderstorm : next.isThunderstorm,
            accent: t < 0.5 ? accent : next.accent,
            twilight: t < 0.5 ? twilight : next.twilight,
            phase: t < 0.5 ? phase : next.phase
        )
    }
}

enum SkyPalette {
    private static let day: [SkyRGB] = [
        SkyRGB(0.29, 0.46, 0.64),
        SkyRGB(0.42, 0.58, 0.74),
        SkyRGB(0.57, 0.70, 0.82),
        SkyRGB(0.71, 0.79, 0.87),
        SkyRGB(0.80, 0.85, 0.90),
    ]
    private static let gold: [SkyRGB] = [
        SkyRGB(0.24, 0.34, 0.47),
        SkyRGB(0.38, 0.45, 0.55),
        SkyRGB(0.58, 0.58, 0.60),
        SkyRGB(0.76, 0.65, 0.54),
        SkyRGB(0.82, 0.67, 0.51),
    ]
    private static let blue: [SkyRGB] = [
        SkyRGB(0.08, 0.13, 0.22),
        SkyRGB(0.13, 0.20, 0.31),
        SkyRGB(0.20, 0.28, 0.40),
        SkyRGB(0.31, 0.36, 0.45),
        SkyRGB(0.44, 0.44, 0.47),
    ]
    private static let night: [SkyRGB] = [
        SkyRGB(0.05, 0.08, 0.13),
        SkyRGB(0.07, 0.10, 0.16),
        SkyRGB(0.09, 0.13, 0.20),
        SkyRGB(0.11, 0.15, 0.23),
        SkyRGB(0.13, 0.18, 0.26),
    ]
    private static let mods: [AtmosphericKind: SkyWeather] = [
        .clearDay: SkyWeather(0.00, 1.00, 0.00, 0.80, 0.85, 0.90, 0.95, 1.00, 1.06, 0xFF3B82F6),
        .partlyCloudyDay: SkyWeather(0.18, 0.97, 0.24, 0.76, 0.81, 0.86, 0.96, 1.00, 1.04, 0xFF60A5FA),
        .overcast: SkyWeather(0.74, 0.86, 0.72, 0.65, 0.69, 0.73, 0.95, 0.98, 1.02, 0xFF64748B),
        .fogHaze: SkyWeather(0.64, 0.90, 0.64, 0.75, 0.73, 0.68, 1.04, 1.00, 0.92, 0xFFB48A5A),
        .lightRain: SkyWeather(0.68, 0.68, 0.78, 0.34, 0.42, 0.50, 0.88, 0.98, 1.06, 0xFF7DD3FC),
        .heavyRain: SkyWeather(0.74, 0.50, 0.88, 0.24, 0.30, 0.38, 0.86, 0.94, 1.04, 0xFF93C5FD),
        .thunderstorm: SkyWeather(0.66, 0.38, 0.92, 0.17, 0.21, 0.30, 0.88, 0.92, 1.08, 0xFFA5B4FC),
        .snow: SkyWeather(0.66, 0.95, 0.60, 0.78, 0.83, 0.87, 0.96, 1.02, 1.08, 0xFF7DD3FC),
        .sleet: SkyWeather(0.74, 0.64, 0.80, 0.36, 0.42, 0.49, 0.92, 0.98, 1.05, 0xFFBAE6FD),
        .windyDust: SkyWeather(0.46, 0.82, 0.58, 0.72, 0.65, 0.56, 1.06, 0.98, 0.86, 0xFFD97706),
        .clearNight: SkyWeather(0.06, 1.00, 0.00, 0.10, 0.14, 0.21, 0.95, 1.00, 1.06, 0xFF93C5FD),
        .cloudyNight: SkyWeather(0.46, 0.92, 0.38, 0.15, 0.18, 0.24, 0.96, 0.99, 1.03, 0xFF94A3B8),
    ]

    /// Grade a daylight gradient so white instrument ink keeps a regression
    /// contrast floor across the whole text band. Night skies are returned
    /// unchanged (only sanitized) so this never brightens or muddies them.
    /// Graded stops are capped by `VernierDynamicRange.textZoneMaxLuminance`
    /// for both SDR and EDR; HDR headroom is reserved for localized sun/cloud
    /// highlights by the shader, never for the background behind text.
    static func gradeSkyStops(
        _ stops: [SkyRGB],
        dynamicRange: VernierDynamicRange,
        sunElevation: Double
    ) -> [SkyRGB] {
        let sanitized = stops.map { stop in
            SkyRGB(
                stop.r.isFinite ? min(1, max(0, stop.r)) : 0,
                stop.g.isFinite ? min(1, max(0, stop.g)) : 0,
                stop.b.isFinite ? min(1, max(0, stop.b)) : 0
            )
        }
        guard sunElevation.isFinite, sunElevation >= 0, !sanitized.isEmpty else {
            return sanitized
        }
        let ceiling = dynamicRange.textZoneMaxLuminance
        return sanitized.enumerated().map { index, stop in
            // Lower stops sit behind denser content, so the cap rises only
            // slightly with height fraction instead of jumping to white.
            let heightFraction = sanitized.count > 1
                ? Double(index) / Double(sanitized.count - 1)
                : 0
            let localCeiling = ceiling * (0.86 + 0.14 * heightFraction)
            guard stop.luminance > localCeiling else { return stop }
            let target = max(0.01, localCeiling)
            // Scale in sRGB space by the power that maps the linear luminance
            // just below the ceiling; a second pass absorbs rounding.
            var graded = stop
            for _ in 0..<2 {
                let current = max(0.0001, graded.luminance)
                guard current > target else { break }
                let scale = pow(target / current, 1.0 / 2.4)
                graded = SkyRGB(graded.r * scale, graded.g * scale, graded.b * scale)
            }
            return SkyRGB(
                (graded.r * 255).rounded() / 255,
                (graded.g * 255).rounded() / 255,
                (graded.b * 255).rounded() / 255
            )
        }
    }

    static func frame(
        for city: City,
        reading: Reading,
        dynamicRange: VernierDynamicRange = .sdrFallback
    ) -> OpticalSky {
        let sun = solarElevation(date: reading.time, city: city)
        let kind = AtmosphericKind(reading)
        let model = mods[kind]!
        var wn = 1 - smooth(-10.5, -3.5, sun)
        var wb = smooth(-11, -4.5, sun) * (1 - smooth(-3, 3.5, sun))
        var wg = smooth(-3.5, 2.5, sun) * (1 - smooth(4.5, 14.5, sun))
        var wd = smooth(5, 15, sun)
        let total = max(0.00001, wn + wb + wg + wd)
        wn /= total; wb /= total; wg /= total; wd /= total

        var stops = (0..<5).map { i -> SkyRGB in
            let base = night[i] * wn + blue[i] * wb + gold[i] * wg + day[i] * wd
            let target = model.target * (0.72 + 0.38 * Double(i) / 4)
            let dim = 1 + (model.dim - 1) * (1 - wn * 0.80)
            var rgb = base.mix(target, model.cloud * (1 - wn * 0.72)) * dim
            let luma = rgb.luma
            rgb = rgb.mix(SkyRGB(luma, luma, luma), model.desaturation * 0.55)
            if wn > 0.01 { rgb = rgb * SkyRGB(1, 1, 1).mix(model.night, wn) }
            rgb = rgb.map { min(1, max(0, $0)) }
            if rgb.r > rgb.g && rgb.b > rgb.g { rgb.g = max(rgb.g, min(rgb.r, rgb.b) * 0.94) }
            let hi = max(rgb.r, max(rgb.g, rgb.b))
            let lo = min(rgb.r, min(rgb.g, rgb.b))
            let mid = (hi + lo) * 0.5
            let saturation = (hi - lo) / max(0.0001, 1 - abs(2 * mid - 1))
            if saturation > 0.40 { rgb = SkyRGB(mid, mid, mid).mix(rgb, 0.40 / saturation) }
            return rgb.map { ($0 * 255).rounded() / 255 }
        }

        stops = gradeSkyStops(stops, dynamicRange: dynamicRange, sunElevation: sun)

        let top = (stops[0].luminance + stops[1].luminance) / 2
        let bottom = (stops[3].luminance + stops[4].luminance) / 2
        let illumination = 0.28 * top + 0.44 * stops[2].luminance + 0.28 * bottom
        stops.append(stops[4] * (bottom < 0.24 ? 0.80 : 0.92))
        let phase = sun < -7.8 ? "星夜" : sun <= -1 ? "蓝调时刻" : sun <= 8.5 ? "黄金时刻" : "白昼"
        let twilight = (-7.8...8.5).contains(sun)

        let sunNormY = max(0.12, min(0.76, 0.74 - max(0, sun) / 72.0 * 0.58))
        let sunAnchor = CGPoint(x: twilight ? 0.76 : 0.72, y: sunNormY)
        let rainIntensity: Double = {
            switch kind {
            case .lightRain: return 0.42
            case .heavyRain, .sleet: return 0.78
            case .thunderstorm: return 0.95
            default: return 0.0
            }
        }()
        let snowIntensity: Double = (kind == .snow) ? 0.75 : (kind == .sleet ? 0.35 : 0.0)
        let hazeIntensity: Double = (kind == .fogHaze) ? 0.75 : (kind == .windyDust ? 0.48 : 0.0)

        return OpticalSky(
            stops: stops,
            luminance: illumination,
            topLuminance: top,
            bottomLuminance: bottom,
            sunElevation: sun,
            sunAnchor: sunAnchor,
            cloudCover: model.cloud,
            rainIntensity: rainIntensity,
            snowIntensity: snowIntensity,
            hazeIntensity: hazeIntensity,
            isThunderstorm: kind == .thunderstorm,
            accent: model.accent.color,
            twilight: twilight,
            phase: phase
        )
    }

    private static func solarElevation(date: Date, city: City) -> Double {
        let n = date.timeIntervalSince1970 / 86_400 - 10_957.5
        let radians = Double.pi / 180
        let mean = (280.460 + 0.9856474 * n).truncatingRemainder(dividingBy: 360)
        let anomaly = (357.528 + 0.9856003 * n).truncatingRemainder(dividingBy: 360) * radians
        let longitude = (mean + 1.915 * sin(anomaly) + 0.020 * sin(2 * anomaly)) * radians
        let tilt = (23.439 - 0.0000004 * n) * radians
        let declination = asin(sin(tilt) * sin(longitude))
        let rightAscension = atan2(cos(tilt) * sin(longitude), cos(longitude))
        let sidereal = (280.46061837 + 360.98564736629 * n).truncatingRemainder(dividingBy: 360)
        let angle = (sidereal + city.longitude) * radians - rightAscension
        let latitude = city.latitude * radians
        let sine = sin(latitude) * sin(declination) + cos(latitude) * cos(declination) * cos(angle)
        return asin(min(1, max(-1, sine))) / radians
    }

    private static func smooth(_ from: Double, _ to: Double, _ value: Double) -> Double {
        let x = min(1, max(0, (value - from) / (to - from)))
        return x * x * (3 - 2 * x)
    }
}
