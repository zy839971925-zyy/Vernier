import Foundation

// MARK: - QWeather (和风天气) v1 API Preparation
//
// Official API references verified against https://dev.qweather.com/docs/:
// - Custom developer API Host (https://{api-host}, configured at runtime, NEVER hardcoded)
// - Preferred Auth: Authorization: Bearer <JWT> (EdDSA / ES256 signed by backend/token issuer)
// - Secondary Auth: X-QW-Api-Key: <api-key> (only via runtime injection; never embedded in source)
// - Endpoints:
//   - GET /weather/v1/current/{latitude}/{longitude}
//   - GET /weather/v1/hourly/{latitude}/{longitude}?hours=72
//   - GET /weather/v1/daily/{latitude}/{longitude}?days=7
//   - GET /airquality/v1/current/{latitude}/{longitude}
//   - GET /weatheralert/v1/current/{latitude}/{longitude}
//   - GET /v7/minutely/5m?location={lon},{lat}
//
// Security invariant: When unconfigured (default), `isConfigured == false` and QWeather
// is never exposed as a broken toggle in user-facing settings.

enum QWeatherAuthHeader: Sendable {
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
}

/// Runtime credential provider (e.g. backed by a future token-issuing backend or Keychain).
protocol QWeatherAuthProvider: Sendable {
    func currentAuthHeader() async throws -> QWeatherAuthHeader
}

struct QWeatherConfiguration: Equatable, Sendable {
    /// Developer-specific QWeather API Host, e.g. "abcxyz.qweatherapi.com" (no scheme).
    let apiHost: String
    let language: String
    let useLocalTime: Bool

    init(apiHost: String, language: String = "zh", useLocalTime: Bool = false) {
        self.apiHost = apiHost.trimmingCharacters(in: .whitespacesAndNewlines)
        self.language = language
        self.useLocalTime = useLocalTime
    }

    var isValid: Bool {
        !apiHost.isEmpty && !apiHost.contains("://") && !apiHost.contains("/")
    }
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
            .airQuality,
            .weatherAlerts,
            .astronomy
        ]
    }

    func fetchForecast(for city: City) async throws -> WeatherProviderBundle {
        guard let config = configuration, config.isValid, let authProvider else {
            throw WeatherProviderError.notConfigured(.qweather)
        }
        let header = try await authProvider.currentAuthHeader()
        let latStr = String(format: "%.2f", city.latitude)
        let lonStr = String(format: "%.2f", city.longitude)

        async let currentReq: QWeatherCurrentResponse = get(
            host: config.apiHost,
            path: "/weather/v1/current/\(latStr)/\(lonStr)",
            query: [
                URLQueryItem(name: "lang", value: config.language),
                URLQueryItem(name: "localTime", value: config.useLocalTime ? "true" : "false")
            ],
            auth: header
        )
        async let hourlyReq: QWeatherHourlyResponse = get(
            host: config.apiHost,
            path: "/weather/v1/hourly/\(latStr)/\(lonStr)",
            query: [
                URLQueryItem(name: "hours", value: "72"),
                URLQueryItem(name: "lang", value: config.language)
            ],
            auth: header
        )
        async let dailyReq: QWeatherDailyResponse = get(
            host: config.apiHost,
            path: "/weather/v1/daily/\(latStr)/\(lonStr)",
            query: [
                URLQueryItem(name: "days", value: "7"),
                URLQueryItem(name: "lang", value: config.language)
            ],
            auth: header
        )
        async let airReq: QWeatherAirCurrentResponse? = try? get(
            host: config.apiHost,
            path: "/airquality/v1/current/\(latStr)/\(lonStr)",
            query: [URLQueryItem(name: "lang", value: config.language)],
            auth: header
        )
        async let alertReq: QWeatherAlertResponse? = try? get(
            host: config.apiHost,
            path: "/weatheralert/v1/current/\(latStr)/\(lonStr)",
            query: [URLQueryItem(name: "lang", value: config.language)],
            auth: header
        )

        let (current, hourly, daily, air, alert) = try await (currentReq, hourlyReq, dailyReq, airReq, alertReq)
        let zoneIdentifier = city.timezoneIdentifier.flatMap { TimeZone(identifier: $0) }?.identifier ?? "Asia/Shanghai"
        return try QWeatherMapper.mapToBundle(
            current: current,
            hourly: hourly,
            daily: daily,
            air: air,
            alerts: alert,
            timezoneIdentifier: zoneIdentifier
        )
    }

    func fetchQuickSummary(for city: City) async throws -> CityWeatherSummary {
        let bundle = try await fetchForecast(for: city)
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
        throw WeatherProviderError.unsupportedCapability(.qweather, "GeoAPI citySearch not enabled in v1 stub")
    }

    private func get<T: Decodable>(
        host: String,
        path: String,
        query: [URLQueryItem],
        auth: QWeatherAuthHeader
    ) async throws -> T {
        var comps = URLComponents()
        comps.scheme = "https"
        comps.host = host
        comps.path = path
        if !query.isEmpty { comps.queryItems = query }
        guard let url = comps.url else { throw WeatherProviderError.invalidEndpoint }

        var req = URLRequest(url: url, cachePolicy: .useProtocolCachePolicy, timeoutInterval: 12)
        req.httpMethod = "GET"
        req.setValue(auth.headerValue, forHTTPHeaderField: auth.headerName)
        req.setValue("gzip", forHTTPHeaderField: "Accept-Encoding")
        req.setValue("Vernier-iOS/1.4", forHTTPHeaderField: "User-Agent")

        let (data, response) = try await session.data(for: req)
        guard let http = response as? HTTPURLResponse else {
            throw WeatherProviderError.httpStatus(-1)
        }
        guard (200..<300).contains(http.statusCode) else {
            throw WeatherProviderError.httpStatus(http.statusCode)
        }
        return try JSONDecoder().decode(T.self, from: data)
    }
}

// MARK: - QWeather v1 Official DTOs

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
    struct IndexItem: Decodable, Sendable {
        let code: String?
        let aqi: Double?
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

// MARK: - QWeather v1 -> Vernier Domain Mapper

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
                windGustsMax: gustMaxKmh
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
            shortwave: nil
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
                shortwave: nil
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
            o3: o3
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

        let attributions = current.metadata?.attributions ?? ["https://dev.qweather.com/"]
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
        return fmt.date(from: raw)
    }
}
