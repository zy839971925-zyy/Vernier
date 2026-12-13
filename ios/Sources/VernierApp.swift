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

enum VernierIntentNotifications {
    static let openTab = Notification.Name("VernierOpenTabFromIntent")
    static let pendingTabKey = "vernier.intent.pendingTab"
}

@MainActor
@Observable
final class AppCommandRouter {
    var selectedTab: VernierTab = .weather
    var refreshRevision: Int = 0
    var settingsRevision: Int = 0
    var radarPlaybackRevision: Int = 0

    func select(_ tab: VernierTab) { selectedTab = tab }
    func requestRefresh() { refreshRevision &+= 1 }
    func requestSettings() { settingsRevision &+= 1 }
    func toggleRadarPlayback() { radarPlaybackRevision &+= 1 }
}

private struct VernierCommandRouterKey: FocusedValueKey {
    typealias Value = AppCommandRouter
}

private struct VernierWeatherStoreKey: FocusedValueKey {
    typealias Value = WeatherStore
}

extension FocusedValues {
    var vernierCommandRouter: AppCommandRouter? {
        get { self[VernierCommandRouterKey.self] }
        set { self[VernierCommandRouterKey.self] = newValue }
    }

    var vernierWeatherStore: WeatherStore? {
        get { self[VernierWeatherStoreKey.self] }
        set { self[VernierWeatherStoreKey.self] = newValue }
    }
}

@main
struct VernierApp: App {
    var body: some Scene {
        WindowGroup {
            VernierSceneHost()
        }
        .commands {
            VernierCommands()
        }
    }
}

struct VernierSceneHost: View {
    @State private var store = WeatherStore()
    @State private var router = AppCommandRouter()

    var body: some View {
        VernierRoot(store: store, router: router)
            .focusedSceneValue(\.vernierCommandRouter, router)
            .focusedSceneValue(\.vernierWeatherStore, store)
    }
}

private struct VernierCommands: Commands {
    @FocusedValue(\.vernierCommandRouter) private var router
    @FocusedValue(\.vernierWeatherStore) private var store

    var body: some Commands {
        CommandGroup(replacing: .appSettings) {
            Button("设置…") {
                router?.requestSettings()
            }
            .keyboardShortcut(",", modifiers: .command)
            .disabled(router == nil)
        }

        CommandMenu("导航") {
            ForEach(VernierTab.allCases) { tab in
                Button(tab.title) {
                    router?.select(tab)
                }
                .keyboardShortcut(tab.shortcutKey, modifiers: .command)
                .disabled(router == nil)
            }
            Divider()
            Button("刷新当前页面") {
                router?.requestRefresh()
            }
            .keyboardShortcut("r", modifiers: .command)
            .disabled(router == nil)
        }

        CommandMenu("时间与雷达") {
            Button("上一小时") {
                if let store { stepHour(-1, on: store) }
            }
            .keyboardShortcut("[", modifiers: .command)
            .disabled(store?.forecast == nil)

            Button("下一小时") {
                if let store { stepHour(1, on: store) }
            }
            .keyboardShortcut("]", modifiers: .command)
            .disabled(store?.forecast == nil)

            Button("回到此刻") {
                store?.previewIndex = nil
                store?.selectedTime = nil
            }
            .keyboardShortcut("0", modifiers: .command)
            .disabled(store == nil)

            Divider()

            Button("播放 / 暂停雷达") {
                router?.toggleRadarPlayback()
            }
            .keyboardShortcut(.space, modifiers: [])
            .disabled(router?.selectedTab != .radar)
        }
    }

    @MainActor
    private func stepHour(_ delta: Int, on store: WeatherStore) {
        guard let forecast = store.forecast, !forecast.hours.isEmpty else { return }
        let hours = forecast.hours
        let nowIdx = hours.lastIndex(where: { $0.time <= forecast.current.time }) ?? 0
        let currentIdx: Int
        if let selected = store.selectedTime,
           let matched = hours.firstIndex(where: { $0.time == selected }) {
            currentIdx = matched
        } else {
            currentIdx = nowIdx
        }
        let nextIdx = min(hours.count - 1, max(0, currentIdx + delta))
        store.previewIndex = nil
        store.selectedTime = (nextIdx == nowIdx) ? nil : hours[nextIdx].time
    }
}

