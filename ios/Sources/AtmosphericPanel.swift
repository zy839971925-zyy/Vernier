import SwiftUI

// MARK: - 01 / 精密天体地平仪 (1:1 Android SolarHorizonCanvas Parity)

struct SolarHorizonCard: View {
    let forecast: Forecast
    let reading: Reading
    let isScrubbing: Bool
    let animate: Bool

    @Environment(\.colorScheme) private var scheme

    private enum SolarPhase: Equatable {
        case daylight, predawn, postsunset
    }

    private var activeDay: DayForecast? {
        forecast.day(for: reading.time) ?? forecast.days.first
    }

    private var resolved: (phase: SolarPhase, progress: Double, daylightMins: Int, rise: String, noon: String, set: String)? {
        guard let day = activeDay, let sr = day.sunrise, let ss = day.sunset, ss > sr else { return nil }
        let durSec = max(60.0, ss.timeIntervalSince(sr))
        let raw = reading.time.timeIntervalSince(sr) / durSec
        let phase: SolarPhase = (raw >= 0 && raw <= 1) ? .daylight : (raw < 0 ? .predawn : .postsunset)
        let noonDate = Date(timeIntervalSince1970: (sr.timeIntervalSince1970 + ss.timeIntervalSince1970) * 0.5)
        return (
            phase: phase,
            progress: min(1.0, max(0.0, raw)),
            daylightMins: Int((durSec / 60.0).rounded()),
            rise: forecast.clock(sr),
            noon: forecast.clock(noonDate),
            set: forecast.clock(ss)
        )
    }

    var body: some View {
        if let state = resolved {
            let title: String = {
                switch state.phase {
                case .daylight: return "日行轨迹"
                case .predawn: return "黎明待升"
                case .postsunset: return "夜行轨迹"
                }
            }()
            let orange = VernierPalette.signalOrange(for: scheme)
            let animSpec: Animation? = animate
                ? .spring(response: isScrubbing ? 0.16 : 0.42, dampingFraction: 0.88)
                : nil

            WeatherInstrumentSection(
                title,
                trailing: "白昼 \(state.daylightMins / 60)h \(state.daylightMins % 60)m"
            ) {
                VStack(alignment: .leading, spacing: 8) {
                    SolarHorizonCanvasView(
                        progress: state.progress,
                        isDaylight: state.phase == .daylight,
                        isPredawn: state.phase == .predawn,
                        accent: orange
                    )
                    .frame(height: 112)
                    .animation(animSpec, value: state.progress)

                    HStack {
                        Text("日出 \(state.rise)")
                            .font(.caption.monospacedDigit().weight(.medium))
                        Spacer()
                        Text("正午 \(state.noon)")
                            .font(.caption2.monospacedDigit())
                            .foregroundStyle(.primary.opacity(0.68))
                        Spacer()
                        Text("日落 \(state.set)")
                            .font(.caption.monospacedDigit().weight(.medium))
                    }

                    if let moonPhase = activeDay?.moonPhaseName, !moonPhase.isEmpty {
                        HStack(spacing: 8) {
                            Text("月相 · \(moonPhase)")
                                .font(.caption2.weight(.medium))
                                .foregroundStyle(.primary.opacity(0.72))
                            Spacer()
                            if let mr = activeDay?.moonrise, let ms = activeDay?.moonset {
                                Text("月出 \(forecast.clock(mr)) · 月落 \(forecast.clock(ms))")
                                    .font(.caption2.monospacedDigit())
                                    .foregroundStyle(.primary.opacity(0.62))
                            }
                        }
                    }
                }
            }
        }
    }
}

private struct SolarHorizonCanvasView: View, Animatable {
    var progress: Double
    let isDaylight: Bool
    let isPredawn: Bool
    let accent: Color

    var animatableData: Double {
        get { progress }
        set { progress = newValue }
    }

