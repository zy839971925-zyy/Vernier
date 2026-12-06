import SwiftUI

struct WeatherPage: View {
    @Bindable var store: WeatherStore
    let selectCities: () -> Void
    let openSettings: () -> Void
    let swipe: (Int) -> Void

    @AppStorage("vernier.units") private var units = "c"
    @AppStorage("vernier.matrixType") private var matrixType = true
    @AppStorage("vernier.motion") private var motion = true
    @AppStorage("vernier.sky") private var physicalSky = true
    @AppStorage("vernier.feedback") private var feedback = true

    @ScaledMetric(relativeTo: .largeTitle) private var temperatureSize = 68.0
    @Environment(\.layoutMetrics) private var metrics
    @Environment(\.accessibilityReduceMotion) private var reduceMotion
    @Environment(\.colorScheme) private var scheme

    @State private var expandedDayID: Date?

    private var animate: Bool { motion && !reduceMotion }
    private var gap: CGFloat { metrics.usesSplitColumns ? 24 : 16 }

    var body: some View {
        Group {
            if metrics.usesSplitColumns, let forecast = store.forecast {
                expandedSplitBody(forecast)
            } else {
                singleColumnScrollBody
            }
        }
    }

    // MARK: - Expanded Golden Two-Column Layout (>880pt iPadOS / iPhone Duo Landscape)

    private func expandedSplitBody(_ forecast: Forecast) -> some View {
        let reading = forecast.hours.first { $0.time == store.selectedTime } ?? forecast.current
        return VStack(alignment: .leading, spacing: 18) {
            header(forecast: forecast, reading: reading)
            HStack(alignment: .top, spacing: 28) {
                // Left Sticky Primary Instrument Column (~38% width): Dial + Temp + TimeTape Card
                ScrollView(.vertical, showsIndicators: false) {
                    VStack(spacing: 16) {
                        instrument(forecast, reading)
                        timelineCard(forecast, reading)
                    }
                    .padding(.bottom, 24)
                }
                .frame(width: min(440, max(340, metrics.size.width * 0.38)))

                // Right Independent Data Cards Column (~62% width)
                ScrollView(.vertical, showsIndicators: false) {
                    VStack(spacing: 16) {
                        detailsCard(forecast, reading)
                        hourlyCard(forecast)
                        dailyCard(forecast, reading)
                    }
                    .padding(.bottom, 28)
                }
                .refreshable { await store.manualRefresh(includeRadar: false, isDark: scheme == .dark) }
                .frame(maxWidth: .infinity)
            }
        }
        .padding(.horizontal, metrics.horizontalPadding)
        .frame(maxWidth: 1240)
        .frame(maxWidth: .infinity, maxHeight: .infinity, alignment: .top)
        .padding(.top, 8)
    }

    // MARK: - Compact (<560pt) & Medium (560-880pt iPhone Duo Portrait / iPad Half-Split)

    private var singleColumnScrollBody: some View {
        ScrollView {
            VStack(alignment: .leading, spacing: gap) {
                if let forecast = store.forecast {
                    let reading = forecast.hours.first { $0.time == store.selectedTime } ?? forecast.current
                    header(forecast: forecast, reading: reading)
                    instrument(forecast, reading)
                    timelineCard(forecast, reading)
                    detailsCard(forecast, reading)
                    hourlyCard(forecast)
                    dailyCard(forecast, reading)
                } else {
                    header(forecast: nil, reading: nil)
                    if store.refreshing {
                        ProgressView("正在读取天气").frame(maxWidth: .infinity, minHeight: 210)
                    } else {
                        ContentUnavailableView {
                            Label(store.issue ?? "天气数据暂不可用", systemImage: "cloud")
                        } description: {
                            Text("检查网络连接，或在城市页选择其他地点。")
                        } actions: {
                            Button("重试") {
                                Task { await store.manualRefresh(includeRadar: false, isDark: scheme == .dark) }
                            }
                            .nativeWeatherButton()
                        }
                    }
                }
            }
            .frame(maxWidth: metrics.tier == .medium ? 680 : .infinity)
            .frame(maxWidth: .infinity)
            .padding(.horizontal, metrics.horizontalPadding)
            .padding(.top, 10)
            .padding(.bottom, metrics.tier == .compact ? 88 : 28)
        }
        .refreshable { await store.manualRefresh(includeRadar: false, isDark: scheme == .dark) }
    }

