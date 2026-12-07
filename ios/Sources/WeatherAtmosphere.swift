import SwiftUI

// MARK: - Motion guards (Stage Manager + power) — DO NOT REMOVE
// This file owns the full-screen sky/particle motion budget.
// Guards owned here (coordinated with VernierRoot):
// 1. Hard cap: every TimelineView here stays at minimumInterval 1/30 (30Hz).
// 2. Frozen when not animating: user motion toggle, Reduce Motion, scene
//    background, low power, preview/scrub (external `paused` prop), narrow
//    static-frame width (<360pt, supplied by the prop), and render-surface resize
//    (`isResizingRenderSurface`, also via the prop). All flow through `isPaused`.
// 3. Phase-continuous clock (`AtmosphereClockState`): elapsed time accumulates
//    strictly while unpaused so resume never jumps in phase.
// 4. Low power freezes non-critical motion entirely (no TimelineView ticks).
// 5. No full-screen backdrop blur or duplicate sky repaint.
// 6. Dial/radar rotation must not drive this file.

struct VernierSkyBackdrop: View {
    let sky: OpticalSky
    let renderState: WeatherRenderState?
    let animate: Bool
    let paused: Bool
    /// Bounded EDR highlight peak from a real display query; 1.0 = safe SDR.
    let highlightPeak: Double

    init(
        sky: OpticalSky,
        renderState: WeatherRenderState?,
        animate: Bool,
        paused: Bool,
        highlightPeak: Double = 1.0
    ) {
        self.sky = sky
        self.renderState = renderState
        self.animate = animate
        self.paused = paused
        self.highlightPeak = highlightPeak.isFinite ? highlightPeak : 1.0
    }

    @Environment(\.accessibilityReduceMotion) private var reduceMotion
    @Environment(\.scenePhase) private var scenePhase
    @State private var isLowPower = ProcessInfo.processInfo.isLowPowerModeEnabled
    @State private var clock = AtmosphereClockState.running()

    private var isPaused: Bool {
        !animate || paused || reduceMotion || isLowPower || scenePhase != .active
    }

    private var interval: Double? {
        1.0 / 30.0  // Hard 30Hz cap: prevents Stage Manager GPU stripe tearing
    }

    var body: some View {
        TimelineView(.animation(minimumInterval: interval, paused: isPaused)) { timeline in
            let elapsed = Float(clock.elapsed(at: timeline.date))
            let dayWeight = Float(renderState?.dayWeight ?? max(0.0, min(1.0, (sky.sunElevation + 8.0) / 18.0)))
            let nightWeight = Float(renderState?.nightWeight ?? max(0.0, min(1.0, (-2.0 - sky.sunElevation) / 8.0)))
            let cloudCover = Float(renderState?.cloudCover ?? sky.cloudCover)
            let stratusRatio = Float(renderState?.stratusRatio ?? 0.5)
            let windVectorX = Float(renderState?.windVectorX ?? 0.25)
            let hazeIntensity = Float(renderState?.hazeExtinction ?? sky.hazeIntensity)
            let lunarPhase = Float(renderState?.lunarPhase ?? 0.35)
            let moonVisibility = Float(renderState?.moonVisibility ?? 0.0)
            let finiteHighlightPeak = highlightPeak.isFinite ? highlightPeak : 1.0
            let safeHighlightPeak = Float(max(1.0, min(4.0, finiteHighlightPeak)))
            let thunderAllowed = (renderState?.thunderstormIntensity ?? 0) > 0.01 && !isPaused
            let thunder: Float = thunderAllowed
                ? Float(restrainedThunderPulse(elapsed: Double(elapsed)))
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
                            .float(cloudCover),
                            .float(stratusRatio),
                            .float(windVectorX),
                            .float(hazeIntensity),
                            .float(thunder),
                            .float(dayWeight),
                            .float(nightWeight),
                            .float(lunarPhase),
                            .float(moonVisibility),
                            .float(safeHighlightPeak)
                        )
                    )
                }
        }
        .ignoresSafeArea(.all)
        .allowsHitTesting(false)
        .accessibilityHidden(true)
        .onChange(of: isPaused, initial: true) { _, nowPaused in
            clock.setPaused(nowPaused, at: .now)
        }
        .onReceive(NotificationCenter.default.publisher(for: .NSProcessInfoPowerStateDidChange)) { _ in
            isLowPower = ProcessInfo.processInfo.isLowPowerModeEnabled
        }
    }

    /// Low-frequency, non-strobing cloud-internal illumination pulse (~7.8s cycle).
    private func restrainedThunderPulse(elapsed: Double) -> Double {
        let cycle = elapsed.truncatingRemainder(dividingBy: 7.8)
        guard cycle >= 0.0 && cycle <= 0.42 else { return 0.0 }
        let primary = exp(-pow((cycle - 0.11) / 0.06, 2.0))
        let echo = 0.48 * exp(-pow((cycle - 0.28) / 0.07, 2.0))
        return min(0.85, primary + echo)
    }
}

