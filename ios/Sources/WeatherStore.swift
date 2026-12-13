import CoreGraphics
import CoreLocation
import Foundation
import Observation
import UIKit
#if canImport(WidgetKit)
import WidgetKit
#endif

@MainActor
@Observable
final class VernierSharedSettings {
    static let shared = VernierSharedSettings()

    var dataSourceMode: WeatherDataSourceMode {
        didSet {
            guard dataSourceMode != oldValue else { return }
            defaults.set(dataSourceMode.rawValue, forKey: Keys.dataSourceMode)
            settingsRevision &+= 1
        }
    }

    var qweatherAuthMode: QWeatherAuthMode {
        didSet {
            guard qweatherAuthMode != oldValue else { return }
            defaults.set(qweatherAuthMode.rawValue, forKey: Keys.qweatherAuthMode)
            settingsRevision &+= 1
        }
    }

    var qweatherHost: String {
        didSet {
            guard qweatherHost != oldValue else { return }
            defaults.set(qweatherHost, forKey: Keys.qweatherHost)
            settingsRevision &+= 1
        }
    }

    var qweatherLanguage: String {
        didSet {
            guard qweatherLanguage != oldValue else { return }
            defaults.set(qweatherLanguage, forKey: Keys.qweatherLanguage)
            settingsRevision &+= 1
        }
    }

    var refreshPolicy: WeatherRefreshPolicy {
        didSet {
            guard refreshPolicy != oldValue else { return }
            defaults.set(refreshPolicy.rawValue, forKey: Keys.refreshPolicy)
            settingsRevision &+= 1
        }
    }

    private(set) var hasApiKey: Bool
    private(set) var hasJwtCredentials: Bool
    private(set) var settingsRevision: Int = 0

    @ObservationIgnored private let defaults: UserDefaults
    @ObservationIgnored private let keychain: VernierKeychainStore

    private enum Keys {
        static let dataSourceMode = "vernier.provider.mode"
        static let qweatherAuthMode = "vernier.qweather.authMode"
        static let qweatherHost = "vernier.qweather.host"
        static let qweatherLanguage = "vernier.qweather.language"
        static let refreshPolicy = "vernier.provider.refreshPolicy"
    }

    init(
        defaults: UserDefaults = .standard,
        keychain: VernierKeychainStore = VernierKeychainStore()
    ) {
        self.defaults = defaults
        self.keychain = keychain
        self.dataSourceMode = defaults.string(forKey: Keys.dataSourceMode)
            .flatMap(WeatherDataSourceMode.init(rawValue:)) ?? .openMeteoOnly
        self.qweatherAuthMode = defaults.string(forKey: Keys.qweatherAuthMode)
            .flatMap(QWeatherAuthMode.init(rawValue:)) ?? .apiKey
        self.qweatherHost = defaults.string(forKey: Keys.qweatherHost) ?? ""
        self.qweatherLanguage = defaults.string(forKey: Keys.qweatherLanguage) ?? "zh"
        self.refreshPolicy = defaults.string(forKey: Keys.refreshPolicy)
            .flatMap(WeatherRefreshPolicy.init(rawValue:)) ?? .minutes15
        self.hasApiKey = keychain.hasApiKey()
        self.hasJwtCredentials = keychain.hasJwtCredentials()
    }

    var isQWeatherConfigured: Bool {
        guard case .success = QWeatherHostValidator.validateAndNormalize(qweatherHost) else {
            return false
        }
        switch qweatherAuthMode {
        case .apiKey:
            return hasApiKey
        case .jwtEd25519:
            return hasJwtCredentials
        }
    }

    func refreshKeychainStatus() {
        hasApiKey = keychain.hasApiKey()
        hasJwtCredentials = keychain.hasJwtCredentials()
    }

    @discardableResult
    func saveQWeatherHost(_ raw: String) -> Result<String, QWeatherHostValidationError> {
        let result = QWeatherHostValidator.validateAndNormalize(raw)
        if case .success(let normalized) = result {
            qweatherHost = normalized
        }
        return result
    }

    func saveQWeatherApiKey(_ rawKey: String) throws {
        let trimmed = rawKey.trimmingCharacters(in: .whitespacesAndNewlines)
        if trimmed.isEmpty {
            keychain.delete(.apiKey)
        } else {
            try keychain.save(trimmed, for: .apiKey)
        }
        hasApiKey = keychain.hasApiKey()
        settingsRevision &+= 1
    }

