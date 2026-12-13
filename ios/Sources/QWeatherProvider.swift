import Foundation

// MARK: - QWeather (和风天气) Multi-Version REST API & Mapper
//
// Official API references verified against https://dev.qweather.com/docs/:
// - Custom developer API Host (https://*.qweatherapi.com, configured at runtime, NEVER hardcoded)
// - Auth ONLY via HTTP headers:
//   - Authorization: Bearer <JWT> (EdDSA / Ed25519)
//   - X-QW-Api-Key: <api-key>
// - NEVER passed in URL query parameters and NEVER logged in error messages.

enum QWeatherAuthHeader: Sendable, CustomStringConvertible, CustomDebugStringConvertible {
    case jwtBearer(String)
    case apiKey(String)

    var headerName: String {
        switch self {
        case .jwtBearer: return "Authorization"
        case .apiKey: return "X-QW-Api-Key"
        }
    }

    var headerValue: String {
        switch self {
        case .jwtBearer(let token): return "Bearer \(token)"
        case .apiKey(let key): return key
        }
    }

    var description: String {
        switch self {
        case .jwtBearer: return "QWeatherAuthHeader(.jwtBearer(<redacted>))"
        case .apiKey: return "QWeatherAuthHeader(.apiKey(<redacted>))"
        }
    }

    var debugDescription: String { description }
}

/// Runtime credential provider (backed by Keychain / Ed25519 JWT signer).
protocol QWeatherAuthProvider: Sendable {
    func currentAuthHeader() async throws -> QWeatherAuthHeader
}

struct QWeatherConfiguration: Equatable, Sendable {
    /// Developer-specific QWeather API Host, e.g. "abcxyz.qweatherapi.com" (no scheme).
    let apiHost: String
    let language: String
    let useLocalTime: Bool

    init(apiHost: String, language: String = "zh", useLocalTime: Bool = false) {
        switch QWeatherHostValidator.validateAndNormalize(apiHost) {
        case .success(let normalized):
            self.apiHost = normalized
        case .failure:
            self.apiHost = apiHost.trimmingCharacters(in: .whitespacesAndNewlines)
        }
        self.language = language
        self.useLocalTime = useLocalTime
    }

    var isValid: Bool {
        if case .success = QWeatherHostValidator.validateAndNormalize(apiHost) {
            return true
        }
        return false
    }
}

struct QWeatherSupplements: Sendable {
    let aqi: Int?
    let aqiStandard: String?
    let aqiCategory: String?
    let primaryPollutant: String?
    let aqiObservedAt: Date?
    let europeanAqi: Int?
    let pm25: Double?
    let pm10: Double?
    let co: Double?
    let no2: Double?
    let so2: Double?
    let o3: Double?
    let alerts: [WeatherAlertItem]
    let minutelySummary: String?
    let minutely: [MinutelyPrecipitationPoint]
    let lifestyleIndices: [LifestyleIndexItem]
    let attributions: [String]
    let hasAir: Bool
    let alertsFetched: Bool
    let minutelyFetched: Bool
    let indicesFetched: Bool
    let warningReason: String?
}

struct QWeatherProvider: WeatherProvider {
    let configuration: QWeatherConfiguration?
    let authProvider: (any QWeatherAuthProvider)?
    let session: URLSession

    init(
        configuration: QWeatherConfiguration? = nil,
        authProvider: (any QWeatherAuthProvider)? = nil,
        session: URLSession = .shared
    ) {
        self.configuration = configuration
        self.authProvider = authProvider
        self.session = session
    }

    var id: WeatherProviderId { .qweather }

    var isConfigured: Bool {
        guard let configuration, configuration.isValid, authProvider != nil else { return false }
        return true
    }

    var capabilities: WeatherProviderCapabilities {
        [
            .current,
            .hourlyForecast,
            .dailyForecast,
            .minutelyPrecipitation,
            .airQuality,
            .weatherAlerts,
            .astronomy,
            .lifestyleIndices,
            .citySearch
        ]
    }

    func fetchForecast(for city: City) async throws -> WeatherProviderBundle {
        guard let config = configuration, config.isValid, let authProvider else {
            throw WeatherProviderError.notConfigured(.qweather)
        }
        let header = try await authProvider.currentAuthHeader()
        let (latStr, lonStr, location) = Self.formatCoordinates(city)
        let lang = config.language

        async let nowReq: QWeatherV7NowResponse = getV7Required(
            host: config.apiHost,
            path: "/v7/weather/now",
            query: [
                URLQueryItem(name: "location", value: location),
                URLQueryItem(name: "lang", value: lang)
            ],
            auth: header
        )
        async let hourlyReq: QWeatherV7HourlyResponse = fetchHourlyWithFallback(
            host: config.apiHost,
            location: location,
            lang: lang,
            auth: header
        )
        async let dailyReq: QWeatherV7DailyResponse = getV7Required(
            host: config.apiHost,
            path: "/v7/weather/7d",
            query: [
                URLQueryItem(name: "location", value: location),
                URLQueryItem(name: "lang", value: lang)
            ],
            auth: header
        )
        async let airReq: AirFetchResult = fetchAirWithFallback(
            host: config.apiHost,
            latStr: latStr,
            lonStr: lonStr,
            location: location,
            lang: lang,
            auth: header
        )
        async let alertReq: AlertFetchResult = fetchAlertsWithFallback(
            host: config.apiHost,
            latStr: latStr,
            lonStr: lonStr,
            location: location,
            lang: lang,
            auth: header
        )
        async let minutelyReq: QWeatherV7MinutelyResponse? = try? getV7Optional(
            host: config.apiHost,
            path: "/v7/minutely/5m",
            query: [
                URLQueryItem(name: "location", value: location),
                URLQueryItem(name: "lang", value: lang)
            ],
            auth: header
        )
        async let indicesReq: QWeatherV7IndicesResponse? = try? getV7Optional(
            host: config.apiHost,
            path: "/v7/indices/1d",
            query: [
                URLQueryItem(name: "location", value: location),
                URLQueryItem(name: "type", value: "1,2,3,5,8,9"),
                URLQueryItem(name: "lang", value: lang)
            ],
            auth: header
        )

        let (now, hourly, daily, air, alerts, minutely, indices) = try await (
            nowReq, hourlyReq, dailyReq, airReq, alertReq, minutelyReq, indicesReq
        )

        let zoneIdentifier = city.timezoneIdentifier.flatMap { TimeZone(identifier: $0) }?.identifier ?? "Asia/Shanghai"
        return try QWeatherV7Mapper.mapToBundle(
            now: now,
            hourly: hourly,
            daily: daily,
            airV1: air.v1,
            airV7: air.v7,
            alertsV1: alerts.v1,
            alertsV7: alerts.v7,
            minutely: minutely,
            indices: indices,
            timezoneIdentifier: zoneIdentifier
        )
    }

    /// Lightweight 1-call quick summary using `/v7/weather/now` only.
    func fetchQuickSummary(for city: City) async throws -> CityWeatherSummary {
        guard let config = configuration, config.isValid, let authProvider else {
            throw WeatherProviderError.notConfigured(.qweather)
        }
        let header = try await authProvider.currentAuthHeader()
        let (_, _, location) = Self.formatCoordinates(city)
        let response: QWeatherV7NowResponse = try await getV7Required(
            host: config.apiHost,
            path: "/v7/weather/now",
            query: [
                URLQueryItem(name: "location", value: location),
                URLQueryItem(name: "lang", value: config.language)
            ],
            auth: header
        )
        let zoneId = city.timezoneIdentifier.flatMap { TimeZone(identifier: $0) }?.identifier ?? "Asia/Shanghai"
        let zone = TimeZone(identifier: zoneId) ?? TimeZone(identifier: "Asia/Shanghai")!
        let obsDate = QWeatherV7Mapper.parseISO8601(response.now?.obsTime ?? response.updateTime) ?? Date()
        let isDay = QWeatherV7Mapper.inferIsDay(
            at: obsDate,
            days: [],
            conditionCode: response.now?.icon,
            zone: zone
        )
        return CityWeatherSummary(
            tempC: QWeatherV7Mapper.parseDouble(response.now?.temp),
            highC: nil,
            lowC: nil,
            weatherCode: QWeatherMapper.mapQWeatherCodeToWMO(response.now?.icon),
            isDay: isDay
        )
    }

    /// GeoAPI city search. Results are NEVER persistently cached per QWeather licensing rules.
    func searchCities(_ query: String) async throws -> [City] {
        guard let config = configuration, config.isValid, let authProvider else {
            throw WeatherProviderError.notConfigured(.qweather)
        }
        let trimmed = query.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !trimmed.isEmpty else { return [] }

        let header = try await authProvider.currentAuthHeader()
        do {
            guard let reply: QWeatherGeoLookupResponse = try await getV7Optional(
                host: config.apiHost,
                path: "/geo/v2/city/lookup",
                query: [
                    URLQueryItem(name: "location", value: trimmed),
                    URLQueryItem(name: "number", value: "12"),
                    URLQueryItem(name: "lang", value: config.language)
                ],
                auth: header
            ) else {
                return []
            }
            return (reply.location ?? []).compactMap { item in
                guard let id = item.id, !id.isEmpty,
                      let name = item.name, !name.isEmpty,
                      let lat = QWeatherV7Mapper.parseDouble(item.lat),
                      let lon = QWeatherV7Mapper.parseDouble(item.lon) else {
                    return nil
                }
                var detailParts: [String] = []
                for part in [item.adm2, item.adm1, item.country] {
                    guard let cleaned = part?.trimmingCharacters(in: .whitespacesAndNewlines),
                          !cleaned.isEmpty,
                          cleaned != name,
                          !detailParts.contains(cleaned) else {
                        continue
                    }
                    detailParts.append(cleaned)
                }
                let tz = item.tz.flatMap { TimeZone(identifier: $0) }?.identifier
                return City(
                    id: "qw-\(id)",
                    name: name,
                    detail: detailParts.joined(separator: " · "),
                    latitude: lat,
                    longitude: lon,
                    timezoneIdentifier: tz
                )
            }
        } catch WeatherProviderError.httpStatus(404) {
            return []
        }
    }

