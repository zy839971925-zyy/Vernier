import SwiftUI

// MARK: - 2x2 Daily Advice Strip (1:1 Android WeatherGlanceWidgets Parity)

struct DailyAdviceCard: View {
    let forecast: Forecast
    let reading: Reading
    let upcoming12: [Reading]

    @Environment(\.colorScheme) private var scheme

    var body: some View {
        let orange = VernierPalette.signalOrange(for: scheme)
        let feelC = reading.feelsLike ?? reading.temperature ?? 18
        let dressText: String = {
            if feelC <= 5 { return "羽绒厚衣" }
            if feelC <= 13 { return "防风外套" }
            if feelC <= 20 { return "薄外套" }
            if feelC <= 26 { return "长袖单衣" }
            return "轻薄透气"
        }()

        let maxProb12 = upcoming12.compactMap(\.rainChance).max() ?? (reading.rainChance ?? 0)
        let maxMm12 = upcoming12.compactMap(\.rain).max() ?? (reading.rain ?? 0)
        let needUmbrella = maxProb12 >= 35 || maxMm12 >= 0.2
        let umbrellaText = maxMm12 >= 4.0 ? "必带雨具" : (needUmbrella ? "建议带伞" : "无需带伞")

        let maxUv = max(reading.uv ?? 0, upcoming12.prefix(6).compactMap(\.uv).max() ?? 0)
        let uvAlert = maxUv >= 6.0
        let uvText = maxUv >= 8 ? "严密防晒" : (maxUv >= 5 ? "注意防晒" : (maxUv >= 3 ? "适度防晒" : "紫外线弱"))

        let aqiVal = forecast.aqi
        let aqiAlert = (aqiVal ?? 0) > 100
        let aqiText = aqiVal.map { "\(forecast.aqiLevelLabel() ?? "") \($0)" } ?? "待同步"

        VStack(alignment: .leading, spacing: 10) {
            Text("出行建议")
                .font(.caption.weight(.semibold))
                .foregroundStyle(.primary.opacity(0.80))

            Grid(horizontalSpacing: 8, verticalSpacing: 8) {
                GridRow {
                    adviceChip(icon: .dress, label: "穿衣", value: dressText, highlight: false, accent: orange)
                    adviceChip(icon: .umbrella, label: "带伞", value: umbrellaText, highlight: needUmbrella, accent: orange)
                }
                GridRow {
                    adviceChip(icon: .uv, label: "防晒", value: uvText, highlight: uvAlert, accent: orange)
                    adviceChip(icon: .aqi, label: "空气", value: aqiText, highlight: aqiAlert, accent: orange)
                }
            }
        }
        .weatherPanel()
    }

    private func adviceChip(icon: VernierIconKind, label: String, value: String, highlight: Bool, accent: Color) -> some View {
        VStack(spacing: 4) {
            HStack(spacing: 4) {
                VernierIcon(icon, size: 12, lineWidth: 1.5)
                    .foregroundStyle(highlight ? accent : .primary.opacity(0.68))
                Text(label)
                    .font(.system(size: 10, weight: .medium))
                    .foregroundStyle(.primary.opacity(0.68))
            }
            Text(value)
                .font(.caption.weight(highlight ? .semibold : .medium))
                .foregroundStyle(.primary)
                .lineLimit(1)
                .minimumScaleFactor(0.82)
        }
        .frame(maxWidth: .infinity)
        .padding(.vertical, 9)
        .padding(.horizontal, 6)
        .background(Color.primary.opacity(highlight ? 0.09 : 0.05), in: RoundedRectangle(cornerRadius: 12))
        .overlay(
            RoundedRectangle(cornerRadius: 12)
                .strokeBorder(highlight ? accent.opacity(0.32) : Color.primary.opacity(0.08), lineWidth: 0.6)
        )
    }
}

// MARK: - 12-Hour Precipitation Rhythm Card (Interactive Tap-Any-Bar)

struct PrecipRhythmCard: View {
    let forecast: Forecast
    @Binding var selectedTime: Date?
    let feedback: Bool

    @Environment(\.colorScheme) private var scheme

    private var anchorIdx: Int {
        forecast.hours.lastIndex { $0.time <= forecast.current.time } ?? 0
    }

    private var next12: [Reading] {
        guard !forecast.hours.isEmpty else { return [] }
        let end = min(forecast.hours.count, anchorIdx + 12)
        return Array(forecast.hours[anchorIdx..<end])
    }

