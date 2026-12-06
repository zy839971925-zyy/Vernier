import SwiftUI

enum VernierPalette {
    static func signalOrange(for scheme: ColorScheme) -> Color {
        scheme == .dark
            ? Color(red: 1.0, green: 0.35, blue: 0.21)
            : Color(red: 0.85, green: 0.27, blue: 0.18)
    }
}

// MARK: - Chrome Layer: Liquid Glass (iOS 26+) / UltraThin Fallback (iOS 17-25)

private struct VernierGlassChromeModifier<S: InsettableShape>: ViewModifier {
    let shape: S
    let tint: Color?
    let interactive: Bool

    @AppStorage("vernier.glass") private var glass = true
    @AppStorage("vernier.glassLevel") private var glassLevel = "soft"
    @Environment(\.accessibilityReduceTransparency) private var reduceTransparency
    @Environment(\.colorSchemeContrast) private var contrast
    @Environment(\.colorScheme) private var colorScheme

    func body(content: Content) -> some View {
        if reduceTransparency || !glass {
            content
                .foregroundStyle(.primary)
                .background(shape.fill(Color(uiColor: .secondarySystemGroupedBackground)))
                .overlay(
                    shape.strokeBorder(
                        Color.primary.opacity(contrast == .increased ? 0.34 : 0.16),
                        lineWidth: 0.75
                    )
                )
        } else if #available(iOS 26.0, *) {
            let baseGlass: Glass = glassLevel == "clear" ? .clear : .regular
            let tinted: Glass = tint.map { baseGlass.tint($0) } ?? baseGlass
            let finalGlass: Glass = interactive ? tinted.interactive() : tinted
            content
                .foregroundStyle(.primary)
                .glassEffect(finalGlass, in: shape)
        } else {
            content
                .foregroundStyle(.primary)
                .background {
                    ZStack {
                        shape.fill(.ultraThinMaterial)
                        shape.fill(
                            colorScheme == .dark
                                ? Color.white.opacity(0.06)
                                : Color.white.opacity(0.28)
                        )
                        if let tint {
                            shape.fill(tint.opacity(colorScheme == .dark ? 0.20 : 0.14))
                        }
                    }
                }
                .overlay(
                    shape.strokeBorder(
                        LinearGradient(
                            colors: [
                                Color.white.opacity(colorScheme == .dark ? 0.32 : (contrast == .increased ? 0.85 : 0.68)),
                                Color.white.opacity(colorScheme == .dark ? 0.08 : 0.18)
                            ],
                            startPoint: .top,
                            endPoint: .bottom
                        ),
                        lineWidth: 0.75
                    )
                )
                .shadow(
                    color: Color.black.opacity(colorScheme == .dark ? 0.24 : 0.10),
                    radius: 10,
                    x: 0,
                    y: 4
                )
        }
    }
}

// MARK: - Content Layer: High-Legibility Frosted Weather Card (No Liquid Glass Abuse)

private struct WeatherPanelModifier: ViewModifier {
    let cornerRadius: CGFloat

    @AppStorage("vernier.sky") private var physicalSky = true
    @AppStorage("vernier.glass") private var glass = true
    @AppStorage("vernier.glassLevel") private var glassLevel = "soft"
    @Environment(\.accessibilityReduceTransparency) private var reduceTransparency
    @Environment(\.colorSchemeContrast) private var contrast
    @Environment(\.colorScheme) private var colorScheme