    /// Runs a single lightweight `/v7/weather/now` request to diagnose host, credentials, and quota.
    func testConnection(for city: City = .shanghai) async -> ProviderConnectionTestResult {
        guard let config = configuration, config.isValid, let authProvider else {
            return ProviderConnectionTestResult(
                ok: false,
                httpStatus: nil,
                latencyMs: 0,
                message: "尚未配置有效的 API Host 与认证凭据",
                capabilities: []
            )
        }

        let start = Date()
        do {
            let header = try await authProvider.currentAuthHeader()
            let (_, _, location) = Self.formatCoordinates(city)
            let _: QWeatherV7NowResponse = try await getV7Required(
                host: config.apiHost,
                path: "/v7/weather/now",
                query: [
                    URLQueryItem(name: "location", value: location),
                    URLQueryItem(name: "lang", value: config.language)
                ],
                auth: header
            )
            let latencyMs = max(0, Int((Date().timeIntervalSince(start) * 1000.0).rounded()))
            return ProviderConnectionTestResult(
                ok: true,
                httpStatus: 200,
                latencyMs: latencyMs,
                message: "连接成功（和风天气 v7 实况接口响应正常）",
                capabilities: ["实况", "逐小时", "7日预报", "空气质量", "预警", "分钟级降水", "生活指数", "城市搜索"]
            )
        } catch let error as WeatherProviderError {
            let latencyMs = max(0, Int((Date().timeIntervalSince(start) * 1000.0).rounded()))
            switch error {
            case .httpStatus(let code):
                return ProviderConnectionTestResult(
                    ok: false,
                    httpStatus: code,
                    latencyMs: latencyMs,
                    message: Self.diagnosticMessage(forHTTPStatus: code),
                    capabilities: []
                )
            case .notConfigured:
                return ProviderConnectionTestResult(
                    ok: false,
                    httpStatus: nil,
                    latencyMs: latencyMs,
                    message: "认证凭据未配置或已失效，请重新填写",
                    capabilities: []
                )
            case .invalidEndpoint:
                return ProviderConnectionTestResult(
                    ok: false,
                    httpStatus: nil,
                    latencyMs: latencyMs,
                    message: "API Host 格式无效，请检查是否为专属 *.qweatherapi.com 域名",
                    capabilities: []
                )
            case .decodingFailed:
                return ProviderConnectionTestResult(
                    ok: false,
                    httpStatus: nil,
                    latencyMs: latencyMs,
                    message: "服务端返回了无法解析的响应格式",
                    capabilities: []
                )
            case .unsupportedCapability(_, let cap):
                return ProviderConnectionTestResult(
                    ok: false,
                    httpStatus: nil,
                    latencyMs: latencyMs,
                    message: "不支持该接口能力：\(cap)",
                    capabilities: []
                )
            case .circuitOpen(_, _, let reason):
                return ProviderConnectionTestResult(
                    ok: false,
                    httpStatus: nil,
                    latencyMs: latencyMs,
                    message: reason,
                    capabilities: []
                )
            }
        } catch let urlError as URLError {
            let latencyMs = max(0, Int((Date().timeIntervalSince(start) * 1000.0).rounded()))
            return ProviderConnectionTestResult(
                ok: false,
                httpStatus: nil,
                latencyMs: latencyMs,
                message: Self.diagnosticMessage(forURLError: urlError),
                capabilities: []
            )
        } catch let jwtError as QWeatherJWTError {
            let latencyMs = max(0, Int((Date().timeIntervalSince(start) * 1000.0).rounded()))
            return ProviderConnectionTestResult(
                ok: false,
                httpStatus: nil,
                latencyMs: latencyMs,
                message: jwtError.localizedDescription,
                capabilities: []
            )
        } catch {
            let latencyMs = max(0, Int((Date().timeIntervalSince(start) * 1000.0).rounded()))
            return ProviderConnectionTestResult(
                ok: false,
                httpStatus: nil,
                latencyMs: latencyMs,
                message: "连接测试失败，请检查网络或配置后重试",
                capabilities: []
            )
        }
    }

    /// Fetches supplement-only endpoints (air quality, alerts, minutely, indices) for hybrid mode
    /// without duplicating core temperature/wind forecasts.
    func fetchSupplements(for city: City) async throws -> QWeatherSupplements {
        guard let config = configuration, config.isValid, let authProvider else {
            throw WeatherProviderError.notConfigured(.qweather)
        }
        let header = try await authProvider.currentAuthHeader()
        let (latStr, lonStr, location) = Self.formatCoordinates(city)
        let lang = config.language

        async let airTask: AirFetchResult = fetchAirWithFallback(
            host: config.apiHost,
            latStr: latStr,
            lonStr: lonStr,
            location: location,
            lang: lang,
            auth: header
        )
        async let alertTask: AlertFetchResult = fetchAlertsWithFallback(
            host: config.apiHost,
            latStr: latStr,
            lonStr: lonStr,
            location: location,
            lang: lang,
            auth: header
        )
        async let minutelyTask: Result<QWeatherV7MinutelyResponse?, Error> = captureResult {
            try await getV7Optional(
                host: config.apiHost,
                path: "/v7/minutely/5m",
                query: [
                    URLQueryItem(name: "location", value: location),
                    URLQueryItem(name: "lang", value: lang)
                ],
                auth: header
            )
        }
        async let indicesTask: Result<QWeatherV7IndicesResponse?, Error> = captureResult {
            try await getV7Optional(
                host: config.apiHost,
                path: "/v7/indices/1d",
                query: [
                    URLQueryItem(name: "location", value: location),
                    URLQueryItem(name: "type", value: "1,2,3,5,8,9"),
                    URLQueryItem(name: "lang", value: lang)
                ],
                auth: header
            )
        }

        let (air, alerts, minutelyRes, indicesRes) = await (airTask, alertTask, minutelyTask, indicesTask)

        // If every supplement endpoint failed with auth/rate-limit error, surface it so circuit breaker trips.
        let criticalErrors = [air.error, alerts.error, minutelyRes.failureError, indicesRes.failureError]
            .compactMap { $0 }
        if let firstAuthErr = criticalErrors.first(where: { err in
            if case WeatherProviderError.httpStatus(let code) = err {
                return code == 401 || code == 403 || code == 429
            }
            return false
        }) {
            throw firstAuthErr
        }

        let minutelyResp = minutelyRes.successValue ?? nil
        let indicesResp = indicesRes.successValue ?? nil

        let airMapped = QWeatherV7Mapper.mapAir(v1: air.v1, v7: air.v7)
        let mappedAlerts = QWeatherV7Mapper.mapAlerts(v1: alerts.v1, v7: alerts.v7)
        let mappedMinutely = QWeatherV7Mapper.mapMinutely(minutelyResp)
        let mappedIndices = QWeatherV7Mapper.mapIndices(indicesResp)

        var attributions: [String] = []
        attributions.append(contentsOf: air.v1?.metadata?.attributions ?? [])
        attributions.append(contentsOf: air.v7?.refer?.sources ?? [])
        attributions.append(contentsOf: alerts.v1?.metadata?.attributions ?? [])
        attributions.append(contentsOf: alerts.v7?.refer?.sources ?? [])
        attributions.append(contentsOf: minutelyResp?.refer?.sources ?? [])
        attributions.append(contentsOf: indicesResp?.refer?.sources ?? [])
        for refer in [air.v7?.refer, alerts.v7?.refer, minutelyResp?.refer, indicesResp?.refer] {
            attributions.append(contentsOf: refer?.license ?? [])
        }
        let dedupedAttributions = QWeatherV7Mapper.deduplicate(attributions)

        return QWeatherSupplements(
            aqi: airMapped.aqi,
            aqiStandard: airMapped.aqiStandard,
            aqiCategory: airMapped.aqiCategory,
            primaryPollutant: airMapped.primaryPollutant,
            aqiObservedAt: airMapped.aqiObservedAt,
            europeanAqi: airMapped.europeanAqi,
            pm25: airMapped.pm25,
            pm10: airMapped.pm10,
            co: airMapped.co,
            no2: airMapped.no2,
            so2: airMapped.so2,
            o3: airMapped.o3,
            alerts: mappedAlerts,
            minutelySummary: minutelyResp?.summary,
            minutely: mappedMinutely,
            lifestyleIndices: mappedIndices,
            attributions: dedupedAttributions,
            hasAir: airMapped.aqi != nil || airMapped.pm25 != nil,
            alertsFetched: alerts.v1 != nil || alerts.v7 != nil,
            minutelyFetched: minutelyResp != nil,
            indicesFetched: indicesResp != nil,
            warningReason: nil
        )
    }

    // MARK: - Private Network & Fallback Helpers

    private struct AirFetchResult: Sendable {
        var v1: QWeatherAirCurrentResponse?
        var v7: QWeatherV7AirNowResponse?
        var error: Error?
    }

    private struct AlertFetchResult: Sendable {
        var v1: QWeatherAlertResponse?
        var v7: QWeatherV7WarningResponse?
        var error: Error?
    }

