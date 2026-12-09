import SwiftUI

// MARK: - Motion guards (Stage Manager + power) — DO NOT REMOVE
// This file owns the full-screen sky/particle motion budget.
// Guards owned here (coordinated with VernierRoot):
// 1. Adaptive cap: `AtmosphereRenderDemand` scales Metal CADisplayLink and
//    particle TimelineView (0 / 24 / 45 / 60 Hz) with calm fallback `1.0 / 30.0`.
// 2. Frozen when not animating: user motion toggle, Reduce Motion, scene
//    background, low power, critical thermal state, preview/scrub (`paused`),
//    narrow width (<360pt), and render-surface resize (`isResizingRenderSurface`).
// 3. Phase-continuous clock (`AtmosphereClockController` + `AtmosphereClockState`):
//    elapsed time accumulates strictly while unpaused so resume never jumps.
// 4. Low power freezes non-critical motion entirely (static 1-frame freeze).
// 5. No full-screen backdrop blur or duplicate sky repaint.
// 6. Dial/radar rotation must not drive this file.

struct VernierSkyBackdrop: View {
    static let calmInterval: Double = 1.0 / 30.0

    let sky: OpticalSky
    let renderState: WeatherRenderState?
    let animate: Bool
    let paused: Bool
    /// Bounded EDR highlight peak hint; real `VernierMetalHostView` resolves scene-local EDR.
    let highlightPeak: Double
    let clockController: AtmosphereClockController

    init(
        sky: OpticalSky,
        renderState: WeatherRenderState?,
        animate: Bool,
        paused: Bool,
        highlightPeak: Double = 1.0,
        clockController: AtmosphereClockController = .shared
    ) {
        self.sky = sky
        self.renderState = renderState
        self.animate = animate
        self.paused = paused
        self.highlightPeak = highlightPeak.isFinite ? highlightPeak : 1.0
        self.clockController = clockController
    }

    @Environment(\.accessibilityReduceMotion) private var reduceMotion
    @Environment(\.scenePhase) private var scenePhase
    @State private var isLowPower = ProcessInfo.processInfo.isLowPowerModeEnabled
    @State private var thermalState = ProcessInfo.processInfo.thermalState

    private var isPaused: Bool {
        !animate || paused || reduceMotion || isLowPower || scenePhase != .active || thermalState == .critical
    }

    var body: some View {
        Group {
            if VernierMetalSkyView.isMetalAvailable {
                VernierMetalSkyView(
                    sky: sky,
                    renderState: renderState,
                    paused: isPaused,
                    clockController: clockController
                )
            } else {
                sky.gradient(toward: sky, fraction: 0.0)
            }
        }
        .ignoresSafeArea(.all)
        .allowsHitTesting(false)
        .accessibilityHidden(true)
        .onChange(of: isPaused, initial: true) { _, nowPaused in
            clockController.setPaused(nowPaused, at: .now)
        }
        .onReceive(NotificationCenter.default.publisher(for: .NSProcessInfoPowerStateDidChange)) { _ in
            isLowPower = ProcessInfo.processInfo.isLowPowerModeEnabled
        }
        .onReceive(NotificationCenter.default.publisher(for: ProcessInfo.thermalStateDidChangeNotification)) { _ in
            thermalState = ProcessInfo.processInfo.thermalState
        }
    }
}

struct WeatherAtmosphere: View {
    static let calmInterval: Double = 1.0 / 30.0

    let reading: Reading
    let frame: OpticalSky
    let renderState: WeatherRenderState
    let animate: Bool
    let paused: Bool
    let clockController: AtmosphereClockController

    init(
        reading: Reading,
        frame: OpticalSky,
        renderState: WeatherRenderState,
        animate: Bool,
        paused: Bool,
        clockController: AtmosphereClockController = .shared
    ) {
        self.reading = reading
        self.frame = frame
        self.renderState = renderState
        self.animate = animate
        self.paused = paused
        self.clockController = clockController
    }

    @State private var isLowPower = ProcessInfo.processInfo.isLowPowerModeEnabled
    @State private var thermalState = ProcessInfo.processInfo.thermalState
    @Environment(\.scenePhase) private var phase
    @Environment(\.colorScheme) private var scheme
    @Environment(\.accessibilityReduceMotion) private var reduceMotion

    private var isPaused: Bool {
        !animate || paused || reduceMotion || isLowPower || phase != .active || thermalState == .critical
    }