    private var hasRainRisk: Bool {
        next12.contains { ($0.rainChance ?? 0) >= 30 || ($0.rain ?? 0) >= 0.1 }
    }

    var body: some View {
        if hasRainRisk && !next12.isEmpty {
            let orange = VernierPalette.signalOrange(for: scheme)
            let totalMm = next12.compactMap(\.rain).reduce(0, +)
            let firstWet = next12.first { ($0.rain ?? 0) >= 0.1 || ($0.rainChance ?? 0) >= 35 }
            let lastWet = next12.last { ($0.rain ?? 0) >= 0.1 || ($0.rainChance ?? 0) >= 35 }
            let sumTag = totalMm >= 0.1 ? String(format: " · 累计 %.1f mm", totalMm) : ""
            let headline: String = {
                guard let firstWet else { return "未来 12 小时局部零星降水风险\(sumTag)" }
                if firstWet.id == next12.first?.id, let lastWet, lastWet.id != next12.last?.id {
                    return "正在降水，预计 \(forecast.clock(lastWet.time)) 后趋停\(sumTag)"
                }
                if firstWet.id == next12.first?.id {
                    return "未来数小时持续有降水\(sumTag)"
                }
                return "\(forecast.clock(firstWet.time)) 前后起雨\(sumTag)"
            }()

            VStack(alignment: .leading, spacing: 10) {
                Text(headline)
                    .font(.caption.monospacedDigit().weight(.semibold))
                    .foregroundStyle(.primary)
                    .lineLimit(1)

                GeometryReader { proxy in
                    let w = max(1, proxy.size.width)
                    Canvas { context, size in
                        let n = max(1, next12.count)
                        let step = size.width / CGFloat(n)
                        let barW: CGFloat = 5.5
                        let baseY = size.height - 2.0
                        let maxH = size.height - 6.0

                        var base = Path()
                        base.move(to: CGPoint(x: 0, y: baseY))
                        base.addLine(to: CGPoint(x: size.width, y: baseY))
                        context.stroke(base, with: .color(.primary.opacity(0.16)), style: StrokeStyle(lineWidth: 0.75))

                        for (i, slot) in next12.enumerated() {
                            let cx = step * (CGFloat(i) + 0.5)
                            let isSel = (selectedTime ?? next12.first?.time) == slot.time
                            let mm = slot.rain ?? 0
                            let prob = Double(slot.rainChance ?? 0)
                            let norm: Double = mm >= 0.1
                                ? min(1.0, max(0.22, 0.22 + (log(1.0 + mm) / log(16.0)) * 0.78))
                                : min(0.45, max(0.06, (prob / 100.0) * 0.45))
                            let bh = maxH * CGFloat(norm)
                            let alpha: Double = isSel ? 1.0 : (mm >= 8 ? 0.92 : mm >= 2.5 ? 0.72 : mm >= 0.1 ? 0.50 : 0.28)
                            let color: Color = isSel ? orange : .primary.opacity(alpha)
                            let rect = CGRect(x: cx - barW * 0.5, y: baseY - bh, width: barW, height: bh)
                            context.fill(Path(roundedRect: rect, cornerRadius: 2.5), with: .color(color))
                        }
                    }
                    .contentShape(Rectangle())
                    .gesture(
                        SpatialTapGesture()
                            .onEnded { val in
                                let idx = min(next12.count - 1, max(0, Int(floor(val.location.x / (w / CGFloat(next12.count))))))
                                let target = next12[idx]
                                selectedTime = (idx == 0) ? nil : target.time
                                if feedback { VernierHaptics.shared.tick() }
                            }
                    )
                }
                .frame(height: 46)

                let lastIdx = max(0, next12.count - 1)
                let labelIndices = Array(Set([0, 3, 6, 9, lastIdx].filter { $0 <= lastIdx })).sorted()
                HStack {
                    ForEach(labelIndices, id: \.self) { idx in
                        if let slot = next12.value(at: idx) {
                            Button {
                                selectedTime = (idx == 0) ? nil : slot.time
                                if feedback { VernierHaptics.shared.tick() }
                            } label: {
                                Text(idx == 0 ? "此刻" : forecast.clock(slot.time))
                                    .font(.caption2.monospacedDigit())
                                    .foregroundStyle(.primary.opacity(0.68))
                            }
                            .buttonStyle(.plain)
                            if idx != labelIndices.last { Spacer() }
                        }
                    }
                }
            }
            .weatherPanel()
        }
    }
}
