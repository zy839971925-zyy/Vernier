import SwiftUI

struct WeatherPage: View {
    @Bindable var store: WeatherStore
    let selectCities: () -> Void
    let openSettings: () -> Void
    let swipe: (Int) -> Void
    var isActive: Bool = true

    @AppStorage("vernier.units") private var units = "c"
    @AppStorage("vernier.matrixType") private var matrixType = true
    @AppStorage("vernier.motion") private var motion = true
    @AppStorage("vernier.sky") private var physicalSky = true
    @AppStorage("vernier.feedback") private var feedback = true
    @AppStorage("vernier.dialHintSeen") private var dialHintSeen = false

    @ScaledMetric(relativeTo: .largeTitle) private var temperatureSize = 68.0
    @Environment(\.layoutMetrics) private var metrics
    @Environment(\.accessibilityReduceMotion) private var reduceMotion
    @Environment(\.colorScheme) private var scheme

    @Environment(\.scenePhase) private var scenePhase
    @State private var snap: InstrumentSnap?
    @State private var scrollAnchorID: String? = "weather-header"
    @State private var showAlertSheet = false

    private var animate: Bool { isActive && motion && !reduceMotion }
    private var gap: CGFloat { 20 } // Flat instrument section spacing (Fig 2)

    var body: some View {
        Group {
            if metrics.usesSplitColumns, let forecast = store.forecast {
                expandedCockpitBody(forecast)
            } else {
                singleColumnScrollBody
            }
        }
        .task(id: snap) {
            guard let current = snap else { return }
            try? await Task.sleep(for: .milliseconds(280))
            if !Task.isCancelled && snap == current { snap = nil }
        }
        .onChange(of: animate) { _, enabled in if !enabled { snap = nil } }
        .onChange(of: scenePhase) { _, phase in
            if phase != .active { snap = nil; store.previewIndex = nil }
        }
        .onChange(of: store.city) { _, _ in snap = nil }
        .sheet(isPresented: $showAlertSheet) {
            WeatherAlertsSheet(alerts: store.activeAlerts, forecast: store.forecast)
        }
    }

    // MARK: - Expanded Widescreen Cockpit (iPadOS 11"/13" & iPhone Duo Landscape)

