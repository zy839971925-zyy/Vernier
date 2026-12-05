import SwiftUI

@main
struct VernierApp: App {
    var body: some Scene {
        WindowGroup { VernierRoot() }
    }
}

enum VernierTab: Int, CaseIterable, Identifiable {
    case weather, radar, cities
    var id: Int { rawValue }
    var title: String {
        switch self {
        case .weather: "天气"
        case .radar: "雷达"
        case .cities: "城市"
        }
    }
    var icon: String {
        switch self {
        case .weather: "sun.max"
        case .radar: "drop"
        case .cities: "location"
        }
    }
}

struct VernierRoot: View {
    @State private var store = WeatherStore()
    @State private var tab = VernierTab.weather
    @State private var settings = false
    @State private var direction = Edge.trailing
    @State private var skyDark = true
    @State private var ambientReading: Reading?
    @State private var ambientSky: OpticalSky?
    @AppStorage("vernier.motion") private var motion = true
    @AppStorage("vernier.feedback") private var feedback = true
    @AppStorage("vernier.glass") private var glass = true
    @AppStorage("vernier.glassLevel") private var glassLevel = "soft"
    @AppStorage("vernier.ambientMotion") private var ambientMotion = true
    @AppStorage("vernier.sky") private var physicalSky = true
    @AppStorage("vernier.theme") private var theme = "system"
    @Environment(\.accessibilityReduceMotion) private var reduceMotion

    private var animate: Bool { motion && !reduceMotion }
    private var chosenScheme: ColorScheme? { theme == "light" ? .light : theme == "dark" ? .dark : nil }
    private var currentReading: Reading? {
        guard let forecast = store.forecast else { return nil }
        return forecast.hours.first { $0.time == store.selectedTime } ?? forecast.current
    }

    private var activeSky: OpticalSky? {
        if let selected = store.selectedTime,
           let index = store.forecast?.hours.firstIndex(where: { $0.time == selected }) {
            return store.skyFrames.value(at: index)
        }
        return store.currentSky
    }

    var body: some View {
        GeometryReader { proxy in
            ZStack {
                sky.ignoresSafeArea()
                if physicalSky, tab == .weather, let reading = ambientReading, let frame = ambientSky {
                    WeatherAtmosphere(reading: reading, frame: frame, animate: animate && ambientMotion,
                                      paused: store.previewIndex != nil)
                        .ignoresSafeArea()
                }
                ZStack {
                    switch tab {
                    case .weather:
                        WeatherPage(store: store, width: proxy.size.width, height: proxy.size.height,
                                    selectCities: { select(.cities) }, openSettings: { settings = true }, swipe: swipe)
                    case .radar:
                        RadarPage(city: store.city, forecast: store.forecast, width: proxy.size.width, height: proxy.size.height,
                                  animate: animate, feedback: feedback, swipe: swipe)
                    case .cities:
                        CitiesPage(store: store, width: proxy.size.width,
                                   didChoose: { select(.weather) }, swipe: swipe)
                    }
                }
                .id(tab)
                .transition(animate ? .asymmetric(
                    insertion: .offset(x: direction == .trailing ? 20 : -20).combined(with: .opacity),
                    removal: .opacity
                ) : .identity)
                .clipped()
            }
            .overlay(alignment: .bottomLeading) {
                FloatingNavigation(selection: tab, animate: animate, glass: glass, clear: glassLevel == "clear", feedback: feedback,
                                   onSelect: select)
                    .padding(.leading, proxy.size.width > 650 ? 24 : 16)
                    .padding(.bottom, 7)
            }
        }
        .preferredColorScheme(physicalSky && activeSky != nil ? (skyDark ? .dark : .light) : chosenScheme)
        .tint(physicalSky ? activeSky?.accent : nil)
        .sheet(isPresented: $settings) { VernierSettings().preferredColorScheme(chosenScheme) }
        .task(id: store.city) { await store.reload() }
        .onChange(of: store.forecast?.fetched, initial: true) { _, _ in updateSkyAppearance() }
        .onChange(of: store.selectedTime) { _, _ in
            if store.previewIndex == nil { updateSkyAppearance() }
        }
        .onChange(of: store.previewIndex == nil) { _, idle in
            if idle { updateSkyAppearance() }
        }
    }

    @ViewBuilder private var sky: some View {
        if physicalSky, let active = activeSky {
            if let preview = store.previewIndex, !store.skyFrames.isEmpty {
                let clamped = min(Double(store.skyFrames.count - 1), max(0, preview))
                let lower = Int(clamped)
                let next = min(lower + 1, store.skyFrames.count - 1)
                store.skyFrames[lower].gradient(toward: store.skyFrames[next], fraction: clamped - Double(lower))
            } else {
                active.gradient(toward: active, fraction: 0)
            }
        } else {
            LinearGradient(colors: [Color(uiColor: .systemBackground), Color(uiColor: .secondarySystemBackground)],
                           startPoint: .top, endPoint: .bottom)
        }
    }