    func body(content: Content) -> some View {
        let shape = RoundedRectangle(cornerRadius: cornerRadius, style: .continuous)
        let isClear = glassLevel == "clear"

        content
            .padding(16)
            .frame(maxWidth: .infinity, alignment: .leading)
            .background {
                if reduceTransparency || !glass {
                    shape.fill(Color(uiColor: .secondarySystemGroupedBackground))
                } else {
                    let lightLift = contrast == .increased ? 0.68 : (isClear ? 0.32 : 0.46)
                    let darkLift = contrast == .increased ? 0.60 : (isClear ? 0.34 : 0.46)
                    let overlayFill = colorScheme == .dark
                        ? Color(red: 0.06, green: 0.09, blue: 0.15).opacity(physicalSky ? darkLift : 0.24)
                        : Color.white.opacity(physicalSky ? lightLift : 0.30)

                    ZStack {
                        shape.fill(.regularMaterial)
                        shape.fill(overlayFill)
                    }
                }
            }
            .overlay {
                let topAlpha = colorScheme == .dark
                    ? (contrast == .increased ? 0.36 : 0.22)
                    : (contrast == .increased ? 0.82 : 0.66)
                let bottomAlpha = colorScheme == .dark ? 0.06 : 0.14
                shape.strokeBorder(
                    LinearGradient(
                        colors: [Color.white.opacity(topAlpha), Color.white.opacity(bottomAlpha)],
                        startPoint: .top,
                        endPoint: .bottom
                    ),
                    lineWidth: contrast == .increased ? 1.1 : 0.65
                )
                .allowsHitTesting(false)
            }
            .clipShape(shape)
            .shadow(
                color: Color.black.opacity(colorScheme == .dark ? 0.20 : 0.06),
                radius: 12,
                x: 0,
                y: 5
            )
    }
}

// MARK: - Instrument Layer: Flat Fig-2 Pane (0 radius, 0.5pt hairline, no fill/shadow)

private struct InstrumentHairline: View {
    var body: some View {
        Rectangle()
            .fill(Color.primary.opacity(0.14))
            .frame(height: 0.5)
            .frame(maxWidth: .infinity)
            .accessibilityHidden(true)
    }
}

/// Flat instrument pane: transparent, zero corner radius, single top hairline.
/// Section spacing (20pt) is owned by the parent stack (see WeatherPage.gap);
/// this pane adds no outer card padding, fill, stroke box or shadow.
struct InstrumentPane<Content: View>: View {
    let content: () -> Content

    init(@ViewBuilder content: @escaping () -> Content) {
        self.content = content
    }

    var body: some View {
        VStack(alignment: .leading, spacing: 0) {
            InstrumentHairline()
            content()
                .padding(.top, 12)
        }
        .frame(maxWidth: .infinity, alignment: .leading)
        .background(Color.clear)
        .clipShape(Rectangle())
    }
}

/// Flat instrument section with header row. Title / trailing follow the
/// AtmosphericSensorsCard header voice (caption semibold + mono note).
/// Content sits below the hairline with no rounded shell.
struct WeatherInstrumentSection<Content: View>: View {
    let title: String
    let trailing: String?
    let content: () -> Content

    init(_ title: String, trailing: String? = nil, @ViewBuilder content: @escaping () -> Content) {
        self.title = title
        self.trailing = trailing
        self.content = content
    }

    var body: some View {
        VStack(alignment: .leading, spacing: 0) {
            InstrumentHairline()
            HStack(alignment: .firstTextBaseline) {
                Text(title)
                    .font(.caption.weight(.semibold))
                    .foregroundStyle(.primary.opacity(0.80))
                    .accessibilityAddTraits(.isHeader)
                Spacer()
                if let trailing {
                    Text(trailing)
                        .font(.caption2.monospacedDigit())
                        .foregroundStyle(.primary.opacity(0.68))
                }
            }
            .padding(.top, 12)
            content()
                .padding(.top, 12)
        }
        .frame(maxWidth: .infinity, alignment: .leading)
        .background(Color.clear)
        .clipShape(Rectangle())
    }
}

/// Cross-platform alias name kept for parity with the Android spec name.
/// Implementation is identical to WeatherInstrumentSection.
struct InstrumentSection<Content: View>: View {
    let title: String
    let trailing: String?
    let content: () -> Content

    init(_ title: String, trailing: String? = nil, @ViewBuilder content: @escaping () -> Content) {
        self.title = title
        self.trailing = trailing
        self.content = content
    }

    var body: some View {
        WeatherInstrumentSection(title, trailing: trailing) {
            content()
        }
    }
}

/// Four-layer metric gauge: baseline micro-ticks + needle.
/// Fraction is normalized 0...1; nil draws faded ticks with no needle.
/// Callers must not invent a fraction when the source value is missing.
struct MetricTickGauge: View {
    let fraction: Double?

