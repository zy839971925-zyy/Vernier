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
    var previewCity: City?

    let api = WeatherAPI()
    let location = LocationLookup()

    @ObservationIgnored private let radarPipeline = RadarPipeline()
    @ObservationIgnored private var loadID = UUID()
    @ObservationIgnored private var radarEpoch = 0
    @ObservationIgnored private var radarCache: [String: (fetchedAt: Date, timeline: RadarTimeline)] = [:]
    @ObservationIgnored private var lastBackgroundedAt: Date?
    @ObservationIgnored private var toastTask: Task<Void, Never>?
    @ObservationIgnored private let defaults = UserDefaults.standard
    @ObservationIgnored private let cache = ForecastCache()

    init() {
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
            issue = nil
            radarTimeline = nil
            radarFrameIndex = 0
            radarBasemap = nil
            radarEpoch &+= 1
            city = place
        }
    }

    func remove(_ place: City) {
        guard saved.count > 1 else { return }
        saved.removeAll { $0.id == place.id }
        if city.id == place.id, let next = saved.first { choose(next) } else { persist() }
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

    func manualRefresh(includeRadar: Bool = false, isDark: Bool = false) async {
        let task = Task { @MainActor in
            await self.reload(userInitiated: true)
            if includeRadar {
                await self.reloadRadar(force: true, isDark: isDark)
            } else {
                // Mark radar stale for next visit
                self.radarCache.removeValue(forKey: self.cacheKey(self.city))
            }
        }
        await task.value
    }

    func reload(userInitiated: Bool = false) async {
        let place = city
        let token = UUID()
        loadID = token
        refreshing = true
        issue = nil
        defer { if loadID == token { refreshing = false } }

        if forecast == nil, let cached = await cache.load(cacheKey(place)), loadID == token, city == place {
            apply(cached, for: place)
        }
        guard !Task.isCancelled, loadID == token, city == place else { return }

        do {
            let fresh = try await api.forecast(place)
            guard !Task.isCancelled, loadID == token, city == place else { return }
            apply(fresh, for: place)
            lastUpdatedAt = fresh.fetched
            await cache.save(fresh, for: cacheKey(place))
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

        let (img, timeline) = await (mapTask, timelineTask)
        guard radarEpoch == epoch, city == place else { return }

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
           radarEpoch == epoch, city == place {
            radarBasemap = img
        }
    }

    // MARK: - City Summaries

    func refreshCitySummaries() async {
        let targets = saved
        await withTaskGroup(of: (String, CityWeatherSummary?).self) { group in
            for place in targets {
                group.addTask {
                    let summary = try? await self.api.quickSummary(place)
                    return (place.id, summary)
                }
            }
            for await (id, summary) in group {
                if let summary { citySummaries[id] = summary }
            }
        }
    }

    private func updateSummaryCache(from forecast: Forecast, for place: City) {
        let today = forecast.day(for: forecast.current.time) ?? forecast.days.first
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

    private func showToast(_ text: String) {
        toastTask?.cancel()
        toastMessage = text
        toastTask = Task { @MainActor in
            try? await Task.sleep(for: .milliseconds(2500))
            guard !Task.isCancelled else { return }
            toastMessage = nil
        }
    }

    private func cacheKey(_ place: City) -> String {
        guard place.id == "location" else { return place.id }
        return "location-\(Int(place.latitude * 100))-\(Int(place.longitude * 100))"
    }

    private func persist() {
        if let encoded = try? JSONEncoder().encode(saved) { defaults.set(encoded, forKey: "vernier.cities") }
        defaults.set(city.id, forKey: "vernier.activeCity")
    }
}

private actor ForecastCache {
    private func file(for key: String) throws -> URL {
        let directory = try FileManager.default.url(for: .cachesDirectory, in: .userDomainMask,
                                                    appropriateFor: nil, create: true)
            .appendingPathComponent("VernierForecast", isDirectory: true)
        try FileManager.default.createDirectory(at: directory, withIntermediateDirectories: true)
        let name = key.filter { $0.isASCII && ($0.isLetter || $0.isNumber || $0 == "-") }
        return directory.appendingPathComponent(name).appendingPathExtension("json")
    }

    func load(_ key: String) -> Forecast? {
        guard let path = try? file(for: key), let data = try? Data(contentsOf: path) else { return nil }
        return try? JSONDecoder().decode(Forecast.self, from: data)
    }

    func save(_ forecast: Forecast, for key: String) {
        guard let path = try? file(for: key), let data = try? JSONEncoder().encode(forecast) else { return }
        try? data.write(to: path, options: .atomic)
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

    override init() {
        super.init()
        manager.delegate = self
        manager.desiredAccuracy = kCLLocationAccuracyNearestTenMeters
    }

    func locate(_ completion: @escaping (City) -> Void) {
        guard !busy else { return }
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
        guard busy, let fix = locations.last, fix.horizontalAccuracy >= 0 else { return }
        let lat = (fix.coordinate.latitude * 10000).rounded() / 10000
        let lon = (fix.coordinate.longitude * 10000).rounded() / 10000
        let acc = fix.horizontalAccuracy
        let action = completion
        finish()
        CLGeocoder().reverseGeocodeLocation(fix) { placemarks, _ in
            let pm = placemarks?.first
            let cityName = pm?.locality ?? pm?.administrativeArea ?? "当前位置"
            let parts = [pm?.subLocality, pm?.thoroughfare].compactMap { $0 }.map { $0.trimmingCharacters(in: .whitespaces) }.filter { !$0.isEmpty && $0 != cityName }
            let detail: String
            if parts.isEmpty {
                detail = String(format: "%.2f°, %.2f°", lat, lon)
            } else if acc <= 200 {
                detail = parts.joined(separator: " · ") + "附近"
            } else {
                detail = parts.joined(separator: " · ")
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

@MainActor
final class VernierHaptics {
    static let shared = VernierHaptics()
    private let selection = UISelectionFeedbackGenerator()
    private let impact = UIImpactFeedbackGenerator(style: .soft)
    private var lastTick = TimeInterval.zero

    func prepare() { selection.prepare() }

    func tick() {
        let now = ProcessInfo.processInfo.systemUptime
        guard now - lastTick >= 0.045 else { return }
        lastTick = now
        selection.selectionChanged()
        selection.prepare()
    }

    func confirm() {
        impact.impactOccurred(intensity: 0.65)
        impact.prepare()
    }
}