    var body: some View {
        Canvas { context, size in
            let cx = size.width * 0.5
            let yH = size.height - 10.0
            let rOut = max(36.0, min(size.width * 0.5 - 14.0, yH - 12.0))
            let u = rOut / 92.0
            let nTicks = 60
            let thetaS = Double.pi * (1.0 + progress)
            let twoSig = 2.0 * 0.14 * 0.14

            // 1. 180° 60 radial micro-ticks with Gaussian magnetic glow near sun
            for i in 0...nTicks {
                let th = Double.pi + (Double(i) / Double(nTicks)) * Double.pi
                let dTh = abs(th - thetaS)
                if isDaylight && dTh < 0.085 { continue }

                let isMaj = i % 15 == 0
                let isMid = i % 5 == 0
                let baseLen = (isMaj ? 12.5 : (isMid ? 8.5 : 5.5)) * u
                let baseW = (isMaj ? 1.65 : (isMid ? 1.25 : 0.95)) * u
                let passed = isDaylight && th <= thetaS
                let g = isDaylight ? exp(-(dTh * dTh) / twoSig) : 0.0

                let alpha: Double
                let lw: CGFloat
                let inR: CGFloat
                if passed {
                    let baseA = isMaj ? 0.88 : (isMid ? 0.72 : 0.56)
                    alpha = min(0.96, baseA + 0.22 * g)
                    lw = baseW + (0.42 + 0.35 * g) * u
                    inR = rOut - baseLen - 2.2 * u * g
                } else {
                    let baseA = isMaj ? 0.34 : (isMid ? 0.25 : 0.18)
                    alpha = isDaylight ? min(0.52, baseA + 0.16 * g) : baseA * 0.85
                    lw = baseW
                    inR = rOut - baseLen
                }

                let ca = CGFloat(cos(th))
                let sa = CGFloat(sin(th))
                var p = Path()
                p.move(to: CGPoint(x: cx + ca * inR, y: yH + sa * inR))
                p.addLine(to: CGPoint(x: cx + ca * rOut, y: yH + sa * rOut))
                context.stroke(p, with: .color(.primary.opacity(alpha)),
                               style: StrokeStyle(lineWidth: lw, lineCap: .round))
            }

            // 2. Concentric 25-dot inner rail
            let rDot = rOut - 18.0 * u
            for k in 0...24 {
                let phi = Double.pi + (Double(k) / 24.0) * Double.pi
                if isDaylight && abs(phi - thetaS) < 0.14 { continue }
                let passed = isDaylight && phi <= thetaS
                let r = (passed ? 1.15 : 0.85) * u
                let px = cx + rDot * CGFloat(cos(phi))
                let py = yH + rDot * CGFloat(sin(phi))
                context.fill(
                    Path(ellipseIn: CGRect(x: px - r, y: py - r, width: r * 2, height: r * 2)),
                    with: .color(.primary.opacity(passed ? 0.72 : (isDaylight ? 0.22 : 0.16)))
                )
            }

            // 3. Hairline horizon + 3 anchor ticks
            var hLine = Path()
            hLine.move(to: CGPoint(x: 0, y: yH))
            hLine.addLine(to: CGPoint(x: size.width, y: yH))
            context.stroke(hLine, with: .color(.primary.opacity(0.20)), style: StrokeStyle(lineWidth: 0.75))

            let anchors: [(CGFloat, CGFloat, Double)] = [
                (cx - rOut, 3.5 * u, 0.65),
                (cx, 2.5 * u, 0.36),
                (cx + rOut, 3.5 * u, 0.65)
            ]
            for (ax, topLen, al) in anchors {
                var a = Path()
                a.move(to: CGPoint(x: ax, y: yH - topLen))
                a.addLine(to: CGPoint(x: ax, y: yH + 3.5 * u))
                context.stroke(a, with: .color(.primary.opacity(al)), style: StrokeStyle(lineWidth: 1.1))
            }

            // 4. Daylight vernier needle + 8-dot signal-orange sun wheel / Night parked ring
            if isDaylight {
                var needleCtx = context
                needleCtx.translateBy(x: cx, y: yH)
                needleCtx.rotate(by: .degrees((progress - 0.5) * 180.0))
                var needle = Path()
                needle.move(to: CGPoint(x: -2.2 * u, y: -(rOut + 3.5 * u)))
                needle.addLine(to: CGPoint(x: 2.2 * u, y: -(rOut + 3.5 * u)))
                needle.addLine(to: CGPoint(x: 1.4 * u, y: -(rOut - 3.5 * u)))
                needle.addLine(to: CGPoint(x: 0.6 * u, y: -(rOut - 9.5 * u)))
                needle.addLine(to: CGPoint(x: -0.6 * u, y: -(rOut - 9.5 * u)))
                needle.addLine(to: CGPoint(x: -1.4 * u, y: -(rOut - 3.5 * u)))
                needle.closeSubpath()
                needleCtx.fill(needle, with: .color(.primary.opacity(0.95)))

                let sx = cx + rDot * CGFloat(cos(thetaS))
                let sy = yH + rDot * CGFloat(sin(thetaS))
                let coreR = 2.35 * u
                context.fill(Path(ellipseIn: CGRect(x: sx - coreR, y: sy - coreR, width: coreR * 2, height: coreR * 2)),
                             with: .color(.primary.opacity(0.95)))
                for j in 0..<8 {
                    let ang = Double(j) * (Double.pi / 4.0)
                    let dr = 0.90 * u
                    let rx = sx + 4.8 * u * CGFloat(cos(ang))
                    let ry = sy + 4.8 * u * CGFloat(sin(ang))
                    context.fill(Path(ellipseIn: CGRect(x: rx - dr, y: ry - dr, width: dr * 2, height: dr * 2)),
                                 with: .color(accent.opacity(0.92)))
                }
            } else {
                let nx = isPredawn ? (cx - rOut) : (cx + rOut)
                let rr = 3.2 * u
                context.stroke(
                    Path(ellipseIn: CGRect(x: nx - rr, y: yH - rr, width: rr * 2, height: rr * 2)),
                    with: .color(.primary.opacity(0.68)),
                    style: StrokeStyle(lineWidth: 1.35 * u)
                )
            }
        }
    }
}

// MARK: - 02 / 开放式发丝传感阵 (2x3 Compact/Standard, 3x2 iPadOS Ultra-Wide)

struct AtmosphericSensorsCard: View {
    let forecast: Forecast
    let reading: Reading
    let unit: String
    let columns: Int
    let isNow: Bool
    let isScrubbing: Bool
    let animate: Bool

    @AppStorage("vernier.matrixType") private var matrixType = true

    private var animSpec: Animation? {
        animate ? .spring(response: isScrubbing ? 0.14 : 0.42, dampingFraction: 0.86) : nil
    }

