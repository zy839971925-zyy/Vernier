import SwiftUI

struct WeatherDial: View {
    let reading: Reading
    let forecast: Forecast
    @Binding var selection: Date?
    @Binding var previewIndex: Double?
    @Environment(\.colorScheme) private var scheme
    let animate: Bool
    let feedback: Bool
    @State private var previousAngle: Double?
    @State private var floatingIndex = 0.0
    @State private var dragging = false
    @GestureState private var touching = false

    private var index: Int {
        if let selection, let i = forecast.hours.firstIndex(where: { $0.time == selection }) { return i }
        return forecast.hours.lastIndex(where: { $0.time <= forecast.current.time }) ?? 0
    }

    private var angle: Double {
        if let previewIndex, !forecast.hours.isEmpty {
            let position = min(Double(forecast.hours.count - 1), max(0, previewIndex))
            let left = Int(position)
            let right = min(left + 1, forecast.hours.count - 1)
            let a = phase(at: forecast.hours[left].time)
            let b = phase(at: forecast.hours[right].time)
            return (a + (b - a) * (position - Double(left))) * .pi / 12
        }
        let date = forecast.hours.value(at: index)?.time ?? reading.time
        return phase(at: date) * .pi / 12
    }

    private func phase(at date: Date) -> Double {
        let local = date.timeIntervalSince1970 + Double(forecast.zone.secondsFromGMT(for: date))
        let day = floor((forecast.current.time.timeIntervalSince1970
                         + Double(forecast.zone.secondsFromGMT(for: forecast.current.time))) / 86_400)
        return local / 3_600 - day * 24
    }

    var body: some View {
        GeometryReader { proxy in
            let side = min(proxy.size.width, proxy.size.height)
            let center = CGPoint(x: proxy.size.width / 2, y: proxy.size.height / 2)
            ZStack {
                Circle()
                    .fill(RadialGradient(colors: wellColors, center: UnitPoint(x: 0.39, y: 0.24),
                                         startRadius: 0, endRadius: side * 0.48))
                    .overlay {
                        Circle().inset(by: 3).strokeBorder(Color.primary.opacity(0.10), lineWidth: 1)
                    }
                    .overlay { Circle().strokeBorder(Color.primary.opacity(0.20), lineWidth: 1) }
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
                FlowingWeatherMatrix(reading: reading, animate: animate, scrubbing: previewIndex != nil)
                    .frame(width: side * 0.67, height: side * 0.67)
                VStack {
                    Capsule().fill(.orange).frame(width: 3, height: side * 0.052)
                    Spacer(minLength: 0)
                }
                .frame(width: side, height: side)
                .padding(.top, side * 0.006)
                .rotationEffect(.radians(angle))
                .animation(animate && previewIndex == nil ? .spring(response: 0.27, dampingFraction: 0.92) : nil, value: angle)
            }
            .frame(maxWidth: .infinity, maxHeight: .infinity)
            .contentShape(Circle())
            .gesture(DragGesture(minimumDistance: 3)
                .updating($touching) { _, active, _ in active = true }
                .onChanged { value in
                    let startRadius = hypot(value.startLocation.x - center.x, value.startLocation.y - center.y)
                    guard startRadius >= side * 0.31, !forecast.hours.isEmpty else { return }
                    let radius = hypot(value.location.x - center.x, value.location.y - center.y)
                    guard radius >= side * 0.20 else { previousAngle = nil; return }
                    let nextAngle = atan2(Double(value.location.y - center.y), Double(value.location.x - center.x))
                    if let previousAngle {
                        let delta = atan2(sin(nextAngle - previousAngle), cos(nextAngle - previousAngle))
                        floatingIndex = min(Double(forecast.hours.count - 1), max(0, floatingIndex + delta * 12 / .pi))
                        previewIndex = floatingIndex
                        commit(Int(floatingIndex.rounded()))
                    } else if !dragging {
                        floatingIndex = Double(index)
                        dragging = true
                        previewIndex = floatingIndex
                        if feedback { VernierHaptics.shared.prepare() }
                    }
                    previousAngle = nextAngle
                }
                .onEnded { _ in resetDrag() })
            .onChange(of: touching) { _, active in if !active { resetDrag() } }
            .onChange(of: forecast.fetched) { _, _ in resetDrag() }
            .onDisappear { resetDrag() }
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

    private var wellColors: [Color] {
        if scheme == .dark {
            [Color(red: 0.10, green: 0.14, blue: 0.21).opacity(0.65),
             Color(red: 0.06, green: 0.09, blue: 0.15).opacity(0.88)]
        } else {
            [.white.opacity(0.72), Color(red: 0.76, green: 0.82, blue: 0.89).opacity(0.68)]
        }
    }

    private func resetDrag() {
        if dragging { previewIndex = nil }
        previousAngle = nil
        dragging = false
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
