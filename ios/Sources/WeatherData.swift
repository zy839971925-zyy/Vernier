import CoreLocation
import Foundation

struct City: Codable, Identifiable, Equatable {
    let id: String
    let name: String
    let detail: String
    let latitude: Double
    let longitude: Double

    var coordinate: CLLocationCoordinate2D {
        CLLocationCoordinate2D(latitude: latitude, longitude: longitude)
    }

    static let shanghai = City(id: "geo-1796236", name: "上海", detail: "中国",
                               latitude: 31.22222, longitude: 121.45806)
}

struct Reading: Codable, Identifiable {
    let time: Date
    let temperature: Double?
    let feelsLike: Double?
    let humidity: Int?
    let wind: Double?
    let code: Int?
    let day: Bool
    let rainChance: Int?
    let rain: Double?
    let uv: Double?
    var id: Date { time }
    var weather: WeatherKind { WeatherKind(wmo: code, day: day) }
}

struct DayForecast: Codable, Identifiable {
    let time: Date
    let sunrise: Date?
    let sunset: Date?
    let high: Double?
    let low: Double?
    let code: Int?
    var id: Date { time }
}

struct Forecast: Codable {
    let fetched: Date
    let timezone: String
    let current: Reading
    let hours: [Reading]
    let days: [DayForecast]
    let aqi: Int?
    var zone: TimeZone { TimeZone(identifier: timezone) ?? TimeZone(secondsFromGMT: 0)! }

    func day(for date: Date) -> DayForecast? {
        var calendar = Calendar(identifier: .gregorian)
        calendar.timeZone = zone
        return days.first { calendar.isDate($0.sunrise ?? $0.time, inSameDayAs: date) }
    }

    func clock(_ date: Date) -> String {
        var calendar = Calendar(identifier: .gregorian)
        calendar.timeZone = zone
        let parts = calendar.dateComponents([.hour, .minute], from: date)
        return String(format: "%02d:%02d", parts.hour ?? 0, parts.minute ?? 0)
    }
}

enum WeatherKind: String {
    case clear, night, clouds, fog, drizzle, rain, snow, storm, unknown

    init(wmo: Int?, day: Bool) {
        guard let wmo else { self = .unknown; return }
        switch wmo {
        case 0: self = day ? .clear : .night
        case 1, 2, 3: self = .clouds
        case 45, 48: self = .fog
        case 51...57: self = .drizzle
        case 61...67, 80...82: self = .rain
        case 71...77, 85...86: self = .snow
        case 95...99: self = .storm
        default: self = .unknown
        }
    }

    var symbol: String {
        switch self {
        case .clear: "sun.max"
        case .night: "moon.stars"
        case .clouds: "cloud"
        case .fog: "cloud.fog"
        case .drizzle: "cloud.drizzle"
        case .rain: "cloud.rain"
        case .snow: "cloud.snow"
        case .storm: "cloud.bolt.rain"
        case .unknown: "questionmark"
        }
    }

    var label: String {
        switch self {
        case .clear, .night: "晴"
        case .clouds: "多云"
        case .fog: "雾"
        case .drizzle: "毛毛雨"
        case .rain: "雨"
        case .snow: "雪"
        case .storm: "雷雨"
        case .unknown: "天气未知"
        }
    }
}

struct RadarFrame: Decodable, Identifiable {
    let time: TimeInterval
    let path: String
    var id: TimeInterval { time }
    var date: Date { Date(timeIntervalSince1970: time) }
}

struct RadarData {
    let host: URL
    let frames: [RadarFrame]
}

struct ForecastGrid {
    let spacing: Double
    let rows: [[Sample]]

    struct Sample {
        let latitude: Double
        let longitude: Double
        let times: [TimeInterval]
        let rain: [Double?]
    }
}

struct WeatherAPI {
    private let forecastHost = "api.open-meteo.com"

