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
    var selectedTime: Date?
    var previewIndex: Double?
    private(set) var skyFrames: [OpticalSky] = []
    private(set) var currentSky: OpticalSky?
    let api = WeatherAPI()
    let location = LocationLookup()

    @ObservationIgnored private var loadID = UUID()
    @ObservationIgnored private let defaults = UserDefaults.standard
    @ObservationIgnored private let cache = ForecastCache()

    init() {
        let stored = UserDefaults.standard
        let decoded = stored.data(forKey: "vernier.cities").flatMap { try? JSONDecoder().decode([City].self, from: $0) }
        let cities = decoded.flatMap { $0.isEmpty ? nil : $0 } ?? [.shanghai]
        saved = cities
        city = cities.first { $0.id == stored.string(forKey: "vernier.activeCity") } ?? cities[0]
    }

    func choose(_ place: City) {
        if let index = saved.firstIndex(where: { $0.id == place.id }) { saved[index] = place }
        else { saved.append(place) }
        if place != city {
            selectedTime = nil
            previewIndex = nil
            skyFrames = []
            currentSky = nil
            forecast = nil
            issue = nil
            city = place
        }
        persist()
    }

    func remove(_ place: City) {
        guard saved.count > 1 else { return }
        saved.removeAll { $0.id == place.id }
        if city.id == place.id, let next = saved.first { choose(next) } else { persist() }
    }

    func reload() async {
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
            await cache.save(fresh, for: cacheKey(place))
        } catch {
            guard !Task.isCancelled, loadID == token, city == place else { return }
            issue = forecast == nil ? "暂时无法获取天气" : "更新失败 · 正在显示缓存"
        }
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
        manager.desiredAccuracy = kCLLocationAccuracyKilometer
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
                    try? await Task.sleep(for: .seconds(18))
                    guard !Task.isCancelled else { return }
                    self?.fail("定位超时，可改用城市搜索")
                }
            }
        default: fail("定位不可用，可在系统设置授权，或直接搜索城市")
        }
    }

    func locationManager(_ manager: CLLocationManager, didUpdateLocations locations: [CLLocation]) {
        guard busy, let fix = locations.last, fix.horizontalAccuracy >= 0 else { return }
        // Round once, so repeated lookups in the same area can reuse the cache.
        let lat = (fix.coordinate.latitude * 100).rounded() / 100
        let lon = (fix.coordinate.longitude * 100).rounded() / 100
        let place = City(id: "location", name: "当前位置",
                         detail: String(format: "%.2f°, %.2f°", lat, lon),
                         latitude: lat, longitude: lon)
        let action = completion
        finish()
        action?(place)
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
