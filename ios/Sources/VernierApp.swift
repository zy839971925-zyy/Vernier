import Observation
import SwiftUI

enum VernierTab: Int, CaseIterable, Identifiable, Hashable {
    case weather, radar, cities
    var id: Int { rawValue }
    var title: String {
        switch self {
        case .weather: "天气"
        case .radar: "雷达"
        case .cities: "城市"
        }
    }
    var iconKind: VernierIconKind {
        switch self {
        case .weather: .tabNow
        case .radar: .tabRadar
        case .cities: .tabCities
        }
    }
    var shortcutKey: KeyEquivalent {
        switch self {
        case .weather: "1"
        case .radar: "2"
        case .cities: "3"
        }
    }
}

@MainActor
@Observable
final class AppCommandRouter {
    var selectedTab: VernierTab = .weather
    var refreshRevision: Int = 0

    func select(_ tab: VernierTab) { selectedTab = tab }
    func requestRefresh() { refreshRevision &+= 1 }
}

@main
struct VernierApp: App {
    @State private var store = WeatherStore()
    @State private var router = AppCommandRouter()

    var body: some Scene {
        WindowGroup {
            VernierRoot(store: store, router: router)
        }
        .commands {
            CommandMenu("导航") {
                ForEach(VernierTab.allCases) { tab in
                    Button(tab.title) { router.select(tab) }
                        .keyboardShortcut(tab.shortcutKey, modifiers: .command)
                }
                Divider()
                Button("刷新当前页面") { router.requestRefresh() }
                    .keyboardShortcut("r", modifiers: .command)
            }
        }
    }
}

struct VernierRoot: View {
    @Bindable var store: WeatherStore
    @Bindable var router: AppCommandRouter

    @State private var settings = false
    @State private var skyDark = true
    @State private var hasResolvedSkyDark = false
    @State private var ambientReading: Reading?
    @State private var ambientSky: OpticalSky?

    // Real-time container size driving SwiftUI layout immediately during Stage Manager /
    // Split View / iPhone Duo resize (no trailing-debounce freeze or clipping).
    @State private var liveViewportSize: CGSize = CGSize(width: 393, height: 852)
    @State private var hasMeasuredViewport = false
    @State private var reservedLayout = VernierReservedLayout()
    @State private var lastTier: VernierLayoutTier = .compact

    // Independent 150ms trailing debounce ONLY for heavy GPU render surfaces
    // (Metal sky shader + particle Canvas) so Stage Manager drags never stripe or thrash GPU.
    @State private var renderSettleTask: Task<Void, Never>? = nil
    @State private var refreshTask: Task<Void, Never>? = nil
    @State private var sceneActiveTask: Task<Void, Never>? = nil
    @State private var lastSettledRenderSize: CGSize = CGSize(width: 393, height: 852)
    @State private var isResizingRenderSurface = false
    @State private var radarWarmupTask: Task<Void, Never>?

    @AppStorage("vernier.motion") private var motion = true
    @AppStorage("vernier.feedback") private var feedback = true
    @AppStorage("vernier.glass") private var glass = true
    @AppStorage("vernier.glassLevel") private var glassLevel = "soft"
    @AppStorage("vernier.ambientMotion") private var ambientMotion = true
    @AppStorage("vernier.thunderFlash") private var thunderFlash = true
    @AppStorage("vernier.sky") private var physicalSky = true
    @AppStorage("vernier.theme") private var theme = "system"

    @Environment(\.accessibilityReduceMotion) private var reduceMotion
    @Environment(\.horizontalSizeClass) private var horizontalSizeClass
    @Environment(\.dynamicTypeSize) private var dynamicTypeSize
    @Environment(\.scenePhase) private var scenePhase
    @Environment(\.colorScheme) private var systemScheme

    private var animate: Bool { motion && !reduceMotion }
    private var chosenScheme: ColorScheme? { theme == "light" ? .light : theme == "dark" ? .dark : nil }

    private var layoutMetrics: VernierLayoutMetrics {
        VernierLayoutMetrics.resolve(
            size: liveViewportSize,
            hSizeClass: horizontalSizeClass,
            dynamicType: dynamicTypeSize,
            previousTier: hasMeasuredViewport ? lastTier : nil,
            hasActiveDivision: reservedLayout.hasDivision,
            avoidsCenteredNavigation: reservedLayout.hasDivision || reservedLayout.hasOcclusion
        )
    }