    private func expandedCockpitBody(_ forecast: Forecast) -> some View {
        let reading = forecast.hours.first { $0.time == store.selectedTime } ?? forecast.current
        let isNow = store.selectedTime == nil
        let selectedIdx = forecast.hours.firstIndex(where: { $0.time == reading.time })
            ?? forecast.hours.lastIndex(where: { $0.time <= forecast.current.time }) ?? 0
        let upcoming12 = Array(forecast.hours.dropFirst(min(forecast.hours.count, selectedIdx + 1)).prefix(12))

        return VStack(alignment: .leading, spacing: 16) {
            header(forecast: forecast, reading: reading)
            VernierAdaptiveSplitContainer(spacing: 24, primaryWidth: metrics.leftCockpitWidth) {
                // Left Sticky Cockpit Column (clamped 332-420pt): Dial + Hero Temp + TimeTape + 2x2 Advice
                // F-Layout-02: stable scroll identity so tier switches do not
                // reset the scroll position.
                ScrollView(.vertical, showsIndicators: false) {
                    VStack(spacing: 14) {
                        instrument(forecast, reading)
                        timelineCard(forecast, reading, upcoming12: upcoming12)
                        DailyAdviceCard(forecast: forecast, reading: reading, upcoming12: upcoming12)
                    }
                    .padding(.bottom, 24)
                }
                .id("weather-left-scroll")
            } secondary: {
                // Right Bento Instrument Deck (Full 1:1 Android Dot-Matrix & Physical Micro-Gauges)
                ScrollView(.vertical, showsIndicators: false) {
                    VStack(spacing: 16) {
                        if !store.activeAlerts.isEmpty {
                            WeatherAlertBanner(alerts: store.activeAlerts) {
                                showAlertSheet = true
                                if feedback { VernierHaptics.shared.buttonFeedback() }
                            }
                            .id("weather-alerts")
                        }

                        if !store.minutelyPrecipitation.isEmpty {
                            MinutelyPrecipStrip(
                                forecast: forecast,
                                points: store.minutelyPrecipitation,
                                summary: store.minutelySummary
                            )
                            .id("weather-minutely")
                        }

                        // Band 1: Side-by-side Weather Details + 180° Celestial Horizon on wide screens
                        if metrics.topBandSideBySide {
                            HStack(alignment: .top, spacing: 16) {
                                detailsCard(forecast, reading)
                                    .frame(maxWidth: .infinity)
                                SolarHorizonCard(
                                    forecast: forecast,
                                    reading: reading,
                                    isScrubbing: store.previewIndex != nil,
                                    animate: animate
                                )
                                .frame(maxWidth: .infinity)
                            }
                            .id("weather-details")
                        } else {
                            detailsCard(forecast, reading)
                                .id("weather-details")
                            SolarHorizonCard(
                                forecast: forecast,
                                reading: reading,
                                isScrubbing: store.previewIndex != nil,
                                animate: animate
                            )
                            .id("weather-solar")
                        }

                        // Band 2: 24-Hour Strip + Conditional 12-Hour Precipitation Rhythm
                        hourlyCard(forecast)
                            .id("weather-hourly")
                        PrecipRhythmCard(forecast: forecast, selectedTime: $store.selectedTime, feedback: feedback)
                            .id("weather-precip")

                        // Band 3: 3x2 (Ultra-Wide) or 2x3 (Standard) Animated Dot-Matrix Sensor Array
                        AtmosphericSensorsCard(
                            forecast: forecast,
                            reading: reading,
                            unit: units,
                            columns: metrics.sensorColumnsCount,
                            isNow: isNow,
                            isScrubbing: store.previewIndex != nil,
                            animate: animate
                        )
                        .id("weather-sensors")

                        // Band 4: 7-Day Precision Micro-Tick Range Forecast
                        SevenDayForecastCard(
                            forecast: forecast,
                            reading: reading,
                            unit: units,
                            animate: animate,
                            feedback: feedback,
                            provenance: store.provenance
                        )
                        .id("weather-sevenday")

                        if !store.lifestyleIndices.isEmpty {
                            LifestyleIndicesStrip(indices: store.lifestyleIndices)
                                .id("weather-indices")
                        }

                        DataProvenanceFooter(
                            mode: store.dataSourceMode,
                            provenance: store.provenance,
                            fallbackNotice: store.fallbackNotice,
                            updatedText: updatedStatusText(forecast)
                        )
                        .id("weather-provenance")
                    }
                    .scrollTargetLayout()
                    .padding(.bottom, 28)
                }
                .scrollPosition(id: $scrollAnchorID, anchor: .top)
                .id("weather-right-scroll")
                .refreshable { await store.manualRefresh(includeRadar: false, isDark: scheme == .dark) }
                .frame(maxWidth: .infinity)
            }
        }
        .padding(.horizontal, metrics.horizontalPadding)
        .frame(maxWidth: 1360)
        .frame(maxWidth: .infinity, maxHeight: .infinity, alignment: .top)
        .padding(.top, 8)
    }

    // MARK: - Compact (<560pt) & Medium (560-880pt iPhone Duo Portrait / iPad Half-Split)

