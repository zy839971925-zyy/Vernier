import SwiftUI

struct WeatherDial: View {
    let reading: Reading
    let forecast: Forecast
    @Binding var selection: Date?
    let animate: Bool
    let feedback: Bool
    @State private var previousAngle: Double?
    @State private var floatingIndex = 0.0
    @State private var dragging = false
    @State private var basePhase = 0.0
    @State private var baseIndex = 0.0

    private var index: Int {
        if let selection, let i = forecast.hours.firstIndex(where: { $0.time == selection }) { return i }
        return forecast.hours.lastIndex(where: { $0.time <= forecast.current.time }) ?? 0
    }

    private var angle: Double {
        if dragging {
            return (basePhase + floatingIndex - baseIndex) * .pi / 12
        }
        return phase * .pi / 12
    }

    private var phase: Double {
        let local = reading.time.timeIntervalSince1970 + Double(forecast.zone.secondsFromGMT(for: reading.time))
        let hours = local / 3_600
        // The unwrapped angle keeps transitions across midnight rotating through the short distance.
        let day = floor((forecast.current.time.timeIntervalSince1970
                         + Double(forecast.zone.secondsFromGMT(for: forecast.current.time))) / 86_400)
        return hours - day * 24
    }

    var body: some View {
        GeometryReader { proxy in
            let side = min(proxy.size.width, proxy.size.height)
            let center = CGPoint(x: proxy.size.width / 2, y: proxy.size.height / 2)
            ZStack {
                Circle()
                    .fill(Color.primary.opacity(0.06))
                    .overlay { Circle().strokeBorder(Color.primary.opacity(0.18), lineWidth: 1) }
                    .frame(width: side * 0.72, height: side * 0.72)
                Canvas { context, size in
                    let radius = min(size.width, size.height) * 0.47
                    let center = CGPoint(x: size.width / 2, y: size.height / 2)
                    for tick in DialGeometry.ticks.indices {
                        let direction = DialGeometry.ticks[tick]
                        let major = tick.isMultiple(of: 30)
                        let medium = tick.isMultiple(of: 5)
                        let outer = radius * 0.94
                        let inner = outer - radius * (major ? 0.15 : medium ? 0.10 : 0.062)
                        var path = Path()
                        path.move(to: CGPoint(x: center.x + direction.x * inner, y: center.y + direction.y * inner))
                        path.addLine(to: CGPoint(x: center.x + direction.x * outer, y: center.y + direction.y * outer))
                        context.stroke(path, with: .color(.primary.opacity(major ? 0.91 : 0.39)),
                                       style: StrokeStyle(lineWidth: major ? 2 : 1, lineCap: .round))
                    }
                }
                DotWeatherGlyph(kind: reading.weather)
                    .frame(width: side * 0.48, height: side * 0.48)
                VStack {
                    Capsule().fill(.orange).frame(width: 3, height: side * 0.052)
                    Spacer(minLength: 0)
                }
                .frame(width: side, height: side)
                .padding(.top, side * 0.006)
                .rotationEffect(.radians(angle))
                .animation(animate && !dragging ? .spring(response: 0.27, dampingFraction: 0.92) : nil, value: angle)
            }
            .frame(maxWidth: .infinity, maxHeight: .infinity)
            .contentShape(Circle())
            .gesture(DragGesture(minimumDistance: 3)
                .onChanged { value in
                    let startRadius = hypot(value.startLocation.x - center.x, value.startLocation.y - center.y)
                    guard startRadius >= side * 0.31, !forecast.hours.isEmpty else { return }
                    let radius = hypot(value.location.x - center.x, value.location.y - center.y)
                    guard radius >= side * 0.20 else { previousAngle = nil; return }
                    let nextAngle = atan2(Double(value.location.y - center.y), Double(value.location.x - center.x))
                    if let previousAngle {
                        let delta = atan2(sin(nextAngle - previousAngle), cos(nextAngle - previousAngle))
                        floatingIndex = min(Double(forecast.hours.count - 1), max(0, floatingIndex + delta * 12 / .pi))
                        commit(Int(floatingIndex.rounded()))
                    } else if !dragging {
                        basePhase = phase
                        baseIndex = Double(index)
                        floatingIndex = baseIndex
                        dragging = true
                        if feedback { VernierHaptics.shared.prepare() }
                    }
                    previousAngle = nextAngle
                }
                .onEnded { _ in previousAngle = nil; dragging = false })
            .onChange(of: forecast.fetched) { _, _ in previousAngle = nil; dragging = false }
        }
        .aspectRatio(1, contentMode: .fit)
        .accessibilityElement(children: .ignore)
        .accessibilityLabel("天气时间拨盘")
        .accessibilityValue("\(forecast.clock(reading.time))，\(reading.weather.label)")
        .accessibilityAdjustableAction { direction in
            switch direction {
            case .increment: commit(index + 1)
            case .decrement: commit(index - 1)
            @unknown default: break
            }
        }
    }