    private func fetchHourlyWithFallback(
        host: String,
        location: String,
        lang: String,
        auth: QWeatherAuthHeader
    ) async throws -> QWeatherV7HourlyResponse {
        do {
            return try await getV7Required(
                host: host,
                path: "/v7/weather/72h",
                query: [
                    URLQueryItem(name: "location", value: location),
                    URLQueryItem(name: "lang", value: lang)
                ],
                auth: auth
            )
        } catch WeatherProviderError.httpStatus(let code) where code == 402 || code == 403 {
            return try await getV7Required(
                host: host,
                path: "/v7/weather/24h",
                query: [
                    URLQueryItem(name: "location", value: location),
                    URLQueryItem(name: "lang", value: lang)
                ],
                auth: auth
            )
        }
    }

    private func fetchAirWithFallback(
        host: String,
        latStr: String,
        lonStr: String,
        location: String,
        lang: String,
        auth: QWeatherAuthHeader
    ) async -> AirFetchResult {
        do {
            let v1: QWeatherAirCurrentResponse = try await getRaw(
                host: host,
                path: "/airquality/v1/current/\(latStr)/\(lonStr)",
                query: [URLQueryItem(name: "lang", value: lang)],
                auth: auth
            )
            return AirFetchResult(v1: v1, v7: nil, error: nil)
        } catch WeatherProviderError.httpStatus(let code) where code == 402 || code == 403 || code == 404 {
            do {
                let v7 = try await getV7Optional(
                    host: host,
                    path: "/v7/air/now",
                    query: [
                        URLQueryItem(name: "location", value: location),
                        URLQueryItem(name: "lang", value: lang)
                    ],
                    auth: auth
                ) as QWeatherV7AirNowResponse?
                return AirFetchResult(v1: nil, v7: v7, error: nil)
            } catch {
                return AirFetchResult(v1: nil, v7: nil, error: error)
            }
        } catch {
            return AirFetchResult(v1: nil, v7: nil, error: error)
        }
    }

    private func fetchAlertsWithFallback(
        host: String,
        latStr: String,
        lonStr: String,
        location: String,
        lang: String,
        auth: QWeatherAuthHeader
    ) async -> AlertFetchResult {
        do {
            let v1: QWeatherAlertResponse = try await getRaw(
                host: host,
                path: "/weatheralert/v1/current/\(latStr)/\(lonStr)",
                query: [URLQueryItem(name: "lang", value: lang)],
                auth: auth
            )
            return AlertFetchResult(v1: v1, v7: nil, error: nil)
        } catch WeatherProviderError.httpStatus(let code) where code == 402 || code == 403 || code == 404 {
            do {
                let v7 = try await getV7Optional(
                    host: host,
                    path: "/v7/warning/now",
                    query: [
                        URLQueryItem(name: "location", value: location),
                        URLQueryItem(name: "lang", value: lang)
                    ],
                    auth: auth
                ) as QWeatherV7WarningResponse?
                return AlertFetchResult(v1: nil, v7: v7, error: nil)
            } catch {
                return AlertFetchResult(v1: nil, v7: nil, error: error)
            }
        } catch {
            return AlertFetchResult(v1: nil, v7: nil, error: error)
        }
    }

    private func getV7Required<T: Decodable>(
        host: String,
        path: String,
        query: [URLQueryItem],
        auth: QWeatherAuthHeader
    ) async throws -> T {
        guard let decoded: T = try await getV7Optional(host: host, path: path, query: query, auth: auth) else {
            throw WeatherProviderError.decodingFailed("QWeather returned empty (204) for required endpoint")
        }
        return decoded
    }

    private func getV7Optional<T: Decodable>(
        host: String,
        path: String,
        query: [URLQueryItem],
        auth: QWeatherAuthHeader
    ) async throws -> T? {
        let data = try await performGET(host: host, path: path, query: query, auth: auth)
        if let envelope = try? JSONDecoder().decode(QWeatherV7StatusEnvelope.self, from: data),
           let codeStr = envelope.code {
            if codeStr == "204" {
                return nil
            }
            if codeStr != "200", let numeric = Int(codeStr), numeric >= 400 {
                throw WeatherProviderError.httpStatus(numeric)
            }
        }
        do {
            return try JSONDecoder().decode(T.self, from: data)
        } catch {
            throw WeatherProviderError.decodingFailed("QWeather decode failure on \(path)")
        }
    }

    private func getRaw<T: Decodable>(
        host: String,
        path: String,
        query: [URLQueryItem],
        auth: QWeatherAuthHeader
    ) async throws -> T {
        let data = try await performGET(host: host, path: path, query: query, auth: auth)
        do {
            return try JSONDecoder().decode(T.self, from: data)
        } catch {
            throw WeatherProviderError.decodingFailed("QWeather decode failure on \(path)")
        }
    }

    private func performGET(
        host: String,
        path: String,
        query: [URLQueryItem],
        auth: QWeatherAuthHeader
    ) async throws -> Data {
        var comps = URLComponents()
        comps.scheme = "https"
        comps.host = host
        comps.path = path
        if !query.isEmpty {
            comps.queryItems = query
        }
        guard let url = comps.url else { throw WeatherProviderError.invalidEndpoint }

        var req = URLRequest(url: url, cachePolicy: .useProtocolCachePolicy, timeoutInterval: 12)
        req.httpMethod = "GET"
        req.setValue(auth.headerValue, forHTTPHeaderField: auth.headerName)
        req.setValue("gzip", forHTTPHeaderField: "Accept-Encoding")
        req.setValue("Vernier-iOS/7.1", forHTTPHeaderField: "User-Agent")

        let (data, response) = try await session.data(for: req)
        guard let http = response as? HTTPURLResponse else {
            throw WeatherProviderError.httpStatus(-1)
        }
        guard (200..<300).contains(http.statusCode) else {
            throw WeatherProviderError.httpStatus(http.statusCode)
        }
        return data
    }

    private func captureResult<T: Sendable>(_ work: () async throws -> T) async -> Result<T, Error> {
        do {
            return .success(try await work())
        } catch {
            return .failure(error)
        }
    }

    private static func formatCoordinates(_ city: City) -> (lat: String, lon: String, location: String) {
        let posix = Locale(identifier: "en_US_POSIX")
        let latStr = String(format: "%.2f", locale: posix, city.latitude)
        let lonStr = String(format: "%.2f", locale: posix, city.longitude)
        return (latStr, lonStr, "\(lonStr),\(latStr)")
    }

    private static func diagnosticMessage(forHTTPStatus code: Int) -> String {
        switch code {
        case 401:
            return "认证失败 (HTTP 401)：请检查 API Key、Ed25519 私钥或 Kid/Project ID"
        case 402:
            return "配额受限 (HTTP 402)：当前套餐不支持该接口或额度已耗尽"
        case 403:
            return "访问被拒绝 (HTTP 403)：请检查专属 API Host、权限或凭证绑定"
        case 404:
            return "接口未找到 (HTTP 404)：请检查 API Host 或所选坐标是否支持"
        case 429:
            return "请求过于频繁 (HTTP 429)：已触发限流，请稍后再试"
        default:
            return "服务返回异常状态 (HTTP \(code))"
        }
    }

    private static func diagnosticMessage(forURLError error: URLError) -> String {
        switch error.code {
        case .timedOut:
            return "连接超时，请检查网络状况后重试"
        case .notConnectedToInternet, .networkConnectionLost:
            return "当前无网络连接，请检查网络设置"
        case .cannotFindHost, .dnsLookupFailed, .cannotConnectToHost:
            return "无法连接到和风天气 Host，请核对域名拼写"
        case .secureConnectionFailed, .serverCertificateUntrusted, .serverCertificateHasBadDate:
            return "TLS 安全连接校验失败"
        default:
            return "网络请求异常（URLError \(error.code.rawValue)）"
        }
    }
}

private extension Result {
    var successValue: Success? {
        if case .success(let v) = self { return v }
        return nil
    }

    var failureError: Failure? {
        if case .failure(let e) = self { return e }
        return nil
    }
}

// MARK: - Composite Multi-Provider

struct CompositeWeatherProvider: WeatherProvider {
    let mode: WeatherDataSourceMode
    let openMeteo: OpenMeteoWeatherProvider
    let qweather: QWeatherProvider
    let coordinator: WeatherRequestCoordinator

    init(
        mode: WeatherDataSourceMode,
        openMeteo: OpenMeteoWeatherProvider = OpenMeteoWeatherProvider(),
        qweather: QWeatherProvider = QWeatherProvider(),
        coordinator: WeatherRequestCoordinator = .shared
    ) {
        self.mode = mode
        self.openMeteo = openMeteo
        self.qweather = qweather
        self.coordinator = coordinator
    }

    var id: WeatherProviderId {
        switch mode {
        case .openMeteoOnly, .hybridSupplement:
            return .openMeteo
        case .qweatherPrimary:
            return .qweather
        }
    }

    var isConfigured: Bool {
        switch mode {
        case .openMeteoOnly:
            return true
        case .qweatherPrimary:
            return qweather.isConfigured
        case .hybridSupplement:
            return true
        }
    }

    var capabilities: WeatherProviderCapabilities {
        switch mode {
        case .openMeteoOnly:
            return openMeteo.capabilities
        case .qweatherPrimary:
            return qweather.capabilities
        case .hybridSupplement:
            return openMeteo.capabilities.union(qweather.isConfigured ? qweather.capabilities : [])
        }
    }

