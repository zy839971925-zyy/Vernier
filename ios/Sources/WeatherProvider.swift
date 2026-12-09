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

enum WeatherDataSourceMode: String, Codable, CaseIterable, Sendable {
    case openMeteoOnly = "open_meteo_only"
    case qweatherPrimary = "qweather_primary"
    case hybridSupplement = "hybrid_supplement"

    var displayName: String {
        switch self {
        case .openMeteoOnly: return "仅 Open-Meteo"
        case .qweatherPrimary: return "和风天气为主"
        case .hybridSupplement: return "混合模式（Open-Meteo + 和风补充）"
        }
    }
}

enum QWeatherAuthMode: String, Codable, CaseIterable, Sendable {
    case apiKey = "api_key"
    case jwtEd25519 = "jwt_ed25519"

    var displayName: String {
        switch self {
        case .apiKey: return "API Key"
        case .jwtEd25519: return "Ed25519 JWT"
        }
    }
}

enum WeatherRefreshPolicy: String, Codable, CaseIterable, Sendable {
    case minutes15 = "15m"
    case minutes30 = "30m"
    case minutes60 = "60m"
    case manualOnly = "manual"

    var ttlSeconds: TimeInterval? {
        switch self {
        case .minutes15: return 15 * 60
        case .minutes30: return 30 * 60
        case .minutes60: return 60 * 60
        case .manualOnly: return nil
        }
    }

    var displayName: String {
        switch self {
        case .minutes15: return "每 15 分钟"
        case .minutes30: return "每 30 分钟"
        case .minutes60: return "每 60 分钟"
        case .manualOnly: return "仅手动刷新"
        }
    }
}

struct WeatherFieldProvenance: Codable, Equatable, Sendable {
    let coreForecast: WeatherProviderId
    let airQuality: WeatherProviderId?
    let alerts: WeatherProviderId?
    let minutely: WeatherProviderId?
    let indices: WeatherProviderId?
    let fallbackReason: String?

    init(
        coreForecast: WeatherProviderId,
        airQuality: WeatherProviderId? = nil,
        alerts: WeatherProviderId? = nil,
        minutely: WeatherProviderId? = nil,
        indices: WeatherProviderId? = nil,
        fallbackReason: String? = nil
    ) {
        self.coreForecast = coreForecast
        self.airQuality = airQuality
        self.alerts = alerts
        self.minutely = minutely
        self.indices = indices
        self.fallbackReason = fallbackReason
    }
}

struct ProviderConnectionTestResult: Equatable, Sendable {
    let ok: Bool
    let httpStatus: Int?
    let latencyMs: Int
    let message: String
    let capabilities: [String]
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
    let fieldProvenance: WeatherFieldProvenance?

    init(
        providerId: WeatherProviderId,
        displayName: String,
        attributions: [String],
        fetchedAt: Date,
        validUntil: Date?,
        resolutionNote: String?,
        fieldProvenance: WeatherFieldProvenance? = nil
    ) {
        self.providerId = providerId
        self.displayName = displayName
        self.attributions = attributions
        self.fetchedAt = fetchedAt
        self.validUntil = validUntil
        self.resolutionNote = resolutionNote
        self.fieldProvenance = fieldProvenance
    }

    static func openMeteo(
        fetchedAt: Date = Date(),
        fieldProvenance: WeatherFieldProvenance? = nil
    ) -> WeatherDataProvenance {
        WeatherDataProvenance(
            providerId: .openMeteo,
            displayName: WeatherProviderId.openMeteo.displayName,
            attributions: ["https://open-meteo.com/"],
            fetchedAt: fetchedAt,
            validUntil: fetchedAt.addingTimeInterval(15 * 60),
            resolutionNote: "Open-Meteo numerical weather model grid",
            fieldProvenance: fieldProvenance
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
        self.minutely = minutely.isEmpty ? forecast.minutely : minutely
    }
}

enum WeatherProviderError: Error, LocalizedError, Sendable {
    case notConfigured(WeatherProviderId)
    case unsupportedCapability(WeatherProviderId, String)
    case httpStatus(Int)
    case invalidEndpoint
    case decodingFailed(String)
    case circuitOpen(WeatherProviderId, retryAfter: Date, reason: String)