    // MARK: - Top Header (Clickable City, Status LED, Monochromatic Liquid Glass Actions, Updated Time)

    private func header(forecast: Forecast?, reading: Reading?) -> some View {
        let isNow = store.selectedTime == nil
        let orange = VernierPalette.signalOrange(for: scheme)

        return HStack(alignment: .top, spacing: 12) {
            VStack(alignment: .leading, spacing: 4) {
                Button(action: selectCities) {
                    HStack(spacing: 5) {
                        Text(store.city.name)
                            .font(.largeTitle.weight(.bold))
                            .foregroundStyle(.primary)
                            .lineLimit(1)
                        Image(systemName: "chevron.down")
                            .font(.system(size: 13, weight: .semibold))
                            .foregroundStyle(.primary.opacity(0.75))
                    }
                }
                .buttonStyle(.plain)
                .hoverEffect(.highlight)
                .accessibilityLabel("切换城市，当前\(store.city.name)")

                Text(store.issue ?? store.city.detail)
                    .font(.subheadline.weight(.medium))
                    .foregroundStyle(.primary.opacity(0.78))
                    .lineLimit(1)

                if let forecast, let reading {
                    HStack(spacing: 6) {
                        RoundedRectangle(cornerRadius: 1.5)
                            .fill(isNow ? orange : Color.primary)
                            .frame(width: 5.5, height: 5.5)
                        let modeText = isNow ? "此刻" : (reading.time < forecast.current.time ? "回看" : "预报")
                        Text("\(modeText) · \(reading.weather.label)")
                            .font(.footnote.weight(.semibold))
                            .foregroundStyle(.primary.opacity(0.92))
                    }
                    .padding(.top, 2)
                }
            }
            .frame(maxWidth: .infinity, alignment: .leading)
            .contentShape(Rectangle())
            .gesture(DragGesture(minimumDistance: 24).onEnded { value in
                let t = value.translation
                guard abs(t.width) >= 54, abs(t.width) >= abs(t.height) * 1.5 else { return }
                swipe(t.width < 0 ? 1 : -1)
            })

            VStack(alignment: .trailing, spacing: 6) {
                topActionButtons
                Button {
                    Task { await store.manualRefresh(includeRadar: false, isDark: scheme == .dark) }
                } label: {
                    Text(updatedStatusText(forecast))
                        .font(.caption.monospacedDigit().weight(.medium))
                        .foregroundStyle(.primary.opacity(0.78))
                }
                .buttonStyle(.plain)
                .hoverEffect(.highlight)
                .accessibilityLabel("点击手动刷新天气")
            }
        }
    }