    private var renderDemand: AtmosphereRenderDemand {
        AtmosphereRenderDemand.resolve(
            renderState: renderState,
            isPaused: isPaused,
            isLowPower: isLowPower,
            thermalState: thermalState
        )
    }

    var body: some View {
        let demand = renderDemand
        TimelineView(.animation(minimumInterval: demand.particleInterval, paused: isPaused || demand == .frozen)) { timeline in
            Canvas { context, size in
                let kind = renderState.kind
                let elapsed = (animate && !reduceMotion && !isLowPower)
                    ? clockController.elapsed(at: timeline.date)
                    : 2.4
                let width = size.width
                let height = size.height
                guard width > 1, height > 1 else { return }
                // Do not spend GPU work drawing particles while the page/scene
                // is not visible. Reduce Motion / Low Power still draw 1 static frame.
                guard phase == .active else { return }

                let dark = scheme == .dark
                let ink = dark ? Color.white : Color(red: 0.12, green: 0.17, blue: 0.23)
                let windMag = min(0.72, abs(renderState.windVectorX) * 0.72)
                let windDir = renderState.windVectorX >= 0 ? 1.0 : -1.0
                let intensity = renderState.precipitationIntensity
                let baseBudget = intensity > 0 ? Int(20 + 44 * intensity) : 54
                let particleBudget = (isLowPower || thermalState == .serious)
                    ? min(28, baseBudget)
                    : baseBudget

                // Hoisted gradients (never re-created inside particle loop)
                let sunGlowGradient = Gradient(colors: [
                    Color(red: 1.0, green: 0.94, blue: 0.82).opacity(0.085), .clear
                ])
                let fogGradient = Gradient(colors: [
                    Color.white.opacity(kind == .fogHaze ? 0.12 : 0.065), .clear
                ])
                let groundMistGradient = Gradient(colors: [
                    .clear,
                    ink.opacity(0.045 + 0.055 * intensity)
                ])

                // Synced non-periodic distant lightning fork + branch segment
                if renderState.thunderstormIntensity > 0.01 && !isPaused {
                    let flash = clockController.stormFlash(
                        at: timeline.date,
                        seed: renderState.deterministicSeed,
                        intensity: renderState.thunderstormIntensity
                    )
                    if flash.forkAlpha > 0.015 {
                        drawDistantLightningFork(
                            context,
                            size: size,
                            seed: flash.forkSeed,
                            alpha: flash.forkAlpha
                        )
                    }
                }

                // Subtle ground-level rain splash mist curtain
                if kind == .lightRain || kind == .heavyRain || kind == .thunderstorm {
                    let mistHeight = height * (0.09 + 0.06 * intensity)
                    let mistRect = CGRect(x: 0, y: height - mistHeight, width: width, height: mistHeight)
                    context.fill(
                        Path(mistRect),
                        with: .linearGradient(
                            groundMistGradient,
                            startPoint: CGPoint(x: width * 0.5, y: mistRect.minY),
                            endPoint: CGPoint(x: width * 0.5, y: mistRect.maxY)
                        )
                    )
                }

                for i in 0..<particleBudget {
                    let sx = Double((i * 37 + 13) % 97) / 97.0
                    let sy = Double((i * 53 + 29) % 89) / 89.0
                    let layer = i % 3 // 0 = far, 1 = mid, 2 = near parallax curtain
                    let layerDepth = layer == 0 ? 0.40 : (layer == 1 ? 0.70 : 1.0)
                    let z = layerDepth * (0.80 + Double((i * 19 + 7) % 17) / 17.0 * 0.25)
                    let angle = Double((i * 23) % 628) / 100.0

                    switch kind {
                    case .clearNight, .cloudyNight:
                        // Subtle foreground shimmer stars (primary starfield & moon live in Metal sky shader)
                        guard i < (kind == .clearNight ? 20 : 10) else { continue }
                        let star = CGPoint(x: sx * width, y: sy * height * 0.54)
                        let shimmer = (0.14 + 0.22 * (0.5 + sin(elapsed * (0.7 + z) + angle) * 0.5)) * z
                        dot(context, center: star, radius: 0.52 + z * 0.50, color: .white.opacity(shimmer))

                    case .lightRain, .heavyRain, .thunderstorm:
                        // 3-layer parallax rain curtains with wind-slanted streaks
                        let isDrizzle = renderState.precipitationKind == .drizzle
                        let baseSpeed = isDrizzle ? 0.36 : (kind == .lightRain ? 0.58 : 1.02)
                        let y = fract(sy + elapsed * baseSpeed * z) * height
                        let x = fract(sx + elapsed * windMag * windDir * 0.19 * z) * width
                        let length = isDrizzle ? (6.0 + 10.0 * z) : (12.0 + 28.0 * z)
                        let slant = length * windMag * windDir * 0.42
                        var line = Path()
                        line.move(to: CGPoint(x: x, y: y))
                        line.addLine(to: CGPoint(x: x - slant, y: y - length))
                        let baseOpacity = isDrizzle ? (0.06 + z * 0.12) : (0.09 + z * 0.21)
                        let lineWidth = (isDrizzle ? 0.48 : 0.62) + z * 0.56
                        context.stroke(
                            line,
                            with: .color(ink.opacity(baseOpacity)),
                            style: StrokeStyle(lineWidth: lineWidth, lineCap: .round)
                        )

                    case .sleet:
                        // Mixed rain streaks + tumbling ice pellets
                        let isPellet = i.isMultiple(of: 3)
                        let y = fract(sy + elapsed * (isPellet ? 0.44 : 0.78) * z) * height
                        let flutter = isPellet ? sin(elapsed * 2.3 + angle) * 0.008 : 0.0
                        let x = fract(sx + elapsed * windMag * windDir * 0.16 * z + flutter) * width
                        if isPellet {
                            dot(
                                context,
                                center: CGPoint(x: x, y: y),
                                radius: 0.95 + z * 1.15,
                                color: Color.white.opacity(0.20 + z * 0.28)
                            )
                        } else {
                            let length = 10.0 + 18.0 * z
                            var line = Path()
                            line.move(to: CGPoint(x: x, y: y))
                            line.addLine(to: CGPoint(x: x - length * windMag * windDir * 0.34, y: y - length))
                            context.stroke(
                                line,
                                with: .color(ink.opacity(0.10 + z * 0.16)),
                                style: StrokeStyle(lineWidth: 0.62 + z * 0.48, lineCap: .round)
                            )
                        }

                    case .snow:
                        // Aerodynamic snow flakes with depth-scaled size/opacity, gentle rotation/sway & wind drift
                        let fallSpeed = 0.052 + 0.048 * z
                        let y = fract(sy + elapsed * fallSpeed) * height
                        let sway = sin(elapsed * (1.05 + z * 0.75) + angle) * (0.015 + 0.012 * (1.0 - z * 0.5))
                        let x = fract(sx + elapsed * windMag * windDir * 0.065 * z + sway) * width
                        let r = 0.85 + z * 1.85
                        let alpha = 0.16 + z * 0.34
                        let spin = angle + elapsed * (0.7 + 0.6 * z) * (i.isMultiple(of: 2) ? 1.0 : -1.0)
                        let dx = cos(spin) * r * 0.55
                        let dy = sin(spin) * r * 0.55
                        dot(context, center: CGPoint(x: x, y: y), radius: r, color: Color.white.opacity(alpha))
                        if layer == 2 {
                            // Subtle aerodynamic shimmer highlight on foreground flakes
                            dot(context, center: CGPoint(x: x + dx, y: y + dy), radius: r * 0.48, color: Color.white.opacity(alpha * 0.55))
                        }

                    case .windyDust:
                        // Directional aerosol streaks driven by wind field
                        let y = fract(sy + elapsed * 0.018 * z + sin(elapsed * 0.8 + angle) * 0.006) * height
                        let x = fract(sx + elapsed * windMag * windDir * 0.42 * z) * width
                        let streakLen = 14.0 + 26.0 * z * windMag
                        var line = Path()
                        line.move(to: CGPoint(x: x, y: y))
                        line.addLine(to: CGPoint(x: x - streakLen * windDir, y: y - 1.5))
                        context.stroke(
                            line,
                            with: .color(Color(red: 0.82, green: 0.67, blue: 0.48).opacity(0.13 + z * 0.19)),
                            style: StrokeStyle(lineWidth: 0.75 + z * 0.78, lineCap: .round)
                        )

                    case .clearDay, .partlyCloudyDay:
                        guard i < 6 else { continue }
                        let x = fract(sx + elapsed * 0.007 * windDir) * width
                        let y = (0.10 + sy * 0.55) * height
                        let radius = 14.0 + z * 28.0
                        let rect = CGRect(x: x - radius, y: y - radius, width: radius * 2.0, height: radius * 2.0)
                        context.fill(
                            Path(ellipseIn: rect),
                            with: .radialGradient(
                                sunGlowGradient,
                                center: CGPoint(x: x, y: y),
                                startRadius: 0,
                                endRadius: radius
                            )
                        )

                    case .fogHaze, .overcast:
                        guard i < 5 else { continue }
                        let center = CGPoint(
                            x: width * fract(sx + elapsed * 0.011 * windDir * z),
                            y: height * sy
                        )
                        let radius = max(width, height) * 0.30
                        let rect = CGRect(x: center.x - radius, y: center.y - radius, width: radius * 2.0, height: radius * 2.0)
                        context.fill(
                            Path(ellipseIn: rect),
                            with: .radialGradient(
                                fogGradient,
                                center: center,
                                startRadius: 0,
                                endRadius: radius
                            )
                        )
                    }
                }
            }
        }
        .onChange(of: isPaused, initial: true) { _, nowPaused in
            clockController.setPaused(nowPaused, at: .now)
        }
        .onReceive(NotificationCenter.default.publisher(for: .NSProcessInfoPowerStateDidChange)) { _ in
            isLowPower = ProcessInfo.processInfo.isLowPowerModeEnabled
        }
        .onReceive(NotificationCenter.default.publisher(for: ProcessInfo.thermalStateDidChangeNotification)) { _ in
            thermalState = ProcessInfo.processInfo.thermalState
        }
        .ignoresSafeArea(.all)
        .allowsHitTesting(false)
        .accessibilityHidden(true)
    }