    func saveQWeatherJwtCredentials(
        keyId: String,
        projectId: String,
        privateKeyPem: String
    ) throws {
        // Validate PEM / key format and OID before persisting to Keychain.
        let signer = try QWeatherJWTSigner(
            keyId: keyId,
            projectId: projectId,
            privateKeyPem: privateKeyPem
        )
        try keychain.save(signer.keyId, for: .jwtKeyId)
        try keychain.save(signer.projectId, for: .jwtProjectId)
        try keychain.save(privateKeyPem.trimmingCharacters(in: .whitespacesAndNewlines), for: .jwtPrivateKeyPem)
        hasJwtCredentials = keychain.hasJwtCredentials()
        settingsRevision &+= 1
    }

    func clearQWeatherCredentials() {
        keychain.clearAll()
        hasApiKey = false
        hasJwtCredentials = false
        qweatherHost = ""
        dataSourceMode = .openMeteoOnly
        settingsRevision &+= 1
    }

    func makeQWeatherProvider() -> QWeatherProvider {
        let config = QWeatherConfiguration(
            apiHost: qweatherHost,
            language: qweatherLanguage,
            useLocalTime: false
        )
        let authProvider: (any QWeatherAuthProvider)?
        switch qweatherAuthMode {
        case .apiKey:
            authProvider = keychain.hasApiKey()
                ? QWeatherAPIKeyAuthProvider(keychain: keychain)
                : nil
        case .jwtEd25519:
            authProvider = keychain.hasJwtCredentials()
                ? QWeatherJWTAuthProvider(keychain: keychain)
                : nil
        }
        return QWeatherProvider(
            configuration: config.isValid ? config : nil,
            authProvider: authProvider
        )
    }

    func makeProvider() -> CompositeWeatherProvider {
        CompositeWeatherProvider(
            mode: dataSourceMode,
            openMeteo: OpenMeteoWeatherProvider(),
            qweather: makeQWeatherProvider(),
            coordinator: .shared
        )
    }
}

struct VernierWidgetSnapshot: Codable, Equatable, Sendable {
    let cityId: String
    let cityName: String
    let timezone: String
    let updatedAt: Date
    let temperatureC: Double?
    let feelsLikeC: Double?
    let highC: Double?
    let lowC: Double?
    let weatherCode: Int?
    let isDay: Bool
    let conditionLabel: String
    let aqi: Int?
    let aqiCategory: String?
    let providerName: String
    let minutelySummary: String?
    let alertHeadline: String?
}

@MainActor
@Observable
final class WeatherStore {
    private(set) var saved: [City]
    private(set) var city: City
    private(set) var forecast: Forecast?
    private(set) var refreshing = false
    private(set) var issue: String?
    private(set) var lastUpdatedAt: Date?
    private(set) var toastMessage: String?
    private(set) var toastActionTitle: String?
    private(set) var provenance: WeatherDataProvenance?
    private(set) var activeAlerts: [WeatherAlertItem] = []
    private(set) var fallbackNotice: String?

    var selectedTime: Date?
    var previewIndex: Double?
    private(set) var skyFrames: [OpticalSky] = []
    private(set) var currentSky: OpticalSky?

    // Unified Radar State (SWR cached + preloaded)
    private(set) var radarTimeline: RadarTimeline?
    var radarFrameIndex: Int = 0
    private(set) var radarBasemap: CGImage?
    private(set) var isRadarLoading = false
    private(set) var radarLastUpdatedAt: Date?

    // Cities Page Summaries & Preview Separation
    private(set) var citySummaries: [String: CityWeatherSummary] = [:]
    /// Cities whose last quick-summary refresh failed. Last-known summaries are
    /// kept and explicitly marked stale instead of being silently replaced.
    private(set) var staleCityIDs: Set<String> = []
    private(set) var citySummaryIssues: [String: String] = [:]
    /// Cities whose forecast cache write failed. Fresh data is still shown;
    /// this only prevents a failed disk write from looking like a saved cache.
    private(set) var cacheSaveFailedCityIDs: Set<String> = []
    var previewCity: City?

    let api = WeatherAPI()
    let location = LocationLookup()
    private(set) var activeProvider: any WeatherProvider
    let settings: VernierSharedSettings

    var dataSourceMode: WeatherDataSourceMode {
        if usesSharedSettings {
            return settings.dataSourceMode
        }
        return activeProvider.id == .qweather ? .qweatherPrimary : .openMeteoOnly
    }

    var refreshPolicy: WeatherRefreshPolicy {
        settings.refreshPolicy
    }

    var minutelySummary: String? {
        forecast?.minutelySummary
    }

    var minutelyPrecipitation: [MinutelyPrecipitationPoint] {
        forecast?.minutely ?? []
    }

