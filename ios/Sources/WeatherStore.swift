import CoreGraphics
import CoreLocation
import Foundation
import Observation
import UIKit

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
    @ObservationIgnored private let cache = ForecastCache()

    init(provider: any WeatherProvider = OpenMeteoWeatherProvider()) {
        self.activeProvider = provider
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
            lastUpdatedAt = nil
            issue = nil
            radarTimeline = nil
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

    // MARK: - ScenePhase Lifecycle Auto-Refresh

    func handleSceneDidEnterBackground() {
        lastBackgroundedAt = Date()
    }

    func handleSceneDidBecomeActive(isDark: Bool) async {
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

        let staleByTTL: Bool = {
            guard let last = lastUpdatedAt else { return true }
            return now.timeIntervalSince(last) >= 15 * 60
        }()

        let crossedHourBoundary: Bool = {
            guard let last = lastUpdatedAt else { return true }
            let cal = Calendar.current
            return cal.component(.hour, from: last) != cal.component(.hour, from: now)
                || !cal.isDate(last, inSameDayAs: now)
        }()

        if staleByTTL || crossedHourBoundary {
            if crossedHourBoundary {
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
        let place = city
        let token = UUID()
        loadID = token
        refreshing = true
        issue = nil
        defer { if loadID == token { refreshing = false } }

        if forecast == nil {
            let key = cacheKey(place)
            var cached = await cache.load(key)
            // Legacy entries predate provider namespaces and contain Open-Meteo only.
            if cached == nil && activeProvider.id == .openMeteo {
                cached = await cache.load(legacyCacheKey(place))
                if let migrated = cached {
                    let saved = await cache.save(migrated, for: key)
                    if saved { cacheSaveFailedCityIDs.remove(place.id) }
                    else { cacheSaveFailedCityIDs.insert(place.id) }
                }
            }
            if let cached, !Task.isCancelled, loadID == token, city == place {
                if activeProvider.id == .openMeteo {
                    provenance = .openMeteo(fetchedAt: cached.fetched)
                }
                apply(cached, for: place)
            }
        }
        guard !Task.isCancelled, loadID == token, city == place else { return }

        do {
            let bundle = try await activeProvider.fetchForecast(for: place)
            let fresh = bundle.forecast
            guard !Task.isCancelled, loadID == token, city == place else { return }
            provenance = bundle.provenance
            activeAlerts = bundle.alerts
            apply(fresh, for: place)
            lastUpdatedAt = fresh.fetched
            let saved = await cache.save(fresh, for: cacheKey(place))
            if saved {
                cacheSaveFailedCityIDs.remove(place.id)
            } else {
                cacheSaveFailedCityIDs.insert(place.id)
                if userInitiated { showToast("缓存写入失败，已保留当前实况") }
            }
            updateSummaryCache(from: fresh, for: place)
            if userInitiated {
                VernierHaptics.shared.confirm()
            }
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
            if radarTimeline == nil {
                radarTimeline = cached.timeline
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
        radarLastUpdatedAt = Date()
        if !timeline.isFallback {
            radarCache[key] = (Date(), timeline)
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

    func refreshCitySummaries() async {
        if Task.isCancelled { return }
        let targets = saved
        await withTaskGroup(of: (String, Result<CityWeatherSummary, Error>).self) { group in
            for place in targets {
                group.addTask {
                    do {
                        let summary = try await self.activeProvider.fetchQuickSummary(for: place)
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

    /// Provider-isolated cache key so Open-Meteo and QWeather entries can never collide.
    private func cacheKey(_ place: City) -> String {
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