    private func drawDistantLightningFork(_ context: GraphicsContext, size: CGSize, seed: Double, alpha: Double) {
        let baseX = size.width * (0.20 + fract(sin(seed * 91.7) * 43758.5) * 0.60)
        var x = baseX
        var y = size.height * 0.04

        var mainPath = Path()
        mainPath.move(to: CGPoint(x: x, y: y))

        var branchPath = Path()
        var branchOrigin = CGPoint.zero
        let branchSegment = 2 + Int(fract(sin(seed * 47.3) * 1931.7) * 3.0)

        for seg in 1...6 {
            let jitter = (fract(sin((seed + Double(seg)) * 78.233) * 19341.3) - 0.5) * 30.0
            x += jitter
            y += size.height * 0.044
            mainPath.addLine(to: CGPoint(x: x, y: y))
            if seg == branchSegment {
                branchOrigin = CGPoint(x: x, y: y)
            }
        }

        // Secondary forked branch segment
        if branchOrigin != .zero {
            var bx = branchOrigin.x
            var by = branchOrigin.y
            let branchSign = fract(sin(seed * 113.1) * 9187.3) > 0.5 ? 1.0 : -1.0
            branchPath.move(to: branchOrigin)
            for bseg in 1...3 {
                let bJitter = (fract(sin((seed + Double(bseg) * 3.1) * 54.17) * 12345.6) * 16.0 + 8.0) * branchSign
                bx += bJitter
                by += size.height * 0.036
                branchPath.addLine(to: CGPoint(x: bx, y: by))
            }
        }

        let boltColor = Color(red: 0.86, green: 0.92, blue: 1.0)
        // Soft outer corona glow
        context.stroke(
            mainPath,
            with: .color(boltColor.opacity(alpha * 0.35)),
            style: StrokeStyle(lineWidth: 3.6, lineCap: .round, lineJoin: .round)
        )
        // Core bolt
        context.stroke(
            mainPath,
            with: .color(boltColor.opacity(alpha)),
            style: StrokeStyle(lineWidth: 1.35, lineCap: .round, lineJoin: .round)
        )
        if !branchPath.isEmpty {
            context.stroke(
                branchPath,
                with: .color(boltColor.opacity(alpha * 0.72)),
                style: StrokeStyle(lineWidth: 0.95, lineCap: .round, lineJoin: .round)
            )
        }
    }

    private func fract(_ value: Double) -> Double { value - floor(value) }

    private func dot(_ context: GraphicsContext, center: CGPoint, radius: CGFloat, color: Color) {
        let rect = CGRect(x: center.x - radius, y: center.y - radius, width: radius * 2.0, height: radius * 2.0)
        context.fill(Path(ellipseIn: rect), with: .color(color))
    }
}
