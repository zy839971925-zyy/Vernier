import Foundation

/// Screen-space dynamics, not a model of precipitation measurements.
struct WeatherForcing: Equatable, Sendable {
    let wind: Double
    let speed: Double
    let intensity: Double
    let rain: Double
    let snow: Double

    init(wind: Double, kind: WeatherPrecipitationKind, intensity: Double) {
        let amount = intensity.isFinite ? min(1, max(0, intensity)) : 0
        self.wind = wind.isFinite ? min(1, max(-1, wind)) : 0
        self.intensity = amount
        switch kind {
        case .drizzle: speed = 0.36 + 0.14 * amount
        case .heavyRain: speed = 0.86 + 0.34 * amount
        default: speed = 0.56 + 0.28 * amount
        }
        switch kind {
        case .none, .snow: rain = 0
        case .sleet: rain = 0.44
        default: rain = 1
        }
        snow = kind == .none ? 0 : 1 - rain
    }

    init(_ state: WeatherRenderState?) {
        self.init(wind: state?.windVectorX ?? 0, kind: state?.precipitationKind ?? .none,
                  intensity: state?.precipitationIntensity ?? 0)
    }

    init(blending a: Self, toward b: Self, keeping k: Double) {
        func blend(_ x: Double, _ y: Double) -> Double { y + (x - y) * k }
        wind = blend(a.wind, b.wind)
        speed = blend(a.speed, b.speed)
        intensity = blend(a.intensity, b.intensity)
        rain = blend(a.rain, b.rain)
        snow = blend(a.snow, b.snow)
    }
}

/// Exact exponential integral. Changing the wind after one hour must not
/// instantaneously move a flake through an hour of the new wind.
struct WeatherTransport: Equatable, Sendable {
    let flow: WeatherForcing
    var east = 0.0
    var down = 0.0

    func step(_ dt: Double, toward target: WeatherForcing) -> Self {
        guard dt.isFinite, dt > 0 else { return self }
        let tau = 0.14
        let keep = exp(-dt / tau)
        let area = tau * (1 - keep)
        func travel(_ x: Double, _ y: Double) -> Double { y * dt + (x - y) * area }
        return Self(flow: WeatherForcing(blending: flow, toward: target, keeping: keep),
                    east: east + travel(flow.wind, target.wind),
                    down: down + travel(flow.speed, target.speed))
    }
}