struct VernierRoot: View {
    @Bindable var store: WeatherStore
    @Bindable var router: AppCommandRouter

    @State private var settings = false
    @State private var skyDark = true
    @State private var hasResolvedSkyDark = false
    @State private var atmosphereClock = AtmosphereClockController()
    @State private var ambientReading: Reading?
    @State private var ambientSky: OpticalSky?

    // Reference box preserving previous tier for asymmetric hysteresis without @State feedback.
    @State private var tierAnchor = LayoutTierAnchor()
    @State private var reservedLayout = VernierReservedLayout()

    @State private var refreshTask: Task<Void, Never>? = nil
    @State private var sceneActiveTask: Task<Void, Never>? = nil
    @State private var radarWarmupTask: Task<Void, Never>? = nil

    @AppStorage("vernier.motion") private var motion = true
    @AppStorage("vernier.feedback") private var feedback = true
    @AppStorage("vernier.glass") private var glass = true
    @AppStorage("vernier.glassLevel") private var glassLevel = "soft"
    @AppStorage("vernier.ambientMotion") private var ambientMotion = true
    @AppStorage("vernier.thunderFlash") private var thunderFlash = true
    @AppStorage("vernier.sky") private var physicalSky = true
    @AppStorage("vernier.theme") private var theme = "system"

    @Environment(\.accessibilityReduceMotion) private var reduceMotion
    @Environment(\.accessibilityDimFlashingLights) private var dimFlashes
    @Environment(\.horizontalSizeClass) private var horizontalSizeClass
    @Environment(\.dynamicTypeSize) private var dynamicTypeSize
    @Environment(\.scenePhase) private var scenePhase
    @Environment(\.colorScheme) private var systemScheme

    private var animate: Bool { motion && !reduceMotion }
    private var chosenScheme: ColorScheme? { theme == "light" ? .light : theme == "dark" ? .dark : nil }