    var lifestyleIndices: [LifestyleIndexItem] {
        forecast?.lifestyleIndices ?? []
    }

    @ObservationIgnored private let usesSharedSettings: Bool
    @ObservationIgnored private var observedSettingsRevision: Int
    @ObservationIgnored private let coordinator = WeatherRequestCoordinator.shared
    @ObservationIgnored private let radarPipeline = RadarPipeline()
    @ObservationIgnored private var pendingToastAction: (() -> Void)?
    @ObservationIgnored private var loadID = UUID()
    @ObservationIgnored private var radarEpoch = 0
    @ObservationIgnored private var radarCache: [String: (fetchedAt: Date, timeline: RadarTimeline)] = [:]
    @ObservationIgnored private var lastBackgroundedAt: Date?
    @ObservationIgnored private var toastTask: Task<Void, Never>?
    @ObservationIgnored private var manualRefreshTask: Task<Void, Error>?
    @ObservationIgnored private var manualRefreshToken: UUID?
    @ObservationIgnored private let defaults = UserDefaults.standard
    @ObservationIgnored private let cache = ForecastCache.shared

    init(
        provider: (any WeatherProvider)? = nil,
        settings: VernierSharedSettings = .shared
    ) {
        self.settings = settings
        self.observedSettingsRevision = settings.settingsRevision
        if let provider {
            self.activeProvider = provider
            self.usesSharedSettings = false
        } else {
            self.activeProvider = settings.makeProvider()
            self.usesSharedSettings = true
        }
        let stored = UserDefaults.standard
        let decoded = stored.data(forKey: "vernier.cities").flatMap { try? JSONDecoder().decode([City].self, from: $0) }
        let cities = decoded.flatMap { $0.isEmpty ? nil : $0 } ?? [.shanghai]
        saved = cities
        city = cities.first { $0.id == stored.string(forKey: "vernier.activeCity") } ?? cities[0]
    }

    func isSaved(_ place: City) -> Bool {
        saved.contains { $0.id == place.id }
    }

    func toggleSave(_ place: City) {
        if let idx = saved.firstIndex(where: { $0.id == place.id }) {
            guard saved.count > 1 else { return }
            saved.remove(at: idx)
            if city.id == place.id, let next = saved.first { choose(next) }
            else { persist() }
        } else {
            saved.append(place)
            persist()
            showToast("已关注 \(place.name)")
        }
    }

    func preview(_ place: City) {
        previewCity = place
        switchActiveCity(to: place)
    }

    func choose(_ place: City) {
        if let index = saved.firstIndex(where: { $0.id == place.id }) { saved[index] = place }
        else { saved.append(place) }
        previewCity = nil
        switchActiveCity(to: place)
        persist()
    }

    private func switchActiveCity(to place: City) {
        if place != city {
            selectedTime = nil
            previewIndex = nil
            skyFrames = []
            currentSky = nil
            forecast = nil
            provenance = nil
            activeAlerts = []
            fallbackNotice = nil
            lastUpdatedAt = nil
            issue = nil
            radarTimeline = nil
            radarLastUpdatedAt = nil
            isRadarLoading = false
            radarFrameIndex = 0
            radarBasemap = nil
            radarEpoch &+= 1
            city = place
        }
    }

    func remove(_ place: City) {
        guard saved.count > 1, let removedIdx = saved.firstIndex(where: { $0.id == place.id }) else { return }
        let wasActive = city.id == place.id
        saved.remove(at: removedIdx)
        if wasActive, let next = saved.first { choose(next) } else { persist() }
        showToast("已移除 \(place.name)", actionTitle: "撤销") { [weak self] in
            guard let self else { return }
            if !self.saved.contains(where: { $0.id == place.id }) {
                let insertIdx = min(removedIdx, self.saved.count)
                self.saved.insert(place, at: insertIdx)
                self.persist()
                if wasActive { self.choose(place) }
            }
        }
    }

    func performToastAction() {
        let action = pendingToastAction
        toastTask?.cancel()
        toastMessage = nil
        toastActionTitle = nil
        pendingToastAction = nil
        action?()
    }

    // MARK: - Provider Reconfiguration & Diagnostics

    func testQWeatherConnection() async -> ProviderConnectionTestResult {
        let qw = settings.makeQWeatherProvider()
        let result = await qw.testConnection(for: city)
        if result.ok {
            await coordinator.resetCircuitBreaker(for: .qweather)
        }
        return result
    }

