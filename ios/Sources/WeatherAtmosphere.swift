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
            let elapsed = clockController.elapsed(at: timeline.date)
            let transport = clockController.transport(
                at: timeline.date, state: renderState,
                staticTarget: !animate || reduceMotion || isLowPower || thermalState == .critical
            )
            let flow = transport.flow
            Canvas { context, size in
                let kind = renderState.kind
                let width = size.width
                let height = size.height
                guard width > 1, height > 1 else { return }
                // Do not spend GPU work drawing particles while the page/scene
                // is not visible. Reduce Motion / Low Power still draw 1 static frame.
                guard phase == .active else { return }

                let dark = scheme == .dark
                let ink = dark ? Color.white : Color(red: 0.12, green: 0.17, blue: 0.23)
                let intensity = flow.intensity
                let budget = (isLowPower || thermalState == .serious || thermalState == .critical) ? 28 : 64
                let density = 18.0 + Double(budget - 18) * intensity
                let particleBudget = (flow.rain + flow.snow > 0.004) ? min(budget, Int(ceil(density))) : min(budget, 54)

                // Hoisted gradients (never re-created inside particle loop)
                let sunGlowGradient = Gradient(colors: [
                    Color(red: 1.0, green: 0.94, blue: 0.82).opacity(0.085), .clear
                ])
                let fogGradient = Gradient(colors: [
                    Color.white.opacity(kind == .fogHaze ? 0.12 : 0.065), .clear
                ])
                let groundMistGradient = Gradient(colors: [
                    .clear,
                    ink.opacity((0.045 + 0.055 * intensity) * flow.rain)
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
                if flow.rain > 0.004 {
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

                    if flow.rain + flow.snow > 0.004 {
                        drawHydrometeor(context, size: size, origin: CGPoint(x: sx, y: sy),
                                         z: z, angle: angle, near: layer == 2, elapsed: elapsed,
                                         flow: flow, transport: transport,
                                         visibility: min(1, max(0, (density - Double(i)) / 3)), ink: ink)
                    }

                    switch kind {
                    case .clearNight, .cloudyNight:
                        // Subtle foreground shimmer stars (primary starfield & moon live in Metal sky shader)
                        guard i < (kind == .clearNight ? 20 : 10) else { continue }
                        let star = CGPoint(x: sx * width, y: sy * height * 0.54)
                        let shimmer = (0.14 + 0.22 * (0.5 + sin(elapsed * (0.7 + z) + angle) * 0.5)) * z
                        dot(context, center: star, radius: 0.52 + z * 0.50, color: .white.opacity(shimmer))

                    case .lightRain, .heavyRain, .thunderstorm, .sleet, .snow:
                        break // Liquid and frozen phases share one depth-stable pool above.

                    case .windyDust:
                        // Directional aerosol streaks driven by wind field
                        let y = fract(sy + elapsed * 0.018 * z + sin(elapsed * 0.8 + angle) * 0.006) * height
                        let pad = 14.0 + 26.0 * z
                        let span = Double(width) + 2 * pad
                        let x = fract(sx + transport.east * 0.30 * z * Double(width) / span) * span - pad
                        let streakLen = pad * flow.wind
                        var line = Path()
                        line.move(to: CGPoint(x: x, y: y))
                        line.addLine(to: CGPoint(x: x - streakLen, y: y - 1.5))
                        context.stroke(
                            line,
                            with: .color(Color(red: 0.82, green: 0.67, blue: 0.48).opacity(0.13 + z * 0.19)),
                            style: StrokeStyle(lineWidth: 0.75 + z * 0.78, lineCap: .round)
                        )

                    case .clearDay, .partlyCloudyDay:
                        guard i < 6 else { continue }
                        let radius = 14.0 + z * 28.0
                        let span = Double(width) + 2 * radius
                        let x = fract(sx + transport.east * 0.007 * Double(width) / span) * span - radius
                        let y = (0.10 + sy * 0.55) * height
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
                        let radius = max(width, height) * 0.30
                        let span = Double(width + radius * 2)
                        let x = span * fract(sx + transport.east * 0.011 * z * Double(width) / span)
                        let center = CGPoint(x: x - Double(radius), y: Double(height) * sy)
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

    /// A single particle identity can fade between water and ice. Speed, depth
    /// and the camera aspect all enter the stroke tangent, including on iPad.
    private func drawHydrometeor(
        _ context: GraphicsContext, size: CGSize, origin: CGPoint, z: Double, angle: Double,
        near: Bool, elapsed: Double, flow: WeatherForcing, transport: WeatherTransport,
        visibility: Double, ink: Color
    ) {
        guard visibility > 0 else { return }
        let w = Double(size.width)
        let h = Double(size.height)
        let sx = Double(origin.x)
        let sy = Double(origin.y)
        if flow.rain > 0.003 {
            let weight = max(0.0, min(1.0, (flow.speed - 0.42) / 0.70))
            let length = 3.0 + (9.0 + 23.0 * weight) * z
            // Screen-space Y travel does not depend on changing streak length.
            let travel = h + 44
            let y = fract(sy + transport.down * z) * travel - 2
            let x = fract(sx + transport.east * 0.15 * z) * w
            let slant = length * flow.wind * 0.15 * w / (flow.speed * travel)
            let edge = min(1.0, min(x, w - x) / (abs(slant) + 2.0))
            let alpha = (0.075 + z * 0.225) * (0.68 + 0.32 * weight) * edge
            var line = Path()
            line.move(to: CGPoint(x: x, y: y))
            line.addLine(to: CGPoint(x: x - slant, y: y - length))
            let lineWidth = 0.47 + z * (0.45 + 0.35 * weight)
            context.stroke(line, with: .color(ink.opacity(alpha * flow.rain * visibility)),
                           style: StrokeStyle(lineWidth: lineWidth, lineCap: .round))
        }
        if flow.snow > 0.003 {
            let y = fract(sy + elapsed * (0.036 + 0.086 * z)) * (h + 8) - 4
            let flutter = sin(elapsed * (1.05 + z * 0.75) + angle)
                + 0.37 * sin(2.2 * elapsed + angle * 1.7)
            let sway = flutter * (4.0 + 6.0 * z) / w
            let x = fract(sx + transport.east * 0.060 * z + sway) * w
            let r = 0.76 + z * 1.96
            let edge = min(1.0, min(x, w - x) / (2 * r))
            let alpha = (0.17 + z * 0.35) * flow.snow * edge * visibility
            dot(context, center: CGPoint(x: x, y: y), radius: r, color: Color.white.opacity(alpha))
            if near {
                let spin = angle + elapsed * (0.7 + 0.6 * z)
                let dx = cos(spin) * r * 0.55
                let dy = sin(spin) * r * 0.55
                dot(context, center: CGPoint(x: x + dx, y: y + dy), radius: r * 0.48,
                    color: Color.white.opacity(alpha * 0.55))
            }
        }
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