    private func resolveLayoutMetrics(for size: CGSize, safeAreaInsets: EdgeInsets) -> VernierLayoutMetrics {
        let resolved = VernierLayoutMetrics.resolve(
            size: size,
            safeAreaInsets: safeAreaInsets,
            hSizeClass: horizontalSizeClass,
            dynamicType: dynamicTypeSize,
            previousTier: tierAnchor.lastTier,
            previousSplit: tierAnchor.lastSplit,
            hasActiveDivision: reservedLayout.hasDivision,
            avoidsCenteredNavigation: reservedLayout.hasDivision || reservedLayout.hasOcclusion
        )
        tierAnchor.lastTier = resolved.tier
        tierAnchor.lastSplit = resolved.usesSplitColumns
        return resolved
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

    // Identical observation timestamps are common across cities/providers. A direct
    // lookup avoids retaining the previous city's particles under a newly computed sky.
    private var renderReading: Reading? {
        if let preview = store.previewIndex,
           let hours = store.forecast?.hours, !hours.isEmpty, preview.isFinite {
            return hours[Int(min(Double(hours.count - 1), max(0, preview)).rounded())]
        }
        return currentReading ?? ambientReading
    }

    private var activeRenderState: WeatherRenderState? {
        guard let reading = renderReading, let sky = activeSky else { return nil }
        return WeatherRenderState.resolve(
            city: store.city,
            reading: reading,
            sky: sky,
            allowThunderFlash: thunderFlash && !reduceMotion && !dimFlashes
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

    var body: some View {
        GeometryReader { proxy in
            let metrics = resolveLayoutMetrics(for: proxy.size, safeAreaInsets: proxy.safeAreaInsets)
            let isNarrowViewport = metrics.usableWidth < 360

            foregroundLayer(metrics: metrics)
                .padding(.top, proxy.safeAreaInsets.top)
                .padding(.bottom, proxy.safeAreaInsets.bottom)
                .padding(.leading, proxy.safeAreaInsets.leading)
                .padding(.trailing, proxy.safeAreaInsets.trailing)
                .frame(width: proxy.size.width, height: proxy.size.height, alignment: .top)
                .environment(\.layoutMetrics, metrics)
                .background {
                    backgroundSurface(isNarrowViewport: isNarrowViewport)
                        .ignoresSafeArea(.all)
                }
        }
        .ignoresSafeArea(.container, edges: .all)
        .vernierReadReservedLayout { reservedLayout = $0 }
        .preferredColorScheme(physicalSky && activeSky != nil ? (skyDark ? .dark : .light) : chosenScheme)
        .sheet(isPresented: $settings) {
            VernierSettings(store: store)
                .preferredColorScheme(chosenScheme)
        }
        .task(id: store.city) {
            DialTickAudio.prewarm()
            await store.reload()
            updateSkyAppearance()
            scheduleRadarWarmup()
        }
        .onAppear {
            consumePendingIntentTab()
        }
        .onReceive(NotificationCenter.default.publisher(for: VernierIntentNotifications.openTab)) { _ in
            consumePendingIntentTab()
        }
        .onChange(of: scenePhase) { _, newPhase in
            switch newPhase {
            case .background:
                radarWarmupTask?.cancel()
                store.handleSceneDidEnterBackground()
            case .active:
                consumePendingIntentTab()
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
                case .cities: await store.refreshCitySummaries(userInitiated: true)
                }
                updateSkyAppearance()
            }
        }
        .onChange(of: router.settingsRevision) { _, _ in
            settings = true
        }
        .onDisappear {
            refreshTask?.cancel()
            sceneActiveTask?.cancel()
            radarWarmupTask?.cancel()
        }
        .onChange(of: store.forecast?.fetched, initial: true) { _, _ in updateSkyAppearance() }
        .onChange(of: store.selectedTime) { _, _ in if store.previewIndex == nil { updateSkyAppearance() } }
        .onChange(of: store.previewIndex == nil) { _, idle in if idle { updateSkyAppearance() } }
    }

    // MARK: - Decoupled Full-Screen Background Surface

    @ViewBuilder
    private func backgroundSurface(isNarrowViewport: Bool) -> some View {
        ZStack {
            // Layer 1: Full-screen Metal physical sky backdrop (drawable size driven by UIView.layoutSubviews)
            if physicalSky, let sky = activeSky {
                VernierSkyBackdrop(
                    sky: sky,
                    renderState: activeRenderState,
                    animate: animate && ambientMotion,
                    paused: router.selectedTab != .weather || store.previewIndex != nil || isNarrowViewport,
                    highlightPeak: 1.0,
                    clockController: atmosphereClock
                )
            } else {
                LinearGradient(
                    colors: [Color(uiColor: .systemBackground), Color(uiColor: .secondarySystemBackground)],
                    startPoint: .top,
                    endPoint: .bottom
                )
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
                    paused: store.previewIndex != nil || isNarrowViewport,
                    clockController: atmosphereClock
                )
            }

            // Layer 3: Sky-only contrast scrims for bright daylight
            TopSkyScrim(active: topScrimActive, strength: skyContrastIntensity)
            SkyContentContrastScrim(intensity: skyContrastIntensity)
        }
    }

    // MARK: - Parent-Constrained Foreground Layer

    @ViewBuilder
    private func foregroundLayer(metrics: VernierLayoutMetrics) -> some View {
        ZStack {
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
                    swipe: swipe,
                    isActive: router.selectedTab == .radar,
                    playbackToggleRevision: router.radarPlaybackRevision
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
            .padding(.top, metrics.usesTopNavigation ? 58 : 0)

            // Layer 5: Adaptive Liquid Glass Navigation Chrome
            if metrics.usesTopNavigation {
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
                    .padding(.bottom, metrics.usesTopNavigation ? 24 : 76)
                }
                .allowsHitTesting(store.toastActionTitle != nil)
                .transition(.move(edge: .bottom).combined(with: .opacity))
            }
        }
    }