    func fetchForecast(for city: City) async throws -> WeatherProviderBundle {
        switch mode {
        case .openMeteoOnly:
            return try await openMeteo.fetchForecast(for: city)

        case .qweatherPrimary:
            guard qweather.isConfigured else {
                return try await fallbackToOpenMeteo(
                    for: city,
                    reason: "和风天气未配置完整凭据，已临时使用 Open-Meteo"
                )
            }
            if let cooldown = await coordinator.circuitCooldown(for: .qweather) {
                return try await fallbackToOpenMeteo(for: city, reason: cooldown.reason)
            }
            do {
                let bundle = try await qweather.fetchForecast(for: city)
                await coordinator.recordSuccess(for: .qweather)
                return bundle
            } catch let error as CancellationError {
                throw error
            } catch {
                await coordinator.recordFailure(error, for: .qweather)
                let reason = "和风天气请求失败（\(Self.shortErrorReason(error))），已临时回退至 Open-Meteo"
                return try await fallbackToOpenMeteo(for: city, reason: reason)
            }

        case .hybridSupplement:
            async let omTask = openMeteo.fetchForecast(for: city)
            let canQueryQW: Bool
            if qweather.isConfigured {
                canQueryQW = await coordinator.circuitCooldown(for: .qweather) == nil
            } else {
                canQueryQW = false
            }
            async let qwTask: Result<QWeatherSupplements, Error>? = captureSupplementsIfEnabled(
                canQueryQW,
                for: city
            )

            let omBundle = try await omTask
            let qwResult = await qwTask

            guard let qwResult else {
                let reason = qweather.isConfigured
                    ? (await coordinator.diagnosticMessage(for: .qweather) ?? "和风天气暂处于退避冷却中")
                    : nil
                let fieldProv = WeatherFieldProvenance(
                    coreForecast: .openMeteo,
                    airQuality: omBundle.forecast.aqi != nil ? .openMeteo : nil,
                    fallbackReason: reason
                )
                return WeatherProviderBundle(
                    forecast: omBundle.forecast,
                    provenance: WeatherDataProvenance(
                        providerId: .openMeteo,
                        displayName: WeatherProviderId.openMeteo.displayName,
                        attributions: omBundle.provenance.attributions,
                        fetchedAt: omBundle.provenance.fetchedAt,
                        validUntil: omBundle.provenance.validUntil,
                        resolutionNote: omBundle.provenance.resolutionNote,
                        fieldProvenance: fieldProv
                    ),
                    alerts: omBundle.alerts,
                    minutely: omBundle.minutely
                )
            }

            switch qwResult {
            case .success(let sup):
                await coordinator.recordSuccess(for: .qweather)
                let om = omBundle.forecast
                let useQWeatherAir = sup.hasAir && sup.aqi != nil
                let mergedForecast = Forecast(
                    fetched: om.fetched,
                    timezone: om.timezone,
                    current: om.current,
                    hours: om.hours,
                    days: om.days,
                    aqi: useQWeatherAir ? sup.aqi : om.aqi,
                    pm25: useQWeatherAir ? (sup.pm25 ?? om.pm25) : om.pm25,
                    pm10: useQWeatherAir ? (sup.pm10 ?? om.pm10) : om.pm10,
                    europeanAqi: om.europeanAqi ?? sup.europeanAqi,
                    co: useQWeatherAir ? (sup.co ?? om.co) : om.co,
                    no2: useQWeatherAir ? (sup.no2 ?? om.no2) : om.no2,
                    so2: useQWeatherAir ? (sup.so2 ?? om.so2) : om.so2,
                    o3: useQWeatherAir ? (sup.o3 ?? om.o3) : om.o3,
                    aqiStandard: useQWeatherAir ? sup.aqiStandard : om.aqiStandard,
                    aqiCategory: useQWeatherAir ? sup.aqiCategory : om.aqiCategory,
                    primaryPollutant: useQWeatherAir ? sup.primaryPollutant : om.primaryPollutant,
                    aqiObservedAt: useQWeatherAir ? sup.aqiObservedAt : om.aqiObservedAt,
                    minutelySummary: sup.minutelySummary,
                    minutely: sup.minutely,
                    lifestyleIndices: sup.lifestyleIndices
                )

                let fieldProv = WeatherFieldProvenance(
                    coreForecast: .openMeteo,
                    airQuality: useQWeatherAir ? .qweather : (om.aqi != nil ? .openMeteo : nil),
                    alerts: sup.alertsFetched ? .qweather : nil,
                    minutely: sup.minutelyFetched ? .qweather : nil,
                    indices: sup.indicesFetched ? .qweather : nil,
                    fallbackReason: sup.warningReason
                )
                let combinedAttributions = QWeatherV7Mapper.deduplicate(
                    omBundle.provenance.attributions + sup.attributions
                )
                return WeatherProviderBundle(
                    forecast: mergedForecast,
                    provenance: WeatherDataProvenance(
                        providerId: .openMeteo,
                        displayName: "Open-Meteo + 和风补充",
                        attributions: combinedAttributions,
                        fetchedAt: omBundle.provenance.fetchedAt,
                        validUntil: omBundle.provenance.validUntil,
                        resolutionNote: "Open-Meteo 核心预报 + 和风天气（预警/分钟级降水/指数/空气质量）",
                        fieldProvenance: fieldProv
                    ),
                    alerts: sup.alerts,
                    minutely: sup.minutely
                )

            case .failure(let error):
                await coordinator.recordFailure(error, for: .qweather)
                let fieldProv = WeatherFieldProvenance(
                    coreForecast: .openMeteo,
                    airQuality: omBundle.forecast.aqi != nil ? .openMeteo : nil,
                    fallbackReason: "和风补充数据获取失败（\(Self.shortErrorReason(error))），仅展示 Open-Meteo"
                )
                return WeatherProviderBundle(
                    forecast: omBundle.forecast,
                    provenance: WeatherDataProvenance(
                        providerId: .openMeteo,
                        displayName: omBundle.provenance.displayName,
                        attributions: omBundle.provenance.attributions,
                        fetchedAt: omBundle.provenance.fetchedAt,
                        validUntil: omBundle.provenance.validUntil,
                        resolutionNote: omBundle.provenance.resolutionNote,
                        fieldProvenance: fieldProv
                    ),
                    alerts: omBundle.alerts,
                    minutely: omBundle.minutely
                )
            }
        }
    }

    func fetchQuickSummary(for city: City) async throws -> CityWeatherSummary {
        switch mode {
        case .openMeteoOnly, .hybridSupplement:
            return try await openMeteo.fetchQuickSummary(for: city)
        case .qweatherPrimary:
            guard qweather.isConfigured, await coordinator.circuitCooldown(for: .qweather) == nil else {
                return try await openMeteo.fetchQuickSummary(for: city)
            }
            do {
                let summary = try await qweather.fetchQuickSummary(for: city)
                await coordinator.recordSuccess(for: .qweather)
                return summary
            } catch let error as CancellationError {
                throw error
            } catch {
                await coordinator.recordFailure(error, for: .qweather)
                return try await openMeteo.fetchQuickSummary(for: city)
            }
        }
    }

    func searchCities(_ query: String) async throws -> [City] {
        switch mode {
        case .openMeteoOnly:
            return try await openMeteo.searchCities(query)
        case .qweatherPrimary, .hybridSupplement:
            guard qweather.isConfigured, await coordinator.circuitCooldown(for: .qweather) == nil else {
                return try await openMeteo.searchCities(query)
            }
            do {
                let results = try await qweather.searchCities(query)
                if !results.isEmpty {
                    return results
                }
                return try await openMeteo.searchCities(query)
            } catch let error as CancellationError {
                throw error
            } catch {
                await coordinator.recordFailure(error, for: .qweather)
                return try await openMeteo.searchCities(query)
            }
        }
    }

    private func captureSupplementsIfEnabled(
        _ enabled: Bool,
        for city: City
    ) async -> Result<QWeatherSupplements, Error>? {
        guard enabled else { return nil }
        do {
            return .success(try await qweather.fetchSupplements(for: city))
        } catch {
            return .failure(error)
        }
    }

    private func fallbackToOpenMeteo(for city: City, reason: String) async throws -> WeatherProviderBundle {
        let omBundle = try await openMeteo.fetchForecast(for: city)
        let fieldProv = WeatherFieldProvenance(
            coreForecast: .openMeteo,
            airQuality: omBundle.forecast.aqi != nil ? .openMeteo : nil,
            fallbackReason: reason
        )
        return WeatherProviderBundle(
            forecast: omBundle.forecast,
            provenance: WeatherDataProvenance(
                providerId: .openMeteo,
                displayName: "\(WeatherProviderId.openMeteo.displayName)（回退）",
                attributions: omBundle.provenance.attributions,
                fetchedAt: omBundle.provenance.fetchedAt,
                validUntil: omBundle.provenance.validUntil,
                resolutionNote: "已回退至 Open-Meteo 数值预报",
                fieldProvenance: fieldProv
            ),
            alerts: omBundle.alerts,
            minutely: omBundle.minutely
        )
    }

    private static func shortErrorReason(_ error: Error) -> String {
        if case WeatherProviderError.httpStatus(let code) = error {
            return "HTTP \(code)"
        }
        if let urlErr = error as? URLError {
            return "网络 \(urlErr.code.rawValue)"
        }
        return "请求异常"
    }
}

// MARK: - QWeather v1 Official DTOs (Preserved for compatibility & Air/Alert v1)

struct QWeatherMetadata: Decodable, Sendable {
    let tag: String?
    let attributions: [String]?
}

struct QWeatherValueUnit: Decodable, Sendable {
    let value: Double?
    let unit: String?
}

struct QWeatherCondition: Decodable, Sendable {
    let text: String?
    let code: String?
}

struct QWeatherWind: Decodable, Sendable {
    struct Direction: Decodable, Sendable {
        let degree: Double?
        let compass: String?
    }
    let direction: Direction?
    let speed: QWeatherValueUnit?
    let scale: Int?
}

struct QWeatherPrecipitation: Decodable, Sendable {
    let amount: QWeatherValueUnit?
    let intensity: QWeatherValueUnit?
    let probability: Double?
    let type: String?
}