    private var value: Double? {
        fraction.map { min(1, max(0, $0)) }
    }

    var body: some View {
        Canvas { context, size in
            let n = 21
            let padX: CGFloat = 1
            let midY = size.height * 0.5
            let span = max(1, size.width - padX * 2)
            let needleX: CGFloat? = value.map { padX + CGFloat($0) * span }

            for i in 0..<n {
                let t = Double(i) / Double(n - 1)
                let x = padX + CGFloat(t) * span
                if let needleX, abs(x - needleX) < 2.2 { continue }
                let isMajor = i % 5 == 0
                let isActive: Bool
                if let v = value {
                    isActive = Double(i) <= v * Double(n - 1)
                } else {
                    isActive = false
                }
                let height: CGFloat = isMajor ? 10 : 6.5
                let alpha: Double
                if isActive {
                    alpha = isMajor ? 0.70 : 0.46
                } else {
                    alpha = isMajor ? 0.34 : 0.22
                }
                let lw: CGFloat = isMajor ? 1.3 : 1.0
                var p = Path()
                p.move(to: CGPoint(x: x, y: midY - height * 0.5))
                p.addLine(to: CGPoint(x: x, y: midY + height * 0.5))
                context.stroke(p, with: .color(.primary.opacity(alpha)), style: StrokeStyle(lineWidth: lw, lineCap: .round))
            }

            if let needleX {
                var needle = Path()
                needle.move(to: CGPoint(x: needleX, y: midY - 8))
                needle.addLine(to: CGPoint(x: needleX, y: midY + 8))
                context.stroke(needle, with: .color(.primary.opacity(0.96)), style: StrokeStyle(lineWidth: 2.0, lineCap: .round))
            }
        }
        .frame(height: 16)
        .accessibilityHidden(true)
    }
}

private struct NativeWeatherButtonModifier: ViewModifier {
    @AppStorage("vernier.glass") private var glass = true
    @AppStorage("vernier.glassLevel") private var glassLevel = "soft"
    @Environment(\.accessibilityReduceTransparency) private var reducedTransparency

    func body(content: Content) -> some View {
        if #available(iOS 26.0, *), glass, !reducedTransparency {
            content
                .buttonStyle(.glass(glassLevel == "clear" ? .clear : .regular))
                .foregroundStyle(.primary)
        } else {
            content
                .buttonStyle(.bordered)
                .foregroundStyle(.primary)
        }
    }
}

extension View {
    func vernierGlassChrome<S: InsettableShape>(
        in shape: S = Circle(),
        tint: Color? = nil,
        interactive: Bool = true
    ) -> some View {
        modifier(VernierGlassChromeModifier(shape: shape, tint: tint, interactive: interactive))
    }

    func weatherPanel(cornerRadius: CGFloat = 24) -> some View {
        modifier(WeatherPanelModifier(cornerRadius: cornerRadius))
    }

    func nativeWeatherButton() -> some View {
        modifier(NativeWeatherButtonModifier())
    }
}

// MARK: - Top Sky Scrim for Mid-Luminance Sky Readability

struct TopSkyScrim: View {
    let active: Bool

    var body: some View {
        LinearGradient(
            stops: [
                .init(color: Color(red: 0.043, green: 0.075, blue: 0.125).opacity(0.38), location: 0.0),
                .init(color: Color(red: 0.043, green: 0.075, blue: 0.125).opacity(0.18), location: 0.48),
                .init(color: .clear, location: 1.0)
            ],
            startPoint: .top,
            endPoint: .bottom
        )
        .frame(height: 185)
        .frame(maxWidth: .infinity, maxHeight: .infinity, alignment: .top)
        .ignoresSafeArea(edges: .top)
        .opacity(active ? 1.0 : 0.0)
        .animation(.easeInOut(duration: 0.30), value: active)
        .allowsHitTesting(false)
    }
}

// MARK: - Custom Monochrome Precision Vector Icons (Aligned with Android assets/vernier-icons/)