    func reconfigureProvider() async {
        manualRefreshTask?.cancel()
        loadID = UUID()
        if usesSharedSettings {
            activeProvider = settings.makeProvider()
            observedSettingsRevision = settings.settingsRevision
        }
        await coordinator.resetCircuitBreaker(for: .qweather)

        selectedTime = nil
        previewIndex = nil
        skyFrames = []
        currentSky = nil
        forecast = nil
        provenance = nil
        activeAlerts = []
        fallbackNotice = nil
        lastUpdatedAt = nil
        issue = nil
        citySummaries.removeAll()
        staleCityIDs.removeAll()
        citySummaryIssues.removeAll()

        await reload(userInitiated: true)
    }

    func searchCities(_ query: String) async throws -> [City] {
        syncSharedProviderIfNeeded()
        do {
            return try await activeProvider.searchCities(query)
        } catch WeatherProviderError.unsupportedCapability {
            return try await api.search(query)
        }
    }

    private func syncSharedProviderIfNeeded() {
        guard usesSharedSettings, settings.settingsRevision != observedSettingsRevision else {
            return
        }
        observedSettingsRevision = settings.settingsRevision
        activeProvider = settings.makeProvider()
        forecast = nil
        provenance = nil
        activeAlerts = []
        fallbackNotice = nil
        lastUpdatedAt = nil
        citySummaries.removeAll()
        staleCityIDs.removeAll()
        citySummaryIssues.removeAll()
    }

    // MARK: - ScenePhase Lifecycle Auto-Refresh

    func handleSceneDidEnterBackground() {
        lastBackgroundedAt = Date()
    }

    func handleSceneDidBecomeActive(isDark: Bool) async {
        syncSharedProviderIfNeeded()
        let now = Date()

        // If backgrounded >= 30 min, reset timeline back to "此刻"
        if let bg = lastBackgroundedAt, now.timeIntervalSince(bg) >= 1800 {
            selectedTime = nil
            previewIndex = nil
        }

        // Debounce quick app switches (< 60s)
        if let last = lastUpdatedAt, now.timeIntervalSince(last) < 60 {
            return
        }

        let crossedDayBoundary: Bool = {
            guard let currentForecast = forecast else { return false }
            var cal = Calendar(identifier: .gregorian)
            cal.timeZone = currentForecast.zone
            return !cal.isDate(currentForecast.fetched, inSameDayAs: now)
        }()

        let needsRefresh: Bool
        if let currentForecast = forecast {
            needsRefresh = !WeatherRequestCoordinator.isCacheValid(
                currentForecast,
                policy: refreshPolicy,
                now: now
            )
        } else {
            needsRefresh = true
        }

        if needsRefresh {
            if crossedDayBoundary {
                selectedTime = nil
                previewIndex = nil
            }
            if city.id == "location" {
                // Non-blocking background GPS check
                location.locate { [weak self] updated in
                    guard let self else { return }
                    let dist = CLLocation(latitude: self.city.latitude, longitude: self.city.longitude)
                        .distance(from: CLLocation(latitude: updated.latitude, longitude: updated.longitude))
                    if dist > 1000 {
                        self.choose(updated)
                    }
                }
            }
            await reload()
            await reloadRadar(force: false, isDark: isDark)
        }
    }

    // MARK: - Manual Refresh (Protected Against SwiftUI .refreshable Cancellation)

    /// Throwing manual-refresh core. A new refresh cancels the previous one,
    /// and cancellation propagates as `CancellationError` instead of being
    /// mistaken for a completed refresh.
    func manualRefreshThrowing(includeRadar: Bool = false, isDark: Bool = false) async throws {
        manualRefreshTask?.cancel()
        let token = UUID()
        manualRefreshToken = token
        let task = Task { @MainActor in
            try Task.checkCancellation()
            await self.reload(userInitiated: true)
            try Task.checkCancellation()
            if includeRadar {
                await self.reloadRadar(force: true, isDark: isDark)
            } else {
                // Mark radar stale for next visit
                self.radarCache.removeValue(forKey: self.cacheKey(self.city))
            }
        }
        manualRefreshTask = task
        defer {
            if manualRefreshToken == token {
                manualRefreshTask = nil
                manualRefreshToken = nil
            }
        }
        try await task.value
    }

    /// UI entry point. Keeps the historical non-throwing signature used by
    /// SwiftUI `.refreshable` and button tasks; cancellation remains internal
    /// and is not shown as a user-visible refresh error.
    func manualRefresh(includeRadar: Bool = false, isDark: Bool = false) async {
        do { try await manualRefreshThrowing(includeRadar: includeRadar, isDark: isDark) }
        catch let error as CancellationError { _ = error; return }
        catch { return }
    }