struct QWeatherCurrentResponse: Decodable, Sendable {
    let metadata: QWeatherMetadata?
    let validTime: String?
    let condition: QWeatherCondition?
    let temperature: QWeatherValueUnit?
    let feelsLike: QWeatherValueUnit?
    let humidity: Double?
    let wind: QWeatherWind?
    let windGust: QWeatherValueUnit?
    let precipitation: QWeatherPrecipitation?
    let pressure: QWeatherValueUnit?
    let visibility: QWeatherValueUnit?
    let dewPoint: QWeatherValueUnit?
    let cloudCover: Double?
    let uvIndex: Double?
}

struct QWeatherHourlyResponse: Decodable, Sendable {
    struct Hour: Decodable, Sendable {
        let forecastTime: String?
        let condition: QWeatherCondition?
        let temperature: QWeatherValueUnit?
        let feelsLike: QWeatherValueUnit?
        let humidity: Double?
        let wind: QWeatherWind?
        let windGust: QWeatherValueUnit?
        let precipitation: QWeatherPrecipitation?
        let pressure: QWeatherValueUnit?
        let visibility: QWeatherValueUnit?
        let dewPoint: QWeatherValueUnit?
        let cloudCover: Double?
        let uvIndex: Double?
    }
    let metadata: QWeatherMetadata?
    let hours: [Hour]
}

struct QWeatherDailyResponse: Decodable, Sendable {
    struct Astro: Decodable, Sendable {
        let sunrise: String?
        let sunset: String?
        let moonrise: String?
        let moonset: String?
        let moonPhase: String?
    }
    struct HalfDay: Decodable, Sendable {
        let condition: QWeatherCondition?
        let precipitation: QWeatherPrecipitation?
        let wind: QWeatherWind?
        let windGustMax: QWeatherValueUnit?
        let cloudCover: Double?
        let humidity: Double?
    }
    struct Day: Decodable, Sendable {
        let forecastStartTime: String?
        let astro: Astro?
        let temperatureMax: QWeatherValueUnit?
        let temperatureMin: QWeatherValueUnit?
        let uvIndexMax: Double?
        let daytime: HalfDay?
        let nighttime: HalfDay?
    }
    let metadata: QWeatherMetadata?
    let days: [Day]
}

struct QWeatherAirCurrentResponse: Decodable, Sendable {
    struct PrimaryPollutant: Decodable, Sendable {
        let code: String?
        let name: String?
        let fullName: String?
    }
    struct IndexItem: Decodable, Sendable {
        let code: String?
        let name: String?
        let aqi: Double?
        let category: String?
        let primaryPollutant: PrimaryPollutant?
    }
    struct Pollutant: Decodable, Sendable {
        let code: String?
        let concentration: QWeatherValueUnit?
    }
    let metadata: QWeatherMetadata?
    let indexes: [IndexItem]?
    let pollutants: [Pollutant]?
}

struct QWeatherAlertResponse: Decodable, Sendable {
    struct Alert: Decodable, Sendable {
        let id: String?
        let headline: String?
        let severity: String?
        let eventType: QWeatherCondition?
        let description: String?
        let issuedTime: String?
        let expireTime: String?
        let senderName: String?
    }
    let metadata: QWeatherMetadata?
    let alerts: [Alert]?
}

// MARK: - QWeather v7 & GeoAPI DTOs

private struct QWeatherV7StatusEnvelope: Decodable {
    let code: String?
}

struct QWeatherV7Refer: Decodable, Sendable {
    let sources: [String]?
    let license: [String]?
}

struct QWeatherV7NowResponse: Decodable, Sendable {
    struct Now: Decodable, Sendable {
        let obsTime: String?
        let temp: String?
        let feelsLike: String?
        let icon: String?
        let text: String?
        let wind360: String?
        let windDir: String?
        let windScale: String?
        let windSpeed: String?
        let humidity: String?
        let precip: String?
        let pressure: String?
        let vis: String?
        let cloud: String?
        let dew: String?
    }
    let code: String?
    let updateTime: String?
    let fxLink: String?
    let now: Now?
    let refer: QWeatherV7Refer?
}

struct QWeatherV7HourlyResponse: Decodable, Sendable {
    struct Hour: Decodable, Sendable {
        let fxTime: String?
        let temp: String?
        let icon: String?
        let text: String?
        let wind360: String?
        let windDir: String?
        let windScale: String?
        let windSpeed: String?
        let humidity: String?
        let pop: String?
        let precip: String?
        let pressure: String?
        let cloud: String?
        let dew: String?
        let vis: String?
    }
    let code: String?
    let updateTime: String?
    let fxLink: String?
    let hourly: [Hour]?
    let refer: QWeatherV7Refer?
}

struct QWeatherV7DailyResponse: Decodable, Sendable {
    struct Day: Decodable, Sendable {
        let fxDate: String?
        let sunrise: String?
        let sunset: String?
        let moonrise: String?
        let moonset: String?
        let moonPhase: String?
        let moonPhaseIcon: String?
        let tempMax: String?
        let tempMin: String?
        let iconDay: String?
        let textDay: String?
        let iconNight: String?
        let textNight: String?
        let wind360Day: String?
        let windDirDay: String?
        let windScaleDay: String?
        let windSpeedDay: String?
        let humidity: String?
        let precip: String?
        let pressure: String?
        let vis: String?
        let cloud: String?
        let uvIndex: String?
    }
    let code: String?
    let updateTime: String?
    let fxLink: String?
    let daily: [Day]?
    let refer: QWeatherV7Refer?
}

struct QWeatherV7AirNowResponse: Decodable, Sendable {
    struct Now: Decodable, Sendable {
        let pubTime: String?
        let aqi: String?
        let level: String?
        let category: String?
        let primary: String?
        let pm10: String?
        let pm2p5: String?
        let no2: String?
        let so2: String?
        let co: String?
        let o3: String?
    }
    let code: String?
    let updateTime: String?
    let fxLink: String?
    let now: Now?
    let refer: QWeatherV7Refer?
}

struct QWeatherV7WarningResponse: Decodable, Sendable {
    struct Warning: Decodable, Sendable {
        let id: String?
        let sender: String?
        let pubTime: String?
        let title: String?
        let startTime: String?
        let endTime: String?
        let status: String?
        let level: String?
        let severity: String?
        let severityColor: String?
        let type: String?
        let typeName: String?
        let text: String?
    }
    let code: String?
    let updateTime: String?
    let fxLink: String?
    let warning: [Warning]?
    let refer: QWeatherV7Refer?
}

struct QWeatherV7MinutelyResponse: Decodable, Sendable {
    struct Point: Decodable, Sendable {
        let fxTime: String?
        let precip: String?
        let type: String?
    }
    let code: String?
    let updateTime: String?
    let fxLink: String?
    let summary: String?
    let minutely: [Point]?
    let refer: QWeatherV7Refer?
}

struct QWeatherV7IndicesResponse: Decodable, Sendable {
    struct DailyIndex: Decodable, Sendable {
        let date: String?
        let type: String?
        let name: String?
        let level: String?
        let category: String?
        let text: String?
    }
    let code: String?
    let updateTime: String?
    let fxLink: String?
    let daily: [DailyIndex]?
    let refer: QWeatherV7Refer?
}

struct QWeatherGeoLookupResponse: Decodable, Sendable {
    struct Location: Decodable, Sendable {
        let name: String?
        let id: String?
        let lat: String?
        let lon: String?
        let adm2: String?
        let adm1: String?
        let country: String?
        let tz: String?
        let utcOffset: String?
        let type: String?
    }
    let code: String?
    let location: [Location]?
    let refer: QWeatherV7Refer?
}

// MARK: - QWeather v7 -> Vernier Domain Mapper

enum QWeatherV7Mapper {
    struct MappedAir: Sendable {
        let aqi: Int?
        let aqiStandard: String?
        let aqiCategory: String?
        let primaryPollutant: String?
        let aqiObservedAt: Date?
        let europeanAqi: Int?
        let pm25: Double?
        let pm10: Double?
        let co: Double?
        let no2: Double?
        let so2: Double?
        let o3: Double?
    }

