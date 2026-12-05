import SwiftUI

/// The center index drives both the ruler and the interpolated sky. Only detents select weather.
struct TimeTape: View {
    let forecast: Forecast
    @Binding var selected: Date?
    @Binding var preview: Double?
    let feedback: Bool
    @State private var start: Double?
    @GestureState private var dragging = false

    private var nowIndex: Int {
        forecast.hours.lastIndex { $0.time <= forecast.current.time } ?? 0
    }

    private var selectedIndex: Int {
        guard let selected else { return nowIndex }
        return forecast.hours.firstIndex { $0.time == selected } ?? nowIndex
    }

    var body: some View {
        GeometryReader { proxy in
            let pitch = max(38, proxy.size.width / 8.2)
            let position = preview ?? Double(selectedIndex)
            Canvas { context, size in
                guard !forecast.hours.isEmpty else { return }
                let middle = size.width / 2
                let count = forecast.hours.count
                let half = Double(size.width / pitch) * 0.55
                let first = max(0, Int(floor((position - half) * 4)))
                let last = min((count - 1) * 4, Int(ceil((position + half) * 4)))
                guard first <= last else { return }
                for step in first...last {
                    let index = Double(step) / 4
                    let major = step.isMultiple(of: 4)
                    let x = middle + (index - position) * pitch
                    let fade = max(0, min(1, (1 - abs(x - middle) / max(1, middle)) * 5))
                    let temperature = forecast.hours[Int(index)].temperature ?? 16
                    let bar = 16 + min(14, max(0, (temperature + 5) * 0.46))
                    var path = Path()
                    path.move(to: CGPoint(x: x, y: 40))
                    path.addLine(to: CGPoint(x: x, y: max(2, 40 - bar - (major ? 5 : 0))))
                    context.stroke(path, with: .color(.primary.opacity(fade * (major ? 0.76 : 0.42))),
                                   style: StrokeStyle(lineWidth: major ? 1.6 : 1.1, lineCap: .round))
                    if major && Int(index).isMultiple(of: 2) {
                        let time = forecast.clock(forecast.hours[Int(index)].time)
                        let label = Text(time).font(.system(size: 10, weight: .medium, design: .monospaced))
                            .foregroundColor(Color.primary.opacity(fade))
                        context.draw(label, at: CGPoint(x: x, y: 55))
                    }
                }
                let pin = CGRect(x: middle - 1.5, y: 3, width: 3, height: 38)
                context.fill(Path(roundedRect: pin, cornerRadius: 1.5), with: .color(.accentColor))
            }
            .contentShape(Rectangle())
            .simultaneousGesture(DragGesture(minimumDistance: 9)
                .updating($dragging) { value, active, _ in
                    if abs(value.translation.width) > abs(value.translation.height) * 1.3 { active = true }
                }
                .onChanged { value in
                    guard !forecast.hours.isEmpty else { return }
                    if start == nil {
                        guard abs(value.translation.width) > abs(value.translation.height) * 1.3 else { return }
                        start = Double(selectedIndex)
                        if feedback { VernierHaptics.shared.prepare() }
                    }
                    guard let start else { return }
                    let continuous = min(Double(forecast.hours.count - 1),
                                         max(0, start - Double(value.translation.width / pitch)))
                    preview = continuous
                    let detent = selectedIndex
                    if continuous > Double(detent) + 0.56 || continuous < Double(detent) - 0.56 {
                        commit(Int(continuous.rounded()))
                    }
                }
                .onEnded { _ in
                    if start != nil, let preview { commit(Int(preview.rounded())) }
                    finish()
                })
            .onChange(of: dragging) { _, active in
                if !active { finish() }
            }
        }
        .frame(height: 62)
        .accessibilityElement(children: .ignore)
        .accessibilityLabel("天气时间轴")
        .accessibilityValue(forecast.hours.value(at: selectedIndex).map { forecast.clock($0.time) } ?? "—")
        .accessibilityAdjustableAction { direction in
            switch direction {
            case .increment: commit(selectedIndex + 1)
            case .decrement: commit(selectedIndex - 1)
            @unknown default: break
            }
        }
        .onDisappear { finish() }
    }

    private func commit(_ index: Int) {
        guard index != selectedIndex, let hour = forecast.hours.value(at: index) else { return }
        selected = index == nowIndex ? nil : hour.time
        if feedback { VernierHaptics.shared.tick() }
    }

    private func finish() {
        if start != nil { preview = nil }
        start = nil
    }
}