    func reload(userInitiated: Bool = false) async {
        syncSharedProviderIfNeeded()
        let place = city
        let token = UUID()
        loadID = token
        refreshing = true
        issue = nil
        defer { if loadID == token { refreshing = false } }

        if forecast == nil {
            let key = cacheKey(place)
            var cached = await cache.load(key)
            // Legacy entries predate mode/provider namespaces and contain Open-Meteo only.
            if cached == nil && activeProvider.id == .openMeteo && dataSourceMode == .openMeteoOnly {
                cached = await cache.load(providerOnlyCacheKey(place))
                if cached == nil { cached = await cache.load(legacyCacheKey(place)) }
                if let migrated = cached {
                    let saved = await cache.save(migrated, for: key)
                    if saved { cacheSaveFailedCityIDs.remove(place.id) }
                    else { cacheSaveFailedCityIDs.insert(place.id) }
                }
            }
            if let cached, !Task.isCancelled, loadID == token, city == place {
                provenance = cached.cachedProvenance
                if provenance == nil && activeProvider.id == .openMeteo && dataSourceMode == .openMeteoOnly {
                    provenance = .openMeteo(fetchedAt: cached.fetched)
                }
                fallbackNotice = provenance?.fieldProvenance?.fallbackReason
                // A stale alert must never become active merely because a forecast was cached.
                activeAlerts = []
                apply(cached, for: place)
            }
        }
        guard !Task.isCancelled, loadID == token, city == place else { return }

        do {
            let revision = "\(dataSourceMode.rawValue)|\(usesSharedSettings ? settings.settingsRevision : 0)"
            let bundle = try await coordinator.fetchForecast(
                using: activeProvider,
                for: place,
                revision: revision
            )
            let fresh = bundle.forecast
            guard !Task.isCancelled, loadID == token, city == place else { return }
            provenance = bundle.provenance
            activeAlerts = bundle.alerts
            fallbackNotice = bundle.provenance.fieldProvenance?.fallbackReason
            apply(fresh, for: place)
            lastUpdatedAt = fresh.fetched
            var snapshot = fresh
            snapshot.cachedProvenance = bundle.provenance
            let saved = await cache.save(snapshot, for: cacheKey(place))
            if saved {
                cacheSaveFailedCityIDs.remove(place.id)
            } else {
                cacheSaveFailedCityIDs.insert(place.id)
                if userInitiated { showToast("缓存写入失败，已保留当前实况") }
            }
            updateSummaryCache(from: fresh, for: place)
            await writeWidgetSnapshot(from: bundle, for: place)
            if userInitiated {
                VernierHaptics.shared.confirm()
            }
        } catch let error as CancellationError {
            _ = error
            return
        } catch {
            guard !Task.isCancelled, loadID == token, city == place else { return }
            if forecast == nil {
                issue = "暂时无法获取天气"
            } else {
                issue = "更新失败 · 正在显示缓存"
                if userInitiated { showToast("更新失败，已保留当前实况") }
            }
        }
    }

    // MARK: - Unified Radar Loading & Basemap Sync

    func reloadRadar(force: Bool = false, isDark: Bool) async {
        let place = city
        let key = cacheKey(place)
        radarEpoch &+= 1
        let epoch = radarEpoch

        if !force, let cached = radarCache[key], Date().timeIntervalSince(cached.fetchedAt) < 300 {
            isRadarLoading = false
            if radarTimeline?.frames.isEmpty != false {
                radarTimeline = cached.timeline
                radarLastUpdatedAt = cached.fetchedAt
                radarFrameIndex = cached.timeline.nowIndex
            }
            if radarBasemap == nil {
                await updateRadarBasemap(isDark: isDark)
            }
            return
        }

        isRadarLoading = true
        defer { if radarEpoch == epoch { isRadarLoading = false } }

        async let mapTask = RadarBasemapRepository.shared.basemap(lat: place.latitude, lon: place.longitude, isDark: isDark)
        async let timelineTask = radarPipeline.fetchUnifiedTimeline(city: place, timezone: forecast?.zone ?? .current)

        let img = await mapTask
        let timeline: RadarTimeline
        do {
            timeline = try await timelineTask
        } catch let error as CancellationError {
            _ = error
            return
        } catch {
            return
        }
        guard !Task.isCancelled, radarEpoch == epoch, city == place else { return }

        if let img { radarBasemap = img }
        radarTimeline = timeline
        radarFrameIndex = timeline.nowIndex
        radarLastUpdatedAt = timeline.frames.isEmpty ? nil : Date()
        if let updated = radarLastUpdatedAt, !timeline.isFallback {
            radarCache[key] = (updated, timeline)
        } else {
            radarCache.removeValue(forKey: key)
        }
    }