    static func mapToBundle(
        now: QWeatherV7NowResponse,
        hourly: QWeatherV7HourlyResponse,
        daily: QWeatherV7DailyResponse,
        airV1: QWeatherAirCurrentResponse? = nil,
        airV7: QWeatherV7AirNowResponse? = nil,
        alertsV1: QWeatherAlertResponse? = nil,
        alertsV7: QWeatherV7WarningResponse? = nil,
        minutely: QWeatherV7MinutelyResponse? = nil,
        indices: QWeatherV7IndicesResponse? = nil,
        timezoneIdentifier: String = "Asia/Shanghai",
        referenceDate: Date = Date()
    ) throws -> WeatherProviderBundle {
        let zone = TimeZone(identifier: timezoneIdentifier) ?? TimeZone(identifier: "Asia/Shanghai")!
        guard let nowBody = now.now else {
            throw WeatherProviderError.decodingFailed("QWeather v7 missing now object")
        }
        guard let currentTemp = parseDouble(nowBody.temp) else {
            throw WeatherProviderError.decodingFailed("QWeather v7 missing current temp")
        }
        guard let rawDays = daily.daily, !rawDays.isEmpty else {
            throw WeatherProviderError.decodingFailed("QWeather v7 daily forecast is empty")
        }
        guard let rawHours = hourly.hourly, !rawHours.isEmpty else {
            throw WeatherProviderError.decodingFailed("QWeather v7 hourly forecast is empty")
        }

        let currentDate = parseISO8601(nowBody.obsTime ?? now.updateTime) ?? referenceDate

        let days: [DayForecast] = rawDays.compactMap { d in
            guard let fxDate = d.fxDate, let dayDate = parseLocalDate(fxDate, zone: zone) else {
                return nil
            }
            let sunrise = parseLocalDateTime(fxDate: fxDate, clockOrISO: d.sunrise, zone: zone)
            let sunset = parseLocalDateTime(fxDate: fxDate, clockOrISO: d.sunset, zone: zone)
            let moonrise = parseLocalDateTime(fxDate: fxDate, clockOrISO: d.moonrise, zone: zone)
            let moonset = parseLocalDateTime(fxDate: fxDate, clockOrISO: d.moonset, zone: zone)
            let wmo = QWeatherMapper.mapQWeatherCodeToWMO(d.iconDay ?? d.iconNight)
            let precip = parseDouble(d.precip)
            return DayForecast(
                time: dayDate,
                sunrise: sunrise,
                sunset: sunset,
                high: parseDouble(d.tempMax),
                low: parseDouble(d.tempMin),
                code: wmo,
                rainChanceMax: nil,
                rainSum: precip,
                uvMax: parseDouble(d.uvIndex),
                windMax: parseDouble(d.windSpeedDay),
                snowfallSum: isSnowIcon(d.iconDay) ? precip : nil,
                precipitationHours: nil,
                windGustsMax: nil,
                moonPhaseName: nonEmpty(d.moonPhase),
                moonrise: moonrise,
                moonset: moonset
            )
        }
        guard !days.isEmpty else {
            throw WeatherProviderError.decodingFailed("QWeather v7 has no valid daily entries")
        }

        let currentPrecip = parseDouble(nowBody.precip)
        let currentDayFlag = inferIsDay(
            at: currentDate,
            days: days,
            conditionCode: nowBody.icon,
            zone: zone
        )
        let currentReading = Reading(
            time: currentDate,
            temperature: currentTemp,
            feelsLike: parseDouble(nowBody.feelsLike),
            humidity: parseInt(nowBody.humidity),
            wind: parseDouble(nowBody.windSpeed),
            code: QWeatherMapper.mapQWeatherCodeToWMO(nowBody.icon),
            day: currentDayFlag,
            rainChance: nil,
            rain: currentPrecip,
            uv: nil,
            windDirection: parseDouble(nowBody.wind360),
            pressure: parseDouble(nowBody.pressure),
            visibility: parseDouble(nowBody.vis).map { $0 * 1000.0 },
            dewPoint: parseDouble(nowBody.dew),
            windGusts: nil,
            cloudCover: parseInt(nowBody.cloud),
            snowfall: isSnowIcon(nowBody.icon) ? currentPrecip : nil,
            shortwave: nil,
            precipType: inferPrecipType(icon: nowBody.icon, precip: currentPrecip)
        )

        let hours: [Reading] = rawHours.compactMap { h in
            guard let time = parseISO8601(h.fxTime),
                  let temp = parseDouble(h.temp) else {
                return nil
            }
            let precip = parseDouble(h.precip)
            let isDay = inferIsDay(
                at: time,
                days: days,
                conditionCode: h.icon,
                zone: zone
            )
            return Reading(
                time: time,
                temperature: temp,
                feelsLike: nil,
                humidity: parseInt(h.humidity),
                wind: parseDouble(h.windSpeed),
                code: QWeatherMapper.mapQWeatherCodeToWMO(h.icon),
                day: isDay,
                rainChance: parseInt(h.pop),
                rain: precip,
                uv: nil,
                windDirection: parseDouble(h.wind360),
                pressure: parseDouble(h.pressure),
                visibility: parseDouble(h.vis).map { $0 * 1000.0 },
                dewPoint: parseDouble(h.dew),
                windGusts: nil,
                cloudCover: parseInt(h.cloud),
                snowfall: isSnowIcon(h.icon) ? precip : nil,
                shortwave: nil,
                precipType: inferPrecipType(icon: h.icon, precip: precip)
            )
        }
        guard !hours.isEmpty else {
            throw WeatherProviderError.decodingFailed("QWeather v7 has no valid hourly entries")
        }

        let mappedAir = mapAir(v1: airV1, v7: airV7)
        let mappedAlerts = mapAlerts(v1: alertsV1, v7: alertsV7)
        let mappedMinutely = mapMinutely(minutely)
        let mappedIndices = mapIndices(indices)

        let forecast = Forecast(
            fetched: referenceDate,
            timezone: zone.identifier,
            current: currentReading,
            hours: hours,
            days: days,
            aqi: mappedAir.aqi,
            pm25: mappedAir.pm25,
            pm10: mappedAir.pm10,
            europeanAqi: mappedAir.europeanAqi,
            co: mappedAir.co,
            no2: mappedAir.no2,
            so2: mappedAir.so2,
            o3: mappedAir.o3,
            aqiStandard: mappedAir.aqiStandard,
            aqiCategory: mappedAir.aqiCategory,
            primaryPollutant: mappedAir.primaryPollutant,
            aqiObservedAt: mappedAir.aqiObservedAt,
            minutelySummary: nonEmpty(minutely?.summary),
            minutely: mappedMinutely,
            lifestyleIndices: mappedIndices
        )

        var rawAttributions: [String] = []
        let refers = [now.refer, hourly.refer, daily.refer, airV7?.refer, alertsV7?.refer,
                      minutely?.refer, indices?.refer]
        for refer in refers {
            rawAttributions.append(contentsOf: refer?.sources ?? [])
            rawAttributions.append(contentsOf: refer?.license ?? [])
        }
        for link in [now.fxLink, hourly.fxLink, daily.fxLink, airV7?.fxLink, alertsV7?.fxLink,
                     minutely?.fxLink, indices?.fxLink] {
            if let fx = nonEmpty(link), fx.hasPrefix("https://") { rawAttributions.append(fx) }
        }
        rawAttributions.append(contentsOf: airV1?.metadata?.attributions ?? [])
        rawAttributions.append(contentsOf: alertsV1?.metadata?.attributions ?? [])
        let attributions = deduplicate(rawAttributions)
        let finalAttributions = attributions.isEmpty ? ["https://dev.qweather.com/"] : attributions

        let hasAir = mappedAir.aqi != nil || mappedAir.pm25 != nil
        let fieldProv = WeatherFieldProvenance(
            coreForecast: .qweather,
            airQuality: hasAir ? .qweather : nil,
            alerts: (alertsV1 != nil || alertsV7 != nil) ? .qweather : nil,
            minutely: minutely != nil ? .qweather : nil,
            indices: indices != nil ? .qweather : nil,
            fallbackReason: nil
        )
        let provenance = WeatherDataProvenance(
            providerId: .qweather,
            displayName: WeatherProviderId.qweather.displayName,
            attributions: finalAttributions,
            fetchedAt: referenceDate,
            validUntil: referenceDate.addingTimeInterval(15 * 60),
            resolutionNote: "和风天气 QWeather v7 实况与预报",
            fieldProvenance: fieldProv
        )

        return WeatherProviderBundle(
            forecast: forecast,
            provenance: provenance,
            alerts: mappedAlerts,
            minutely: mappedMinutely
        )
    }

    static func mapAir(
        v1: QWeatherAirCurrentResponse?,
        v7: QWeatherV7AirNowResponse?
    ) -> MappedAir {
        if let v1 {
            let cn = v1.indexes?.first(where: { $0.code == "cn-mee" })
            let us = v1.indexes?.first(where: { $0.code == "us-epa" })
            let qaqi = v1.indexes?.first(where: { $0.code == "qaqi" })
            let eu = v1.indexes?.first(where: { $0.code == "eu-eea" })

            let chosen: (item: QWeatherAirCurrentResponse.IndexItem, standard: String)?
            if let cn, cn.aqi != nil {
                chosen = (cn, "CN AQI")
            } else if let us, us.aqi != nil {
                chosen = (us, "US AQI")
            } else if let qaqi, qaqi.aqi != nil {
                chosen = (qaqi, "QAQI")
            } else {
                chosen = nil
            }

            return MappedAir(
                aqi: chosen?.item.aqi.map { Int($0.rounded()) },
                aqiStandard: chosen?.standard,
                aqiCategory: nonEmpty(chosen?.item.category),
                primaryPollutant: nonEmpty(chosen?.item.primaryPollutant?.name ?? chosen?.item.primaryPollutant?.code),
                aqiObservedAt: nil,
                europeanAqi: eu?.aqi.map { Int($0.rounded()) },
                pm25: pollutantValue(v1.pollutants, code: "pm2p5"),
                pm10: pollutantValue(v1.pollutants, code: "pm10"),
                co: pollutantValue(v1.pollutants, code: "co"),
                no2: pollutantValue(v1.pollutants, code: "no2"),
                so2: pollutantValue(v1.pollutants, code: "so2"),
                o3: pollutantValue(v1.pollutants, code: "o3")
            )
        }

        if let now = v7?.now {
            let primaryRaw = nonEmpty(now.primary)
            let primary = (primaryRaw?.uppercased() == "NA") ? nil : primaryRaw
            let aqiVal = parseInt(now.aqi)
            return MappedAir(
                aqi: aqiVal,
                aqiStandard: aqiVal != nil ? "CN AQI" : nil,
                aqiCategory: nonEmpty(now.category),
                primaryPollutant: primary,
                aqiObservedAt: parseISO8601(now.pubTime),
                europeanAqi: nil,
                pm25: parseDouble(now.pm2p5),
                pm10: parseDouble(now.pm10),
                co: parseDouble(now.co),
                no2: parseDouble(now.no2),
                so2: parseDouble(now.so2),
                o3: parseDouble(now.o3)
            )
        }

        return MappedAir(
            aqi: nil,
            aqiStandard: nil,
            aqiCategory: nil,
            primaryPollutant: nil,
            aqiObservedAt: nil,
            europeanAqi: nil,
            pm25: nil,
            pm10: nil,
            co: nil,
            no2: nil,
            so2: nil,
            o3: nil
        )
    }