    @ViewBuilder
    private var topActionButtons: some View {
        let buttons = HStack(spacing: 8) {
            Button {
                store.location.locate { place in store.choose(place) }
                if feedback { VernierHaptics.shared.confirm() }
            } label: {
                if store.location.busy {
                    ProgressView().controlSize(.small).frame(width: 42, height: 42)
                } else {
                    VernierIcon(.locate, size: 18).frame(width: 42, height: 42)
                }
            }
            .buttonStyle(.plain)
            .vernierGlassChrome(in: Circle(), interactive: true)
            .hoverEffect(.lift)
            .accessibilityLabel("定位当前城市")

            Button {
                if feedback { VernierHaptics.shared.tick() }
                Task { await store.manualRefresh(includeRadar: false, isDark: scheme == .dark) }
            } label: {
                VernierIcon(.refresh, size: 18)
                    .rotationEffect(.degrees(store.refreshing ? 360 : 0))
                    .animation(store.refreshing && animate ? .linear(duration: 0.9).repeatForever(autoreverses: false) : .default, value: store.refreshing)
                    .frame(width: 42, height: 42)
            }
            .buttonStyle(.plain)
            .vernierGlassChrome(in: Circle(), interactive: true)
            .disabled(store.refreshing)
            .hoverEffect(.lift)
            .accessibilityLabel("手动刷新天气")

            Button {
                physicalSky.toggle()
                if feedback { VernierHaptics.shared.confirm() }
            } label: {
                VernierIcon(.theme, size: 18).frame(width: 42, height: 42)
            }
            .buttonStyle(.plain)
            .vernierGlassChrome(in: Circle(), interactive: true)
            .hoverEffect(.lift)
            .accessibilityLabel("切换物理天空")

            Button(action: openSettings) {
                VernierIcon(.settings, size: 18).frame(width: 42, height: 42)
            }
            .buttonStyle(.plain)
            .vernierGlassChrome(in: Circle(), interactive: true)
            .hoverEffect(.lift)
            .accessibilityLabel("天气设置")
        }

        if #available(iOS 26.0, *) {
            GlassEffectContainer(spacing: 10) { buttons }
        } else {
            buttons
        }
    }

    private func updatedStatusText(_ forecast: Forecast?) -> String {
        if store.refreshing { return "正在更新…" }
        guard let date = store.lastUpdatedAt ?? forecast?.fetched else { return "点击刷新" }
        let clock = forecast?.clock(date) ?? date.formatted(.dateTime.hour().minute())
        return "实况更新 · \(clock)"
    }

    // MARK: - Primary Dial & Hero Temperature

    private func instrument(_ forecast: Forecast, _ reading: Reading) -> some View {
        let dialMax: CGFloat = metrics.isShortHeight ? 210 : (metrics.usesSplitColumns ? 340 : 296)
        return VStack(spacing: metrics.isShortHeight ? 10 : 16) {
            WeatherDial(reading: reading, forecast: forecast, selection: $store.selectedTime,
                        previewIndex: $store.previewIndex, animate: animate, feedback: feedback)
                .frame(maxWidth: dialMax)
                .padding(.top, 2)

            HStack(alignment: .bottom, spacing: 12) {
                Text(temperature(reading.temperature, unit: units))
                    .font(matrixType && reading.temperature != nil
                        ? .custom("KonghouMatrix-Bold", fixedSize: metrics.isShortHeight ? temperatureSize * 0.68 : temperatureSize)
                        : .system(size: metrics.isShortHeight ? temperatureSize * 0.68 : temperatureSize,
                                  weight: .semibold, design: .monospaced))
                    .lineLimit(1)
                    .minimumScaleFactor(0.58)
                    .contentTransition(animate && store.previewIndex == nil ? .numericText() : .identity)
                    .animation(animate && store.previewIndex == nil ? .smooth(duration: 0.18) : nil, value: reading.temperature)

                Spacer()

                VStack(alignment: .trailing, spacing: 4) {
                    if let day = forecast.day(for: reading.time) {
                        HStack(spacing: 16) {
                            VStack(alignment: .trailing, spacing: 1) {
                                Text("最高").font(.caption2).foregroundStyle(.primary.opacity(0.68))
                                Text(temperature(day.high, unit: units))
                                    .font(.title3.monospacedDigit().weight(.bold))
                            }
                            VStack(alignment: .trailing, spacing: 1) {
                                Text("最低").font(.caption2).foregroundStyle(.primary.opacity(0.68))
                                Text(temperature(day.low, unit: units))
                                    .font(.title3.monospacedDigit().weight(.bold))
                            }
                        }
                    }
                    let feelTag: String = {
                        guard let t = reading.temperature, let f = reading.feelsLike else { return "" }
                        if f - t >= 3 { return " · 偏闷" }
                        if f - t <= -3 { return " · 偏凉" }
                        return ""
                    }()
                    Text("体感 \(temperature(reading.feelsLike, unit: units))\(feelTag)")
                        .font(.footnote.monospacedDigit())
                        .foregroundStyle(.primary.opacity(0.75))
                        .lineLimit(1)
                }
            }
        }
        .padding(.horizontal, 4)
    }

    // MARK: - Card 1: Timeline Card with 12-Level Advisory Header

    private func timelineCard(_ forecast: Forecast, _ reading: Reading) -> some View {
        let isCurrent = store.selectedTime == nil
        let selectedIdx = forecast.hours.firstIndex(where: { $0.time == reading.time })
            ?? forecast.hours.lastIndex(where: { $0.time <= forecast.current.time }) ?? 0
        let nowIdx = forecast.hours.lastIndex(where: { $0.time <= forecast.current.time }) ?? 0
        let upcoming = Array(forecast.hours.dropFirst(min(forecast.hours.count, selectedIdx + 1)).prefix(12))
        let note = forecast.instrumentNote(for: reading, upcoming: upcoming, isNow: isCurrent)
        let orange = VernierPalette.signalOrange(for: scheme)
        let returnLabel = selectedIdx > nowIdx ? "← 此刻" : "此刻 →"

        return VStack(alignment: .leading, spacing: 10) {
            HStack(spacing: 6) {
                Circle()
                    .fill(note.isAlert ? orange : Color.primary.opacity(0.45))
                    .frame(width: 5, height: 5)
                Text(note.text)
                    .font(.caption.weight(.medium))
                    .foregroundStyle(.primary.opacity(0.78))
                    .lineLimit(1)
            }
            .frame(height: 18)

            HStack(spacing: 8) {
                Text(forecast.clock(reading.time))
                    .font(.title3.monospacedDigit().weight(.bold))
                Text(isCurrent ? "此刻" : (reading.time < forecast.current.time ? "回看" : "预报"))
                    .font(.subheadline.weight(.medium))
                    .foregroundStyle(.primary.opacity(0.68))
                Spacer()
                Button {
                    withAnimation(animate ? .smooth(duration: 0.20) : nil) { store.selectedTime = nil }
                    if feedback { VernierHaptics.shared.confirm() }
                } label: {
                    Text(returnLabel)
                        .font(.caption.weight(.semibold))
                        .padding(.horizontal, 10)
                        .padding(.vertical, 4)
                        .background(Color.primary.opacity(0.08), in: Capsule())
                }
                .buttonStyle(.plain)
                .opacity(isCurrent ? 0 : 1)
                .disabled(isCurrent)
                .accessibilityHidden(isCurrent)
            }

            TimeTape(forecast: forecast, selected: $store.selectedTime,
                     preview: $store.previewIndex, feedback: feedback)
        }
        .weatherPanel()
    }

    // MARK: - Card 2: Balanced 3x2 / 2x3 Weather Details (Zero 5+1 Orphan!)

    private func detailsCard(_ forecast: Forecast, _ reading: Reading) -> some View {
        let currentHour = forecast.hours.last { $0.time <= forecast.current.time }
        let supporting = store.selectedTime == nil ? currentHour : reading
        let cols = Array(
            repeating: GridItem(.flexible(), spacing: 14, alignment: .topLeading),
            count: metrics.detailColumnsCount
        )
        let aqiValue: String? = forecast.aqi.map { val in
            if let lvl = forecast.aqiLevelLabel() { return "\(val) \(lvl)" }
            return "\(val)"
        }

        return VStack(alignment: .leading, spacing: 13) {
            Text("天气详情").font(.headline).accessibilityAddTraits(.isHeader)
            LazyVGrid(columns: cols, alignment: .leading, spacing: 16) {
                metric("降水概率", supporting?.rainChance.map { "\($0)%" })
                metric("湿度", reading.humidity.map { "\($0)%" })
                metric("风况", forecast.windDescription(for: reading))
                metric("紫外线", supporting?.uv.map { $0.formatted(.number.precision(.fractionLength(1))) })
                metric("空气质量", aqiValue)
                metric("降水量", reading.rain.map { $0.formatted(.number.precision(.fractionLength(1))) + " mm" })
            }
        }
        .weatherPanel()
    }

    private func metric(_ title: String, _ value: String?) -> some View {
        VStack(alignment: .leading, spacing: 4) {
            Text(title)
                .font(.caption.weight(.medium))
                .foregroundStyle(.primary.opacity(0.68))
                .lineLimit(1)
                .minimumScaleFactor(0.85)
            Text(value ?? "—")
                .font(.subheadline.monospacedDigit().weight(.semibold))
                .foregroundStyle(.primary)
                .lineLimit(1)
                .minimumScaleFactor(0.80)
        }
        .frame(maxWidth: .infinity, alignment: .leading)
        .accessibilityElement(children: .combine)
    }

    // MARK: - Card 3: 24-Hour Strip (Starts at "此刻", Zero Left Clipping)

    private func hourlyCard(_ forecast: Forecast) -> some View {
        VStack(alignment: .leading, spacing: 11) {
            HStack {
                Text("24 小时逐时").font(.headline).accessibilityAddTraits(.isHeader)
                Spacer()
                Text("轻点同步拨盘").font(.caption).foregroundStyle(.primary.opacity(0.62))
            }
            HourlyStrip(forecast: forecast, selected: $store.selectedTime, unit: units, feedback: feedback)
        }
        .weatherPanel()
    }

    // MARK: - Card 4: 7-Day Forecast with Relative Labels, MicroTickRangeStrip & Tap-to-Expand

    private func dailyCard(_ forecast: Forecast, _ reading: Reading) -> some View {
        var cal = Calendar(identifier: .gregorian)
        cal.timeZone = forecast.zone
        let today = cal.startOfDay(for: forecast.current.time)
        let upcomingDays = Array(forecast.days.filter { ($0.sunrise ?? $0.time) >= today }.prefix(7))
        let globalLow = upcomingDays.compactMap(\.low).min() ?? 0
        let globalHigh = upcomingDays.compactMap(\.high).max() ?? 30
        let orange = VernierPalette.signalOrange(for: scheme)

        return VStack(alignment: .leading, spacing: 11) {
            HStack {
                Text("7 日预报").font(.headline).accessibilityAddTraits(.isHeader)
                Spacer()
                Text("\(temperature(globalLow, unit: units)) — \(temperature(globalHigh, unit: units))")
                    .font(.caption.monospacedDigit().weight(.medium))
                    .foregroundStyle(.primary.opacity(0.68))
            }

            ForEach(upcomingDays) { day in
                let isExpanded = expandedDayID == day.id
                let isToday = cal.isDate(day.sunrise ?? day.time, inSameDayAs: forecast.current.time)
                let kind = WeatherKind(wmo: day.code, day: true)

                VStack(spacing: 8) {
                    Button {
                        withAnimation(animate ? .spring(response: 0.28, dampingFraction: 0.86) : nil) {
                            expandedDayID = isExpanded ? nil : day.id
                        }
                        if feedback { VernierHaptics.shared.tick() }
                    } label: {
                        HStack(spacing: 10) {
                            Text(forecast.relativeDayLabel(for: day.sunrise ?? day.time))
                                .font(.subheadline.weight(isToday ? .semibold : .regular))
                                .frame(width: 38, alignment: .leading)

                            HStack(spacing: 4) {
                                VernierIcon(VernierIconKind(weather: kind), size: 17)
                                if let p = day.rainChanceMax, p >= 20 {
                                    Text("\(p)%")
                                        .font(.caption2.monospacedDigit().weight(.medium))
                                        .foregroundStyle(.primary.opacity(0.72))
                                }
                            }
                            .frame(width: 54, alignment: .leading)

                            Text(temperature(day.low, unit: units))
                                .font(.subheadline.monospacedDigit())
                                .foregroundStyle(.primary.opacity(0.68))
                                .frame(width: 34, alignment: .trailing)

                            MicroTickRangeStrip(
                                globalMin: globalLow,
                                globalMax: globalHigh,
                                dayMin: day.low ?? globalLow,
                                dayMax: day.high ?? globalHigh,
                                currentTemp: isToday ? reading.temperature : nil,
                                accentColor: orange
                            )
                            .frame(height: 18)

                            Text(temperature(day.high, unit: units))
                                .font(.subheadline.monospacedDigit().weight(.semibold))
                                .frame(width: 34, alignment: .trailing)
                        }
                        .padding(.vertical, 4)
                        .contentShape(Rectangle())
                    }
                    .buttonStyle(.plain)
                    .hoverEffect(.highlight)

                    if isExpanded {
                        HStack(spacing: 14) {
                            if let p = day.rainChanceMax {
                                Label("降水 \(p)%", systemImage: "drop").font(.caption.monospacedDigit())
                            }
                            if let w = day.windMax {
                                Label("最大风 \(Int(w.rounded())) km/h", systemImage: "wind").font(.caption.monospacedDigit())
                            }
                            if let uv = day.uvMax {
                                Label("UV \(Int(uv.rounded()))", systemImage: "sun.max").font(.caption.monospacedDigit())
                            }
                            Spacer()
                            if let sr = day.sunrise, let ss = day.sunset {
                                Text("\(forecast.clock(sr))–\(forecast.clock(ss))")
                                    .font(.caption.monospacedDigit())
                                    .foregroundStyle(.primary.opacity(0.72))
                            }
                        }
                        .foregroundStyle(.primary.opacity(0.82))
                        .padding(.horizontal, 12)
                        .padding(.vertical, 8)
                        .background(Color.primary.opacity(0.06), in: RoundedRectangle(cornerRadius: 12))
                        .transition(.opacity.combined(with: .move(edge: .top)))
                    }
                }
            }

            Link("天气与空气质量数据 · Open-Meteo", destination: URL(string: "https://open-meteo.com/")!)
                .font(.caption)
                .foregroundStyle(.primary.opacity(0.72))
                .underline()
                .padding(.top, 4)
        }
        .weatherPanel()
    }
}