struct WeatherAtmosphere: View {
    let reading: Reading
    let frame: OpticalSky
    let renderState: WeatherRenderState
    let animate: Bool
    let paused: Bool

    @State private var clock = AtmosphereClockState.running()
    @State private var isLowPower = ProcessInfo.processInfo.isLowPowerModeEnabled
    @Environment(\.scenePhase) private var phase
    @Environment(\.colorScheme) private var scheme
    @Environment(\.accessibilityReduceMotion) private var reduceMotion

    private var isPaused: Bool {
        !animate || paused || reduceMotion || isLowPower || phase != .active
    }

    var body: some View {
        TimelineView(.animation(minimumInterval: 1.0 / 30.0, paused: isPaused)) { timeline in
            Canvas { context, size in
                let kind = renderState.kind
                let elapsed = (animate && !reduceMotion) ? clock.elapsed(at: timeline.date) : 2.4
                let width = size.width, height = size.height
                guard width > 1, height > 1 else { return }
                // Do not spend GPU work drawing particles while the page/scene
                // is not visible. Reduce Motion still draws one static frame.
                guard phase == .active else { return }

                let dark = scheme == .dark
                let ink = dark ? Color.white : Color(red: 0.12, green: 0.17, blue: 0.23)
                let windMag = min(0.68, abs(renderState.windVectorX) * 0.68)
                let windDir = renderState.windVectorX >= 0 ? 1.0 : -1.0
                let intensity = renderState.precipitationIntensity
                let particleBudget = isLowPower ? 26 : (intensity > 0 ? Int(16 + 40 * intensity) : 56)
                // Hoisted gradients (previously re-created per particle per frame).
                let sunGlowGradient = Gradient(colors: [
                    Color(red: 1.0, green: 0.94, blue: 0.82).opacity(0.09), .clear
                ])
                let fogGradient = Gradient(colors: [
                    Color.white.opacity(kind == .fogHaze ? 0.13 : 0.07), .clear
                ])

                // Restrained distant procedural lightning branch for thunderstorms
                if renderState.thunderstormIntensity > 0.01 && !isPaused {
                    let cycle = elapsed.truncatingRemainder(dividingBy: 7.8)
                    if cycle > 0.06 && cycle < 0.24 {
                        let alpha = exp(-pow((cycle - 0.12) / 0.045, 2.0)) * 0.42
                        drawDistantLightningFork(context, size: size, seed: floor(elapsed / 7.8), alpha: alpha)
                    }
                }

                for i in 0..<particleBudget {
                    let sx = Double((i * 37 + 13) % 97) / 97.0
                    let sy = Double((i * 53 + 29) % 89) / 89.0
                    let z = 0.35 + Double((i * 19 + 7) % 17) / 17.0 * 0.65
                    let angle = Double((i * 23) % 628) / 100.0

                    switch kind {
                    case .clearNight, .cloudyNight:
                        // Subtle foreground shimmer stars (primary starfield & moon live in Metal sky shader)
                        guard i < (kind == .clearNight ? 20 : 10) else { continue }
                        let star = CGPoint(x: sx * width, y: sy * height * 0.54)
                        let intensity = (0.14 + 0.24 * (0.5 + sin(elapsed * (0.7 + z) + angle) * 0.5)) * z
                        dot(context, center: star, radius: 0.55 + z * 0.55, color: .white.opacity(intensity))

                    case .lightRain, .heavyRain, .thunderstorm:
                        let isDrizzle = renderState.precipitationKind == .drizzle
                        let speed = isDrizzle ? 0.38 : (kind == .lightRain ? 0.58 : 1.02)
                        let y = fract(sy + elapsed * speed * z) * height
                        let x = fract(sx + elapsed * windMag * windDir * 0.18 * z) * width
                        let length = isDrizzle ? (6 + 10 * z) : (12 + 26 * z)
                        var line = Path()
                        line.move(to: CGPoint(x: x, y: y))
                        line.addLine(to: CGPoint(x: x - length * windMag * windDir * 0.38, y: y - length))
                        let opacity = isDrizzle ? (0.08 + z * 0.13) : (0.12 + z * 0.20)
                        context.stroke(line, with: .color(ink.opacity(opacity)),
                                       style: StrokeStyle(lineWidth: (isDrizzle ? 0.55 : 0.72) + z * 0.58, lineCap: .round))

                    case .sleet:
                        // Mixed rain streaks + ice pellets
                        let isPellet = i.isMultiple(of: 3)
                        let y = fract(sy + elapsed * (isPellet ? 0.42 : 0.78) * z) * height
                        let x = fract(sx + elapsed * windMag * windDir * 0.15 * z + (isPellet ? sin(elapsed * 2.1 + angle) * 0.008 : 0)) * width
                        if isPellet {
                            dot(context, center: CGPoint(x: x, y: y), radius: 1.0 + z * 1.1,
                                color: Color.white.opacity(0.22 + z * 0.28))
                        } else {
                            let length = 10 + 18 * z
                            var line = Path()
                            line.move(to: CGPoint(x: x, y: y))
                            line.addLine(to: CGPoint(x: x - length * windMag * windDir * 0.32, y: y - length))
                            context.stroke(line, with: .color(ink.opacity(0.11 + z * 0.16)),
                                           style: StrokeStyle(lineWidth: 0.65 + z * 0.5, lineCap: .round))
                        }

                    case .snow:
                        // Gravity + aerodynamic drag + sinusoidal turbulence flutter
                        let fallSpeed = 0.055 + 0.045 * z
                        let y = fract(sy + elapsed * fallSpeed) * height
                        let sway = sin(elapsed * (1.1 + z * 0.7) + angle) * (0.014 + 0.012 * (1.0 - z))
                        let x = fract(sx + elapsed * windMag * windDir * 0.05 + sway) * width
                        let r = 0.85 + z * 1.75
                        dot(context, center: CGPoint(x: x, y: y), radius: r,
                            color: Color.white.opacity(0.18 + z * 0.34))

                    case .windyDust:
                        // Directional aerosol streaks driven by wind field
                        let y = fract(sy + elapsed * 0.018 * z + sin(elapsed * 0.8 + angle) * 0.006) * height
                        let x = fract(sx + elapsed * windMag * windDir * 0.42 * z) * width
                        let streakLen = 14 + 26 * z * windMag
                        var line = Path()
                        line.move(to: CGPoint(x: x, y: y))
                        line.addLine(to: CGPoint(x: x - streakLen * windDir, y: y - 1.5))
                        context.stroke(line, with: .color(Color(red: 0.82, green: 0.67, blue: 0.48).opacity(0.14 + z * 0.20)),
                                       style: StrokeStyle(lineWidth: 0.8 + z * 0.8, lineCap: .round))

                    case .clearDay, .partlyCloudyDay:
                        guard i < 6 else { continue }
                        let x = fract(sx + elapsed * 0.007 * windDir) * width
                        let y = (0.10 + sy * 0.55) * height
                        let radius = 14 + z * 28
                        let rect = CGRect(x: x - radius, y: y - radius, width: radius * 2, height: radius * 2)
                        // Radial gradients are rotationally symmetric; the
                        // horizontal center drift above encodes downwind wind.
                        context.fill(Path(ellipseIn: rect), with: .radialGradient(
                            sunGlowGradient,
                            center: CGPoint(x: x, y: y), startRadius: 0, endRadius: radius
                        ))

                    case .fogHaze, .overcast:
                        guard i < 5 else { continue }
                        let center = CGPoint(x: width * fract(sx + elapsed * 0.011 * windDir * z), y: height * sy)
                        let radius = max(width, height) * 0.30
                        let rect = CGRect(x: center.x - radius, y: center.y - radius, width: radius * 2, height: radius * 2)
                        context.fill(Path(ellipseIn: rect), with: .radialGradient(
                            fogGradient,
                            center: center, startRadius: 0, endRadius: radius
                        ))
                    }
                }
            }
        }
        .onChange(of: isPaused, initial: true) { _, nowPaused in
            clock.setPaused(nowPaused, at: .now)
        }
        .onReceive(NotificationCenter.default.publisher(for: .NSProcessInfoPowerStateDidChange)) { _ in
            isLowPower = ProcessInfo.processInfo.isLowPowerModeEnabled
        }
        .ignoresSafeArea(.all)
        .allowsHitTesting(false)
        .accessibilityHidden(true)
    }

    private func drawDistantLightningFork(_ context: GraphicsContext, size: CGSize, seed: Double, alpha: Double) {
        let baseX = size.width * (0.24 + fract(sin(seed * 91.7) * 43758.5) * 0.52)
        var x = baseX
        var y = size.height * 0.04
        var path = Path()
        path.move(to: CGPoint(x: x, y: y))
        for seg in 1...6 {
            let jitter = (fract(sin((seed + Double(seg)) * 78.233) * 19341.3) - 0.5) * 28.0
            x += jitter
            y += size.height * 0.048
            path.addLine(to: CGPoint(x: x, y: y))
        }
        context.stroke(path, with: .color(Color(red: 0.84, green: 0.90, blue: 1.0).opacity(alpha)),
                       style: StrokeStyle(lineWidth: 1.35, lineCap: .round, lineJoin: .round))
    }

    private func fract(_ value: Double) -> Double { value - floor(value) }

    private func dot(_ context: GraphicsContext, center: CGPoint, radius: CGFloat, color: Color) {
        let rect = CGRect(x: center.x - radius, y: center.y - radius, width: radius * 2, height: radius * 2)
        context.fill(Path(ellipseIn: rect), with: .color(color))
    }
}