    static func mapAlerts(
        v1: QWeatherAlertResponse?,
        v7: QWeatherV7WarningResponse?
    ) -> [WeatherAlertItem] {
        if let v1Alerts = v1?.alerts {
            return v1Alerts.compactMap { a in
                guard let headline = nonEmpty(a.headline) else { return nil }
                return WeatherAlertItem(
                    id: nonEmpty(a.id) ?? UUID().uuidString,
                    headline: headline,
                    severity: nonEmpty(a.severity),
                    eventType: nonEmpty(a.eventType?.text),
                    description: nonEmpty(a.description),
                    issuedAt: parseISO8601(a.issuedTime),
                    expiresAt: parseISO8601(a.expireTime),
                    senderName: nonEmpty(a.senderName)
                )
            }
        }
        if let v7Warnings = v7?.warning {
            return v7Warnings.compactMap { w in
                guard let headline = nonEmpty(w.title) else { return nil }
                return WeatherAlertItem(
                    id: nonEmpty(w.id) ?? UUID().uuidString,
                    headline: headline,
                    severity: nonEmpty(w.severity) ?? nonEmpty(w.level),
                    eventType: nonEmpty(w.typeName),
                    description: nonEmpty(w.text),
                    issuedAt: parseISO8601(w.pubTime ?? w.startTime),
                    expiresAt: parseISO8601(w.endTime),
                    senderName: nonEmpty(w.sender)
                )
            }
        }
        return []
    }

    static func mapMinutely(_ response: QWeatherV7MinutelyResponse?) -> [MinutelyPrecipitationPoint] {
        guard let list = response?.minutely else { return [] }
        return list.compactMap { point in
            guard let t = parseISO8601(point.fxTime),
                  let precip = parseDouble(point.precip) else {
                return nil
            }
            return MinutelyPrecipitationPoint(
                time: t,
                precipMm: precip,
                type: nonEmpty(point.type)
            )
        }
    }

    static func mapIndices(_ response: QWeatherV7IndicesResponse?) -> [LifestyleIndexItem] {
        guard let list = response?.daily else { return [] }
        return list.compactMap { item in
            guard let type = nonEmpty(item.type),
                  let name = nonEmpty(item.name),
                  let level = nonEmpty(item.level),
                  let category = nonEmpty(item.category) else {
                return nil
            }
            return LifestyleIndexItem(
                type: type,
                name: name,
                level: level,
                category: category,
                text: item.text?.trimmingCharacters(in: .whitespacesAndNewlines) ?? ""
            )
        }
    }

    static func parseDouble(_ raw: String?) -> Double? {
        guard let s = raw?.trimmingCharacters(in: .whitespacesAndNewlines),
              !s.isEmpty,
              let value = Double(s),
              value.isFinite else {
            return nil
        }
        return value
    }

    static func parseInt(_ raw: String?) -> Int? {
        guard let s = raw?.trimmingCharacters(in: .whitespacesAndNewlines),
              !s.isEmpty else {
            return nil
        }
        if let intVal = Int(s) { return intVal }
        if let dblVal = Double(s), dblVal.isFinite { return Int(dblVal.rounded()) }
        return nil
    }

    static func parseISO8601(_ raw: String?) -> Date? {
        guard let raw = nonEmpty(raw) else { return nil }
        let fmt = ISO8601DateFormatter()
        fmt.formatOptions = [.withInternetDateTime, .withFractionalSeconds]
        if let d = fmt.date(from: raw) { return d }
        fmt.formatOptions = [.withInternetDateTime]
        if let d = fmt.date(from: raw) { return d }
        // QWeather fxTime may omit seconds (e.g. "2026-06-01T13:00+08:00");
        // ISO8601DateFormatter rejects that form, so accept it explicitly.
        let plain = DateFormatter()
        plain.locale = Locale(identifier: "en_US_POSIX")
        plain.timeZone = TimeZone(secondsFromGMT: 0)
        plain.dateFormat = "yyyy-MM-dd'T'HH:mmXXXXX"
        return plain.date(from: raw)
    }

    static func parseLocalDate(_ fxDate: String, zone: TimeZone) -> Date? {
        let parts = fxDate.trimmingCharacters(in: .whitespacesAndNewlines).split(separator: "-")
        guard parts.count == 3,
              let year = Int(parts[0]),
              let month = Int(parts[1]),
              let day = Int(parts[2]) else {
            return parseISO8601(fxDate)
        }
        var cal = Calendar(identifier: .gregorian)
        cal.timeZone = zone
        return cal.date(from: DateComponents(timeZone: zone, year: year, month: month, day: day))
    }

    static func parseLocalDateTime(fxDate: String, clockOrISO: String?, zone: TimeZone) -> Date? {
        guard let raw = nonEmpty(clockOrISO) else { return nil }
        if raw.contains("T") {
            return parseISO8601(raw)
        }
        let dateParts = fxDate.trimmingCharacters(in: .whitespacesAndNewlines).split(separator: "-")
        let clockParts = raw.split(separator: ":")
        guard dateParts.count == 3, clockParts.count >= 2,
              let year = Int(dateParts[0]),
              let month = Int(dateParts[1]),
              let day = Int(dateParts[2]),
              let hour = Int(clockParts[0]),
              let minute = Int(clockParts[1]) else {
            return nil
        }
        var cal = Calendar(identifier: .gregorian)
        cal.timeZone = zone
        return cal.date(from: DateComponents(
            timeZone: zone,
            year: year,
            month: month,
            day: day,
            hour: hour,
            minute: minute
        ))
    }

    static func inferIsDay(
        at date: Date,
        days: [DayForecast],
        conditionCode: String?,
        zone: TimeZone
    ) -> Bool {
        if let raw = conditionCode, let n = Int(raw) {
            if (150...153).contains(n) || n == 350 || n == 351 || n == 456 || n == 457 {
                return false
            }
            if (100...103).contains(n) {
                return true
            }
        }
        var cal = Calendar(identifier: .gregorian)
        cal.timeZone = zone
        if let match = days.first(where: { cal.isDate($0.time, inSameDayAs: date) }),
           let sr = match.sunrise,
           let ss = match.sunset {
            return date >= sr && date < ss
        }
        if let match = days.first(where: { d in
            guard let sr = d.sunrise else { return false }
            return abs(sr.timeIntervalSince(date)) < 86_400
        }), let sr = match.sunrise, let ss = match.sunset {
            return date >= sr && date < ss
        }
        let hour = cal.component(.hour, from: date)
        return (6..<18).contains(hour)
    }

    static func deduplicate(_ items: [String]) -> [String] {
        var seen: Set<String> = []
        var result: [String] = []
        for item in items {
            let trimmed = item.trimmingCharacters(in: .whitespacesAndNewlines)
            guard !trimmed.isEmpty, !seen.contains(item) else { continue }
            seen.insert(item)
            result.append(item)
        }
        return result
    }

    private static func pollutantValue(_ list: [QWeatherAirCurrentResponse.Pollutant]?, code: String) -> Double? {
        list?.first(where: { $0.code?.lowercased() == code })?.concentration?.value
    }

    private static func nonEmpty(_ s: String?) -> String? {
        guard let trimmed = s?.trimmingCharacters(in: .whitespacesAndNewlines), !trimmed.isEmpty else {
            return nil
        }
        return trimmed
    }

    private static func isSnowIcon(_ icon: String?) -> Bool {
        guard let icon, let n = Int(icon) else { return false }
        return (400...499).contains(n)
    }

    private static func inferPrecipType(icon: String?, precip: Double?) -> String? {
        guard let icon, let n = Int(icon) else { return nil }
        if (400...499).contains(n) {
            return (n == 404 || n == 405 || n == 406 || n == 456) ? "sleet" : "snow"
        }
        if (300...399).contains(n), (precip ?? 0) > 0 {
            return "rain"
        }
        return nil
    }
}

// MARK: - QWeather v1 -> Vernier Domain Mapper (Preserved)