    private var currentReading: Reading? {
        guard let forecast = store.forecast else { return nil }
        return forecast.hours.first { $0.time == store.selectedTime } ?? forecast.current
    }

    private var activeSky: OpticalSky? {
        if let preview = store.previewIndex, !store.skyFrames.isEmpty {
            let clamped = min(Double(store.skyFrames.count - 1), max(0, preview))
            let lower = Int(clamped)
            let next = min(lower + 1, store.skyFrames.count - 1)
            return store.skyFrames[lower].interpolated(toward: store.skyFrames[next], fraction: clamped - Double(lower))
        }
        if let selected = store.selectedTime,
           let index = store.forecast?.hours.firstIndex(where: { $0.time == selected }) {
            return store.skyFrames.value(at: index)
        }
        return store.currentSky
    }

    // R09-07: memoize the resolved reading in a reference box keyed on
    // (previewIndex, selectedTime, forecast) so geometry-only updates reuse it.
    // A reference box avoids mutating @State from inside body evaluation.
    private final class RenderReadingCache {
        var key: String = ""
        var value: Reading?
    }
    @State private var renderReadingCache = RenderReadingCache()

    private var renderReading: Reading? {
        let key = "\(store.previewIndex.map { String($0) } ?? "x")|\(store.selectedTime?.timeIntervalSince1970 ?? -1)|\(store.forecast?.current.time.timeIntervalSince1970 ?? -1)"
        if key == renderReadingCache.key, let cached = renderReadingCache.value { return cached }
        let resolved: Reading?
        if let preview = store.previewIndex,
           let hours = store.forecast?.hours, !hours.isEmpty, preview.isFinite {
            let index = Int(min(Double(hours.count - 1), max(0, preview)).rounded())
            resolved = hours[index]
        } else {
            resolved = currentReading ?? ambientReading
        }
        renderReadingCache.key = key
        renderReadingCache.value = resolved
        return resolved
    }

    private var activeRenderState: WeatherRenderState? {
        guard let reading = renderReading, let sky = activeSky else { return nil }
        return WeatherRenderState.resolve(
            city: store.city,
            reading: reading,
            sky: sky,
            allowThunderFlash: thunderFlash && !reduceMotion
        )
    }

    private var effectiveDark: Bool {
        if physicalSky, activeSky != nil { return skyDark }
        return (chosenScheme ?? systemScheme) == .dark
    }

    private var topScrimActive: Bool {
        guard physicalSky, let sky = activeSky else { return false }
        return sky.topNeedsLightInk && sky.topLuminance >= 0.14
    }

    private var skyContrastIntensity: Double {
        guard physicalSky, let sky = activeSky else { return 0 }
        return sky.contrastScrimIntensity
    }

    private var dynamicRange: VernierDynamicRange { VernierDynamicRange.current() }