    var errorDescription: String? {
        switch self {
        case .notConfigured(let id): return "\(id.displayName) 尚未配置凭据"
        case .unsupportedCapability(let id, let cap): return "\(id.displayName) 不支持 \(cap)"
        case .httpStatus(let code): return "气象服务响应异常 (HTTP \(code))"
        case .invalidEndpoint: return "气象服务请求地址无效"
        case .decodingFailed(let detail): return "气象数据解析失败: \(detail)"
        case .circuitOpen(_, _, let reason): return reason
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

/// Coordinates single-flight forecast deduplication, HTTP 401/403/429 circuit-breaker backoff,
/// and timezone-aware cache freshness (including local midnight rollover).
actor WeatherRequestCoordinator {
    static let shared = WeatherRequestCoordinator()

    private struct CircuitState {
        var failureCount: Int
        var lastStatusCode: Int
        var openUntil: Date
        var reason: String
    }

    private struct InFlightEntry {
        let token: UUID
        let task: Task<WeatherProviderBundle, Error>
    }

    private var inFlight: [String: InFlightEntry] = [:]
    private var circuits: [WeatherProviderId: CircuitState] = [:]

    init() {}

    func fetchForecast(
        using provider: any WeatherProvider,
        for city: City,
        revision: String = "default"
    ) async throws -> WeatherProviderBundle {
        let now = Date()
        if let active = circuitCooldown(for: provider.id, now: now) {
            throw WeatherProviderError.circuitOpen(
                provider.id,
                retryAfter: active.retryAfter,
                reason: active.reason
            )
        }

        let key = "\(provider.id.rawValue)|\(city.id)|\(revision)"
        let sharedTask: Task<WeatherProviderBundle, Error>
        if let existing = inFlight[key] {
            sharedTask = existing.task
        } else {
            let token = UUID()
            let task = Task<WeatherProviderBundle, Error> {
                defer {
                    Task { [weak self] in
                        await self?.removeInFlight(key: key, token: token)
                    }
                }
                return try await provider.fetchForecast(for: city)
            }
            inFlight[key] = InFlightEntry(token: token, task: task)
            sharedTask = task
        }

        do {
            let bundle = try await sharedTask.value
            try Task.checkCancellation()
            recordSuccess(for: provider.id)
            return bundle
        } catch let error as CancellationError {
            throw error
        } catch {
            recordFailure(error, for: provider.id, now: Date())
            throw error
        }
    }

    func circuitCooldown(
        for providerId: WeatherProviderId,
        now: Date = Date()
    ) -> (retryAfter: Date, reason: String)? {
        guard let state = circuits[providerId] else { return nil }
        if now < state.openUntil {
            return (state.openUntil, state.reason)
        }
        return nil
    }

    func diagnosticMessage(for providerId: WeatherProviderId, now: Date = Date()) -> String? {
        circuitCooldown(for: providerId, now: now)?.reason
    }

    func recordSuccess(for providerId: WeatherProviderId) {
        circuits.removeValue(forKey: providerId)
    }

    func resetCircuitBreaker(for providerId: WeatherProviderId) {
        circuits.removeValue(forKey: providerId)
    }

    func recordFailure(
        _ error: Error,
        for providerId: WeatherProviderId,
        now: Date = Date()
    ) {
        guard case WeatherProviderError.httpStatus(let code) = error,
              code == 401 || code == 403 || code == 429 else {
            return
        }

        let prevCount = circuits[providerId]?.failureCount ?? 0
        let count = prevCount + 1
        let baseSeconds: TimeInterval = (code == 429) ? 30 : 60
        let exponent = min(count - 1, 5)
        let backoff = min(960, baseSeconds * pow(2.0, Double(exponent)))
        let until = now.addingTimeInterval(backoff)
        let secondsInt = Int(backoff.rounded())

        let reason: String
        switch code {
        case 401:
            reason = "\(providerId.displayName) 认证失败 (401)，已暂停请求 \(secondsInt) 秒，请检查 API Key 或 JWT 凭据"
        case 403:
            reason = "\(providerId.displayName) 访问被拒绝 (403)，已暂停请求 \(secondsInt) 秒，请检查 Host 与权限设置"
        default:
            reason = "\(providerId.displayName) 请求过于频繁 (429)，已退避 \(secondsInt) 秒"
        }

        circuits[providerId] = CircuitState(
            failureCount: count,
            lastStatusCode: code,
            openUntil: until,
            reason: reason
        )
    }

    func isCacheValid(
        _ forecast: Forecast,
        policy: WeatherRefreshPolicy,
        now: Date = Date()
    ) -> Bool {
        Self.isCacheValid(forecast, policy: policy, now: now)
    }

    static func isCacheValid(
        _ forecast: Forecast,
        policy: WeatherRefreshPolicy,
        now: Date = Date()
    ) -> Bool {
        var calendar = Calendar(identifier: .gregorian)
        calendar.timeZone = forecast.zone
        // Local-calendar midnight rollover check: yesterday's 23:00 daily forecast must never shift a day.
        guard calendar.isDate(forecast.fetched, inSameDayAs: now) else {
            return false
        }
        guard let ttl = policy.ttlSeconds else {
            return true
        }
        let age = now.timeIntervalSince(forecast.fetched)
        return age >= 0 && age < ttl
    }

    private func removeInFlight(key: String, token: UUID) {
        if inFlight[key]?.token == token {
            inFlight.removeValue(forKey: key)
        }
    }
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
        let fieldProv = WeatherFieldProvenance(
            coreForecast: .openMeteo,
            airQuality: forecast.aqi != nil ? .openMeteo : nil
        )
        return WeatherProviderBundle(
            forecast: forecast,
            provenance: .openMeteo(fetchedAt: forecast.fetched, fieldProvenance: fieldProv)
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
