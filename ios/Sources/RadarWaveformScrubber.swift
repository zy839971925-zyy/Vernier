import SwiftUI

struct RadarWaveformScrubber: View {
    let frames: [RadarFrameSample]
    let nowIndex: Int
    let visualPos: Double
    let feedback: Bool
    let onScrub: (Double) -> Void
    let onScrubEnd: () -> Void

    @Environment(\.colorScheme) private var scheme
    @State private var lastHapticFrame: Int = -1

    private static let barCount = 60

    var body: some View {
        GeometryReader { proxy in
            let w = max(1, proxy.size.width)
            let orange = VernierPalette.signalOrange(for: scheme)

            Canvas { context, size in
                let maxIdx = max(1, frames.count - 1)
                let baseY = size.height - 9.0
                let maxBarH = size.height - 16.0

                // Bottom hairline track
                var track = Path()
                track.move(to: CGPoint(x: 0, y: baseY))
                track.addLine(to: CGPoint(x: size.width, y: baseY))
                context.stroke(track, with: .color(.primary.opacity(0.20)), style: StrokeStyle(lineWidth: 0.75))

                // "此刻" vertical anchor line
                if frames.count > 1 {
                    let nowX = CGFloat(Double(nowIndex) / Double(maxIdx)) * size.width
                    var nowLine = Path()
                    nowLine.move(to: CGPoint(x: nowX, y: 2))
                    nowLine.addLine(to: CGPoint(x: nowX, y: baseY))
                    context.stroke(nowLine, with: .color(.primary.opacity(0.45)), style: StrokeStyle(lineWidth: 1.0))
                    context.fill(Path(ellipseIn: CGRect(x: nowX - 2.2, y: baseY - 2.2, width: 4.4, height: 4.4)),
                                 with: .color(.primary.opacity(0.85)))
                }

                // 60 real 50km echo waveform bars
                if !frames.isEmpty {
                    for i in 0..<Self.barCount {
                        let t = Double(i) / Double(Self.barCount - 1)
                        let fPos = t * Double(maxIdx)
                        let i0 = min(frames.count - 1, max(0, Int(floor(fPos))))
                        let i1 = min(frames.count - 1, i0 + 1)
                        let frac = Float(fPos - Double(i0))
                        let mean = frames[i0].echo50kmMean + (frames[i1].echo50kmMean - frames[i0].echo50kmMean) * frac
                        let peak = frames[i0].echo50kmPeak + (frames[i1].echo50kmPeak - frames[i0].echo50kmPeak) * frac
                        let combined = pow(max(0, 0.55 * mean + 0.45 * peak), 0.72)
                        let h = max(3.5, CGFloat(combined) * maxBarH)
                        let x = CGFloat(t) * size.width
                        let isFuture = fPos > Double(nowIndex) + 0.05

                        var bar = Path()
                        bar.move(to: CGPoint(x: x, y: baseY))
                        bar.addLine(to: CGPoint(x: x, y: baseY - h))
                        context.stroke(
                            bar,
                            with: .color(.primary.opacity(isFuture ? 0.34 : 0.62)),
                            style: StrokeStyle(lineWidth: 1.4, lineCap: .round)
                        )
                    }
                }

                // Frame micro-anchors
                if frames.count > 1 {
                    for idx in frames.indices {
                        let x = CGFloat(Double(idx) / Double(maxIdx)) * size.width
                        let isNow = idx == nowIndex
                        let r: CGFloat = isNow ? 2.2 : 1.1
                        context.fill(Path(ellipseIn: CGRect(x: x - r, y: baseY + 4 - r, width: r * 2, height: r * 2)),
                                     with: .color(.primary.opacity(isNow ? 0.90 : 0.30)))
                    }
                }

                // Signal orange vertical cursor needle
                if frames.count > 1 {
                    let curFrac = min(1, max(0, visualPos / Double(maxIdx)))
                    let cx = CGFloat(curFrac) * size.width
                    var needle = Path()
                    needle.move(to: CGPoint(x: cx, y: 2))
                    needle.addLine(to: CGPoint(x: cx, y: baseY + 1))
                    context.stroke(needle, with: .color(orange), style: StrokeStyle(lineWidth: 2.2, lineCap: .round))
                }
            }
            .contentShape(Rectangle())
            .gesture(
                DragGesture(minimumDistance: 0)
                    .onChanged { value in
                        guard frames.count > 1 else { return }
                        let maxIdx = Double(frames.count - 1)
                        let frac = min(1.0, max(0.0, Double(value.location.x / w)))
                        let nextPos = frac * maxIdx
                        let rounded = Int(nextPos.rounded())
                        if feedback && rounded != lastHapticFrame {
                            lastHapticFrame = rounded
                            if rounded == nowIndex { VernierHaptics.shared.confirm() }
                            else { VernierHaptics.shared.tick() }
                        }
                        onScrub(nextPos)
                    }
                    .onEnded { _ in
                        onScrubEnd()
                    }
            )
        }
        .frame(height: 52)
    }
}
