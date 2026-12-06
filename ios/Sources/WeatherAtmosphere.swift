import SwiftUI

// MARK: - Motion guards (Stage Manager + power) — DO NOT REMOVE
// This file owns the full-screen sky/particle motion budget. The A1245891
// stripe tearing came from the Metal physical-sky shader running at device
// refresh (P0 comment below) while Stage Manager animated the window size:
// proxy.size changed every frame and the FBM gradient smeared into vertical
// stripes that persisted after expanding back to fullscreen.
//
// Guards owned here (coordinated with VernierRoot):
// 1. Hard cap: every TimelineView here stays at minimumInterval 1/30 (30Hz).
//    Never "restore" 120Hz for smoothness. The particle clock and the shader
//    clock share this cap so the two layers cannot beat against each other.
// 2. Frozen when not animating: user motion toggle, Reduce Motion, scene
//    background, low power, preview/scrub (external `paused` prop), narrow
//    static-frame width (<360pt, supplied by the prop), and geometry resize
//    (isResizingGeometry, also via the prop). All of these flow through
//    `isPaused`; new pause reasons must be added THERE, not as extra
//    Tasks/animations elsewhere.
// 3. Snapshot lifecycle: while paused, time is FROZEN at pauseDate, not
//    reset to 0 and not advanced by wall clock. On resume, time continues
//    from the frozen instant (no jump). The legacy `isPaused ? 0.0` reset
//    for the sky is intentionally superseded by pauseDate; do not re-add it.
// 4. Low power freezes non-critical motion entirely (no TimelineView ticks,
//    no particle budget loop), it does not merely halve the particle count.
//    The count reduction (26 vs 52) is kept only as a second-order budget
//    for the non-low-power path; the freeze is the real guard.
// 5. Flattening migration (Fig. 2): do NOT add full-screen backdrop blur,
//    heavy shadows, or a second large sky repaint (e.g. a blurred duplicate
//    of the physical sky) behind the flat instrument panels. The flat language
//    is hairline separators + dot-matrix digits on the existing single sky.
//    Any new "glass" must reuse the existing chrome, never sample the sky again.
// 6. Dial/radar rotation must not drive this file. These views read only
//    sky/reading/animate-paused; they never observe dial angle or radar
//    playback position, so turning the dial cannot restart the sky clock.

struct VernierSkyBackdrop: View {
    let sky: OpticalSky
    let animate: Bool
    let paused: Bool

    @Environment(\.accessibilityReduceMotion) private var reduceMotion
    @Environment(\.scenePhase) private var scenePhase
    @State private var isLowPower = ProcessInfo.processInfo.isLowPowerModeEnabled
    @State private var startDate = Date.now
    // GUARD (snapshot lifecycle): freeze elapsed at the moment ANY pause
    // reason becomes true; nil means running. Mirrors WeatherAtmosphere.
    @State private var pauseDate: Date? = nil

    private var isPaused: Bool {
        // GUARD: isLowPower is part of the freeze, not just a budget knob.
        // Adding a pause source here freezes BOTH the TimelineView ticks and
        // the shader elapsed time below.
        !animate || paused || reduceMotion || isLowPower || scenePhase != .active
    }

    private var interval: Double? {
        1.0 / 30.0  // P0: cap at 30Hz always; 120Hz FBM stripes on Stage Manager resize
    }

    var body: some View {
        TimelineView(.animation(minimumInterval: interval, paused: isPaused)) { timeline in
            // GUARD: frozen snapshot while paused. Do NOT use `isPaused ? 0.0`.
            let elapsed: Float = Float((pauseDate ?? timeline.date).timeIntervalSince(startDate))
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
        // GUARD: observe ALL pause reasons (prop + system), not just `paused`.
        .onChange(of: isPaused, initial: true) { _, nowPaused in pauseDate = nowPaused ? Date() : nil }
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

    @State private var pauseDate: Date? = nil
    @State private var isLowPower = ProcessInfo.processInfo.isLowPowerModeEnabled
    @Environment(\.scenePhase) private var phase
    @Environment(\.colorScheme) private var scheme
    @Environment(\.accessibilityReduceMotion) private var reduceMotion

    private var isPaused: Bool {
        // GUARD: keep in lockstep with VernierSkyBackdrop.isPaused above.
        // Low power freezes the particle TimelineView; the 26-particle budget
        // below is only a secondary reduction when NOT frozen.
        !animate || paused || reduceMotion || isLowPower || phase != .active
    }

    var body: some View {
        TimelineView(.animation(minimumInterval: 1.0 / 30.0, paused: isPaused)) { clock in
            Canvas { context, size in
                let kind = AtmosphericKind(reading)
                // GUARD: keep the canonical static pose when motion is OFF
                // (animate/reduceMotion); otherwise frozen-then-live clock.
                // pauseDate is now set for every pause reason, so background/
                // low-power/resize no longer advance particles by wall clock.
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
        // GUARD: freeze on ANY pause reason. Was `of: paused` only, which let
        // background/low-power/resize slip through as wall-clock advances.
        .onChange(of: isPaused, initial: true) { _, nowPaused in pauseDate = nowPaused ? Date() : nil }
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