    var body: some View {
        let gridCols = Array(
            repeating: GridItem(.flexible(), spacing: 18, alignment: .topLeading),
            count: max(2, min(3, columns))
        )
        let feelsDelta: Double? = {
            guard let feels = reading.feelsLike, let temp = reading.temperature else { return nil }
            return feels - temp
        }()
        let feelsTag: String = {
            guard let delta = feelsDelta else { return "" }
            let rounded = Int(delta.rounded())
            return rounded > 0 ? "+\(rounded)°" : (rounded < 0 ? "\(rounded)°" : "±0°")
        }()
        let feelsNote: String = {
            guard let delta = feelsDelta else {
                return reading.feelsLike == nil ? "待同步" : "体感实测"
            }
            return delta <= -1.5 ? "风寒偏冷" : (delta >= 1.5 ? "湿热偏暖" : "与实测温度接近")
        }()

        let uvVal = reading.uv
        let uvText = uvVal.map { $0 >= 11 ? "11+" : "\(Int($0.rounded()))" } ?? "—"
        let uvLabel: String = {
            guard let uv = uvVal else { return "" }
            return uv >= 11 ? "极强" : uv >= 8 ? "很强" : uv >= 6 ? "强" : uv >= 3 ? "中等" : "弱"
        }()
        let uvNote: String = {
            guard let uv = uvVal else { return "待同步" }
            return uv >= 6 ? "午间减少直晒" : "日照强度适中"
        }()

        let aqi = forecast.aqi
        let aqiSubTag: String = {
            var parts: [String] = []
            if let std = forecast.aqiStandard, !std.isEmpty {
                parts.append(std)
            }
            if let pm = forecast.pm25 {
                parts.append("PM2.5 \(Int(pm.rounded()))")
            }
            return parts.joined(separator: " · ")
        }()
        let aqiNote: String = {
            guard let level = forecast.aqiCategory ?? forecast.aqiLevelLabel() else { return "待同步" }
            if let primary = forecast.primaryPollutant, !primary.isEmpty {
                return "\(level) · 首要 \(primary)"
            }
            return level
        }()

        let pressure = reading.pressure
        let pText = pressure.map { "\(Int($0.rounded()))" } ?? "—"
        let pNote: String = {
            guard let p = pressure else { return "待同步" }
            let pInt = Int(p.rounded())
            return pInt < 1005 ? "偏低 · 气旋趋近" : (pInt > 1020 ? "偏高 · 大气稳定" : "正常 · 气压平稳")
        }()

        let visKm = reading.visibility.map { $0 / 1000.0 }
        let visText: String = {
            guard let v = visKm else { return "—" }
            return v >= 10 ? "\(Int(v.rounded()))" : String(format: "%.1f", v)
        }()
        let visNote: String = {
            guard let v = visKm else { return "待同步" }
            return v >= 15 ? "通透极佳" : (v >= 8 ? "清晰良好" : (v >= 3 ? "轻度朦胧" : "能见度偏低"))
        }()

        let dewC = reading.dewPoint
        let dewText = temperature(dewC, unit: unit)
        let dewNote: String = {
            guard let d = dewC else { return "待同步" }
            return d < 10 ? "干爽舒适" : (d < 16 ? "湿度适宜" : (d < 21 ? "微有潮感" : "闷热潮湿"))
        }()

        let gustVal = reading.windGusts
        let gustNote: String = {
            guard let g = gustVal else { return "待同步" }
            return g < 20 ? "平缓" : (g < 40 ? "一阵风" : "强劲阵风")
        }()
        let cloudVal = reading.cloudCover
        let cloudNote: String = {
            guard let c = cloudVal else { return "待同步" }
            return c < 20 ? "晴空" : (c < 50 ? "多云" : (c < 80 ? "多云阴" : "云蔽天"))
        }()
        let solarVal = reading.solarRadiation ?? reading.shortwave
        let solarText = solarVal.map { "\(Int($0.rounded()))" } ?? "—"
        let solarNote: String = {
            guard let s = solarVal else { return "待同步" }
            if s < 50 { return "微弱辐射" }
            if s < 300 { return "柔和散射" }
            if s < 700 { return "中等日照" }
            return "强烈日照"
        }()

        WeatherInstrumentSection(
            "环境传感",
            trailing: isNow ? "实时传感" : "\(forecast.clock(reading.time)) · 预报"
        ) {
            LazyVGrid(columns: gridCols, alignment: .leading, spacing: 18) {
                sensorCell(title: "体感温度", subTag: feelsTag, value: temperature(reading.feelsLike, unit: unit), unitText: "", note: feelsNote) {
                    FeelsLikeVernierGauge(deltaC: feelsDelta ?? 0, hasValue: feelsDelta != nil)
                        .animation(animSpec, value: feelsDelta ?? 0)
                }

                sensorCell(title: "紫外线", subTag: "", value: uvText, unitText: uvLabel, note: uvNote) {
                    UvDotMatrixGauge(uvVal: uvVal ?? 0, hasValue: uvVal != nil)
                        .animation(animSpec, value: uvVal ?? 0)
                }

                sensorCell(title: "空气质量", subTag: aqiSubTag, value: aqi.map(String.init) ?? "—", unitText: aqi != nil ? "AQI" : "", note: aqiNote) {
                    AqiStepGauge(aqiVal: aqi.map(Double.init) ?? 0, hasValue: aqi != nil)
                        .animation(animSpec, value: aqi ?? 0)
                }

                sensorCell(title: "海平面气压", subTag: "", value: pText, unitText: pressure != nil ? "hPa" : "", note: pNote) {
                    BarometerScaleGauge(hpa: pressure ?? 0, hasValue: pressure != nil)
                        .animation(animSpec, value: pressure ?? 0)
                }

                sensorCell(title: "能见度", subTag: "", value: visText, unitText: visKm != nil ? "km" : "", note: visNote) {
                    VisibilityOpticalGauge(visKm: visKm ?? 0, hasValue: visKm != nil)
                        .animation(animSpec, value: visKm ?? 0)
                }

                sensorCell(title: "露点温度", subTag: "", value: dewText, unitText: "", note: dewNote) {
                    DewPointZoneGauge(dewC: dewC ?? 0, hasValue: dewC != nil)
                        .animation(animSpec, value: dewC ?? 0)
                }

                sensorCell(title: "阵风", subTag: "", value: gustVal.map { "\(Int($0.rounded()))" } ?? "—", unitText: gustVal != nil ? "km/h" : "", note: gustNote) {
                    GustScaleGauge(gustKmh: gustVal ?? 0, hasValue: gustVal != nil)
                        .animation(animSpec, value: gustVal ?? 0)
                }

                sensorCell(title: "云量", subTag: "", value: cloudVal.map(String.init) ?? "—", unitText: cloudVal != nil ? "%" : "", note: cloudNote) {
                    CloudStepGauge(cloudPct: Double(cloudVal ?? 0), hasValue: cloudVal != nil)
                        .animation(animSpec, value: Double(cloudVal ?? 0))
                }

                sensorCell(title: "太阳辐射", subTag: "", value: solarText, unitText: solarVal != nil ? "W/m²" : "", note: solarNote) {
                    SolarRadiationGauge(watts: solarVal ?? 0, hasValue: solarVal != nil)
                        .animation(animSpec, value: solarVal ?? 0)
                }
            }
        }
    }