    private func updateSkyAppearance() {
        ambientReading = currentReading
        ambientSky = activeSky
        guard let activeSky else { return }
        skyDark = skyDark ? activeSky.luminance <= 0.30 : activeSky.luminance < 0.24
    }

    private func select(_ next: VernierTab) {
        guard next != tab else { return }
        store.previewIndex = nil
        direction = next.rawValue > tab.rawValue ? .trailing : .leading
        withAnimation(animate ? .smooth(duration: 0.25) : nil) { tab = next }
        if feedback { VernierHaptics.shared.confirm() }
    }

    private func swipe(_ step: Int) {
        if let next = VernierTab(rawValue: tab.rawValue + step) { select(next) }
    }
}

struct FloatingNavigation: View {
    let selection: VernierTab
    let animate: Bool
    let glass: Bool
    let clear: Bool
    let feedback: Bool
    let onSelect: (VernierTab) -> Void
    @State private var expanded = false
    @State private var collapseTask: Task<Void, Never>?
    @Namespace private var selectionSpace
    @Environment(\.accessibilityReduceTransparency) private var reduceTransparency

    var body: some View {
        Group {
            if #available(iOS 26.0, *), glass, !reduceTransparency {
                GlassEffectContainer(spacing: 8) {
                    controls.glassEffect((clear ? Glass.clear : Glass.regular).interactive(), in: Capsule())
                }
            } else {
                controls.background {
                    if reduceTransparency || !glass {
                        Capsule().fill(Color(uiColor: .secondarySystemBackground))
                    } else {
                        Capsule().fill(clear ? Material.ultraThinMaterial : Material.regularMaterial)
                    }
                }
                .overlay { Capsule().strokeBorder(Color.primary.opacity(0.12), lineWidth: 1).allowsHitTesting(false) }
            }
        }
        .accessibilityElement(children: .contain)
        .accessibilityLabel("页面导航")
        .onDisappear { collapseTask?.cancel() }
    }

    private var controls: some View {
        HStack(spacing: 7) {
            if expanded {
                ForEach(VernierTab.allCases) { tab in
                    Button {
                        if tab == selection, feedback { VernierHaptics.shared.confirm() }
                        onSelect(tab)
                        scheduleCollapse()
                    } label: {
                        Image(systemName: tab.icon)
                            .font(.system(size: 20, weight: .medium))
                            .frame(width: 48, height: 48)
                            .background {
                                if tab == selection {
                                    Circle().fill(Color.primary.opacity(0.15))
                                        .matchedGeometryEffect(id: "selected", in: selectionSpace)
                                }
                            }
                            .contentShape(Circle())
                    }
                    .buttonStyle(PressScale(animate: animate))
                    .accessibilityLabel(tab.title)
                    .accessibilityAddTraits(selection == tab ? .isSelected : [])
                }
            } else {
                Button {
                    if feedback { VernierHaptics.shared.confirm() }
                    setExpanded(true)
                } label: {
                    Image(systemName: selection.icon)
                        .font(.system(size: 20, weight: .medium))
                        .frame(width: 48, height: 48)
                        .contentShape(Circle())
                }
                .buttonStyle(PressScale(animate: animate))
                .accessibilityLabel("展开导航，当前\(selection.title)")
            }
        }
        .padding(4)
        .foregroundStyle(.primary)
        .accessibilityAction(named: Text("收起导航")) { setExpanded(false) }
        .onChange(of: animate) { _, enabled in if !enabled && collapseTask != nil { setExpanded(false) } }
    }

    private func scheduleCollapse() {
        collapseTask?.cancel()
        guard animate else { setExpanded(false); return }
        collapseTask = Task { @MainActor in
            try? await Task.sleep(for: .milliseconds(160))
            guard !Task.isCancelled else { return }
            setExpanded(false)
        }
    }

    private func setExpanded(_ value: Bool) {
        collapseTask?.cancel()
        collapseTask = nil
        withAnimation(animate ? .spring(response: 0.30, dampingFraction: 0.88) : nil) { expanded = value }
    }
}

struct PressScale: ButtonStyle {
    let animate: Bool
    func makeBody(configuration: Configuration) -> some View {
        configuration.label
            .opacity(configuration.isPressed ? 0.82 : 1)
            .scaleEffect(configuration.isPressed && animate ? 0.94 : 1)
            .animation(animate ? .snappy(duration: 0.18) : nil, value: configuration.isPressed)
    }
}