func temperature(_ value: Double?, unit: String) -> String {
    guard let value, value.isFinite else { return "—" }
    return "\(Int((unit == "f" ? value * 9 / 5 + 32 : value).rounded()))°"
}

// MARK: - Android-Parity Vertical Micro-Tick Temperature Range Bar

private struct MicroTickRangeStrip: View {
    let globalMin: Double
    let globalMax: Double
    let dayMin: Double
    let dayMax: Double
    let currentTemp: Double?
    let accentColor: Color

    var body: some View {
        Canvas { context, size in
            let span = max(1.0, globalMax - globalMin)
            let startFrac = max(0, min(1, (dayMin - globalMin) / span))
            let endFrac = max(startFrac, min(1, (dayMax - globalMin) / span))
            let step: CGFloat = 4.0
            let count = max(4, Int(floor(size.width / step)))
            let midY = size.height * 0.5

            for i in 0...count {
                let frac = Double(i) / Double(count)
                let x = CGFloat(frac) * size.width
                let inside = frac >= startFrac - 0.01 && frac <= endFrac + 0.01
                let h: CGFloat = inside ? 11.0 : 5.5
                var p = Path()
                p.move(to: CGPoint(x: x, y: midY - h * 0.5))
                p.addLine(to: CGPoint(x: x, y: midY + h * 0.5))
                context.stroke(p, with: .color(.primary.opacity(inside ? 0.85 : 0.20)),
                               style: StrokeStyle(lineWidth: inside ? 1.5 : 1.0, lineCap: .round))
            }

            if let currentTemp {
                let curFrac = max(0, min(1, (currentTemp - globalMin) / span))
                let cx = CGFloat(curFrac) * size.width
                var pin = Path()
                pin.move(to: CGPoint(x: cx, y: 1))
                pin.addLine(to: CGPoint(x: cx, y: size.height - 1))
                context.stroke(pin, with: .color(accentColor), style: StrokeStyle(lineWidth: 2.2, lineCap: .round))
            }
        }
    }
}