    private func sensorCell<Gauge: View>(
        title: String,
        subTag: String,
        value: String,
        unitText: String,
        note: String,
        @ViewBuilder gauge: () -> Gauge
    ) -> some View {
        VStack(alignment: .leading, spacing: 7) {
            HStack {
                Text(title)
                    .font(.caption.weight(.medium))
                    .foregroundStyle(.primary.opacity(0.70))
                    .lineLimit(1)
                Spacer(minLength: 4)
                if !subTag.isEmpty {
                    Text(subTag)
                        .font(.system(size: 10, weight: .medium, design: .monospaced))
                        .foregroundStyle(.primary.opacity(0.68))
                        .lineLimit(1)
                }
            }

            HStack(alignment: .firstTextBaseline, spacing: 5) {
                Text(value)
                    .font(matrixType
                        ? .custom("KonghouMatrix-Bold", fixedSize: 25)
                        : .system(size: 24, weight: .bold, design: .monospaced))
                    .foregroundStyle(.primary)
                    .lineLimit(1)
                    .minimumScaleFactor(0.78)
                if !unitText.isEmpty {
                    Text(unitText)
                        .font(.caption.weight(.medium))
                        .foregroundStyle(.primary.opacity(0.70))
                        .lineLimit(1)
                }
            }

            gauge().frame(height: 24)

            Text(note)
                .font(.caption2)
                .foregroundStyle(.primary.opacity(0.74))
                .lineLimit(1)
        }
        .frame(maxWidth: .infinity, alignment: .leading)
    }
}

// MARK: - 6 Animated Physical Micro-Gauges (1:1 Android Port)

private struct FeelsLikeVernierGauge: View, Animatable {
    var deltaC: Double
    let hasValue: Bool
    var animatableData: Double { get { deltaC } set { deltaC = newValue } }

    var body: some View {
        Canvas { context, size in
            let n = 21, c = 10
            let padX: CGFloat = 2
            let cy = size.height * 0.5
            let step = (size.width - padX * 2) / CGFloat(n - 1)
            let u = hasValue ? min(1, max(-1, deltaC / 6.0)) : 0
            let f = Double(c) + u * Double(c)
            let xNeedle = padX + CGFloat(f) * step
            let moat: CGFloat = 2.4

            for i in 0..<n {
                let x = padX + CGFloat(i) * step
                if hasValue && abs(x - xNeedle) < moat { continue }
                let isZero = i == c
                let isAct = hasValue && ((u > 0 && i > c && i <= Int(floor(f))) || (u < 0 && i < c && i >= Int(ceil(f))))
                var lh: CGFloat = (i == 5 || i == 15) ? 10 : 7.5
                var lw: CGFloat = 1.2
                var alpha: Double = (i == 5 || i == 15) ? 0.30 : 0.22
                if isZero { lh = 15; lw = 1.45; alpha = hasValue ? 0.52 : 0.28 }
                else if isAct {
                    let p = abs(Double(i - c)) / max(abs(f - Double(c)), 1.0)
                    lh = 9.0 + 2.2 * CGFloat(p)
                    lw = 1.45
                    alpha = 0.32 + 0.50 * pow(p, 1.15)
                }
                var path = Path()
                path.move(to: CGPoint(x: x, y: cy - lh * 0.5))
                path.addLine(to: CGPoint(x: x, y: cy + lh * 0.5))
                context.stroke(path, with: .color(.primary.opacity(alpha)), style: StrokeStyle(lineWidth: lw, lineCap: .round))
            }
            if hasValue {
                var needle = Path()
                needle.move(to: CGPoint(x: xNeedle, y: cy - 9.5))
                needle.addLine(to: CGPoint(x: xNeedle, y: cy + 9.5))
                context.stroke(needle, with: .color(.primary.opacity(0.96)), style: StrokeStyle(lineWidth: 2.4, lineCap: .round))
            }
        }
    }
}

private struct UvDotMatrixGauge: View, Animatable {
    var uvVal: Double
    let hasValue: Bool
    var animatableData: Double { get { uvVal } set { uvVal = newValue } }

    var body: some View {
        Canvas { context, size in
            let uv = hasValue ? max(0, uvVal) : 0
            let rBase: CGFloat = 1.55, rMin: CGFloat = 1.85, rMax: CGFloat = 3.2
            let cy = size.height * 0.5 - 1.5
            let span = size.width - rMax * 2
            let baseAlpha = 0.20

            for i in 0..<11 {
                let cx = rMax + CGFloat(Double(i) / 10.0) * span
                let t = Double(i) / 10.0
                let fullTarget = rMin + (rMax - rMin) * CGFloat(pow(t, 0.85))
                let fullAlpha = 0.44 + 0.52 * pow(t, 0.8)
                let lvl = Double(i + 1)
                let r: CGFloat
                let alpha: Double
                if hasValue && uv >= lvl { r = fullTarget; alpha = fullAlpha }
                else if hasValue && uv > Double(i) {
                    let fr = uv - Double(i)
                    r = rBase + (fullTarget - rBase) * CGFloat(fr)
                    alpha = baseAlpha + (fullAlpha - baseAlpha) * fr
                } else { r = rBase; alpha = baseAlpha }

                context.fill(Path(ellipseIn: CGRect(x: cx - r, y: cy - r, width: r * 2, height: r * 2)),
                             with: .color(.primary.opacity(alpha)))
                if i == 0 || i == 2 || i == 5 || i == 7 || i == 10 {
                    var tick = Path()
                    tick.move(to: CGPoint(x: cx, y: size.height - 4.5))
                    tick.addLine(to: CGPoint(x: cx, y: size.height - 2.0))
                    context.stroke(tick, with: .color(.primary.opacity(0.26)), style: StrokeStyle(lineWidth: 0.75))
                }
            }
        }
    }
}