struct NativeWeatherButton: ViewModifier {
    @AppStorage("vernier.glass") private var glass = true
    @AppStorage("vernier.glassLevel") private var glassLevel = "soft"
    @Environment(\.accessibilityReduceTransparency) private var reducedTransparency

    func body(content: Content) -> some View {
        if #available(iOS 26.0, *), glass, !reducedTransparency {
            content.buttonStyle(.glass(glassLevel == "clear" ? .clear : .regular))
        } else {
            content.buttonStyle(.bordered)
        }
    }
}

struct WeatherPanel: ViewModifier {
    @Environment(\.accessibilityReduceTransparency) private var reduceTransparency
    @Environment(\.colorScheme) private var scheme
    @AppStorage("vernier.sky") private var physicalSky = true
    @AppStorage("vernier.glass") private var glass = true
    @AppStorage("vernier.glassLevel") private var glassLevel = "soft"
    func body(content: Content) -> some View {
        let shape = RoundedRectangle(cornerRadius: 24, style: .continuous)
        content.padding(16).frame(maxWidth: .infinity, alignment: .leading)
            .background {
                if reduceTransparency || !glass {
                    shape.fill(Color(uiColor: .secondarySystemBackground))
                } else if physicalSky {
                    shape.fill(scheme == .dark ? Color(red: 0.05, green: 0.07, blue: 0.12).opacity(glassLevel == "clear" ? 0.27 : 0.39)
                                               : Color.white.opacity(glassLevel == "clear" ? 0.23 : 0.32))
                } else {
                    shape.fill(.thinMaterial)
                }
            }
            .overlay { shape.strokeBorder(Color.primary.opacity(0.10), lineWidth: 1).allowsHitTesting(false) }
    }
}

extension View {
    func weatherPanel() -> some View { modifier(WeatherPanel()) }
    func nativeWeatherButton() -> some View { modifier(NativeWeatherButton()) }
}

struct SectionHeader: View {
    let title: String
    let subtitle: String
    let swipe: (Int) -> Void
    var body: some View {
        VStack(alignment: .leading, spacing: 4) {
            Text(title).font(.largeTitle.weight(.semibold)).accessibilityAddTraits(.isHeader)
            Text(subtitle).font(.subheadline).foregroundStyle(.secondary)
        }
        .frame(maxWidth: .infinity, alignment: .leading)
        .contentShape(Rectangle())
        .gesture(DragGesture(minimumDistance: 24).onEnded { value in
            let translation = value.translation
            guard abs(translation.width) >= 54, abs(translation.width) >= abs(translation.height) * 1.5 else { return }
            swipe(translation.width < 0 ? 1 : -1)
        })
    }
}

struct VernierSettings: View {
    @Environment(\.dismiss) private var dismiss
    @AppStorage("vernier.motion") private var motion = true
    @AppStorage("vernier.ambientMotion") private var ambientMotion = true
    @AppStorage("vernier.matrixType") private var matrixType = true
    @AppStorage("vernier.feedback") private var feedback = true
    @AppStorage("vernier.glass") private var glass = true
    @AppStorage("vernier.glassLevel") private var glassLevel = "soft"
    @AppStorage("vernier.sky") private var sky = true
    @AppStorage("vernier.theme") private var theme = "system"
    @AppStorage("vernier.units") private var units = "c"
    var body: some View {
        NavigationStack {
            Form {
                Section("外观") {
                    Toggle("随天气和时段变化的天空", isOn: $sky)
                    Picker("主题", selection: $theme) {
                        Text("跟随系统").tag("system")
                        Text("浅色").tag("light")
                        Text("深色").tag("dark")
                    }.disabled(sky)
                    Picker("玻璃材质", selection: Binding(
                        get: { glass ? glassLevel : "solid" },
                        set: { level in
                            glass = level != "solid"
                            if glass { glassLevel = level }
                        }
                    )) {
                        Text("实色").tag("solid")
                        Text("柔和").tag("soft")
                        Text("通透").tag("clear")
                    }
                    Toggle("过渡动画", isOn: $motion)
                    Toggle("全屏天气动效", isOn: $ambientMotion).disabled(!motion || !sky)
                    Toggle("点阵温度字体", isOn: $matrixType)
                }
                Section("交互和单位") {
                    Toggle("触觉反馈", isOn: $feedback)
                    Picker("温度单位", selection: $units) {
                        Text("摄氏度").tag("c")
                        Text("华氏度").tag("f")
                    }
                }
                Section("数据来源") {
                    Link("天气与空气质量 · Open-Meteo", destination: URL(string: "https://open-meteo.com/")!)
                    Link("实况雷达 · RainViewer", destination: URL(string: "https://www.rainviewer.com/")!)
                }
            }
            .navigationTitle("设置")
            .toolbar { ToolbarItem(placement: .confirmationAction) { Button("完成") { dismiss() } } }
        }
    }
}
