import Foundation

enum WeatherProviderId: String, Codable, CaseIterable, Hashable, Sendable {
    case openMeteo = "open_meteo"
    case qweather = "qweather"

    var displayName: String {
        switch self {
        case .openMeteo: return "Open-Meteo"
        case .qweather: return "和风天气 (QWeather)"
        }
    }
}

struct WeatherProviderCapabilities: OptionSet, Equatable, Hashable, Sendable {
    let rawValue: UInt32

    static let current = WeatherProviderCapabilities(rawValue: 1 << 0)
    static let hourlyForecast = WeatherProviderCapabilities(rawValue: 1 << 1)
    static let dailyForecast = WeatherProviderCapabilities(rawValue: 1 << 2)
    static let minutelyPrecipitation = WeatherProviderCapabilities(rawValue: 1 << 3)
    static let airQuality = WeatherProviderCapabilities(rawValue: 1 << 4)
    static let weatherAlerts = WeatherProviderCapabilities(rawValue: 1 << 5)
    static let astronomy = WeatherProviderCapabilities(rawValue: 1 << 6)
    static let lifestyleIndices = WeatherProviderCapabilities(rawValue: 1 << 7)
    static let citySearch = WeatherProviderCapabilities(rawValue: 1 << 8)
}

struct WeatherDataProvenance: Codable, Equatable, Sendable {
    let providerId: WeatherProviderId
    let displayName: String
    let attributions: [String]
    let fetchedAt: Date
    let validUntil: Date?
    let resolutionNote: String?

    static func openMeteo(fetchedAt: Date = Date()) -> WeatherDataProvenance {
        WeatherDataProvenance(
            providerId: .openMeteo,
            displayName: WeatherProviderId.openMeteo.displayName,
            attributions: ["https://open-meteo.com/"],
            fetchedAt: fetchedAt,
            validUntil: fetchedAt.addingTimeInterval(15 * 60),
            resolutionNote: "Open-Meteo numerical weather model grid"
        )
    }
}

struct WeatherAlertItem: Codable, Identifiable, Equatable, Sendable {
    let id: String
    let headline: String
    let severity: String?
    let eventType: String?
    let description: String?
    let issuedAt: Date?
    let expiresAt: Date?
    let senderName: String?
}

struct MinutelyPrecipitationPoint: Codable, Equatable, Sendable {
    let time: Date
    let precipMm: Double
    let type: String?
}

struct WeatherProviderBundle: Equatable, Sendable {
    let forecast: Forecast
    let provenance: WeatherDataProvenance
    let alerts: [WeatherAlertItem]
    let minutely: [MinutelyPrecipitationPoint]

    init(
        forecast: Forecast,
        provenance: WeatherDataProvenance,
        alerts: [WeatherAlertItem] = [],
        minutely: [MinutelyPrecipitationPoint] = []
    ) {
        self.forecast = forecast
        self.provenance = provenance
        self.alerts = alerts
        self.minutely = minutely
    }
}

enum WeatherProviderError: Error, LocalizedError, Sendable {
    case notConfigured(WeatherProviderId)
    case unsupportedCapability(WeatherProviderId, String)
    case httpStatus(Int)
    case invalidEndpoint
    case decodingFailed(String)

    var errorDescription: String? {
        switch self {
        case .notConfigured(let id): return "\(id.displayName) 尚未配置凭据"
        case .unsupportedCapability(let id, let cap): return "\(id.displayName) 不支持 \(cap)"
        case .httpStatus(let code): return "气象服务响应异常 (HTTP \(code))"
        case .invalidEndpoint: return "气象服务请求地址无效"
        case .decodingFailed(let detail): return "气象数据解析失败: \(detail)"
        }
    }
}

/// Core multi-provider contract. RainViewer radar remains independent of forecast providers.
protocol WeatherProvider: Sendable {
    var id: WeatherProviderId { get }
    var capabilities: WeatherProviderCapabilities { get }
    var isConfigured: Bool { get }

    func fetchForecast(for city: City) async throws -> WeatherProviderBundle
    func fetchQuickSummary(for city: City) async throws -> CityWeatherSummary
    func searchCities(_ query: String) async throws -> [City]
}

/// Default zero-config Open-Meteo provider preserving all existing behavior.
struct OpenMeteoWeatherProvider: WeatherProvider {
    let api: WeatherAPI

    init(api: WeatherAPI = WeatherAPI()) {
        self.api = api
    }

    var id: WeatherProviderId { .openMeteo }
    var isConfigured: Bool { true }
    var capabilities: WeatherProviderCapabilities {
        [.current, .hourlyForecast, .dailyForecast, .airQuality, .astronomy, .citySearch]
    }

    func fetchForecast(for city: City) async throws -> WeatherProviderBundle {
        let forecast = try await api.forecast(city)
        return WeatherProviderBundle(
            forecast: forecast,
            provenance: .openMeteo(fetchedAt: forecast.fetched)
        )
    }

    func fetchQuickSummary(for city: City) async throws -> CityWeatherSummary {
        try await api.quickSummary(city)
    }

    func searchCities(_ query: String) async throws -> [City] {
        try await api.search(query)
    }
}

/// Deterministic mock provider for unit tests, provider-switching checks, and cache-isolation verification.
struct MockWeatherProvider: WeatherProvider {
    let id: WeatherProviderId
    let capabilities: WeatherProviderCapabilities
    let bundleProvider: @Sendable (City) throws -> WeatherProviderBundle

    init(
        id: WeatherProviderId = .openMeteo,
        capabilities: WeatherProviderCapabilities = [.current, .hourlyForecast, .dailyForecast],
        bundleProvider: @escaping @Sendable (City) throws -> WeatherProviderBundle
    ) {
        self.id = id
        self.capabilities = capabilities
        self.bundleProvider = bundleProvider
    }

    var isConfigured: Bool { true }

    func fetchForecast(for city: City) async throws -> WeatherProviderBundle {
        try bundleProvider(city)
    }

    func fetchQuickSummary(for city: City) async throws -> CityWeatherSummary {
        let bundle = try bundleProvider(city)
        let today = bundle.forecast.days.first
        return CityWeatherSummary(
            tempC: bundle.forecast.current.temperature,
            highC: today?.high,
            lowC: today?.low,
            weatherCode: bundle.forecast.current.code,
            isDay: bundle.forecast.current.day
        )
    }

    func searchCities(_ query: String) async throws -> [City] {
        []
    }
}