private struct AqiStepGauge: View, Animatable {
    var aqiVal: Double
    let hasValue: Bool
    var animatableData: Double { get { aqiVal } set { aqiVal = newValue } }

    var body: some View {
        Canvas { context, size in
            let v = max(0, aqiVal)
            let pos = v <= 200 ? (v / 10.0) : (20.0 + 3.0 * min(1, max(0, (v - 200) / 300.0)))
            let padX: CGFloat = 2
            let yBase = size.height - 3.5
            let dx = (size.width - padX * 2) / 23.0
            let xCur = padX + CGFloat(pos) * dx

            func barH(_ idx: Double) -> CGFloat {
                let band = min(4, Int(floor(idx / 5.0)))
                return CGFloat(4.5 + 3.0 * (idx / 23.0) + 1.5 * Double(band))
            }

            for i in 0..<24 {
                let x = padX + CGFloat(i) * dx
                let bh = barH(Double(i))
                let active = hasValue && i <= Int(floor(pos))
                var alpha = active ? (0.40 + 0.36 * (Double(i) / 23.0)) : 0.20
                if hasValue && abs(x - xCur) < 2.8 { alpha *= 0.32 }
                var p = Path()
                p.move(to: CGPoint(x: x, y: yBase))
                p.addLine(to: CGPoint(x: x, y: yBase - bh))
                context.stroke(p, with: .color(.primary.opacity(alpha)), style: StrokeStyle(lineWidth: 1.4, lineCap: .round))
            }

            if hasValue {
                let curTop = max(1.5, yBase - barH(min(23, max(0, pos))) - 3.5)
                var needle = Path()
                needle.move(to: CGPoint(x: xCur, y: yBase + 1.2))
                needle.addLine(to: CGPoint(x: xCur, y: curTop))
                context.stroke(needle, with: .color(.primary.opacity(0.96)), style: StrokeStyle(lineWidth: 2.5, lineCap: .round))
            }
        }
    }
}

private struct BarometerScaleGauge: View, Animatable {
    var hpa: Double
    let hasValue: Bool
    var animatableData: Double { get { hpa } set { hpa = newValue } }

    var body: some View {
        Canvas { context, size in
            let padX: CGFloat = 3
            let len = size.width - padX * 2
            let yBase = size.height - 4.5
            let u = hpa < 1013 ? -min(1, max(0, (1013 - hpa) / 28.0)) : min(1, max(0, (hpa - 1013) / 27.0))
            let xp = padX + CGFloat((u + 1.0) * 0.5) * len
            let xc = padX + len * 0.5

            var base = Path()
            base.move(to: CGPoint(x: padX, y: yBase))
            base.addLine(to: CGPoint(x: size.width - padX, y: yBase))
            context.stroke(base, with: .color(.primary.opacity(0.18)), style: StrokeStyle(lineWidth: 0.65))

            let minS = min(xc, xp), maxS = max(xc, xp)
            for i in -12...12 {
                let x = padX + CGFloat(Double(i + 12) / 24.0) * len
                let inDelta = hasValue && x >= minS && x <= maxS
                let th: CGFloat = i == 0 ? 11.5 : (abs(i) % 4 == 0 ? 8.2 : 5.0)
                let tw: CGFloat = i == 0 ? 1.4 : (abs(i) % 4 == 0 ? 1.1 : 0.9)
                let al: Double = i == 0 ? 0.58 : (abs(i) % 4 == 0 ? (inDelta ? 0.52 : 0.30) : (inDelta ? 0.44 : 0.22))
                var p = Path()
                p.move(to: CGPoint(x: x, y: yBase + (i == 0 ? 1.5 : 0)))
                p.addLine(to: CGPoint(x: x, y: yBase - th))
                context.stroke(p, with: .color(.primary.opacity(al)), style: StrokeStyle(lineWidth: tw))
            }

            if hasValue {
                let hw: CGFloat = 0.9
                var needle = Path()
                needle.move(to: CGPoint(x: xp, y: 2.5))
                needle.addLine(to: CGPoint(x: xp + hw, y: 5.2))
                needle.addLine(to: CGPoint(x: xp + hw, y: yBase + 2.0))
                needle.addLine(to: CGPoint(x: xp - hw, y: yBase + 2.0))
                needle.addLine(to: CGPoint(x: xp - hw, y: 5.2))
                needle.closeSubpath()
                context.fill(needle, with: .color(.primary.opacity(0.96)))
            }
        }
    }
}

private struct VisibilityOpticalGauge: View, Animatable {
    var visKm: Double
    let hasValue: Bool
    var animatableData: Double { get { visKm } set { visKm = newValue } }