    func updateRadarBasemap(isDark: Bool) async {
        let place = city
        let epoch = radarEpoch
        if let img = await RadarBasemapRepository.shared.basemap(lat: place.latitude, lon: place.longitude, isDark: isDark),
           !Task.isCancelled, radarEpoch == epoch, city == place {
            radarBasemap = img
        }
    }

    // MARK: - City Summaries

    func refreshCitySummaries(userInitiated: Bool = false) async {
        if Task.isCancelled { return }
        syncSharedProviderIfNeeded()
        // Protect paid QWeather quota: never auto-refresh all saved cities in background when QWeather is primary.
        if !userInitiated && dataSourceMode == .qweatherPrimary {
            return
        }
        let targets = saved
        let provider = activeProvider
        typealias SummaryResult = (String, Result<CityWeatherSummary, Error>)
        await withTaskGroup(of: SummaryResult.self) { group in
            for place in targets {
                group.addTask {
                    do {
                        let summary = try await provider.fetchQuickSummary(for: place)
                        return (place.id, .success(summary))
                    } catch {
                        return (place.id, .failure(error))
                    }
                }
            }
            for await (id, result) in group {
                if Task.isCancelled { break }
                switch result {
                case .success(let summary):
                    citySummaries[id] = summary
                    staleCityIDs.remove(id)
                    citySummaryIssues.removeValue(forKey: id)
                case .failure(let error):
                    if error is CancellationError { continue }
                    // Keep the last-known summary visible and mark it stale; a
                    // failed city (including HTTP 500) is not silently cleared.
                    if citySummaries[id] != nil {
                        staleCityIDs.insert(id)
                        citySummaryIssues[id] = "更新失败 · 正在显示缓存"
                    } else {
                        citySummaryIssues[id] = "暂时无法获取"
                    }
                }
            }
        }
    }

    private func updateSummaryCache(from forecast: Forecast, for place: City) {
        let today = forecast.day(for: forecast.current.time) ?? forecast.days.first
        staleCityIDs.remove(place.id)
        citySummaryIssues.removeValue(forKey: place.id)
        citySummaries[place.id] = CityWeatherSummary(
            tempC: forecast.current.temperature,
            highC: today?.high,
            lowC: today?.low,
            weatherCode: forecast.current.code,
            isDay: forecast.current.day
        )
    }

    private func writeWidgetSnapshot(from bundle: WeatherProviderBundle, for place: City) async {
        let forecast = bundle.forecast
        let today = forecast.day(for: forecast.current.time) ?? forecast.days.first
        let snapshot = VernierWidgetSnapshot(
            cityId: place.id,
            cityName: place.name,
            timezone: forecast.timezone,
            updatedAt: forecast.fetched,
            temperatureC: forecast.current.temperature,
            feelsLikeC: forecast.current.feelsLike,
            highC: today?.high,
            lowC: today?.low,
            weatherCode: forecast.current.code,
            isDay: forecast.current.day,
            conditionLabel: forecast.current.weather.label,
            aqi: forecast.aqi,
            aqiCategory: forecast.aqiCategory ?? forecast.aqiLevelLabel(),
            providerName: bundle.provenance.displayName,
            minutelySummary: forecast.minutelySummary,
            alertHeadline: bundle.alerts.first?.headline
        )
        let unitPref = defaults.string(forKey: "vernier.units") ?? "c"
        UserDefaults(suiteName: "group.com.vernierweather.app")?.set(unitPref, forKey: "vernier.units")
        await cache.saveWidgetSnapshot(snapshot)
#if canImport(WidgetKit)
        WidgetCenter.shared.reloadAllTimelines()
#endif
    }

    private func apply(_ forecast: Forecast, for city: City) {
        previewIndex = nil
        if let selectedTime, !forecast.hours.contains(where: { $0.time == selectedTime }) {
            self.selectedTime = nil
        }
        let live = SkyPalette.frame(for: city, reading: forecast.current)
        let anchor = forecast.hours.lastIndex { $0.time <= forecast.current.time }
        skyFrames = forecast.hours.enumerated().map { index, hour in
            index == anchor ? live : SkyPalette.frame(for: city, reading: hour)
        }
        currentSky = live
        self.forecast = forecast
        if lastUpdatedAt == nil { lastUpdatedAt = forecast.fetched }
    }