enum QWeatherMapper {
    static func mapToBundle(
        current: QWeatherCurrentResponse,
        hourly: QWeatherHourlyResponse,
        daily: QWeatherDailyResponse,
        air: QWeatherAirCurrentResponse? = nil,
        alerts: QWeatherAlertResponse? = nil,
        timezoneIdentifier: String = "Asia/Shanghai",
        now: Date = Date()
    ) throws -> WeatherProviderBundle {
        let currentDate = parseISO8601(current.validTime) ?? now
        let currentTemp = try requiredFinite(current.temperature?.value, field: "current.temperature")
        let currentFeels = try requiredFinite(current.feelsLike?.value, field: "current.feelsLike")
        let currentWind = try requiredFinite(convertSpeedToKmh(current.wind?.speed), field: "current.wind.speed")
        guard !hourly.hours.isEmpty else {
            throw WeatherProviderError.decodingFailed("QWeather hourly forecast is empty")
        }
        guard !daily.days.isEmpty else {
            throw WeatherProviderError.decodingFailed("QWeather daily forecast is empty")
        }
        for day in daily.days {
            _ = try requiredFinite(day.temperatureMax?.value, field: "daily.temperatureMax")
            _ = try requiredFinite(day.temperatureMin?.value, field: "daily.temperatureMin")
        }
        let days = daily.days.map { day -> DayForecast in
            let start = parseISO8601(day.forecastStartTime) ?? currentDate
            let sunrise = parseISO8601(day.astro?.sunrise)
            let sunset = parseISO8601(day.astro?.sunset)
            let moonrise = parseISO8601(day.astro?.moonrise)
            let moonset = parseISO8601(day.astro?.moonset)
            let wmo = mapQWeatherCodeToWMO(day.daytime?.condition?.code)
            let rainProb = day.daytime?.precipitation?.probability.map { Int(($0 * 100.0).rounded()) }
            let windMaxKmh = convertSpeedToKmh(day.daytime?.wind?.speed)
            let gustMaxKmh = convertSpeedToKmh(day.daytime?.windGustMax)
            return DayForecast(
                time: start,
                sunrise: sunrise,
                sunset: sunset,
                high: day.temperatureMax?.value,
                low: day.temperatureMin?.value,
                code: wmo,
                rainChanceMax: rainProb,
                rainSum: day.daytime?.precipitation?.amount?.value,
                uvMax: day.uvIndexMax,
                windMax: windMaxKmh,
                snowfallSum: day.daytime?.precipitation?.type == "snow" ? day.daytime?.precipitation?.amount?.value : nil,
                precipitationHours: nil,
                windGustsMax: gustMaxKmh,
                moonPhaseName: day.astro?.moonPhase,
                moonrise: moonrise,
                moonset: moonset
            )
        }

        let currentDayFlag = inferIsDay(at: currentDate, days: days, conditionCode: current.condition?.code)
        let currentReading = Reading(
            time: currentDate,
            temperature: currentTemp,
            feelsLike: currentFeels,
            humidity: current.humidity.map { Int(($0 * 100.0).rounded()) },
            wind: currentWind,
            code: mapQWeatherCodeToWMO(current.condition?.code),
            day: currentDayFlag,
            rainChance: current.precipitation?.probability.map { Int(($0 * 100.0).rounded()) },
            rain: current.precipitation?.amount?.value,
            uv: current.uvIndex,
            windDirection: current.wind?.direction?.degree,
            pressure: current.pressure?.value,
            visibility: current.visibility?.value,
            dewPoint: current.dewPoint?.value,
            windGusts: convertSpeedToKmh(current.windGust),
            cloudCover: current.cloudCover.map { Int(($0 * 100.0).rounded()) },
            snowfall: current.precipitation?.type == "snow" ? current.precipitation?.amount?.value : nil,
            shortwave: nil,
            precipType: current.precipitation?.type
        )

        let hours = hourly.hours.compactMap { h -> Reading? in
            guard let t = parseISO8601(h.forecastTime),
                  let temp = h.temperature?.value, temp.isFinite else { return nil }
            let isDay = inferIsDay(at: t, days: days, conditionCode: h.condition?.code)
            return Reading(
                time: t,
                temperature: temp,
                feelsLike: h.feelsLike?.value,
                humidity: h.humidity.map { Int(($0 * 100.0).rounded()) },
                wind: convertSpeedToKmh(h.wind?.speed),
                code: mapQWeatherCodeToWMO(h.condition?.code),
                day: isDay,
                rainChance: h.precipitation?.probability.map { Int(($0 * 100.0).rounded()) },
                rain: h.precipitation?.amount?.value,
                uv: h.uvIndex,
                windDirection: h.wind?.direction?.degree,
                pressure: h.pressure?.value,
                visibility: h.visibility?.value,
                dewPoint: h.dewPoint?.value,
                windGusts: convertSpeedToKmh(h.windGust),
                cloudCover: h.cloudCover.map { Int(($0 * 100.0).rounded()) },
                snowfall: h.precipitation?.type == "snow" ? h.precipitation?.amount?.value : nil,
                shortwave: nil,
                precipType: h.precipitation?.type
            )
        }

        guard !hours.isEmpty else {
            throw WeatherProviderError.decodingFailed("QWeather has no valid hourly readings")
        }
        let usAqi = air?.indexes?.first(where: { $0.code == "us-epa" })?.aqi.map { Int($0.rounded()) }
        let euAqi = air?.indexes?.first(where: { $0.code == "eu-eea" })?.aqi.map { Int($0.rounded()) }
        let pm25 = pollutantValue(air?.pollutants, code: "pm2p5")
        let pm10 = pollutantValue(air?.pollutants, code: "pm10")
        let co = pollutantValue(air?.pollutants, code: "co")
        let no2 = pollutantValue(air?.pollutants, code: "no2")
        let so2 = pollutantValue(air?.pollutants, code: "so2")
        let o3 = pollutantValue(air?.pollutants, code: "o3")

        let forecast = Forecast(
            fetched: now,
            timezone: timezoneIdentifier,
            current: currentReading,
            hours: hours,
            days: days,
            aqi: usAqi,
            pm25: pm25,
            pm10: pm10,
            europeanAqi: euAqi,
            co: co,
            no2: no2,
            so2: so2,
            o3: o3,
            aqiStandard: usAqi != nil ? "US AQI" : nil
        )

        let mappedAlerts: [WeatherAlertItem] = (alerts?.alerts ?? []).compactMap { a in
            guard let headline = a.headline, !headline.isEmpty else { return nil }
            return WeatherAlertItem(
                id: a.id ?? UUID().uuidString,
                headline: headline,
                severity: a.severity,
                eventType: a.eventType?.text,
                description: a.description,
                issuedAt: parseISO8601(a.issuedTime),
                expiresAt: parseISO8601(a.expireTime),
                senderName: a.senderName
            )
        }

        var entries: [String] = []
        for metadata in [current.metadata, hourly.metadata, daily.metadata, air?.metadata, alerts?.metadata] {
            entries.append(contentsOf: metadata?.attributions ?? [])
        }
        let complete = QWeatherV7Mapper.deduplicate(entries)
        let attributions = complete.isEmpty ? ["https://dev.qweather.com/"] : complete
        let provenance = WeatherDataProvenance(
            providerId: .qweather,
            displayName: WeatherProviderId.qweather.displayName,
            attributions: attributions,
            fetchedAt: now,
            validUntil: now.addingTimeInterval(15 * 60),
            resolutionNote: "QWeather; resolution depends on product and location"
        )
        return WeatherProviderBundle(forecast: forecast, provenance: provenance, alerts: mappedAlerts)
    }

    /// Maps official QWeather condition codes (100–515) to WMO 4677 codes used by Vernier's rendering & advisory engine.
    static func mapQWeatherCodeToWMO(_ code: String?) -> Int? {
        guard let raw = code, let n = Int(raw) else { return nil }
        switch n {
        case 100, 150: return 0           // Clear day / night
        case 102: return 1                // Few clouds
        case 101, 103, 151, 152, 153: return 2 // Partly cloudy
        case 104: return 3                // Overcast
        case 302, 303, 304: return 95     // Thunderstorm / hailstorm
        case 309: return 51               // Drizzle
        case 300, 305, 350: return 61     // Light rain / shower
        case 301, 306, 307, 308, 310, 311, 312, 314, 315, 316, 317, 318, 351, 399: return 65 // Moderate to extreme rain
        case 313: return 66               // Freezing rain
        case 404, 405, 406, 456: return 67 // Sleet / rain-snow mix
        case 400, 401, 402, 403, 407, 408, 409, 410, 457, 499: return 73 // Snow
        case 500, 501, 502, 509, 510, 511, 512, 513, 514, 515: return 45 // Fog / Haze
        case 503, 504, 507, 508: return 45 // Sand / Dust (wind speed threshold upgrades to windyDust)
        default: return nil
        }
    }

    static func convertSpeedToKmh(_ speed: QWeatherValueUnit?) -> Double? {
        guard let value = speed?.value, value.isFinite else { return nil }
        let unit = speed?.unit?.lowercased().trimmingCharacters(in: .whitespacesAndNewlines) ?? ""
        switch unit {
        case "m/s", "mps": return value * 3.6
        case "km/h", "kmh", "kph": return value
        default: return nil
        }
    }

    private static func requiredFinite(_ value: Double?, field: String) throws -> Double {
        guard let value, value.isFinite else {
            throw WeatherProviderError.decodingFailed("QWeather missing or invalid required field: \(field)")
        }
        return value
    }

    private static func pollutantValue(_ list: [QWeatherAirCurrentResponse.Pollutant]?, code: String) -> Double? {
        list?.first(where: { $0.code?.lowercased() == code })?.concentration?.value
    }

    private static func inferIsDay(at date: Date, days: [DayForecast], conditionCode: String?) -> Bool {
        if let raw = conditionCode, let n = Int(raw), (150...153).contains(n) || n == 350 || n == 351 || n == 456 || n == 457 {
            return false
        }
        if let match = days.first(where: { d in
            guard let sr = d.sunrise, let ss = d.sunset else { return false }
            return abs(sr.timeIntervalSince(date)) < 86_400
        }), let sr = match.sunrise, let ss = match.sunset {
            return date >= sr && date < ss
        }
        // Unknown astronomy window is not assumed to be daytime.
        return false
    }

    private static func parseISO8601(_ raw: String?) -> Date? {
        guard let raw, !raw.isEmpty else { return nil }
        let fmt = ISO8601DateFormatter()
        fmt.formatOptions = [.withInternetDateTime, .withFractionalSeconds]
        if let d = fmt.date(from: raw) { return d }
        fmt.formatOptions = [.withInternetDateTime]
        if let d = fmt.date(from: raw) { return d }
        // QWeather fxTime may omit seconds (e.g. "2026-06-01T13:00+08:00");
        // ISO8601DateFormatter rejects that form, so accept it explicitly.
        let plain = DateFormatter()
        plain.locale = Locale(identifier: "en_US_POSIX")
        plain.timeZone = TimeZone(secondsFromGMT: 0)
        plain.dateFormat = "yyyy-MM-dd'T'HH:mmXXXXX"
        return plain.date(from: raw)
    }
}
