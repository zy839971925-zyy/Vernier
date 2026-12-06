import SwiftUI

struct VernierSkyBackdrop: View {
    let sky: OpticalSky
    let animate: Bool
    let paused: Bool

    @Environment(\.accessibilityReduceMotion) private var reduceMotion
    @Environment(\.scenePhase) private var scenePhase
    @State private var isLowPower = ProcessInfo.processInfo.isLowPowerModeEnabled
    @State private var startDate = Date.now

    private var isPaused: Bool {
        !animate || paused || reduceMotion || scenePhase != .active
    }

    private var interval: Double? {
        1.0 / 30.0  // P0: cap at 30Hz always; 120Hz FBM stripes on Stage Manager resize
    }

    var body: some View {
        TimelineView(.animation(minimumInterval: interval, paused: isPaused)) { timeline in
            let elapsed: Float = isPaused ? 0.0 : Float(timeline.date.timeIntervalSince(startDate))
            let dayWeight: Float = Float(max(0.0, min(1.0, (sky.sunElevation + 8.0) / 18.0)))
            let thunder: Float = sky.isThunderstorm
                ? Float(max(0.0, pow(max(0.0, sin(Double(elapsed) * 0.85) * sin(Double(elapsed) * 2.3)), 14.0)))
                : 0.0

            Rectangle()
                .fill(.black)
                .visualEffect { content, proxy in
                    content.colorEffect(
                        ShaderLibrary.vernierPhysicalSky(
                            .float2(CGSize(width: max(1, proxy.size.width), height: max(1, proxy.size.height))),
                            .float(elapsed),
                            .float2(Float(sky.sunAnchor.x), Float(sky.sunAnchor.y)),
                            .float3(Float(sky.zenithRGB.r), Float(sky.zenithRGB.g), Float(sky.zenithRGB.b)),
                            .float3(Float(sky.midRGB.r), Float(sky.midRGB.g), Float(sky.midRGB.b)),
                            .float3(Float(sky.horizonRGB.r), Float(sky.horizonRGB.g), Float(sky.horizonRGB.b)),
                            .float3(Float(sky.sunGlowRGB.r), Float(sky.sunGlowRGB.g), Float(sky.sunGlowRGB.b)),
                            .float(Float(sky.cloudCover)),
                            .float(Float(sky.hazeIntensity)),
                            .float(thunder),
                            .float(dayWeight)
                        )
                    )
                }
        }
        .ignoresSafeArea(.all)
        .allowsHitTesting(false)
        .accessibilityHidden(true)
        .onReceive(NotificationCenter.default.publisher(for: .NSProcessInfoPowerStateDidChange)) { _ in
            isLowPower = ProcessInfo.processInfo.isLowPowerModeEnabled
        }
    }
}

struct WeatherAtmosphere: View {
    let reading: Reading
    let frame: OpticalSky
    let animate: Bool
    let paused: Bool

    @State private var pauseDate: Date?
    @State private var isLowPower = ProcessInfo.processInfo.isLowPowerModeEnabled
    @Environment(\.scenePhase) private var phase
    @Environment(\.colorScheme) private var scheme
    @Environment(\.accessibilityReduceMotion) private var reduceMotion

    private var isPaused: Bool {
        !animate || paused || reduceMotion || phase != .active
    }

    var body: some View {
        TimelineView(.animation(minimumInterval: 1.0 / 30.0, paused: isPaused)) { clock in
            Canvas { context, size in
                let kind = AtmosphericKind(reading)
                let elapsed = animate && !reduceMotion ? (pauseDate ?? clock.date).timeIntervalSinceReferenceDate : 2.4
                let width = size.width, height = size.height
                guard width > 1, height > 1 else { return }

                let dark = scheme == .dark
                let ink = dark ? Color.white : Color(red: 0.12, green: 0.17, blue: 0.23)
                let wind = min(0.65, max(0.08, (reading.wind ?? 8) / 40))
                let particleBudget = isLowPower ? 26 : 52

                for i in 0..<particleBudget {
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
                        let length = 10 + 24 * z
                        var line = Path()
                        line.move(to: CGPoint(x: x, y: y))
                        line.addLine(to: CGPoint(x: x - length * wind * 0.36, y: y - length))
                        context.stroke(line, with: .color(ink.opacity(0.11 + z * 0.18)),
                                       style: StrokeStyle(lineWidth: 0.65 + z * 0.6, lineCap: .round))

                    case .snow, .windyDust:
                        let snow = kind == .snow
                        let y = fract(sy + elapsed * (snow ? 0.08 : 0.022) * z) * height
                        let x = fract(sx + elapsed * wind * (snow ? 0.05 : 0.32) + sin(elapsed + angle) * 0.016) * width
                        dot(context, center: CGPoint(x: x, y: y), radius: 0.9 + z * 1.5,
                            color: (snow ? Color.white : Color.brown).opacity(0.16 + z * 0.28))

                    case .clearDay, .partlyCloudyDay:
                        // Subtle solar bokeh orbs matching Android atmospheric optics
                        guard i < 6 else { continue }
                        let x = fract(sx + elapsed * 0.008) * width
                        let y = (0.10 + sy * 0.55) * height
                        let radius = 14 + z * 28
                        let rect = CGRect(x: x - radius, y: y - radius, width: radius * 2, height: radius * 2)
                        context.fill(Path(ellipseIn: rect), with: .radialGradient(
                            Gradient(colors: [Color(red: 1.0, green: 0.94, blue: 0.82).opacity(0.10), .clear]),
                            center: CGPoint(x: x, y: y), startRadius: 0, endRadius: radius
                        ))

                    case .fogHaze, .overcast:
                        guard i < 4 else { continue }
                        let center = CGPoint(x: width * fract(sx + elapsed * 0.012 * z), y: height * sy)
                        let radius = max(width, height) * 0.30
                        let rect = CGRect(x: center.x - radius, y: center.y - radius, width: radius * 2, height: radius * 2)
                        context.fill(Path(ellipseIn: rect), with: .radialGradient(
                            Gradient(colors: [Color.white.opacity(kind == .fogHaze ? 0.14 : 0.08), .clear]),
                            center: center, startRadius: 0, endRadius: radius
                        ))
                    }
                }
            }
        }
        .onChange(of: paused) { _, isNowPaused in pauseDate = isNowPaused ? Date() : nil }
        .onReceive(NotificationCenter.default.publisher(for: .NSProcessInfoPowerStateDidChange)) { _ in
            isLowPower = ProcessInfo.processInfo.isLowPowerModeEnabled
        }
        .ignoresSafeArea(.all)
        .allowsHitTesting(false)
        .accessibilityHidden(true)
    }

    private func fract(_ value: Double) -> Double { value - floor(value) }

    private func dot(_ context: GraphicsContext, center: CGPoint, radius: CGFloat, color: Color) {
        let rect = CGRect(x: center.x - radius, y: center.y - radius, width: radius * 2, height: radius * 2)
        context.fill(Path(ellipseIn: rect), with: .color(color))
    }
}