    func forecast(_ city: City) async throws -> Forecast {
        async let air: AirReply? = try? request("air-quality-api.open-meteo.com", "/v1/air-quality",
            coordinates(city) + [.init(name: "current", value: "us_aqi")])
        let raw: ForecastReply = try await request(forecastHost, "/v1/forecast", coordinates(city) + [
            .init(name: "timezone", value: "auto"), .init(name: "timeformat", value: "unixtime"),
            .init(name: "past_days", value: "1"), .init(name: "forecast_days", value: "7"),
            .init(name: "current", value: "temperature_2m,apparent_temperature,relative_humidity_2m,wind_speed_10m,weather_code,is_day,precipitation"),
            .init(name: "hourly", value: "temperature_2m,apparent_temperature,relative_humidity_2m,wind_speed_10m,weather_code,is_day,precipitation,precipitation_probability,uv_index"),
            .init(name: "daily", value: "weather_code,temperature_2m_max,temperature_2m_min,sunrise,sunset")
        ])
        let airReply = await air
        let hour = raw.hourly
        let day = raw.daily
        return Forecast(fetched: Date(), timezone: raw.timezone, current: raw.current.reading,
            hours: hour.time.indices.map { i in
                Reading(time: Date(timeIntervalSince1970: hour.time[i]),
                        temperature: hour.temperature_2m?.value(at: i) ?? nil,
                        feelsLike: hour.apparent_temperature?.value(at: i) ?? nil,
                        humidity: hour.relative_humidity_2m?.value(at: i) ?? nil,
                        wind: hour.wind_speed_10m?.value(at: i) ?? nil,
                        code: hour.weather_code?.value(at: i) ?? nil,
                        day: hour.is_day?.value(at: i) == 1,
                        rainChance: hour.precipitation_probability?.value(at: i) ?? nil,
                        rain: hour.precipitation?.value(at: i) ?? nil, uv: hour.uv_index?.value(at: i) ?? nil)
            },
            days: day.time.indices.map { i in
                DayForecast(time: Date(timeIntervalSince1970: day.time[i]),
                            sunrise: (day.sunrise?.value(at: i) ?? nil).map(Date.init(timeIntervalSince1970:)),
                            sunset: (day.sunset?.value(at: i) ?? nil).map(Date.init(timeIntervalSince1970:)),
                            high: day.temperature_2m_max?.value(at: i) ?? nil,
                            low: day.temperature_2m_min?.value(at: i) ?? nil,
                            code: day.weather_code?.value(at: i) ?? nil)
            }, aqi: airReply?.current.us_aqi)
    }

    func search(_ text: String) async throws -> [City] {
        let result: SearchReply = try await request("geocoding-api.open-meteo.com", "/v1/search", [
            .init(name: "name", value: text), .init(name: "count", value: "12"), .init(name: "language", value: "zh")
        ])
        return (result.results ?? []).map {
            City(id: "geo-\($0.id)", name: $0.name, detail: [$0.admin1, $0.country].compactMap { $0 }.joined(separator: " · "),
                 latitude: $0.latitude, longitude: $0.longitude)
        }
    }

    func radar() async throws -> RadarData {
        let reply: RadarReply = try await request("api.rainviewer.com", "/public/weather-maps.json", [])
        guard let host = URL(string: reply.host), host.scheme == "https",
              host.host == "tilecache.rainviewer.com" else { throw URLError(.badServerResponse) }
        let frames = (reply.radar.past ?? []).filter {
            $0.path.hasPrefix("/v2/radar/") && $0.path.split(separator: "/").count == 3
        }.sorted { $0.time < $1.time }
        return RadarData(host: host, frames: Array(frames.suffix(13)))
    }