    private func consumePendingIntentTab() {
        guard let raw = UserDefaults.standard.string(forKey: VernierIntentNotifications.pendingTabKey) else {
            return
        }
        UserDefaults.standard.removeObject(forKey: VernierIntentNotifications.pendingTabKey)
        switch raw {
        case "weather": select(.weather)
        case "radar": select(.radar)
        case "cities": select(.cities)
        default: break
        }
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
        // preview does not leak into the next page.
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
                            activePill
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
            GlassEffectContainer(spacing: 10) {
                pills
                    .glassEffectID("topNavContainer", in: navSpace)
            }
        } else {
            pills
        }
    }

    @ViewBuilder
    private var activePill: some View {
        Capsule()
            .fill(Color.primary.opacity(0.14))
            .matchedGeometryEffect(id: "topNavPill", in: navSpace)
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
    @State private var pendingTab: VernierTab?
    @Namespace private var selectionSpace

    var body: some View {
        Group {
            if #available(iOS 26.0, *) {
                GlassEffectContainer(spacing: 10) {
                    controls
                        .vernierGlassChrome(in: Capsule(), interactive: true)
                        .glassEffectID("floatingNavShell", in: selectionSpace)
                }
            } else {
                controls.vernierGlassChrome(in: Capsule(), interactive: true, castsShadow: false)
            }
        }
        .accessibilityElement(children: .contain)
        .accessibilityLabel("页面导航")
        // R05-06: an external tab switch (swipe, keyboard shortcut, deep link)
        // must collapse the expanded capsule like Android's bar does.
        .onChange(of: selection) { _, selected in
            if selected != pendingTab { setExpanded(false) }
            pendingTab = nil
        }
        .onChange(of: animate) { _, enabled in
            if !enabled && collapseTask != nil { setExpanded(false) }
        }
        .onDisappear { collapseTask?.cancel(); collapseTask = nil; pendingTab = nil }
    }

    private var controls: some View {
        HStack(spacing: 6) {
            if expanded {
                ForEach(VernierTab.allCases) { tab in
                    let isSelected = tab == selection
                    Button {
                        if isSelected, feedback { VernierHaptics.shared.confirm() }
                        pendingTab = isSelected ? nil : tab
                        onSelect(tab)
                        scheduleCollapse()
                    } label: {
                        VernierIcon(tab.iconKind, size: 20)
                            .matchedGeometryEffect(id: tab.rawValue, in: selectionSpace, properties: .position)
                            .frame(width: 46, height: 46)
                            .background {
                                if isSelected {
                                    floatingActiveIndicator
                                }
                            }
                            .contentShape(Circle())
                    }
                    .buttonStyle(PressScale(animate: animate))
                    .accessibilityLabel(tab.title)
                    .accessibilityAddTraits(isSelected ? .isSelected : [])
                }
            } else {
                Button {
                    if feedback { VernierHaptics.shared.confirm() }
                    setExpanded(true)
                } label: {
                    VernierIcon(selection.iconKind, size: 20)
                        .matchedGeometryEffect(id: selection.rawValue, in: selectionSpace, properties: .position)
                        .frame(width: 46, height: 46)
                        .contentShape(Circle())
                }
                .buttonStyle(PressScale(animate: animate))
                .accessibilityLabel("展开导航，当前\(selection.title)")
            }
        }
        .padding(4)
        .foregroundStyle(.primary)
        .animation(animate && expanded ? .smooth(duration: 0.16) : nil, value: selection)
    }

    @ViewBuilder
    private var floatingActiveIndicator: some View {
        Circle()
            .fill(Color.primary.opacity(0.15))
            .matchedGeometryEffect(id: "selected", in: selectionSpace)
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
        pendingTab = nil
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
