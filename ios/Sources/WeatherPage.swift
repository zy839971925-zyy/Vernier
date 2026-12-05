import SwiftUI

struct WeatherPage: View {
    @Bindable var store: WeatherStore
    let width: CGFloat
    let height: CGFloat
    let selectCities: () -> Void
    let openSettings: () -> Void
    let swipe: (Int) -> Void
    @AppStorage("vernier.units") private var units = "c"
    @AppStorage("vernier.matrixType") private var matrixType = true
    @AppStorage("vernier.motion") private var motion = true
    @AppStorage("vernier.sky") private var physicalSky = true
    @AppStorage("vernier.feedback") private var feedback = true
    @ScaledMetric(relativeTo: .largeTitle) private var temperatureSize = 67.0
    @Environment(\.dynamicTypeSize) private var typeSize
    @Environment(\.accessibilityReduceMotion) private var reduceMotion

    private var usesColumns: Bool { width >= 650 && !typeSize.isAccessibilitySize }
    private var isShort: Bool { height < 510 }
    private var animate: Bool { motion && !reduceMotion }
    private var gap: CGFloat { usesColumns ? 26 : 16 }

    var body: some View {
        ScrollView {
            VStack(alignment: .leading, spacing: gap) {
                header
                if let forecast = store.forecast {
                    let reading = forecast.hours.first { $0.time == store.selectedTime } ?? forecast.current
                    if usesColumns {
                        HStack(alignment: .top, spacing: gap) {
                            instrument(forecast, reading)
                                .frame(minWidth: 230, idealWidth: width * 0.40, maxWidth: width * 0.44)
                            details(forecast, reading)
                                .frame(maxWidth: .infinity)
                        }
                    } else {
                        instrument(forecast, reading)
                        details(forecast, reading)
                    }
                } else if store.refreshing {
                    ProgressView("正在读取天气").frame(maxWidth: .infinity, minHeight: 210)
                } else {
                    ContentUnavailableView {
                        Label(store.issue ?? "天气数据暂不可用", systemImage: "cloud")
                    } description: {
                        Text("检查网络连接，或在城市页选择其他地点。")
                    } actions: {
                        Button("重试") { Task { await store.reload() } }.nativeWeatherButton()
                    }
                }
            }
            .padding(.horizontal, width >= 650 ? 28 : 18)
            .frame(maxWidth: 1190)
            .frame(maxWidth: .infinity)
            .padding(.top, 10)
            .padding(.bottom, 84)
        }
        .refreshable { await store.reload() }
    }

    private var header: some View {
        HStack(alignment: .top) {
            SectionHeader(title: store.city.name, subtitle: store.issue ?? store.city.detail, swipe: swipe)
            Button(action: selectCities) {
                Image(systemName: "location").frame(width: 46, height: 46)
            }
            .nativeWeatherButton()
            .buttonBorderShape(.circle)
            .accessibilityLabel("选择城市")
            Button {
                physicalSky.toggle()
                if feedback { VernierHaptics.shared.confirm() }
            } label: {
                Image(systemName: physicalSky ? "circle.lefthalf.filled" : "sun.horizon")
                    .frame(width: 44, height: 44)
            }
            .nativeWeatherButton()
            .buttonBorderShape(.circle)
            .accessibilityLabel("切换物理天空")
            Button(action: openSettings) { Image(systemName: "slider.horizontal.3").frame(width: 46, height: 46) }
                .nativeWeatherButton()
                .buttonBorderShape(.circle)
                .accessibilityLabel("天气设置")
        }
    }