    // Single batched model request. Rows are ordered north to south, then west to east.
    func grid(_ city: City) async throws -> ForecastGrid {
        let spacing = 0.26
        let latitude = min(max(city.latitude, -84), 84)
        let longitude = min(max(city.longitude, -179), 179)
        let longitudeStep = min(0.48, spacing / max(0.35, cos(latitude * .pi / 180)))
        let coordinates = (0..<5).flatMap { row in
            (0..<5).map { col in (latitude + Double(2 - row) * spacing, longitude + Double(col - 2) * longitudeStep) }
        }
        let result: [GridReply] = try await request(forecastHost, "/v1/forecast", [
            .init(name: "latitude", value: coordinates.map { String($0.0) }.joined(separator: ",")),
            .init(name: "longitude", value: coordinates.map { String($0.1) }.joined(separator: ",")),
            .init(name: "hourly", value: "precipitation"), .init(name: "forecast_hours", value: "8"),
            .init(name: "timeformat", value: "unixtime"), .init(name: "cell_selection", value: "nearest")
        ])
        guard result.count == coordinates.count else { throw URLError(.cannotParseResponse) }
        let values = zip(result, coordinates).map { frame, position in
            ForecastGrid.Sample(latitude: position.0, longitude: position.1,
                                times: frame.hourly.time, rain: frame.hourly.precipitation)
        }
        return ForecastGrid(spacing: spacing, rows: (0..<5).map { Array(values[($0 * 5)..<($0 * 5 + 5)]) })
    }

    private func coordinates(_ city: City) -> [URLQueryItem] {
        [.init(name: "latitude", value: String(city.latitude)), .init(name: "longitude", value: String(city.longitude))]
    }

    private func request<T: Decodable>(_ host: String, _ path: String, _ query: [URLQueryItem]) async throws -> T {
        var url = URLComponents()
        url.scheme = "https"
        url.host = host
        url.path = path
        if !query.isEmpty { url.queryItems = query }
        guard let endpoint = url.url else { throw URLError(.badURL) }
        var request = URLRequest(url: endpoint, cachePolicy: .useProtocolCachePolicy, timeoutInterval: 12)
        request.setValue("Vernier-iOS/1.0", forHTTPHeaderField: "User-Agent")
        let (data, response) = try await URLSession.shared.data(for: request)
        guard let http = response as? HTTPURLResponse, (200..<300).contains(http.statusCode) else {
            throw URLError(.badServerResponse)
        }
        return try JSONDecoder().decode(T.self, from: data)
    }
}

private struct SearchReply: Decodable {
    let results: [Result]?
    struct Result: Decodable {
        let id: Int
        let name: String
        let admin1: String?
        let country: String?
        let latitude: Double
        let longitude: Double
    }
}

private struct ForecastReply: Decodable {
    let timezone: String
    let current: Current
    let hourly: Hourly
    let daily: Daily

    struct Current: Decodable {
        let time: TimeInterval
        let temperature_2m: Double?
        let apparent_temperature: Double?
        let relative_humidity_2m: Int?
        let wind_speed_10m: Double?
        let is_day: Int?
        let weather_code: Int?
        let precipitation: Double?
        var reading: Reading {
            .init(time: Date(timeIntervalSince1970: time), temperature: temperature_2m,
                  feelsLike: apparent_temperature, humidity: relative_humidity_2m, wind: wind_speed_10m,
                  code: weather_code, day: is_day == 1, rainChance: nil, rain: precipitation, uv: nil)
        }
    }

    struct Hourly: Decodable {
        let time: [TimeInterval]
        let temperature_2m: [Double?]?
        let apparent_temperature: [Double?]?
        let relative_humidity_2m: [Int?]?
        let wind_speed_10m: [Double?]?
        let is_day: [Int?]?
        let weather_code: [Int?]?
        let precipitation_probability: [Int?]?
        let precipitation: [Double?]?
        let uv_index: [Double?]?
    }

    struct Daily: Decodable {
        let time: [TimeInterval]
        let sunrise: [TimeInterval?]?
        let sunset: [TimeInterval?]?
        let temperature_2m_max: [Double?]?
        let temperature_2m_min: [Double?]?
        let weather_code: [Int?]?
    }
}

private struct AirReply: Decodable {
    struct Current: Decodable { let us_aqi: Int? }
    let current: Current
}

private struct RadarReply: Decodable {
    struct Radar: Decodable { let past: [RadarFrame]? }
    let host: String
    let radar: Radar
}

private struct GridReply: Decodable {
    struct Hourly: Decodable {
        let time: [TimeInterval]
        let precipitation: [Double?]
    }
    let hourly: Hourly
}

extension Array {
    func value(at index: Int) -> Element? { indices.contains(index) ? self[index] : nil }
}