    var body: some View {
        Canvas { context, size in
            let count = 20
            let maxKm = 20.0
            let padX: CGFloat = 3
            let len = size.width - padX * 2
            let yCenter = size.height * 0.5 + 1.5
            let deltaD = maxKm / Double(count)
            let v = max(0, visKm)
            let vEff = max(v, 0.5)
            let frontIdx = min(count - 1, max(0, Int(floor(v / deltaD)) - 1))

            for k in 0..<count {
                let d = (Double(k + 1) / Double(count)) * maxKm
                let x = padX + CGFloat(Double(k) / Double(count - 1)) * len
                let alpha: Double
                let barH: CGFloat
                if !hasValue {
                    alpha = 0.16
                    barH = 7.0
                } else if d <= vEff {
                    alpha = 0.92 - 0.20 * pow(d / vEff, 1.6)
                    barH = 11.0
                } else {
                    let over = (d - vEff) / deltaD
                    alpha = 0.12 + 0.62 * exp(-0.65 * over)
                    barH = CGFloat(6.5 + 4.5 * exp(-0.45 * over))
                }
                var p = Path()
                p.move(to: CGPoint(x: x, y: yCenter - barH * 0.5))
                p.addLine(to: CGPoint(x: x, y: yCenter + barH * 0.5))
                context.stroke(p, with: .color(.primary.opacity(alpha)), style: StrokeStyle(lineWidth: 1.3, lineCap: .round))
                if hasValue && k == frontIdx && v > 0 {
                    let r: CGFloat = 1.2
                    let py = yCenter - barH * 0.5 - 2.8
                    context.fill(Path(ellipseIn: CGRect(x: x - r, y: py - r, width: r * 2, height: r * 2)),
                                 with: .color(.primary.opacity(0.96)))
                }
            }
        }
    }
}

private struct DewPointZoneGauge: View, Animatable {
    var dewC: Double
    let hasValue: Bool
    var animatableData: Double { get { dewC } set { dewC = newValue } }

    var body: some View {
        Canvas { context, size in
            let bounds: [Double] = [0, 10, 16, 21, 28]
            let groups = 4, perGroup = 5
            let padX: CGFloat = 2, gap: CGFloat = 7
            let yBase = size.height - 4.0
            let td = min(bounds[groups], max(bounds[0], dewC))
            var gAct = groups - 1
            for g in 0..<groups where td <= bounds[g + 1] { gAct = g; break }
            let t = (td - bounds[gAct]) / (bounds[gAct + 1] - bounds[gAct])
            let wSeg = (size.width - padX * 2 - CGFloat(groups - 1) * gap) / CGFloat(groups)
            let sIn = wSeg / CGFloat(perGroup - 1)
            let xNeedle = padX + CGFloat(gAct) * (wSeg + gap) + CGFloat(t) * wSeg

            for g in 0..<groups {
                let xStart = padX + CGFloat(g) * (wSeg + gap)
                let active = hasValue && g == gAct
                var under = Path()
                under.move(to: CGPoint(x: xStart, y: yBase + 2.8))
                under.addLine(to: CGPoint(x: xStart + wSeg, y: yBase + 2.8))
                context.stroke(under, with: .color(.primary.opacity(active ? 0.40 : 0.14)), style: StrokeStyle(lineWidth: 1.0, lineCap: .round))

                for m in 0..<perGroup {
                    let x = xStart + CGFloat(m) * sIn
                    if hasValue && abs(x - xNeedle) < 2.2 { continue }
                    let lh: CGFloat = active ? 11.0 : 7.5
                    let lw: CGFloat = active ? 1.35 : 1.15
                    let al: Double = !active ? 0.20 : (x < xNeedle ? 0.48 : 0.28)
                    var p = Path()
                    p.move(to: CGPoint(x: x, y: yBase - lh))
                    p.addLine(to: CGPoint(x: x, y: yBase))
                    context.stroke(p, with: .color(.primary.opacity(al)), style: StrokeStyle(lineWidth: lw, lineCap: .round))
                }
            }
            if hasValue {
                var needle = Path()
                needle.move(to: CGPoint(x: xNeedle, y: yBase - 16.5))
                needle.addLine(to: CGPoint(x: xNeedle, y: yBase))
                context.stroke(needle, with: .color(.primary.opacity(0.96)), style: StrokeStyle(lineWidth: 2.4, lineCap: .round))
            }
        }
    }
}

private struct SolarRadiationGauge: View, Animatable {
    var watts: Double
    let hasValue: Bool
    var animatableData: Double { get { watts } set { watts = newValue } }

    var body: some View {
        Canvas { context, size in
            let count = 16
            let padX: CGFloat = 2
            let len = size.width - padX * 2
            let yBase = size.height - 4.0
            let norm = hasValue ? min(1.0, max(0.0, watts / 1000.0)) : 0.0
            let filled = Int((norm * Double(count)).rounded(.down))

            for i in 0..<count {
                let x = padX + CGFloat(Double(i) / Double(count - 1)) * len
                let ratio = Double(i + 1) / Double(count)
                let h: CGFloat = 4.5 + 10.5 * CGFloat(pow(ratio, 0.85))
                let active = hasValue && i <= filled && watts > 0
                var p = Path()
                p.move(to: CGPoint(x: x, y: yBase))
                p.addLine(to: CGPoint(x: x, y: yBase - h))
                context.stroke(
                    p,
                    with: .color(.primary.opacity(active ? (0.42 + 0.50 * ratio) : 0.16)),
                    style: StrokeStyle(lineWidth: 1.5, lineCap: .round)
                )
            }
        }
    }
}

private struct GustScaleGauge: View, Animatable {
    var gustKmh: Double
    let hasValue: Bool
    var animatableData: Double { get { gustKmh } set { gustKmh = newValue } }