    private var singleColumnScrollBody: some View {
        ScrollView {
            VStack(alignment: .leading, spacing: gap) {
                if let forecast = store.forecast {
                    let reading = forecast.hours.first { $0.time == store.selectedTime } ?? forecast.current
                    let isNow = store.selectedTime == nil
                    let selectedIdx = forecast.hours.firstIndex(where: { $0.time == reading.time })
                        ?? forecast.hours.lastIndex(where: { $0.time <= forecast.current.time }) ?? 0
                    let upcoming12 = Array(forecast.hours.dropFirst(min(forecast.hours.count, selectedIdx + 1)).prefix(12))

                    header(forecast: forecast, reading: reading)
                        .id("weather-header")
                    if !store.activeAlerts.isEmpty {
                        WeatherAlertBanner(alerts: store.activeAlerts) {
                            showAlertSheet = true
                            if feedback { VernierHaptics.shared.buttonFeedback() }
                        }
                        .id("weather-alerts")
                    }
                    instrument(forecast, reading)
                        .id("weather-instrument")
                    timelineCard(forecast, reading, upcoming12: upcoming12)
                        .id("weather-timeline")
                    if !store.minutelyPrecipitation.isEmpty {
                        MinutelyPrecipStrip(
                            forecast: forecast,
                            points: store.minutelyPrecipitation,
                            summary: store.minutelySummary
                        )
                        .id("weather-minutely")
                    }
                    detailsCard(forecast, reading)
                        .id("weather-details")
                    DailyAdviceCard(forecast: forecast, reading: reading, upcoming12: upcoming12)
                        .id("weather-advice")
                    PrecipRhythmCard(forecast: forecast, selectedTime: $store.selectedTime, feedback: feedback)
                        .id("weather-precip")
                    hourlyCard(forecast)
                        .id("weather-hourly")
                    SolarHorizonCard(
                        forecast: forecast,
                        reading: reading,
                        isScrubbing: store.previewIndex != nil,
                        animate: animate
                    )
                    .id("weather-solar")
                    AtmosphericSensorsCard(
                        forecast: forecast,
                        reading: reading,
                        unit: units,
                        columns: metrics.sensorColumnsCount,
                        isNow: isNow,
                        isScrubbing: store.previewIndex != nil,
                        animate: animate
                    )
                    .id("weather-sensors")
                    SevenDayForecastCard(
                        forecast: forecast,
                        reading: reading,
                        unit: units,
                        animate: animate,
                        feedback: feedback,
                        provenance: store.provenance
                    )
                    .id("weather-sevenday")
                    if !store.lifestyleIndices.isEmpty {
                        LifestyleIndicesStrip(indices: store.lifestyleIndices)
                            .id("weather-indices")
                    }
                    DataProvenanceFooter(
                        mode: store.dataSourceMode,
                        provenance: store.provenance,
                        fallbackNotice: store.fallbackNotice,
                        updatedText: updatedStatusText(forecast)
                    )
                    .id("weather-provenance")
                } else {
                    header(forecast: nil, reading: nil)
                        .id("weather-header")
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
            .scrollTargetLayout()
            .frame(maxWidth: metrics.tier == .medium ? 680 : .infinity)
            .frame(maxWidth: .infinity)
            .padding(.horizontal, metrics.horizontalPadding)
            .padding(.top, 10)
            .padding(.bottom, metrics.tier == .compact ? 88 : 28)
        }
        .scrollPosition(id: $scrollAnchorID, anchor: .top)
        .id("weather-main-scroll")
        .refreshable { await store.manualRefresh(includeRadar: false, isDark: scheme == .dark) }
    }

    // MARK: - Top Header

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
                .contextMenu {
                    Button {
                        store.location.locate { place in store.choose(place) }
                        if feedback { VernierHaptics.shared.confirm() }
                    } label: {
                        Label("定位当前位置", systemImage: "location")
                    }
                    Button {
                        if feedback { VernierHaptics.shared.buttonFeedback() }
                        Task { await store.manualRefresh(includeRadar: false, isDark: scheme == .dark) }
                    } label: {
                        Label("手动刷新", systemImage: "arrow.clockwise")
                    }
                    Button(action: selectCities) {
                        Label("切换城市", systemImage: "map")
                    }
                    Button(action: openSettings) {
                        Label("打开设置", systemImage: "gearshape")
                    }
                }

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
                    ProgressView().controlSize(.small).frame(width: 44, height: 44)
                } else {
                    VernierIcon(.locate, size: 18).frame(width: 44, height: 44)
                }
            }
            .buttonStyle(.plain)
            .vernierGlassChrome(in: Circle(), interactive: true)
            .hoverEffect(.lift)
            .accessibilityLabel("定位当前城市")

            Button {
                if feedback { VernierHaptics.shared.buttonFeedback() }
                Task { await store.manualRefresh(includeRadar: false, isDark: scheme == .dark) }
            } label: {
                VernierIcon(.refresh, size: 18)
                    .rotationEffect(.degrees(store.refreshing ? 360 : 0))
                    .animation(store.refreshing && animate ? .linear(duration: 0.9).repeatForever(autoreverses: false) : .default, value: store.refreshing)
                    .frame(width: 44, height: 44)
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
                VernierIcon(.theme, size: 18).frame(width: 44, height: 44)
            }
            .buttonStyle(.plain)
            .vernierGlassChrome(in: Circle(), interactive: true)
            .hoverEffect(.lift)
            .accessibilityLabel("切换物理天空")