    private func showToast(_ text: String, actionTitle: String? = nil, action: (() -> Void)? = nil) {
        toastTask?.cancel()
        toastMessage = text
        toastActionTitle = actionTitle
        pendingToastAction = action
        let durationMs = actionTitle == nil ? 2500 : 4200
        toastTask = Task { @MainActor in
            try? await Task.sleep(for: .milliseconds(durationMs))
            guard !Task.isCancelled else { return }
            toastMessage = nil
            toastActionTitle = nil
            pendingToastAction = nil
        }
    }

    /// Provider-and-mode-isolated cache key so Open-Meteo, QWeather, and Hybrid entries never collide.
    private func cacheKey(_ place: City) -> String {
        "\(activeProvider.id.rawValue)-\(dataSourceMode.rawValue)-\(legacyCacheKey(place))"
    }

    private func providerOnlyCacheKey(_ place: City) -> String {
        "\(activeProvider.id.rawValue)-\(legacyCacheKey(place))"
    }

    private func legacyCacheKey(_ place: City) -> String {
        place.id == "location"
            ? "location-\(Int(place.latitude * 100))-\(Int(place.longitude * 100))"
            : place.id
    }

    private func persist() {
        if let encoded = try? JSONEncoder().encode(saved) { defaults.set(encoded, forKey: "vernier.cities") }
        defaults.set(city.id, forKey: "vernier.activeCity")
    }
}

private actor ForecastCache {
    static let shared = ForecastCache()

    /// Collision-free filename escaping. Historical filenames stripped every
    /// `_`, so `hong_kong` and `hongkong` collided. `-` and `_` are escaped
    /// (`-d`, `-u`), and any other non-identifier scalar is hex-escaped.
    private func escapedName(for key: String) -> String {
        var name = ""
        for scalar in key.unicodeScalars {
            let ch = Character(scalar)
            if scalar == "-" { name += "-d" }
            else if scalar == "_" { name += "-u" }
            else if scalar.value < 128 && (ch.isLetter || ch.isNumber) { name.append(ch) }
            else { name += String(format: "-x%02x-", scalar.value) }
        }
        return name.isEmpty ? "cache" : name
    }

    /// Pre-escape filename used by older builds (kept only as a read fallback).
    private func legacyName(for key: String) -> String {
        let name = key.filter { $0.isASCII && ($0.isLetter || $0.isNumber || $0 == "-") }
        return name.isEmpty ? "cache" : name
    }

    private func file(for key: String, legacy: Bool = false) throws -> URL {
        let directory = try FileManager.default.url(for: .cachesDirectory, in: .userDomainMask,
                                                    appropriateFor: nil, create: true)
            .appendingPathComponent("VernierForecast", isDirectory: true)
        try FileManager.default.createDirectory(at: directory, withIntermediateDirectories: true)
        return directory.appendingPathComponent(legacy ? legacyName(for: key) : escapedName(for: key))
            .appendingPathExtension("json")
    }

    func load(_ key: String) -> Forecast? {
        if let path = try? file(for: key), let data = try? Data(contentsOf: path) {
            return try? JSONDecoder().decode(Forecast.self, from: data)
        }
        // Legacy fallback: older builds used the stripped filename.
        if escapedName(for: key) != legacyName(for: key),
           let path = try? file(for: key, legacy: true), let data = try? Data(contentsOf: path) {
            return try? JSONDecoder().decode(Forecast.self, from: data)
        }
        return nil
    }

    /// Returns whether the forecast was durably written to disk.
    func save(_ forecast: Forecast, for key: String) -> Bool {
        guard let path = try? file(for: key), let data = try? JSONEncoder().encode(forecast) else { return false }
        do {
            try data.write(to: path, options: .atomic)
            return true
        } catch {
            return false
        }
    }

    func saveWidgetSnapshot(_ snapshot: VernierWidgetSnapshot) {
        let encoder = JSONEncoder()
        encoder.dateEncodingStrategy = .iso8601
        guard let data = try? encoder.encode(snapshot) else { return }

        var destinations: [URL] = []
        if let appGroupRoot = FileManager.default.containerURL(
            forSecurityApplicationGroupIdentifier: "group.com.vernierweather.app"
        ) {
            destinations.append(appGroupRoot.appendingPathComponent("VernierWidget", isDirectory: true))
        }
        if let cachesRoot = try? FileManager.default.url(
            for: .cachesDirectory,
            in: .userDomainMask,
            appropriateFor: nil,
            create: true
        ) {
            destinations.append(cachesRoot.appendingPathComponent("VernierWidget", isDirectory: true))
        }

        for directory in destinations {
            do {
                try FileManager.default.createDirectory(at: directory, withIntermediateDirectories: true)
                let path = directory.appendingPathComponent("snapshot.json")
                try data.write(to: path, options: .atomic)
            } catch {
                // Best-effort snapshot write; never blocks forecast presentation.
            }
        }
    }
}

