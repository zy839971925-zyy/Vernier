import AppIntents
import Foundation

@available(iOS 17.0, *)
enum VernierIntentTab: String, AppEnum, Sendable {
    case weather
    case radar
    case cities

    static var typeDisplayRepresentation: TypeDisplayRepresentation {
        TypeDisplayRepresentation(name: "Vernier 页面")
    }

    static var caseDisplayRepresentations: [VernierIntentTab: DisplayRepresentation] {
        [
            .weather: DisplayRepresentation(title: "天气"),
            .radar: DisplayRepresentation(title: "雷达"),
            .cities: DisplayRepresentation(title: "城市")
        ]
    }
}

@available(iOS 17.0, *)
struct GetCurrentWeatherIntent: AppIntent {
    static var title: LocalizedStringResource = "查询当前天气"
    static var description = IntentDescription("读取 Vernier 已缓存的当前城市实时天气，无需额外网络请求。")
    static var openAppWhenRun: Bool = false

    @MainActor
    func perform() async throws -> some IntentResult & ProvidesDialog {
        guard let snapshot = Self.loadCachedSnapshot() else {
            let activeCityName = Self.loadActiveCityName() ?? "当前城市"
            return .result(dialog: IntentDialog("\(activeCityName) 暂无已缓存的实况天气，请先打开 Vernier 更新一次。"))
        }

        let isFahrenheit = UserDefaults.standard.string(forKey: "vernier.units") == "f"
        let tempText = Self.formatTemperature(snapshot.temperatureC, fahrenheit: isFahrenheit)
        var parts = ["\(snapshot.cityName)当前\(snapshot.conditionLabel)，气温 \(tempText)"]

        if let high = snapshot.highC, let low = snapshot.lowC {
            parts.append("最高 \(Self.formatTemperature(high, fahrenheit: isFahrenheit))，最低 \(Self.formatTemperature(low, fahrenheit: isFahrenheit))")
        }
        if let aqi = snapshot.aqi {
            let cat = snapshot.aqiCategory.map { "（\($0)）" } ?? ""
            parts.append("空气质量 AQI \(aqi)\(cat)")
        }
        if let alert = snapshot.alertHeadline, !alert.isEmpty {
            parts.append("预警：\(alert)")
        } else if let minutely = snapshot.minutelySummary, !minutely.isEmpty {
            parts.append(minutely)
        }

        return .result(dialog: IntentDialog("\(parts.joined(separator: "，"))。"))
    }

    private static func loadCachedSnapshot() -> VernierWidgetSnapshot? {
        guard let cachesDir = FileManager.default.urls(for: .cachesDirectory, in: .userDomainMask).first else {
            return nil
        }
        let path = cachesDir
            .appendingPathComponent("VernierWidget", isDirectory: true)
            .appendingPathComponent("snapshot.json")
        guard let data = try? Data(contentsOf: path) else { return nil }
        let decoder = JSONDecoder()
        decoder.dateDecodingStrategy = .iso8601
        return try? decoder.decode(VernierWidgetSnapshot.self, from: data)
    }

    private static func loadActiveCityName() -> String? {
        let defaults = UserDefaults.standard
        guard let data = defaults.data(forKey: "vernier.cities"),
              let cities = try? JSONDecoder().decode([City].self, from: data),
              !cities.isEmpty else {
            return nil
        }
        let activeId = defaults.string(forKey: "vernier.activeCity")
        return cities.first(where: { $0.id == activeId })?.name ?? cities.first?.name
    }

    private static func formatTemperature(_ celsius: Double?, fahrenheit: Bool) -> String {
        guard let celsius, celsius.isFinite else { return "暂无数据" }
        let value = fahrenheit ? (celsius * 9.0 / 5.0 + 32.0) : celsius
        return "\(Int(value.rounded()))°\(fahrenheit ? "F" : "C")"
    }
}

@available(iOS 17.0, *)
struct OpenVernierTabIntent: AppIntent {
    static var title: LocalizedStringResource = "打开 Vernier 页面"
    static var description = IntentDescription("直接打开 Vernier 的天气、雷达或城市页面。")
    static var openAppWhenRun: Bool = true

    @Parameter(title: "页面", default: .weather)
    var tab: VernierIntentTab

    @MainActor
    func perform() async throws -> some IntentResult {
        UserDefaults.standard.set(tab.rawValue, forKey: VernierIntentNotifications.pendingTabKey)
        NotificationCenter.default.post(name: VernierIntentNotifications.openTab, object: nil)
        return .result()
    }
}

@available(iOS 17.0, *)
struct VernierAppShortcuts: AppShortcutsProvider {
    static var appShortcuts: [AppShortcut] {
        AppShortcut(
            intent: GetCurrentWeatherIntent(),
            phrases: [
                "在 \(.applicationName) 查看当前天气",
                "用 \(.applicationName) 查天气"
            ],
            shortTitle: "当前天气",
            systemImageName: "cloud.sun"
        )
        AppShortcut(
            intent: OpenVernierTabIntent(),
            phrases: [
                "在 \(.applicationName) 打开 \(\.$tab)"
            ],
            shortTitle: "打开页面",
            systemImageName: "dot.radiowaves.left.and.right"
        )
    }
}