    private func commit(_ index: Int) {
        guard let hour = forecast.hours.value(at: index), hour.id != selection, index != self.index else { return }
        selection = hour.id
        if feedback { VernierHaptics.shared.tick() }
    }
}

private enum DialGeometry {
    static let ticks: [CGPoint] = (0..<120).map {
        let angle = Double($0) * .pi / 60
        return CGPoint(x: sin(angle), y: -cos(angle))
    }
}

private struct DotWeatherGlyph: View {
    let kind: WeatherKind
    var body: some View {
        Canvas { context, size in
            let cell = min(size.width, size.height) / 23
            let edge = cell * 0.64
            var brightDots = Path()
            var dimDots = Path()
            for row in 0..<23 {
                for column in 0..<23 {
                    let x = (Double(column) - 11) / 11
                    let y = (Double(row) - 11) / 11
                    let bright = lit(x, y)
                    let rectangle = CGRect(x: CGFloat(column) * cell + (cell - edge) / 2,
                                           y: CGFloat(row) * cell + (cell - edge) / 2, width: edge, height: edge)
                    if bright { brightDots.addEllipse(in: rectangle) } else { dimDots.addEllipse(in: rectangle) }
                }
            }
            context.fill(dimDots, with: .color(.primary.opacity(0.08)))
            context.fill(brightDots, with: .color(.primary.opacity(0.88)))
        }
        .accessibilityHidden(true)
    }

    private func lit(_ x: Double, _ y: Double) -> Bool {
        func disk(_ cx: Double, _ cy: Double, _ radius: Double) -> Bool { hypot(x - cx, y - cy) <= radius }
        let cloud = disk(-0.39, -0.16, 0.31) || disk(0.0, -0.38, 0.39) || disk(0.40, -0.15, 0.33)
            || (abs(x) < 0.55 && y > -0.39 && y < 0.18)
        switch kind {
        case .clear:
            let r = hypot(x, y)
            return r < 0.42 || (r > 0.63 && r < 0.92 && abs(sin(atan2(y, x) * 4)) < 0.28)
        case .night: return disk(-0.11, 0, 0.70) && !disk(0.29, -0.27, 0.59)
        case .clouds: return cloud
        case .fog: return cloud || (abs(x) < 0.79 && (abs(y - 0.38) < 0.06 || abs(y - 0.64) < 0.06))
        case .rain, .drizzle:
            return cloud || (y > 0.26 && y < 0.80 && abs(sin((x + y * 0.3) * 9.8)) < 0.33 && abs(x) < 0.66)
        case .snow:
            return cloud || disk(-0.49, 0.47, 0.12) || disk(0.03, 0.70, 0.12) || disk(0.49, 0.43, 0.12)
        case .storm:
            return cloud || (y > 0.1 && y < 0.9 && abs(x + y * 0.64 - (y > 0.50 ? 0.12 : 0.36)) < 0.17)
        case .unknown: return disk(0, 0, 0.21)
        }
    }
}
