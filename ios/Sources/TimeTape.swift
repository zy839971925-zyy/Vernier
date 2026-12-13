import SwiftUI

/// Cross-platform diagonal-lock contract: a drag only locks to the tape when
/// horizontal movement dominates vertical by this ratio. Matches Android's
/// InfiniteTimeTape (abs(width) > abs(height) * 2.0) so flicks lock identically.
private let tapeDiagonalLockRatio: CGFloat = 2.0

/// 1:1 Android-parity time tape: normalized interpolated bars, rain peak dots, orange "此刻" anchor, midnight day labels, drag + tap.
struct TimeTape: View {
    let forecast: Forecast
    @Binding var selected: Date?
    @Binding var preview: Double?
    @Binding var snap: InstrumentSnap?
    let feedback: Bool
    let animate: Bool
    @State private var stroke = InstrumentDrag()

    @Environment(\.colorScheme) private var scheme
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
            let temps = forecast.hours.compactMap(\.temperature)
            let minT = temps.min() ?? 10.0
            let maxT = temps.max() ?? 25.0
            let spanT = max(1.0, maxT - minT)
            let orange = VernierPalette.signalOrange(for: scheme)
            let activeDrag = dragging || start != nil

            TimelineView(.animation(paused: snap == nil || !animate)) { clock in
                let displayed = snap?.target == selectedIndex ? (snap?.position(at: clock.date) ?? position) : position
                drawTape(position: displayed, pitch: pitch, activeDrag: activeDrag, minT: minT, spanT: spanT, orange: orange)
            }
            .contentShape(Rectangle())
            .simultaneousGesture(
                DragGesture(minimumDistance: 9)
                    .updating($dragging) { value, active, _ in
                        if abs(value.translation.width) > abs(value.translation.height) * tapeDiagonalLockRatio { active = true }
                    }
                    .onChanged { value in
                        guard !forecast.hours.isEmpty else { return }
                        if start == nil {
                            guard abs(value.translation.width) > abs(value.translation.height) * tapeDiagonalLockRatio else { return }
                            guard preview == nil else { return }
                            start = snap?.target == selectedIndex ? (snap?.position(at: value.time) ?? Double(selectedIndex)) : Double(selectedIndex)
                            snap = nil
                            stroke = InstrumentDrag()
                            if feedback {
                                VernierHaptics.shared.resetThrottle()
                                VernierHaptics.shared.prepare()
                            }
                        }
                        guard let start else { return }
                        let continuous = min(Double(forecast.hours.count - 1),
                                             max(0, start - Double(value.translation.width / pitch)))
                        preview = continuous
                        stroke.record(position: continuous, at: value.time)
                        commit(InstrumentDrag.detent(continuous, from: selectedIndex, last: forecast.hours.count - 1))
                    }
                    .onEnded { value in
                        if start != nil, let preview, animate, !forecast.hours.isEmpty {
                            let target = stroke.target(position: preview, detent: selectedIndex,
                                                       last: forecast.hours.count - 1, at: value.time)
                            if abs(preview - Double(target)) > 0.002 {
                                snap = InstrumentSnap(start: .now, from: preview, target: target,
                                                      velocity: stroke.velocity(at: value.time))
                            }
                            commit(target)
                        }
                        finish()
                    }
            )
            .simultaneousGesture(
                SpatialTapGesture()
                    .onEnded { value in
                        guard !forecast.hours.isEmpty, start == nil else { return }
                        guard preview == nil else { return }
                        let delta = Double((value.location.x - proxy.size.width * 0.5) / pitch)
                        let now = Date.now
                        let base = snap?.target == selectedIndex ? (snap?.position(at: now) ?? position) : position
                        let target = min(forecast.hours.count - 1, max(0, Int((base + delta).rounded())))
                        snap = animate ? InstrumentSnap(start: now, from: base, target: target, velocity: 0) : nil
                        commit(target)
                    }
            )
            .onChange(of: dragging) { _, active in if !active { finish() } }
        }
        .frame(height: 68)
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

    private func drawTape(
        position: Double, pitch: CGFloat, activeDrag: Bool, minT: Double, spanT: Double, orange: Color
    ) -> some View {
        Canvas { context, size in
            guard !forecast.hours.isEmpty else { return }
            let middle = size.width * 0.5
            let count = forecast.hours.count
            let half = Double(size.width / pitch) * 0.58
            let first = max(0, Int(floor((position - half) * 4)))
            let last = min((count - 1) * 4, Int(ceil((position + half) * 4)))
            guard first <= last else { return }

            let barBottom: CGFloat = 44
            let minBarH: CGFloat = 7
            let maxBarH: CGFloat = 29

            var cal = Calendar(identifier: .gregorian)
            cal.timeZone = forecast.zone
            let todayStart = cal.startOfDay(for: forecast.current.time)

            for step in first...last {
                let index = Double(step) / 4.0
                let major = step.isMultiple(of: 4)
                let x = middle + (index - position) * pitch
                if x < -10 || x > size.width + 10 { continue }

                let fade = max(0, min(1, (1 - abs(x - middle) / max(1, middle)) * 4.5))
                let k = min(count - 1, max(0, Int(floor(index))))
                let kNext = min(count - 1, k + 1)
                let frac = index - Double(k)
                let t0 = forecast.hours[k].temperature ?? minT
                let t1 = forecast.hours[kNext].temperature ?? t0
                let interpT = t0 + (t1 - t0) * frac
                let norm = min(1, max(0, (interpT - minT) / spanT))
                let h = minBarH + maxBarH * CGFloat(norm)

                let slot = forecast.hours[k]
                let isMidnight = major && cal.component(.hour, from: slot.time) == 0
                let hasRain = major && (slot.rainChance ?? 0) >= 30

                let alpha = fade * (isMidnight ? 0.90 : hasRain ? 0.84 : major ? 0.56 : 0.34)
                let lineW: CGFloat = isMidnight ? 2.1 : (hasRain ? 1.9 : 1.35)

                var path = Path()
                path.move(to: CGPoint(x: x, y: barBottom))
                path.addLine(to: CGPoint(x: x, y: max(4, barBottom - h)))
                context.stroke(path, with: .color(.primary.opacity(alpha)),
                               style: StrokeStyle(lineWidth: lineW, lineCap: .round))

                // Peak rain probability dot (>= 30%)
                if hasRain {
                    let dotY = max(2.5, barBottom - h - 4.5)
                    let r: CGFloat = 2.0
                    context.fill(Path(ellipseIn: CGRect(x: x - r, y: dotY - r, width: r * 2, height: r * 2)),
                                 with: .color(.primary.opacity(fade * 0.90)))
                }

                // Signal orange "此刻" anchor triangle
                if major && k == nowIndex {
                    var tri = Path()
                    tri.move(to: CGPoint(x: x, y: barBottom + 2.5))
                    tri.addLine(to: CGPoint(x: x - 3, y: barBottom + 7))
                    tri.addLine(to: CGPoint(x: x + 3, y: barBottom + 7))
                    tri.closeSubpath()
                    context.fill(tri, with: .color(orange.opacity(fade * 0.92)))
                }

                // Time & midnight day labels
                if major && (isMidnight || cal.component(.hour, from: slot.time).isMultiple(of: 2)) {
                    let dayDiff = cal.dateComponents([.day], from: todayStart, to: cal.startOfDay(for: slot.time)).day ?? 0
                    let text: String
                    if isMidnight && dayDiff == 1 { text = "明日" }
                    else if isMidnight && dayDiff == 2 { text = "后日" }
                    else if isMidnight && dayDiff > 2 { text = "+\(dayDiff)日" }
                    else { text = forecast.clock(slot.time) }
                    let weight: Font.Weight = isMidnight ? .bold : .medium
                    let label = Text(text).font(.system(size: 10.5, weight: weight, design: .monospaced))
                        .foregroundColor(Color.primary.opacity(fade * (isMidnight ? 0.95 : 0.78)))
                    context.draw(label, at: CGPoint(x: x, y: barBottom + 14))
                }
            }

            // Center needle: .primary at rest, signal orange & thicker while dragging
            let needleW: CGFloat = activeDrag ? 2.8 : 2.1
            let pin = CGRect(x: middle - needleW * 0.5, y: 4, width: needleW, height: barBottom - 2)
            context.fill(Path(roundedRect: pin, cornerRadius: needleW * 0.5),
                         with: .color(activeDrag ? orange : .primary))
        }
    }

    private func dayOffset(of hourIndex: Int) -> Int {
        guard let hour = forecast.hours.value(at: hourIndex) else { return 0 }
        var cal = Calendar(identifier: .gregorian)
        cal.timeZone = forecast.zone
        return cal.dateComponents([.day],
            from: cal.startOfDay(for: forecast.current.time),
            to: cal.startOfDay(for: hour.time)).day ?? 0
    }

    private func commit(_ index: Int) {
        guard index != selectedIndex, let hour = forecast.hours.value(at: index) else { return }
        let crossedMidnight = dayOffset(of: index) != dayOffset(of: selectedIndex)
        selected = index == nowIndex ? nil : hour.time
        if feedback { VernierHaptics.shared.hour(isNow: index == nowIndex, crossedMidnight: crossedMidnight) }
    }

    private func finish() {
        if start != nil { preview = nil }
        start = nil
    }
}