            Button(action: openSettings) {
                VernierIcon(.settings, size: 18).frame(width: 44, height: 44)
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
        VStack(spacing: metrics.isShortHeight ? 8 : 14) {
            WeatherDial(reading: reading, forecast: forecast, selection: $store.selectedTime,
                        previewIndex: $store.previewIndex, snap: $snap, animate: animate, feedback: feedback)
                .frame(maxWidth: metrics.dialMaxDiameter)
                .padding(.top, 2)
                .onChange(of: store.previewIndex) { _, val in
                    if val != nil && !dialHintSeen { dialHintSeen = true }
                }

            if !dialHintSeen && store.selectedTime == nil {
                Text("旋转刻度环或拖动时间轴查看逐时变化")
                    .font(.caption2.weight(.medium))
                    .foregroundStyle(.primary.opacity(0.62))
                    .transition(.opacity)
            }

            HStack(alignment: .bottom, spacing: 12) {
                Text(temperature(reading.temperature, unit: units))
                    .font(matrixType && reading.temperature != nil
                        ? .custom("KonghouMatrix-Bold", fixedSize: metrics.isShortHeight ? temperatureSize * 0.72 : temperatureSize)
                        : .system(size: metrics.isShortHeight ? temperatureSize * 0.72 : temperatureSize,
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

    // MARK: - Timeline Card

    private func timelineCard(_ forecast: Forecast, _ reading: Reading, upcoming12: [Reading]) -> some View {
        let isCurrent = store.selectedTime == nil
        let selectedIdx = forecast.hours.firstIndex(where: { $0.time == reading.time })
            ?? forecast.hours.lastIndex(where: { $0.time <= forecast.current.time }) ?? 0
        let nowIdx = forecast.hours.lastIndex(where: { $0.time <= forecast.current.time }) ?? 0
        let note = forecast.instrumentNote(for: reading, upcoming: upcoming12, isNow: isCurrent)
        let orange = VernierPalette.signalOrange(for: scheme)
        let returnLabel = selectedIdx > nowIdx ? "← 此刻" : "此刻 →"

        // Timeline keeps its slider/TimeTape geometry (50/10/13pt family);
        // only the outer shell becomes flat. Interaction inputs unchanged.
        return InstrumentPane {
            VStack(alignment: .leading, spacing: 10) {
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
                    let now = Date.now
                    let start = snap?.position(at: now) ?? Double(selectedIdx)
                    snap = animate ? InstrumentSnap(start: now, from: start, target: nowIdx, velocity: 0) : nil
                    store.selectedTime = nil
                    if feedback { VernierHaptics.shared.confirm() }
                } label: {
                    Text(returnLabel)
                        .font(.caption.weight(.semibold))
                        .padding(.horizontal, 10)
                        .padding(.vertical, 4)
                        .overlay(Rectangle().strokeBorder(Color.primary.opacity(0.18), lineWidth: 0.5))
                }
                .buttonStyle(.plain)
                .opacity(isCurrent ? 0 : 1)
                .disabled(isCurrent)
                .accessibilityHidden(isCurrent)
            }

                TimeTape(forecast: forecast, selected: $store.selectedTime,
                         preview: $store.previewIndex, snap: $snap, feedback: feedback, animate: animate)
            }
        }
    }

    // MARK: - Core 3-Column Real-Time Details Card (Aligned with Android NowScreen)

    private func detailsCard(_ forecast: Forecast, _ reading: Reading) -> some View {
        let currentHour = forecast.hours.last { $0.time <= forecast.current.time }
        let supporting = store.selectedTime == nil ? currentHour : reading

        // Fractions are normalized views of already-parsed source values; nil stays nil.
        let rainPct = supporting?.rainChance
        let rainNote: String = { if let pct = rainPct { return pct < 20 ? "较低" : (pct < 50 ? "中等" : "较高") } else { return "暂无数据" } }()
        let humPct = reading.humidity
        let humNote: String = { if let pct = humPct { return pct < 40 ? "偏干" : (pct < 70 ? "适宜" : "偏湿") } else { return "暂无数据" } }()
        let windKmh = reading.wind
        let windNote: String = windKmh.map { "\(Int($0.rounded())) km/h" } ?? "暂无数据"
        let rainMm = reading.rain
        let rainAmountNote: String = rainMm == nil ? "暂无数据" : "小时降水"
        let uvVal = supporting?.uv
        let uvNote: String = { if let v = uvVal { return v >= 11 ? "极强" : (v >= 8 ? "很强" : (v >= 6 ? "强" : (v >= 3 ? "中等" : "弱"))) } else { return "暂无数据" } }()
        let aqiNote: String = forecast.aqiLevelLabel() ?? "暂无数据"

        return WeatherInstrumentSection("天气详情") {
            VStack(alignment: .leading, spacing: 14) {
                HStack(alignment: .top, spacing: 12) {
                    metric("降水概率", rainPct.map(String.init), unit: "%",
                           fraction: rainPct.map { Double($0) / 100.0 }, note: rainNote)
                    metric("湿度", humPct.map(String.init), unit: "%",
                           fraction: humPct.map { Double($0) / 100.0 }, note: humNote)
                    metric("风况", forecast.windDescription(for: reading),
                           fraction: windKmh.map { min(1, max(0, $0 / 75.0)) }, note: windNote)
                }
                if metrics.topBandSideBySide {
                    Rectangle()
                        .fill(Color.primary.opacity(0.14))
                        .frame(height: 0.5)
                    HStack(alignment: .top, spacing: 12) {
                        metric("降水量", rainMm.map { String(format: "%.1f", $0) }, unit: "mm",
                               fraction: rainMm.map { min(1, max(0, $0 / 10.0)) }, note: rainAmountNote)
                        metric("紫外线", uvVal.map { String(format: "%.1f", $0) },
                               fraction: uvVal.map { min(1, max(0, $0 / 11.0)) }, note: uvNote)
                        metric("空气质量", forecast.aqi.map(String.init), unit: "AQI",
                               fraction: forecast.aqi.map { min(1, max(0, Double($0) / 300.0)) }, note: aqiNote)
                    }
                }
            }
        }
    }

    private func metric(_ title: String, _ value: String?, unit: String? = nil,
                        fraction: Double? = nil, note: String? = nil) -> some View {
        // Four-layer instrument cell: title / Konghou 25pt value / tick gauge / note.
        // Numeric values use KonghouMatrix-Bold; CJK values (wind) fall back to system
        // so glyphs never go missing. Humidity keeps its "%" unit.
        let isMatrix: Bool = {
            guard let value, !value.isEmpty, value != "—" else { return false }
            return value.allSatisfy { $0.isNumber || $0 == "." || $0 == "-" }
        }()
        let valueText = value ?? "—"
        return VStack(alignment: .leading, spacing: 7) {
            Text(title)
                .font(.caption.weight(.medium))
                .foregroundStyle(.primary.opacity(0.68))
                .lineLimit(1)
                .minimumScaleFactor(0.85)
            HStack(alignment: .firstTextBaseline, spacing: 5) {
                Text(valueText)
                    .font(isMatrix && matrixType
                        ? .custom("KonghouMatrix-Bold", fixedSize: 25)
                        : .system(size: 20, weight: .semibold))
                    .foregroundStyle(.primary)
                    .lineLimit(1)
                    .minimumScaleFactor(0.70)
                if let unit, !unit.isEmpty, value != nil {
                    Text(unit)
                        .font(.caption.weight(.medium))
                        .foregroundStyle(.primary.opacity(0.70))
                        .lineLimit(1)
                }
            }
            MetricTickGauge(fraction: fraction)
            Text(note ?? "")
                .font(.caption2)
                .foregroundStyle(.primary.opacity(0.74))
                .lineLimit(1)
        }
        .frame(maxWidth: .infinity, alignment: .leading)
        .accessibilityElement(children: .combine)
    }

    // MARK: - 24-Hour Strip Card

    private func hourlyCard(_ forecast: Forecast) -> some View {
        WeatherInstrumentSection("24 小时逐时", trailing: "轻点同步拨盘") {
            HourlyStrip(forecast: forecast, selected: $store.selectedTime, unit: units, feedback: feedback)
        }
    }
}

func temperature(_ value: Double?, unit: String) -> String {
    guard let value, value.isFinite else { return "—" }
    return "\(Int((unit == "f" ? value * 9 / 5 + 32 : value).rounded()))°"
}

private struct HourlyStrip: View {
    @Environment(\.accessibilityReduceMotion) private var reduceMotion
    @AppStorage("vernier.motion") private var motion = true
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
                LazyHStack(spacing: 4) {
                    ForEach(hours) { hour in
                        let isAnchor = hour.id == anchor
                        let marked = (selected ?? anchor) == hour.time
                        Button {
                            if selected != hour.time {
                                selected = isAnchor ? nil : hour.time
                                if feedback { VernierHaptics.shared.buttonFeedback() }
                            }
                        } label: {
                            VStack(spacing: 6) {
                                Text(isAnchor ? "此刻" : forecast.clock(hour.time))
                                    .font(.caption2.monospacedDigit().weight(isAnchor || marked ? .semibold : .regular))
                                    .foregroundStyle(.primary.opacity(marked ? 1.0 : 0.72))
                                VernierIcon(VernierIconKind(weather: hour.weather), size: 18)
                                Text(temperature(hour.temperature, unit: unit))
                                    .font(.system(size: 13, weight: .semibold, design: .monospaced))
                                if let p = hour.rainChance, p >= 20 {
                                    Text("\(p)%")
                                        .font(.system(size: 10, weight: .medium).monospacedDigit())
                                        .foregroundStyle(.primary.opacity(0.68))
                                } else {
                                    Text(" ").font(.system(size: 10))
                                }
                                // 30pt selected tick + dot (no rounded wash).
                                VStack(spacing: 2) {
                                    if marked {
                                        Circle()
                                            .fill(orange)
                                            .frame(width: 4, height: 4)
                                        Rectangle()
                                            .fill(orange)
                                            .frame(width: 2, height: 24)
                                    } else {
                                        Rectangle()
                                            .fill(Color.clear)
                                            .frame(width: 1, height: 30)
                                    }
                                }
                                .frame(height: 30)
                            }
                            .frame(width: 50)
                            .padding(.vertical, 6)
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
                    withAnimation(motion && !reduceMotion ? .easeOut(duration: 0.22) : nil) {
                        proxy.scrollTo(target, anchor: .center)
                    }
                }
            }
        }
    }
}


// MARK: - Weather Alert Banner & Detail Sheet

private struct WeatherAlertBanner: View {
    let alerts: [WeatherAlertItem]
    let onTap: () -> Void

    @Environment(\.colorScheme) private var scheme

    private var primaryAlert: WeatherAlertItem? { alerts.first }

    private var severityColor: Color {
        let sev = primaryAlert?.severity?.lowercased() ?? ""
        if sev.contains("red") || sev.contains("extreme") || sev.contains("红") {
            return .red
        }
        if sev.contains("orange") || sev.contains("severe") || sev.contains("橙") {
            return VernierPalette.signalOrange(for: scheme)
        }
        if sev.contains("yellow") || sev.contains("moderate") || sev.contains("黄") {
            return .yellow
        }
        return VernierPalette.signalOrange(for: scheme)
    }

    var body: some View {
        if let alert = primaryAlert {
            Button(action: onTap) {
                VStack(spacing: 0) {
                    Rectangle()
                        .fill(Color.primary.opacity(0.18))
                        .frame(height: 0.5)
                    HStack(spacing: 8) {
                        Circle()
                            .fill(severityColor)
                            .frame(width: 7, height: 7)
                        Text(alert.headline)
                            .font(.caption.weight(.semibold))
                            .foregroundStyle(.primary)
                            .lineLimit(1)
                        Spacer(minLength: 4)
                        if alerts.count > 1 {
                            Text("共 \(alerts.count) 条")
                                .font(.caption2.monospacedDigit().weight(.medium))
                                .foregroundStyle(.primary.opacity(0.70))
                        }
                        Image(systemName: "chevron.right")
                            .font(.system(size: 10, weight: .semibold))
                            .foregroundStyle(.primary.opacity(0.58))
                    }
                    .padding(.vertical, 10)
                    .contentShape(Rectangle())
                    Rectangle()
                        .fill(Color.primary.opacity(0.18))
                        .frame(height: 0.5)
                }
            }
            .buttonStyle(.plain)
            .hoverEffect(.highlight)
            .accessibilityLabel("气象预警：\(alert.headline)，点按查看详情")
        }
    }
}

private struct WeatherAlertsSheet: View {
    let alerts: [WeatherAlertItem]
    let forecast: Forecast?

    @Environment(\.dismiss) private var dismiss

    var body: some View {
        NavigationStack {
            List(alerts) { alert in
                VStack(alignment: .leading, spacing: 8) {
                    HStack(alignment: .firstTextBaseline) {
                        Text(alert.headline)
                            .font(.headline)
                        Spacer()
                        if let severity = alert.severity, !severity.isEmpty {
                            Text(severity)
                                .font(.caption2.weight(.semibold))
                                .padding(.horizontal, 8)
                                .padding(.vertical, 3)
                                .background(Color.orange.opacity(0.18), in: Capsule())
                        }
                    }

                    HStack(spacing: 10) {
                        if let eventType = alert.eventType, !eventType.isEmpty {
                            Label(eventType, systemImage: "exclamationmark.triangle")
                                .font(.caption)
                                .foregroundStyle(.secondary)
                        }
                        if let sender = alert.senderName, !sender.isEmpty {
                            Text("发布：\(sender)")
                                .font(.caption)
                                .foregroundStyle(.secondary)
                        }
                    }

                    if alert.issuedAt != nil || alert.expiresAt != nil {
                        HStack(spacing: 12) {
                            if let issued = alert.issuedAt {
                                Text("发布时间：\(formatAlertTime(issued))")
                            }
                            if let expires = alert.expiresAt {
                                Text("有效期至：\(formatAlertTime(expires))")
                            }
                        }
                        .font(.caption2.monospacedDigit())
                        .foregroundStyle(.secondary)
                    }

                    if let description = alert.description, !description.isEmpty {
                        Text(description)
                            .font(.subheadline)
                            .foregroundStyle(.primary)
                            .padding(.top, 2)
                    }
                }
                .padding(.vertical, 6)
            }
            .navigationTitle("气象灾害预警")
            .toolbar {
                ToolbarItem(placement: .confirmationAction) {
                    Button("完成") { dismiss() }
                }
            }
        }
    }

    private func formatAlertTime(_ date: Date) -> String {
        if let forecast {
            return "\(forecast.shortDateLabel(for: date)) \(forecast.clock(date))"
        }
        return date.formatted(.dateTime.month().day().hour().minute())
    }
}

// MARK: - 2-Hour 5-Min Minutely Precipitation Strip

private struct MinutelyPrecipStrip: View {
    let forecast: Forecast
    let points: [MinutelyPrecipitationPoint]
    let summary: String?

    @Environment(\.colorScheme) private var scheme

    var body: some View {
        let orange = VernierPalette.signalOrange(for: scheme)
        let peakMm = max(0.2, points.map(\.precipMm).max() ?? 0.2)

        WeatherInstrumentSection("分钟级临近预报 · 未来 2 小时", trailing: peakMm > 0.05 ? String(format: "峰值 %.1f mm", peakMm) : "平稳") {
            VStack(alignment: .leading, spacing: 10) {
                if let summary, !summary.isEmpty {
                    Text(summary)
                        .font(.caption.weight(.medium))
                        .foregroundStyle(.primary.opacity(0.86))
                }

                Canvas { context, size in
                    let count = max(1, points.count)
                    let baseY = size.height - 4.0
                    let maxH = max(6.0, size.height - 10.0)
                    let step = size.width / CGFloat(count)

                    var baseline = Path()
                    baseline.move(to: CGPoint(x: 0, y: baseY))
                    baseline.addLine(to: CGPoint(x: size.width, y: baseY))
                    context.stroke(baseline, with: .color(.primary.opacity(0.20)), style: StrokeStyle(lineWidth: 0.5))

                    for (index, point) in points.enumerated() {
                        let x = step * (CGFloat(index) + 0.5)
                        let mm = max(0, point.precipMm)
                        let norm = mm > 0.01 ? min(1.0, max(0.16, mm / max(1.0, peakMm))) : 0.06
                        let barH = max(2.0, maxH * CGFloat(norm))
                        var bar = Path()
                        bar.move(to: CGPoint(x: x, y: baseY))
                        bar.addLine(to: CGPoint(x: x, y: baseY - barH))

                        let color: Color = mm >= 0.4
                            ? orange.opacity(0.92)
                            : (mm >= 0.05 ? Color.primary.opacity(0.75) : Color.primary.opacity(0.20))
                        context.stroke(bar, with: .color(color), style: StrokeStyle(lineWidth: max(1.5, min(3.2, step * 0.55)), lineCap: .round))
                    }
                }
                .frame(height: 44)
                .accessibilityHidden(true)

                HStack {
                    Text(points.first.map { forecast.clock($0.time) } ?? "现在")
                    Spacer()
                    Text("+30m")
                    Spacer()
                    Text("+60m")
                    Spacer()
                    Text("+90m")
                    Spacer()
                    Text(points.last.map { forecast.clock($0.time) } ?? "+2h")
                }
                .font(.caption2.monospacedDigit())
                .foregroundStyle(.primary.opacity(0.62))
            }
        }
    }
}

// MARK: - Lifestyle Indices Strip

private struct LifestyleIndicesStrip: View {
    let indices: [LifestyleIndexItem]

    @State private var selectedIndexID: String?

    private var selectedItem: LifestyleIndexItem? {
        guard let selectedIndexID else { return nil }
        return indices.first { $0.id == selectedIndexID }
    }

    var body: some View {
        WeatherInstrumentSection("生活指数") {
            VStack(alignment: .leading, spacing: 10) {
                ScrollView(.horizontal, showsIndicators: false) {
                    HStack(spacing: 8) {
                        ForEach(indices) { item in
                            let selected = item.id == selectedIndexID
                            Button {
                                selectedIndexID = selected ? nil : item.id
                            } label: {
                                HStack(spacing: 6) {
                                    Text(item.name)
                                        .font(.caption2.weight(.medium))
                                        .foregroundStyle(.primary.opacity(0.72))
                                    Text(item.category)
                                        .font(.caption.weight(.semibold))
                                        .foregroundStyle(.primary)
                                }
                                .padding(.horizontal, 10)
                                .padding(.vertical, 6)
                                .background(selected ? Color.primary.opacity(0.10) : Color.clear)
                                .overlay(
                                    Rectangle()
                                        .strokeBorder(Color.primary.opacity(selected ? 0.42 : 0.18), lineWidth: 0.5)
                                )
                            }
                            .buttonStyle(.plain)
                            .hoverEffect(.highlight)
                        }
                    }
                }

                if let selectedItem, !selectedItem.text.isEmpty {
                    Text("\(selectedItem.name)：\(selectedItem.text)")
                        .font(.caption)
                        .foregroundStyle(.primary.opacity(0.78))
                }
            }
        }
    }
}

// MARK: - Data Provenance & Attribution Footer

private struct DataProvenanceFooter: View {
    let mode: WeatherDataSourceMode
    let provenance: WeatherDataProvenance?
    let fallbackNotice: String?
    let updatedText: String

    private var activeSourceLabel: String {
        if provenance == nil && mode != .openMeteoOnly { return "旧缓存 · 来源未记录" }
        switch mode {
        case .openMeteoOnly:
            return "Open-Meteo"
        case .qweatherPrimary:
            if provenance?.providerId == .openMeteo {
                return "Open-Meteo（已回退）"
            }
            return "和风天气"
        case .hybridSupplement:
            return "智能补充"
        }
    }

    var body: some View {
        InstrumentPane {
            VStack(alignment: .leading, spacing: 8) {
                HStack(spacing: 8) {
                    Text("数据源 · \(activeSourceLabel)")
                        .font(.caption.weight(.semibold))
                        .foregroundStyle(.primary.opacity(0.82))
                    Spacer()
                    Text(updatedText)
                        .font(.caption2.monospacedDigit())
                        .foregroundStyle(.primary.opacity(0.64))
                }

                if let fallbackNotice, !fallbackNotice.isEmpty {
                    Label(fallbackNotice, systemImage: "exclamationmark.triangle.fill")
                        .font(.caption2)
                        .foregroundStyle(.orange)
                }

                let extraAttributions = provenance?.attributions ?? []

                HStack(spacing: 12) {
                    if mode == .openMeteoOnly || mode == .hybridSupplement || provenance?.providerId == .openMeteo {
                        Link("Open-Meteo", destination: URL(string: "https://open-meteo.com/")!)
                    }
                    if mode == .hybridSupplement || provenance?.providerId == .qweather {
                        Link("和风天气 QWeather", destination: URL(string: "https://dev.qweather.com/")!)
                    }
                }
                .font(.caption2)
                .foregroundStyle(.primary.opacity(0.62))
                .underline()

                if !extraAttributions.isEmpty {
                    VStack(alignment: .leading, spacing: 2) {
                        ForEach(extraAttributions, id: \.self) { entry in
                            if let url = URL(string: entry),
                               url.scheme?.lowercased() == "https" {
                                Link(entry, destination: url)
                                    .font(.caption2)
                                    .foregroundStyle(.primary.opacity(0.56))
                                    .underline()
                                    .lineLimit(nil)
                                    .fixedSize(horizontal: false, vertical: true)
                            } else {
                                Text(verbatim: entry)
                                    .font(.caption2)
                                    .foregroundStyle(.primary.opacity(0.56))
                                    .lineLimit(nil)
                                    .fixedSize(horizontal: false, vertical: true)
                            }
                        }
                    }
                }
            }
        }
    }
}