    var body: some View {
        ZStack {
            // Layer 1: Full-screen Metal physical sky backdrop
            if physicalSky, let sky = activeSky {
                VernierSkyBackdrop(
                    sky: sky,
                    renderState: activeRenderState,
                    animate: animate && ambientMotion,
                    // R09-02: the Metal sky is also paused off the weather tab so it
                    // does not burn GPU while radar/cities are on screen.
                    paused: router.selectedTab != .weather || store.previewIndex != nil || liveViewportSize.width < 360 || isResizingRenderSurface,
                    highlightPeak: dynamicRange.highlightPeak
                )
            } else {
                LinearGradient(
                    colors: [Color(uiColor: .systemBackground), Color(uiColor: .secondarySystemBackground)],
                    startPoint: .top,
                    endPoint: .bottom
                )
                .ignoresSafeArea(.all)
            }

            // Layer 2: Live weather particles (weather page only)
            if physicalSky, router.selectedTab == .weather,
               let reading = renderReading, let frame = activeSky,
               let state = activeRenderState {
                WeatherAtmosphere(
                    reading: reading,
                    frame: frame,
                    renderState: state,
                    animate: animate && ambientMotion,
                    paused: store.previewIndex != nil || liveViewportSize.width < 360 || isResizingRenderSurface
                )
            }

            // Layer 3: Sky-only contrast scrims for bright daylight. Both sit
            // below the pages, so they deepen the background behind white ink
            // without washing over the dial or any instrument chrome.
            TopSkyScrim(active: topScrimActive, strength: skyContrastIntensity)
            SkyContentContrastScrim(intensity: skyContrastIntensity)

            // Layer 4: Persistent pages (preserves scroll, dial, radar playback across resize & tab switch)
            ZStack {
                WeatherPage(
                    store: store,
                    selectCities: { select(.cities) },
                    openSettings: { settings = true },
                    swipe: swipe,
                    isActive: router.selectedTab == .weather
                )
                .opacity(router.selectedTab == .weather ? 1 : 0)
                .allowsHitTesting(router.selectedTab == .weather)
                .accessibilityHidden(router.selectedTab != .weather)

                RadarPage(
                    store: store,
                    animate: animate && router.selectedTab == .radar,
                    feedback: feedback,
                    swipe: swipe
                )
                .opacity(router.selectedTab == .radar ? 1 : 0)
                .allowsHitTesting(router.selectedTab == .radar)
                .accessibilityHidden(router.selectedTab != .radar)

                CitiesPage(
                    store: store,
                    didChoose: { select(.weather) },
                    swipe: swipe
                )
                .opacity(router.selectedTab == .cities ? 1 : 0)
                .allowsHitTesting(router.selectedTab == .cities)
                .accessibilityHidden(router.selectedTab != .cities)
            }
            .padding(.top, layoutMetrics.usesTopNavigation ? 58 : 0)

            // Layer 5: Adaptive Liquid Glass Navigation Chrome
            if layoutMetrics.usesTopNavigation {
                VStack {
                    TopSegmentedGlassNav(selection: router.selectedTab, animate: animate, feedback: feedback, onSelect: select)
                        .padding(.top, 8)
                    Spacer()
                }
            } else {
                VStack {
                    Spacer()
                    HStack {
                        FloatingNavigation(selection: router.selectedTab, animate: animate, glass: glass,
                                           clear: glassLevel == "clear", feedback: feedback, onSelect: select)
                        Spacer()
                    }
                    .padding(.leading, 16)
                    .padding(.bottom, 8)
                }
            }

            // Layer 6: Non-blocking toast banner (with optional undo action)
            if let message = store.toastMessage {
                VStack {
                    Spacer()
                    HStack(spacing: 12) {
                        Text(message)
                            .font(.footnote.weight(.medium))
                        if let actionTitle = store.toastActionTitle {
                            Button(actionTitle) {
                                store.performToastAction()
                            }
                            .font(.footnote.weight(.bold))
                            .foregroundStyle(VernierPalette.signalOrange(for: effectiveDark ? .dark : .light))
                            .buttonStyle(.plain)
                        }
                    }
                    .padding(.horizontal, 16)
                    .padding(.vertical, 10)
                    .vernierGlassChrome(in: Capsule(), interactive: store.toastActionTitle != nil)
                    .padding(.bottom, layoutMetrics.usesTopNavigation ? 24 : 76)
                }
                .allowsHitTesting(store.toastActionTitle != nil)
                .transition(.move(edge: .bottom).combined(with: .opacity))
            }
        }
        .environment(\.layoutMetrics, layoutMetrics)
        .vernierReadReservedLayout { reservedLayout = $0 }
        .preferredColorScheme(physicalSky && activeSky != nil ? (skyDark ? .dark : .light) : chosenScheme)
        .onGeometryChange(for: CGSize.self) { $0.size } action: { newSize in
            guard newSize.width > 0, newSize.height > 0 else { return }

            // 1. Live layout commits IMMEDIATELY (eliminating Stage Manager / free-window drag clipping).
            //    Asymmetric tier hysteresis inside VernierLayoutMetrics.resolve prevents column flapping.
            let firstMeasurement = !hasMeasuredViewport
            let significantLayoutDelta = firstMeasurement
                || abs(newSize.width - liveViewportSize.width) >= 1.0
                || abs(newSize.height - liveViewportSize.height) >= 1.0
            if significantLayoutDelta {
                let resolved = VernierLayoutMetrics.resolve(
                    size: newSize,
                    hSizeClass: horizontalSizeClass,
                    dynamicType: dynamicTypeSize,
                    previousTier: firstMeasurement ? nil : lastTier,
                    hasActiveDivision: reservedLayout.hasDivision,
                    avoidsCenteredNavigation: reservedLayout.hasDivision || reservedLayout.hasOcclusion
                )
                liveViewportSize = newSize
                lastTier = resolved.tier
                hasMeasuredViewport = true
            }

            // 2. Heavy GPU render surfaces (Metal sky + particle Canvas) keep independent
            //    >8pt / 150ms trailing debounce to freeze GPU ticks during animated drags.
            if firstMeasurement {
                lastSettledRenderSize = newSize
                return
            }
            guard isResizingRenderSurface || abs(newSize.width - lastSettledRenderSize.width) > 8
                    || abs(newSize.height - lastSettledRenderSize.height) > 8 else { return }
            renderSettleTask?.cancel()
            isResizingRenderSurface = true
            renderSettleTask = Task { @MainActor in
                try? await Task.sleep(nanoseconds: 150_000_000)
                guard !Task.isCancelled else { return }
                lastSettledRenderSize = newSize
                isResizingRenderSurface = false
            }
        }
        .sheet(isPresented: $settings) { VernierSettings().preferredColorScheme(chosenScheme) }
        .task(id: store.city) {
            DialTickAudio.prewarm()
            await store.reload()
            updateSkyAppearance()
            scheduleRadarWarmup()
        }
        .onChange(of: scenePhase) { _, newPhase in
            switch newPhase {
            case .background:
                renderSettleTask?.cancel()
                renderSettleTask = nil
                isResizingRenderSurface = false
                radarWarmupTask?.cancel()
                store.handleSceneDidEnterBackground()
            case .active:
                sceneActiveTask?.cancel()
                sceneActiveTask = Task {
                    await store.handleSceneDidBecomeActive(isDark: effectiveDark)
                    updateSkyAppearance()
                }
            default: break
            }
        }
        .onChange(of: router.refreshRevision) { _, _ in
            refreshTask?.cancel()
            refreshTask = Task {
                switch router.selectedTab {
                case .weather: await store.manualRefresh(includeRadar: false, isDark: effectiveDark)
                case .radar: await store.manualRefresh(includeRadar: true, isDark: effectiveDark)
                case .cities: await store.refreshCitySummaries()
                }
                updateSkyAppearance()
            }
        }
        .onDisappear {
            refreshTask?.cancel()
            sceneActiveTask?.cancel()
        }
        .onChange(of: store.forecast?.fetched, initial: true) { _, _ in updateSkyAppearance() }
        .onChange(of: store.selectedTime) { _, _ in if store.previewIndex == nil { updateSkyAppearance() } }
        .onChange(of: store.previewIndex == nil) { _, idle in if idle { updateSkyAppearance() } }
    }