    var body: some View {
        Canvas { context, size in
            let padX: CGFloat = 3
            let len = size.width - padX * 2
            let yBase = size.height - 4.5
            let g = min(100, max(0, gustKmh))
            let xp = padX + CGFloat(g / 100.0) * len
            var base = Path()
            base.move(to: CGPoint(x: padX, y: yBase))
            base.addLine(to: CGPoint(x: size.width - padX, y: yBase))
            context.stroke(base, with: .color(.primary.opacity(0.18)), style: StrokeStyle(lineWidth: 0.65))
            for i in 0...20 {
                let x = padX + CGFloat(Double(i) / 20.0) * len
                let inDelta = hasValue && x <= xp
                let th: CGFloat = i % 5 == 0 ? 8.2 : 5.0
                let tw: CGFloat = i % 5 == 0 ? 1.1 : 0.9
                var p = Path()
                p.move(to: CGPoint(x: x, y: yBase))
                p.addLine(to: CGPoint(x: x, y: yBase - th))
                context.stroke(p, with: .color(.primary.opacity(inDelta ? 0.50 : 0.22)), style: StrokeStyle(lineWidth: tw))
            }
            if hasValue {
                let hw: CGFloat = 0.9
                var needle = Path()
                needle.move(to: CGPoint(x: xp, y: 2.5))
                needle.addLine(to: CGPoint(x: xp + hw, y: 5.2))
                needle.addLine(to: CGPoint(x: xp + hw, y: yBase + 2.0))
                needle.addLine(to: CGPoint(x: xp - hw, y: yBase + 2.0))
                needle.addLine(to: CGPoint(x: xp - hw, y: 5.2))
                needle.closeSubpath()
                context.fill(needle, with: .color(.primary.opacity(0.96)))
            }
        }
    }
}

private struct CloudStepGauge: View, Animatable {
    var cloudPct: Double
    let hasValue: Bool
    var animatableData: Double { get { cloudPct } set { cloudPct = newValue } }

    var body: some View {
        Canvas { context, size in
            let count = 10
            let padX: CGFloat = 3
            let gap: CGFloat = 4
            let totalGap = gap * CGFloat(count - 1)
            let wSeg = (size.width - padX * 2 - totalGap) / CGFloat(count)
            let yBase = size.height - 4.0
            let maxH: CGFloat = 14.0
            let pct = min(100, max(0, cloudPct))
            let filled = Int(pct / 10.0)
            for k in 0..<count {
                let x = padX + CGFloat(k) * (wSeg + gap)
                let active = hasValue && (k < filled || (k == filled && pct.truncatingRemainder(dividingBy: 10.0) >= 5.0))
                let h = maxH * CGFloat(Double(k + 1) / Double(count))
                var p = Path()
                p.move(to: CGPoint(x: x + wSeg * 0.5, y: yBase))
                p.addLine(to: CGPoint(x: x + wSeg * 0.5, y: yBase - h))
                context.stroke(p, with: .color(.primary.opacity(active ? 0.72 : 0.16)), style: StrokeStyle(lineWidth: 1.8, lineCap: .round))
            }
        }
    }
}

// MARK: - 03 / 7 日精密垂直刻度温差表 (1:1 Android MicroTickRangeStrip + Silkscreen Footer)

struct SevenDayForecastCard: View {
    let forecast: Forecast
    let reading: Reading
    let unit: String
    let animate: Bool
    let feedback: Bool
    var provenance: WeatherDataProvenance? = nil

    @Environment(\.colorScheme) private var scheme
    @State private var expandedDayID: Date?