    private func instrument(_ forecast: Forecast, _ reading: Reading) -> some View {
        VStack(spacing: isShort ? 8 : 17) {
            WeatherDial(reading: reading, forecast: forecast, selection: $store.selectedTime,
                        previewIndex: $store.previewIndex, animate: animate, feedback: feedback)
                .frame(maxWidth: isShort ? 210 : (usesColumns ? 365 : 306))
                .padding(.top, 4)
            HStack(alignment: .center, spacing: 12) {
                VStack(alignment: .leading, spacing: 1) {
                    Text(temperature(reading.temperature, unit: units))
                        .font(matrixType && reading.temperature != nil
                            ? .custom("KonghouMatrix-Bold", fixedSize: isShort ? temperatureSize * 0.68 : temperatureSize)
                            : .system(size: isShort ? temperatureSize * 0.68 : temperatureSize,
                                      weight: .semibold, design: .monospaced))
                        .lineLimit(1)
                        .minimumScaleFactor(0.58)
                        .contentTransition(animate && store.previewIndex == nil ? .numericText() : .identity)
                        .animation(animate && store.previewIndex == nil ? .smooth(duration: 0.18) : nil,
                                   value: reading.temperature)
                    Label(reading.weather.label, systemImage: reading.weather.symbol)
                        .font(.subheadline.weight(.medium))
                }
                Spacer()
                VStack(alignment: .trailing, spacing: 4) {
                    if let day = forecast.day(for: reading.time) {
                        Text("最高 \(temperature(day.high, unit: units))  最低 \(temperature(day.low, unit: units))")
                    }
                    Text("体感 \(temperature(reading.feelsLike, unit: units))")
                        .foregroundStyle(.secondary)
                }
                .font(.footnote.monospacedDigit())
            }
        }
        .padding(.horizontal, 6)
        .frame(maxWidth: .infinity)
    }

    private func details(_ forecast: Forecast, _ reading: Reading) -> some View {
        let currentHour = forecast.hours.last { $0.time <= forecast.current.time }
        let isCurrent = store.selectedTime == nil
        let supporting = isCurrent ? currentHour : reading
        var cityCalendar = Calendar(identifier: .gregorian)
        cityCalendar.timeZone = forecast.zone
        let today = cityCalendar.startOfDay(for: forecast.current.time)
        let upcomingDays = forecast.days.filter { ($0.sunrise ?? $0.time) >= today }
        return VStack(spacing: gap) {
            VStack(alignment: .leading, spacing: 12) {
                HStack(spacing: 10) {
                    Text(isCurrent ? "此刻 · \(forecast.clock(reading.time))" : forecast.clock(reading.time))
                        .font(.title3.monospacedDigit().weight(.semibold))
                        .accessibilityAddTraits(.isHeader)
                    if !isCurrent {
                        Text(reading.time < forecast.current.time ? "回看" : "预报")
                            .font(.subheadline).foregroundStyle(.secondary)
                    }
                    Spacer()
                    Button {
                        withAnimation(animate ? .smooth(duration: 0.20) : nil) { store.selectedTime = nil }
                        if feedback { VernierHaptics.shared.confirm() }
                    } label: { Label("此刻", systemImage: "arrow.uturn.backward") }
                    .nativeWeatherButton()
                    .opacity(isCurrent ? 0 : 1)
                    .disabled(isCurrent)
                    .accessibilityHidden(isCurrent)
                }
                if let chance = supporting?.rainChance, chance >= 55 {
                    Label("降水概率 \(chance)% · 出门可带伞", systemImage: "umbrella")
                        .font(.footnote)
                        .foregroundStyle(.secondary)
                }
                TimeTape(forecast: forecast, selected: $store.selectedTime,
                         preview: $store.previewIndex, feedback: feedback)
            }
            .weatherPanel()
            VStack(alignment: .leading, spacing: 13) {
                Text("天气详情").font(.headline).accessibilityAddTraits(.isHeader)
                LazyVGrid(columns: [GridItem(.adaptive(minimum: typeSize.isAccessibilitySize ? 145 : 94), alignment: .leading)],
                          alignment: .leading, spacing: 15) {
                    metric("降水概率", supporting?.rainChance.map { "\($0)%" })
                    metric("湿度", reading.humidity.map { "\($0)%" })
                    metric("风速", reading.wind.map { "\(Int($0.rounded())) km/h" })
                    metric("紫外线", supporting?.uv.map { $0.formatted(.number.precision(.fractionLength(1))) })
                    metric("空气质量 · 此刻", forecast.aqi.map(String.init))
                    metric("降水量", reading.rain.map { $0.formatted(.number.precision(.fractionLength(1))) + " mm" })
                }
            }
            .weatherPanel()
            VStack(alignment: .leading, spacing: 11) {
                Text("逐时预报").font(.headline).accessibilityAddTraits(.isHeader)
                HourlyStrip(forecast: forecast, selected: $store.selectedTime, unit: units, feedback: feedback)
            }
            .weatherPanel()
            VStack(alignment: .leading, spacing: 11) {
                Text("未来天气").font(.headline).accessibilityAddTraits(.isHeader)
                ForEach(Array(upcomingDays.prefix(7))) { day in
                    HStack {
                        Text((day.sunrise ?? day.time).formatted(
                            Date.FormatStyle(date: .abbreviated, time: .omitted, locale: Locale(identifier: "zh_CN"),
                                             timeZone: forecast.zone)))
                        Spacer()
                        let kind = WeatherKind(wmo: day.code, day: true)
                        Image(systemName: kind.symbol).accessibilityLabel(kind.label)
                        Text("\(temperature(day.low, unit: units)) / \(temperature(day.high, unit: units))")
                            .monospacedDigit().frame(minWidth: 83, alignment: .trailing)
                    }.font(.subheadline)
                }
                Link("天气与空气质量数据 · Open-Meteo", destination: URL(string: "https://open-meteo.com/")!)
                    .font(.footnote).padding(.top, 4)
            }
            .weatherPanel()
        }
    }