enum VernierIconKind: String, CaseIterable, Hashable, Sendable {
    case sun, moon, partlyCloudy, overcast, fog, lightRain, heavyRain, storm, snow, sleet, windy
    case tabNow, tabRadar, tabCities
    case locate, refresh, theme, settings, returnNow
    case umbrella, dress, uv, aqi

    init(weather: WeatherKind) {
        switch weather {
        case .clear: self = .sun
        case .night: self = .moon
        case .clouds: self = .partlyCloudy
        case .fog: self = .fog
        case .drizzle: self = .lightRain
        case .rain: self = .heavyRain
        case .snow: self = .snow
        case .storm: self = .storm
        case .unknown: self = .overcast
        }
    }
}

struct VernierIcon: View {
    let kind: VernierIconKind
    let size: CGFloat
    let lineWidth: CGFloat

    init(_ kind: VernierIconKind, size: CGFloat = 20, lineWidth: CGFloat = 1.65) {
        self.kind = kind
        self.size = size
        self.lineWidth = lineWidth
    }

    var body: some View {
        Canvas(rendersAsynchronously: false) { context, canvasSize in
            let side = min(canvasSize.width, canvasSize.height)
            let scale = side / 24.0
            context.translateBy(x: (canvasSize.width - side) * 0.5, y: (canvasSize.height - side) * 0.5)
            context.scaleBy(x: scale, y: scale)

            let stroke = StrokeStyle(lineWidth: lineWidth, lineCap: .round, lineJoin: .round)
            let thin = StrokeStyle(lineWidth: max(1.2, lineWidth * 0.85), lineCap: .round, lineJoin: .round)

            switch kind {
            case .sun, .tabNow:
                context.stroke(circle(12, 12, 4.5), with: .foreground, style: stroke)
                var rays = Path()
                for i in 0..<8 {
                    let a = Double(i) * .pi / 4.0
                    rays.move(to: CGPoint(x: 12 + cos(a) * 7.2, y: 12 + sin(a) * 7.2))
                    rays.addLine(to: CGPoint(x: 12 + cos(a) * 9.5, y: 12 + sin(a) * 9.5))
                }
                context.stroke(rays, with: .foreground, style: stroke)

            case .moon:
                var p = Path()
                p.move(to: CGPoint(x: 18.6, y: 14.8))
                p.addCurve(to: CGPoint(x: 9.2, y: 5.4), control1: CGPoint(x: 14.5, y: 16.4), control2: CGPoint(x: 9.6, y: 13.6))
                p.addCurve(to: CGPoint(x: 5.9, y: 16.2), control1: CGPoint(x: 4.8, y: 6.9), control2: CGPoint(x: 3.4, y: 12.2))
                p.addCurve(to: CGPoint(x: 18.6, y: 14.8), control1: CGPoint(x: 8.5, y: 20.2), control2: CGPoint(x: 14.4, y: 20.4))
                p.closeSubpath()
                context.stroke(p, with: .foreground, style: stroke)

            case .partlyCloudy:
                var arc = Path()
                arc.addArc(center: CGPoint(x: 15.2, y: 8.8), radius: 3.0, startAngle: .degrees(200), endAngle: .degrees(35), clockwise: false)
                context.stroke(arc, with: .foreground, style: thin)
                context.stroke(cloud(offsetY: 1.4, scale: 0.92), with: .foreground, style: stroke)

            case .overcast:
                context.stroke(cloud(offsetY: 0.5, scale: 0.96), with: .foreground, style: stroke)

            case .fog:
                context.stroke(cloud(offsetY: -1.8, scale: 0.85), with: .foreground, style: stroke)
                var lines = Path()
                lines.move(to: CGPoint(x: 4.5, y: 16.6)); lines.addLine(to: CGPoint(x: 19.5, y: 16.6))
                lines.move(to: CGPoint(x: 6.5, y: 19.8)); lines.addLine(to: CGPoint(x: 17.5, y: 19.8))
                context.stroke(lines, with: .foreground, style: stroke)

            case .lightRain:
                context.stroke(cloud(offsetY: -2.0, scale: 0.86), with: .foreground, style: stroke)
                var d = Path()
                for x in [8.5, 12.5, 16.0] as [CGFloat] {
                    d.move(to: CGPoint(x: x, y: 16.0)); d.addLine(to: CGPoint(x: x - 1.1, y: 19.6))
                }
                context.stroke(d, with: .foreground, style: stroke)

            case .heavyRain:
                context.stroke(cloud(offsetY: -2.2, scale: 0.86), with: .foreground, style: stroke)
                var d = Path()
                for x in [7.2, 10.8, 14.2, 17.5] as [CGFloat] {
                    d.move(to: CGPoint(x: x, y: 15.8)); d.addLine(to: CGPoint(x: x - 1.6, y: 20.6))
                }
                context.stroke(d, with: .foreground, style: stroke)

            case .storm:
                context.stroke(cloud(offsetY: -2.2, scale: 0.86), with: .foreground, style: stroke)
                var bolt = Path()
                bolt.move(to: CGPoint(x: 13.0, y: 14.4))
                bolt.addLine(to: CGPoint(x: 10.2, y: 18.2))
                bolt.addLine(to: CGPoint(x: 12.8, y: 18.2))
                bolt.addLine(to: CGPoint(x: 11.0, y: 21.5))
                context.stroke(bolt, with: .foreground, style: stroke)

            case .snow:
                context.stroke(cloud(offsetY: -2.2, scale: 0.86), with: .foreground, style: stroke)
                for pt in [CGPoint(x: 8.2, y: 17.8), CGPoint(x: 12.2, y: 19.8), CGPoint(x: 16.0, y: 17.8)] {
                    context.fill(circle(pt.x, pt.y, 1.1), with: .foreground)
                }

            case .sleet:
                context.stroke(cloud(offsetY: -2.2, scale: 0.86), with: .foreground, style: stroke)
                var d = Path()
                d.move(to: CGPoint(x: 8.5, y: 16.2)); d.addLine(to: CGPoint(x: 7.4, y: 19.6))
                d.move(to: CGPoint(x: 15.6, y: 16.2)); d.addLine(to: CGPoint(x: 14.5, y: 19.6))
                context.stroke(d, with: .foreground, style: stroke)
                context.fill(circle(11.6, 19.4, 1.15), with: .foreground)

            case .windy:
                var p = Path()
                p.move(to: CGPoint(x: 3.5, y: 9.2)); p.addLine(to: CGPoint(x: 15.2, y: 9.2))
                p.move(to: CGPoint(x: 3.5, y: 13.0)); p.addLine(to: CGPoint(x: 19.2, y: 13.0))
                p.move(to: CGPoint(x: 5.5, y: 16.8)); p.addLine(to: CGPoint(x: 13.8, y: 16.8))
                context.stroke(p, with: .foreground, style: stroke)

            case .tabRadar:
                var drop = Path()
                drop.move(to: CGPoint(x: 10.6, y: 4.2))
                drop.addCurve(to: CGPoint(x: 4.8, y: 14.8), control1: CGPoint(x: 10.6, y: 4.2), control2: CGPoint(x: 4.8, y: 11.4))
                drop.addCurve(to: CGPoint(x: 10.6, y: 20.4), control1: CGPoint(x: 4.8, y: 18.0), control2: CGPoint(x: 7.3, y: 20.4))
                drop.addCurve(to: CGPoint(x: 16.4, y: 14.8), control1: CGPoint(x: 13.9, y: 20.4), control2: CGPoint(x: 16.4, y: 18.0))
                drop.addCurve(to: CGPoint(x: 10.6, y: 4.2), control1: CGPoint(x: 16.4, y: 11.4), control2: CGPoint(x: 10.6, y: 4.2))
                drop.closeSubpath()
                context.stroke(drop, with: .foreground, style: stroke)
                var wave = Path()
                wave.addArc(center: CGPoint(x: 17.0, y: 8.0), radius: 3.4, startAngle: .degrees(-60), endAngle: .degrees(10), clockwise: false)
                context.stroke(wave, with: .foreground, style: stroke)

            case .tabCities:
                var pin = Path()
                pin.move(to: CGPoint(x: 12, y: 20.8))
                pin.addCurve(to: CGPoint(x: 18.0, y: 10.2), control1: CGPoint(x: 12, y: 20.8), control2: CGPoint(x: 18.0, y: 15.0))
                pin.addCurve(to: CGPoint(x: 12, y: 3.9), control1: CGPoint(x: 18.0, y: 6.6), control2: CGPoint(x: 15.4, y: 3.9))
                pin.addCurve(to: CGPoint(x: 6.0, y: 10.2), control1: CGPoint(x: 8.6, y: 3.9), control2: CGPoint(x: 6.0, y: 6.6))
                pin.addCurve(to: CGPoint(x: 12, y: 20.8), control1: CGPoint(x: 6.0, y: 15.0), control2: CGPoint(x: 12, y: 20.8))
                pin.closeSubpath()
                context.stroke(pin, with: .foreground, style: stroke)
                context.stroke(circle(12, 10.1, 2.3), with: .foreground, style: stroke)

            case .locate:
                context.stroke(circle(12, 12, 4.2), with: .foreground, style: stroke)
                var cross = Path()
                cross.move(to: CGPoint(x: 12, y: 4.0)); cross.addLine(to: CGPoint(x: 12, y: 7.2))
                cross.move(to: CGPoint(x: 12, y: 16.8)); cross.addLine(to: CGPoint(x: 12, y: 20.0))
                cross.move(to: CGPoint(x: 4.0, y: 12)); cross.addLine(to: CGPoint(x: 7.2, y: 12))
                cross.move(to: CGPoint(x: 16.8, y: 12)); cross.addLine(to: CGPoint(x: 20.0, y: 12))
                context.stroke(cross, with: .foreground, style: stroke)

            case .refresh:
                var arc = Path()
                arc.addArc(center: CGPoint(x: 12, y: 12), radius: 7.0, startAngle: .degrees(-40), endAngle: .degrees(260), clockwise: false)
                context.stroke(arc, with: .foreground, style: stroke)
                var head = Path()
                head.move(to: CGPoint(x: 16.8, y: 4.5))
                head.addLine(to: CGPoint(x: 18.2, y: 8.2))
                head.addLine(to: CGPoint(x: 14.3, y: 8.4))
                context.stroke(head, with: .foreground, style: stroke)

            case .theme:
                context.stroke(circle(12, 12, 7.2), with: .foreground, style: stroke)
                var half = Path()
                half.addArc(center: CGPoint(x: 12, y: 12), radius: 7.2, startAngle: .degrees(-90), endAngle: .degrees(90), clockwise: false)
                half.closeSubpath()
                context.fill(half, with: .foreground)

            case .settings:
                var s = Path()
                s.move(to: CGPoint(x: 4, y: 8.5)); s.addLine(to: CGPoint(x: 10.5, y: 8.5))
                s.move(to: CGPoint(x: 15.5, y: 8.5)); s.addLine(to: CGPoint(x: 20, y: 8.5))
                s.move(to: CGPoint(x: 4, y: 15.5)); s.addLine(to: CGPoint(x: 8.5, y: 15.5))
                s.move(to: CGPoint(x: 13.5, y: 15.5)); s.addLine(to: CGPoint(x: 20, y: 15.5))
                context.stroke(s, with: .foreground, style: stroke)
                context.stroke(circle(13, 8.5, 2.3), with: .foreground, style: stroke)
                context.stroke(circle(11, 15.5, 2.3), with: .foreground, style: stroke)

            case .returnNow:
                var p = Path()
                p.move(to: CGPoint(x: 8.5, y: 7.0)); p.addLine(to: CGPoint(x: 4.8, y: 10.6)); p.addLine(to: CGPoint(x: 8.5, y: 14.2))
                p.move(to: CGPoint(x: 5.2, y: 10.6)); p.addLine(to: CGPoint(x: 14.8, y: 10.6))
                p.addArc(center: CGPoint(x: 14.8, y: 14.2), radius: 3.6, startAngle: .degrees(-90), endAngle: .degrees(90), clockwise: false)
                p.addLine(to: CGPoint(x: 10.0, y: 17.8))
                context.stroke(p, with: .foreground, style: stroke)

            case .umbrella:
                var canopy = Path()
                canopy.addArc(center: CGPoint(x: 12, y: 12), radius: 7.4, startAngle: .degrees(180), endAngle: .degrees(0), clockwise: false)
                canopy.closeSubpath()
                context.stroke(canopy, with: .foreground, style: stroke)
                var handle = Path()
                handle.move(to: CGPoint(x: 12, y: 12)); handle.addLine(to: CGPoint(x: 12, y: 18.2))
                handle.addArc(center: CGPoint(x: 10.2, y: 18.2), radius: 1.8, startAngle: .degrees(0), endAngle: .degrees(180), clockwise: false)
                context.stroke(handle, with: .foreground, style: stroke)

            case .dress:
                var shirt = Path()
                shirt.move(to: CGPoint(x: 9.0, y: 5.2)); shirt.addLine(to: CGPoint(x: 5.0, y: 7.8)); shirt.addLine(to: CGPoint(x: 6.6, y: 11.4))
                shirt.addLine(to: CGPoint(x: 8.4, y: 10.5)); shirt.addLine(to: CGPoint(x: 8.4, y: 19.2)); shirt.addLine(to: CGPoint(x: 15.6, y: 19.2))
                shirt.addLine(to: CGPoint(x: 15.6, y: 10.5)); shirt.addLine(to: CGPoint(x: 17.4, y: 11.4)); shirt.addLine(to: CGPoint(x: 19.0, y: 7.8))
                shirt.addLine(to: CGPoint(x: 15.0, y: 5.2))
                shirt.addArc(center: CGPoint(x: 12, y: 5.2), radius: 3.0, startAngle: .degrees(0), endAngle: .degrees(180), clockwise: false)
                context.stroke(shirt, with: .foreground, style: stroke)

            case .uv:
                context.stroke(circle(12, 11.5, 4.0), with: .foreground, style: stroke)
                var l = Path()
                l.move(to: CGPoint(x: 5, y: 18.5)); l.addLine(to: CGPoint(x: 19, y: 18.5))
                context.stroke(l, with: .foreground, style: stroke)

            case .aqi:
                var p = Path()
                p.move(to: CGPoint(x: 4, y: 9)); p.addLine(to: CGPoint(x: 15, y: 9))
                p.move(to: CGPoint(x: 4, y: 13)); p.addLine(to: CGPoint(x: 20, y: 13))
                p.move(to: CGPoint(x: 4, y: 17)); p.addLine(to: CGPoint(x: 13, y: 17))
                context.stroke(p, with: .foreground, style: stroke)
            }
        }
        .frame(width: size, height: size)
        .accessibilityHidden(true)
    }