// MARK: - 24-Hour Strip (Starts at "此刻", No Left Edge Clipping)

private struct HourlyStrip: View {
    let forecast: Forecast
    @Binding var selected: Date?
    let unit: String
    let feedback: Bool

    @Environment(\.colorScheme) private var scheme

    private var anchor: Date? {
        forecast.hours.last { $0.time <= forecast.current.time }?.id ?? forecast.hours.first?.id
    }

    private var hours: [Reading] {
        guard let anchorIdx = forecast.hours.firstIndex(where: { $0.id == anchor }) else {
            return Array(forecast.hours.prefix(24))
        }
        let startIdx: Int
        if let selected, let selIdx = forecast.hours.firstIndex(where: { $0.time == selected }), selIdx < anchorIdx {
            startIdx = selIdx
        } else {
            startIdx = anchorIdx
        }
        return Array(forecast.hours[startIdx..<min(forecast.hours.count, startIdx + 24)])
    }

    var body: some View {
        let orange = VernierPalette.signalOrange(for: scheme)
        ScrollViewReader { proxy in
            ScrollView(.horizontal) {
                LazyHStack(spacing: 8) {
                    ForEach(hours) { hour in
                        let isAnchor = hour.id == anchor
                        let marked = (selected ?? anchor) == hour.time
                        Button {
                            if selected != hour.time {
                                selected = isAnchor ? nil : hour.time
                                if feedback { VernierHaptics.shared.tick() }
                            }
                        } label: {
                            VStack(spacing: 6) {
                                Text(isAnchor ? "此刻" : forecast.clock(hour.time))
                                    .font(.caption2.monospacedDigit().weight(isAnchor || marked ? .semibold : .regular))
                                    .foregroundStyle(.primary.opacity(marked ? 1.0 : 0.72))
                                VernierIcon(VernierIconKind(weather: hour.weather), size: 18)
                                Text(temperature(hour.temperature, unit: unit))
                                    .font(.caption.monospacedDigit().weight(.semibold))
                                if let p = hour.rainChance, p >= 20 {
                                    Text("\(p)%")
                                        .font(.system(size: 10, weight: .medium).monospacedDigit())
                                        .foregroundStyle(.primary.opacity(0.68))
                                } else {
                                    Text(" ").font(.system(size: 10))
                                }
                                Capsule()
                                    .fill(marked ? orange : Color.clear)
                                    .frame(width: 14, height: 2)
                            }
                            .frame(minWidth: 54, minHeight: 84)
                            .padding(.vertical, 6)
                            .background(marked ? Color.primary.opacity(0.11) : Color.clear,
                                        in: RoundedRectangle(cornerRadius: 13))
                            .contentShape(Rectangle())
                        }
                        .buttonStyle(.plain)
                        .hoverEffect(.highlight)
                        .id(hour.id)
                    }
                }
            }
            .contentMargins(.horizontal, 4, for: .scrollContent)
            .scrollIndicators(.hidden)
            .onChange(of: selected) { _, date in
                if let target = date ?? anchor {
                    withAnimation(.easeOut(duration: 0.22)) {
                        proxy.scrollTo(target, anchor: .center)
                    }
                }
            }
        }
    }
}