    private func metric(_ title: String, _ value: String?) -> some View {
        VStack(alignment: .leading, spacing: 4) {
            Text(title).font(.caption).foregroundStyle(.secondary)
            Text(value ?? "—").font(.subheadline.monospacedDigit().weight(.medium))
        }
        .accessibilityElement(children: .combine)
    }
}

func temperature(_ value: Double?, unit: String) -> String {
    guard let value, value.isFinite else { return "—" }
    return "\(Int((unit == "f" ? value * 9 / 5 + 32 : value).rounded()))°"
}

private struct HourlyStrip: View {
    let forecast: Forecast
    @Binding var selected: Date?
    let unit: String
    let feedback: Bool

    private var hours: [Reading] {
        forecast.hours.filter { $0.time >= forecast.current.time.addingTimeInterval(-14 * 3_600) }
    }
    private var anchor: Date? { hours.last { $0.time <= forecast.current.time }?.id ?? hours.first?.id }

    var body: some View {
        ScrollViewReader { proxy in
            ScrollView(.horizontal) {
                LazyHStack(spacing: 7) {
                    ForEach(hours) { hour in
                        let marked = (selected ?? anchor) == hour.time
                        Button {
                            if selected != hour.time {
                                selected = hour.time
                                if feedback { VernierHaptics.shared.tick() }
                            }
                        } label: {
                            VStack(spacing: 7) {
                                Text(forecast.clock(hour.time)).font(.caption2.monospacedDigit())
                                Image(systemName: hour.weather.symbol).font(.body)
                                Text(temperature(hour.temperature, unit: unit)).font(.caption.monospacedDigit())
                            }
                            .frame(minWidth: 55, minHeight: 68)
                            .padding(.vertical, 4)
                            .background(marked ? Color.primary.opacity(0.13) : Color.clear, in: RoundedRectangle(cornerRadius: 12))
                            .contentShape(Rectangle())
                        }
                        .buttonStyle(.plain)
                        .accessibilityLabel("\(forecast.clock(hour.time))，\(hour.weather.label)，\(temperature(hour.temperature, unit: unit))")
                        .accessibilityAddTraits(marked ? .isSelected : [])
                        .id(hour.id)
                    }
                }
            }
            .scrollIndicators(.hidden)
            .onAppear { if let target = selected ?? anchor { proxy.scrollTo(target, anchor: .center) } }
            .onChange(of: selected) { _, date in if let target = date ?? anchor { proxy.scrollTo(target, anchor: .center) } }
        }
    }
}