    var body: some View {
        let cal: Calendar = {
            var c = Calendar(identifier: .gregorian)
            c.timeZone = forecast.zone
            return c
        }()
        let today = cal.startOfDay(for: forecast.current.time)
        let upcomingDays = Array(forecast.days.filter { ($0.sunrise ?? $0.time) >= today }.prefix(7))
        let globalLow = upcomingDays.compactMap(\.low).min() ?? 0
        let globalHigh = upcomingDays.compactMap(\.high).max() ?? 30
        let orange = VernierPalette.signalOrange(for: scheme)

        WeatherInstrumentSection(
            "7 日预报",
            trailing: "\(temperature(globalLow, unit: unit)) — \(temperature(globalHigh, unit: unit))"
        ) {
            ForEach(upcomingDays) { day in
                let isExpanded = expandedDayID == day.id
                let isActiveDay = cal.isDate(day.sunrise ?? day.time, inSameDayAs: reading.time)
                let kind = WeatherKind(wmo: day.code, day: true)

                VStack(spacing: 6) {
                    Button {
                        withAnimation(animate ? .spring(response: 0.28, dampingFraction: 0.84) : nil) {
                            expandedDayID = isExpanded ? nil : day.id
                        }
                        if feedback { VernierHaptics.shared.buttonFeedback() }
                    } label: {
                        HStack(spacing: 8) {
                            Text(forecast.relativeDayLabel(for: day.sunrise ?? day.time))
                                .font(.subheadline.weight(isActiveDay ? .bold : .regular))
                                .frame(width: 38, alignment: .leading)

                            VernierIcon(VernierIconKind(weather: kind), size: 17)

                            VStack(alignment: .leading, spacing: 1) {
                                Text(kind.label)
                                    .font(.caption)
                                    .foregroundStyle(.primary.opacity(0.75))
                                    .lineLimit(1)
                                if let p = day.rainChanceMax, p >= 20 {
                                    Text("\(p)%")
                                        .font(.system(size: 9.5, weight: .semibold).monospacedDigit())
                                        .foregroundStyle(orange.opacity(0.92))
                                }
                            }
                            .frame(width: 44, alignment: .leading)

                            Text(temperature(day.low, unit: unit))
                                .font(.caption.monospacedDigit())
                                .foregroundStyle(.primary.opacity(0.68))
                                .frame(width: 30, alignment: .trailing)

                            PrecisionMicroTickRangeStrip(
                                dayMin: day.low ?? globalLow,
                                dayMax: day.high ?? globalHigh,
                                globalMin: globalLow,
                                globalMax: globalHigh,
                                currentTemp: isActiveDay ? reading.temperature : nil,
                                isActiveDay: isActiveDay
                            )
                            .frame(height: 22)

                            Text(temperature(day.high, unit: unit))
                                .font(.caption.monospacedDigit().weight(.semibold))
                                .frame(width: 30, alignment: .trailing)
                        }
                        .padding(.vertical, 5)
                        .padding(.horizontal, isExpanded ? 8 : 0)
                        .contentShape(Rectangle())
                    }
                    .buttonStyle(.plain)
                    .hoverEffect(.highlight)

                    if isExpanded {
                        VStack(spacing: 4) {
                            HStack {
                                let rainStr: String = {
                                    if let sum = day.rainSum, sum >= 0.1 {
                                        return String(format: "降水 %.1fmm (%d%%)", sum, day.rainChanceMax ?? 0)
                                    }
                                    return "降水概率 \(day.rainChanceMax ?? 0)%"
                                }()
                                Text(rainStr).font(.caption2.monospacedDigit())
                                Spacer()
                                if let w = day.windMax {
                                    Text("最大风 \(Int(w.rounded())) km/h")
                                        .font(.caption2.monospacedDigit())
                                        .foregroundStyle(.primary.opacity(0.72))
                                }
                            }
                            HStack {
                                if let uv = day.uvMax {
                                    Text("紫外线 \(Int(uv.rounded()))")
                                        .font(.caption2.monospacedDigit())
                                        .foregroundStyle(.primary.opacity(0.72))
                                }
                                Spacer()
                                if let sr = day.sunrise, let ss = day.sunset {
                                    Text("日出 \(forecast.clock(sr)) · 日落 \(forecast.clock(ss))")
                                        .font(.caption2.monospacedDigit())
                                        .foregroundStyle(.primary.opacity(0.72))
                                }
                            }
                            if day.snowfallSum != nil || day.precipitationHours != nil || day.windGustsMax != nil {
                                HStack {
                                    let snowStr = day.snowfallSum.map { String(format: "降雪 %.1fcm", $0) }
                                    let hourStr = day.precipitationHours.map { String(format: "降水 %.1fh", $0) }
                                    let bits = [snowStr, hourStr].compactMap { $0 }
                                    Text(bits.joined(separator: " · "))
                                        .font(.caption2.monospacedDigit())
                                        .foregroundStyle(.primary.opacity(0.72))
                                    Spacer()
                                    if let gm = day.windGustsMax {
                                        Text("最大阵风 \(Int(gm.rounded())) km/h")
                                            .font(.caption2.monospacedDigit())
                                            .foregroundStyle(.primary.opacity(0.72))
                                    }
                                }
                            }
                        }
                        .padding(.horizontal, 10)
                        .padding(.bottom, 10)
                        .transition(.opacity.combined(with: .move(edge: .top)))
                    }
                }
                .background(isExpanded ? Color.primary.opacity(0.06) : Color.clear,
                            in: Rectangle())
            }

            HStack {
                Text("VERNIER · METEOROLOGICAL INSTRUMENT · 120-DIV")
                    .font(.system(size: 9, weight: .medium, design: .monospaced))
                    .tracking(1.1)
                    .foregroundStyle(.primary.opacity(0.46))
                Spacer()
                if provenance?.providerId == .qweather {
                    Link("和风天气 QWeather", destination: URL(string: "https://dev.qweather.com/")!)
                        .font(.caption2)
                        .foregroundStyle(.primary.opacity(0.68))
                        .underline()
                } else {
                    Link("Open-Meteo", destination: URL(string: "https://open-meteo.com/")!)
                        .font(.caption2)
                        .foregroundStyle(.primary.opacity(0.68))
                        .underline()
                }
            }
            .padding(.top, 8)
        }
    }
}

private struct PrecisionMicroTickRangeStrip: View {
    let dayMin: Double
    let dayMax: Double
    let globalMin: Double
    let globalMax: Double
    let currentTemp: Double?
    let isActiveDay: Bool

    var body: some View {
        Canvas { context, size in
            let pitch: CGFloat = 4.0
            let actW: CGFloat = 1.5
            let baseW: CGFloat = 1.0
            let moat: CGFloat = 2.6
            let count = Int(floor((size.width - actW) / pitch)) + 1
            guard count >= 2 else { return }

            let usedW = CGFloat(count - 1) * pitch + actW
            let offX = (size.width - usedW) * 0.5
            let cy = size.height * 0.5
            let span = max(1.0, globalMax - globalMin)

            let uMin = min(1, max(0, (dayMin - globalMin) / span))
            let uMax = min(1, max(0, (dayMax - globalMin) / span))
            let iStart = Int((uMin * Double(count - 1)).rounded())
            var iEnd = Int((uMax * Double(count - 1)).rounded())
            if iEnd == iStart && dayMax > dayMin { iEnd = min(count - 1, iStart + 1) }

            let curX: CGFloat? = {
                guard isActiveDay, let ct = currentTemp else { return nil }
                let uCur = min(uMax, max(uMin, (ct - globalMin) / span))
                return offX + actW * 0.5 + CGFloat(uCur) * CGFloat(count - 1) * pitch
            }()

            for i in 0..<count {
                let x = offX + actW * 0.5 + CGFloat(i) * pitch
                if let curX, abs(x - curX) < moat { continue }
                let isAct = i >= iStart && i <= iEnd
                let halfH: CGFloat = isAct ? 6.0 : 3.0
                var p = Path()
                p.move(to: CGPoint(x: x, y: cy - halfH))
                p.addLine(to: CGPoint(x: x, y: cy + halfH))
                context.stroke(
                    p,
                    with: .color(.primary.opacity(isAct ? (isActiveDay ? 0.90 : 0.74) : 0.22)),
                    style: StrokeStyle(lineWidth: isAct ? actW : baseW)
                )
            }

            if let curX {
                var pin = Path()
                pin.move(to: CGPoint(x: curX, y: cy - 9.5))
                pin.addLine(to: CGPoint(x: curX, y: cy + 9.5))
                context.stroke(pin, with: .color(.primary), style: StrokeStyle(lineWidth: 2.0))
            }
        }
    }
}