    private func updateSkyAppearance() {
        ambientReading = currentReading
        ambientSky = activeSky
        guard let sky = activeSky else { return }
        let nextDark: Bool
        if sky.contentLuminance < 0.30 { nextDark = true }
        else if sky.contentLuminance > 0.46 { nextDark = false }
        else if !hasResolvedSkyDark { nextDark = sky.recommendedDark }
        else { nextDark = skyDark }
        hasResolvedSkyDark = true
        skyDark = nextDark
    }

    private func scheduleRadarWarmup() {
        radarWarmupTask?.cancel()
        radarWarmupTask = Task {
            try? await Task.sleep(for: .milliseconds(250))
            guard !Task.isCancelled else { return }
            await store.reloadRadar(force: false, isDark: effectiveDark)
        }
    }

    private func select(_ next: VernierTab) {
        guard next != router.selectedTab else { return }
        // R05-07: switching tabs cancels any in-flight dial/tape drag so the
        // preview does not leak into the next page. previewIndex is the shared
        // drag state; dial/tape local drag flags end with their gestures, and
        // clearing previewIndex here releases the frozen render state.
        store.previewIndex = nil
        withAnimation(animate ? .smooth(duration: 0.24) : nil) { router.select(next) }
        if feedback { VernierHaptics.shared.confirm() }
    }