@MainActor
@Observable
final class LocationLookup: NSObject, CLLocationManagerDelegate {
    private(set) var busy = false
    private(set) var issue: String?
    @ObservationIgnored private let manager = CLLocationManager()
    @ObservationIgnored private var completion: ((City) -> Void)?
    @ObservationIgnored private var timeout: Task<Void, Never>?
    /// Monotonic locate generation. A reverse-geocode result that arrives after
    /// a newer locate/timeout has started is dropped and cannot switch cities.
    /// The box is thread-safe because CoreLocation callbacks are not MainActor.
    private final class GenerationBox: @unchecked Sendable {
        private let lock = NSLock()
        private var value = 0
        func next() -> Int { lock.lock(); defer { lock.unlock() }; value &+= 1; return value }
        func current() -> Int { lock.lock(); defer { lock.unlock() }; return value }
    }
    @ObservationIgnored private let locateGenerationBox = GenerationBox()
    @ObservationIgnored private var activeLocateGeneration = 0

    override init() {
        super.init()
        manager.delegate = self
        manager.desiredAccuracy = kCLLocationAccuracyNearestTenMeters
    }

    func locate(_ completion: @escaping (City) -> Void) {
        guard !busy else { return }
        activeLocateGeneration = locateGenerationBox.next()
        self.completion = completion
        issue = nil
        busy = true
        handle(manager.authorizationStatus)
    }

    func locationManagerDidChangeAuthorization(_ manager: CLLocationManager) {
        guard busy, manager.authorizationStatus != .notDetermined else { return }
        handle(manager.authorizationStatus)
    }

    private func handle(_ status: CLAuthorizationStatus) {
        switch status {
        case .notDetermined: manager.requestWhenInUseAuthorization()
        case .authorizedAlways, .authorizedWhenInUse:
            if timeout == nil {
                manager.requestLocation()
                timeout = Task { [weak self] in
                    try? await Task.sleep(for: .seconds(15))
                    guard !Task.isCancelled else { return }
                    self?.fail("定位超时，可改用城市搜索")
                }
            }
        default: fail("定位不可用，可在系统设置授权，或直接搜索城市")
        }
    }

    func locationManager(_ manager: CLLocationManager, didUpdateLocations locations: [CLLocation]) {
        guard busy, let fix = locations.last else { return }
        // 新鲜度门：丢弃过期 / 无效定位（CLLocationManager 可能返回旧缓存坐标，
        // 如在杨浦区时生成的 fix 用来标静安区的用户）。只接受 60 秒内生成、
        // 精度有效的 fix；过期继续等待，15 秒超时在 handle 侧触发。
        let fixAge = abs(fix.timestamp.timeIntervalSinceNow)
        guard fix.horizontalAccuracy >= 0, fixAge <= 60 else { return }
        let lat = (fix.coordinate.latitude * 10000).rounded() / 10000
        let lon = (fix.coordinate.longitude * 10000).rounded() / 10000
        let acc = fix.horizontalAccuracy
        let generation = activeLocateGeneration
        let box = locateGenerationBox
        let action = completion
        finish()
        CLGeocoder().reverseGeocodeLocation(fix) { placemarks, _ in
            guard box.current() == generation else { return }
            let pm = placemarks?.first
            let cityName = pm?.locality ?? pm?.administrativeArea ?? "当前位置"
            let parts = [pm?.subLocality, pm?.thoroughfare].compactMap { $0 }.map { $0.trimmingCharacters(in: .whitespaces) }.filter { !$0.isEmpty && $0 != cityName }
            let detail: String
            if parts.isEmpty {
                detail = String(format: "%.2f°, %.2f°", lat, lon)
            } else if acc <= 200 {
                detail = parts.joined(separator: " · ") + "附近"
            } else {
                // 精度不足时不展示可能错误的区/路，只给经纬度，天气数值不受影响。
                detail = String(format: "%.2f°, %.2f°", lat, lon)
            }
            let place = City(id: "location", name: cityName, detail: detail, latitude: lat, longitude: lon)
            action?(place)
        }
    }

    func locationManager(_ manager: CLLocationManager, didFailWithError error: Error) {
        guard busy else { return }
        fail("暂时无法获取定位，可改用城市搜索")
    }

    private func fail(_ message: String) {
        _ = locateGenerationBox.next()
        issue = message
        finish()
    }

    private func finish() {
        timeout?.cancel()
        timeout = nil
        busy = false
        completion = nil
    }
}
