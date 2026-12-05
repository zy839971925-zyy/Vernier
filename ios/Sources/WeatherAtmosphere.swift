import SwiftUI

struct WeatherAtmosphere: View {
    let reading: Reading
    let frame: OpticalSky
    let animate: Bool
    let paused: Bool
    @State private var pauseDate: Date?
    @Environment(\.scenePhase) private var phase
    @Environment(\.colorScheme) private var scheme

    var body: some View {
        TimelineView(.animation(minimumInterval: 1 / 30, paused: !animate || paused || phase != .active)) { clock in
            Canvas { context, size in
                let kind = AtmosphericKind(reading)
                let elapsed = animate ? (pauseDate ?? clock.date).timeIntervalSinceReferenceDate : 2.4
                let width = size.width, height = size.height
                guard width > 1, height > 1 else { return }
                let dark = scheme == .dark
                let ink = dark ? Color.white : Color(red: 0.12, green: 0.17, blue: 0.23)
                let wind = min(0.65, max(0.08, (reading.wind ?? 8) / 40))
                let rain = kind == .lightRain || kind == .heavyRain || kind == .thunderstorm || kind == .sleet

                if rain || kind == .overcast {
                    let opacity = kind == .thunderstorm ? 0.36 : kind == .heavyRain ? 0.29 : 0.19
                    let area = Path(CGRect(x: 0, y: 0, width: width, height: height * 0.44))
                    context.fill(area, with: .linearGradient(
                        Gradient(colors: [Color(red: 0.05, green: 0.08, blue: 0.13).opacity(opacity), .clear]),
                        startPoint: .zero, endPoint: CGPoint(x: 0, y: height * 0.44)
                    ))
                }
                if kind == .clearDay || kind == .partlyCloudyDay || frame.twilight {
                    let sun = CGPoint(x: width * 0.73, y: height * (frame.twilight ? 0.70 : 0.16))
                    let radius = min(width, height) * 0.54
                    let glow = Color(red: 1, green: 0.88, blue: 0.70)
                    context.fill(Path(ellipseIn: CGRect(x: sun.x - radius, y: sun.y - radius,
                                                         width: radius * 2, height: radius * 2)),
                                 with: .radialGradient(Gradient(colors: [glow.opacity(0.25), .clear]),
                                                       center: sun, startRadius: 0, endRadius: radius))
                }
                for i in 0..<48 {
                    let sx = Double((i * 37 + 13) % 97) / 97
                    let sy = Double((i * 53 + 29) % 89) / 89
                    let z = 0.35 + Double((i * 19 + 7) % 17) / 17 * 0.65
                    let angle = Double((i * 23) % 628) / 100
                    switch kind {
                    case .clearNight, .cloudyNight:
                        guard i < (kind == .clearNight ? 38 : 18) else { continue }
                        let star = CGPoint(x: sx * width, y: sy * height * 0.60)
                        let intensity = (0.18 + 0.27 * (0.5 + sin(elapsed * (0.6 + z) + angle) * 0.5)) * z
                        dot(context, center: star, radius: 0.65 + z * 0.60, color: .white.opacity(intensity))
                    case .lightRain, .heavyRain, .thunderstorm, .sleet:
                        let speed = kind == .lightRain ? 0.56 : 0.95
                        let y = fract(sy + elapsed * speed * z) * height
                        let x = fract(sx + elapsed * wind * 0.16 * z) * width
                        let length = 9 + 24 * z
                        var line = Path()
                        line.move(to: CGPoint(x: x, y: y))
                        line.addLine(to: CGPoint(x: x - length * wind * 0.36, y: y - length))
                        context.stroke(line, with: .color(ink.opacity(0.10 + z * 0.17)),
                                       style: StrokeStyle(lineWidth: 0.6 + z * 0.6, lineCap: .round))
                    case .snow, .windyDust:
                        let snow = kind == .snow
                        let y = fract(sy + elapsed * (snow ? 0.08 : 0.022) * z) * height
                        let x = fract(sx + elapsed * wind * (snow ? 0.05 : 0.32) + sin(elapsed + angle) * 0.016) * width
                        dot(context, center: CGPoint(x: x, y: y), radius: 0.9 + z * 1.5,
                            color: (snow ? Color.white : Color.brown).opacity(0.15 + z * 0.27))
                    case .fogHaze, .overcast, .partlyCloudyDay:
                        guard i < 5 else { continue }
                        let center = CGPoint(x: width * fract(sx + elapsed * 0.018 * z), y: height * sy)
                        let radius = max(width, height) * 0.34
                        let rect = CGRect(x: center.x - radius, y: center.y - radius, width: radius * 2, height: radius * 2)
                        context.fill(Path(ellipseIn: rect), with: .radialGradient(
                            Gradient(colors: [Color.white.opacity(kind == .fogHaze ? 0.19 : 0.10), .clear]),
                            center: center, startRadius: 0, endRadius: radius
                        ))
                    case .clearDay:
                        guard i < 8 else { continue }
                        let x = fract(sx + elapsed * 0.012) * width
                        let y = sy * height * 0.65
                        dot(context, center: CGPoint(x: x, y: y), radius: z * 2, color: .white.opacity(0.18))
                    }
                }
            }
        }
        .onChange(of: paused) { _, isPaused in pauseDate = isPaused ? Date() : nil }
        .allowsHitTesting(false)
        .accessibilityHidden(true)
    }

    private func fract(_ value: Double) -> Double { value - floor(value) }

    private func dot(_ context: GraphicsContext, center: CGPoint, radius: CGFloat, color: Color) {
        let rect = CGRect(x: center.x - radius, y: center.y - radius, width: radius * 2, height: radius * 2)
        context.fill(Path(ellipseIn: rect), with: .color(color))
    }
}