    private func swipe(_ step: Int) {
        if let next = VernierTab(rawValue: router.selectedTab.rawValue + step) { select(next) }
    }
}

// MARK: - Top-Centered Persistent Liquid Glass Pill for iPadOS & iPhone Duo

struct TopSegmentedGlassNav: View {
    let selection: VernierTab
    let animate: Bool
    let feedback: Bool
    let onSelect: (VernierTab) -> Void

    @Namespace private var navSpace

    var body: some View {
        let pills = HStack(spacing: 4) {
            ForEach(VernierTab.allCases) { tab in
                let active = tab == selection
                Button {
                    if active && feedback { VernierHaptics.shared.confirm() }
                    onSelect(tab)
                } label: {
                    HStack(spacing: 6) {
                        VernierIcon(tab.iconKind, size: 16)
                        Text(tab.title).font(.subheadline.weight(active ? .semibold : .medium))
                    }
                    .padding(.horizontal, 16)
                    .frame(height: 36)
                    // UI/UX-05 / R05-04: visual pill stays 36pt, hit area is
                    // enlarged to the 44pt minimum with extra vertical padding.
                    .padding(.vertical, 4)
                    .background {
                        if active {
                            Capsule()
                                .fill(Color.primary.opacity(0.14))
                                .matchedGeometryEffect(id: "topNavPill", in: navSpace)
                        }
                    }
                    .contentShape(Rectangle())
                }
                .buttonStyle(PressScale(animate: animate))
                .hoverEffect(.lift)
                .accessibilityAddTraits(active ? .isSelected : [])
            }
        }
        .padding(4)
        .vernierGlassChrome(in: Capsule(), interactive: true)

        if #available(iOS 26.0, *) {
            GlassEffectContainer(spacing: 10) { pills }
        } else {
            pills
        }
    }
}

// MARK: - Compact Bottom-Left Expandable Liquid Glass Capsule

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

    var body: some View {
        Group {
            if #available(iOS 26.0, *) {
                GlassEffectContainer(spacing: 10) {
                    controls.vernierGlassChrome(in: Capsule(), interactive: true)
                }
            } else {
                controls.vernierGlassChrome(in: Capsule(), interactive: true)
            }
        }
        .accessibilityElement(children: .contain)
        .accessibilityLabel("页面导航")
        // R05-06: an external tab switch (swipe, keyboard shortcut, deep link)
        // must collapse the expanded capsule like Android's bar does.
        .onChange(of: selection) { _, _ in setExpanded(false) }
        .onDisappear { collapseTask?.cancel() }
    }

    private var controls: some View {
        HStack(spacing: 6) {
            if expanded {
                ForEach(VernierTab.allCases) { tab in
                    Button {
                        if tab == selection, feedback { VernierHaptics.shared.confirm() }
                        onSelect(tab)
                        scheduleCollapse()
                    } label: {
                        VernierIcon(tab.iconKind, size: 20)
                            .frame(width: 46, height: 46)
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
                    VernierIcon(selection.iconKind, size: 20)
                        .frame(width: 46, height: 46)
                        .contentShape(Circle())
                }
                .buttonStyle(PressScale(animate: animate))
                .accessibilityLabel("展开导航，当前\(selection.title)")
            }
        }
        .padding(4)
        .foregroundStyle(.primary)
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

struct SectionHeader: View {
    let title: String
    let subtitle: String
    let swipe: (Int) -> Void

    var body: some View {
        VStack(alignment: .leading, spacing: 4) {
            Text(title)
                .font(.largeTitle.weight(.bold))
                .foregroundStyle(.primary)
                .accessibilityAddTraits(.isHeader)
            Text(subtitle)
                .font(.subheadline.weight(.medium))
                .foregroundStyle(.primary.opacity(0.78))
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
    @AppStorage("vernier.thunderFlash") private var thunderFlash = true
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
                    Toggle("雷暴云内闪光", isOn: $thunderFlash).disabled(!motion || !sky || !ambientMotion)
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