    private func circle(_ x: CGFloat, _ y: CGFloat, _ r: CGFloat) -> Path {
        Path(ellipseIn: CGRect(x: x - r, y: y - r, width: r * 2, height: r * 2))
    }

    private func cloud(offsetY: CGFloat, scale: CGFloat) -> Path {
        var p = Path()
        p.move(to: CGPoint(x: 7.2, y: 16.5))
        p.addLine(to: CGPoint(x: 17.0, y: 16.5))
        p.addCurve(to: CGPoint(x: 17.5, y: 10.6), control1: CGPoint(x: 20.2, y: 16.5), control2: CGPoint(x: 20.4, y: 11.2))
        p.addCurve(to: CGPoint(x: 9.2, y: 9.5), control1: CGPoint(x: 16.6, y: 6.2), control2: CGPoint(x: 10.2, y: 5.8))
        p.addCurve(to: CGPoint(x: 7.2, y: 16.5), control1: CGPoint(x: 5.0, y: 9.8), control2: CGPoint(x: 4.2, y: 16.5))
        p.closeSubpath()
        var transform = CGAffineTransform(translationX: 12, y: 12 + offsetY)
        transform = transform.scaledBy(x: scale, y: scale)
        transform = transform.translatedBy(x: -12, y: -12)
        return p.applying(transform)
    }
}
