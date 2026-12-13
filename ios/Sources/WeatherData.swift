import CoreLocation
import Foundation

struct City: Codable, Identifiable, Equatable, Hashable, Sendable {
    let id: String
    let name: String
    let detail: String
    let latitude: Double
    let longitude: Double
    /// IANA timezone for this record (learned from Open-Meteo `timezone: auto`
    /// after a successful forecast; nil until learned). Mirrors Android
    /// `CityRecord.timezone` so QWeather day/night and date boundaries use
    /// the city's zone, not the device's. Optional keeps older persisted
    /// city JSON decodable.
    let timezoneIdentifier: String?

    /// Explicit memberwise initializer: CI compilers require it to accept
    /// the timezoneIdentifier argument; keeps persistence compatibility by
    /// making the field optional with a nil default.
    init(
        id: String,
        name: String,
        detail: String,
        latitude: Double,
        longitude: Double,
        timezoneIdentifier: String? = nil
    ) {
        self.id = id
        self.name = name
        self.detail = detail
        self.latitude = latitude
        self.longitude = longitude
        self.timezoneIdentifier = timezoneIdentifier
    }

    private enum CodingKeys: String, CodingKey {
        case id
        case name
        case detail
        case latitude
        case longitude
        case timezoneIdentifier
    }

    init(from decoder: Decoder) throws {
        let container = try decoder.container(keyedBy: CodingKeys.self)
        id = try container.decode(String.self, forKey: .id)
        name = try container.decode(String.self, forKey: .name)
        detail = try container.decode(String.self, forKey: .detail)
        latitude = try container.decode(Double.self, forKey: .latitude)
        longitude = try container.decode(Double.self, forKey: .longitude)
        timezoneIdentifier = try container.decodeIfPresent(String.self, forKey: .timezoneIdentifier)
    }

    func encode(to encoder: Encoder) throws {
        var container = encoder.container(keyedBy: CodingKeys.self)
        try container.encode(id, forKey: .id)
        try container.encode(name, forKey: .name)
        try container.encode(detail, forKey: .detail)
        try container.encode(latitude, forKey: .latitude)
        try container.encode(longitude, forKey: .longitude)
        if let timezoneIdentifier {
            try container.encode(timezoneIdentifier, forKey: .timezoneIdentifier)
        }
    }

    var coordinate: CLLocationCoordinate2D {
        CLLocationCoordinate2D(latitude: latitude, longitude: longitude)
    }

    static let shanghai = City(
        id: "geo-1796236",
        name: "上海",
        detail: "中国",
        latitude: 31.22222,
        longitude: 121.45806,
        timezoneIdentifier: "Asia/Shanghai"
    )
}

struct LifestyleIndexItem: Codable, Identifiable, Equatable, Sendable {
    var id: String { type }
    let type: String
    let name: String
    let level: String
    let category: String
    let text: String
}

struct Reading: Codable, Identifiable, Equatable, Sendable {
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
    let windDirection: Double?
    let pressure: Double?
    let visibility: Double?
    let dewPoint: Double?
    let windGusts: Double?
    let cloudCover: Int?
    let snowfall: Double?
    let shortwave: Double?
    let precipType: String?
    let solarRadiation: Double?

    var id: Date { time }
    var weather: WeatherKind { WeatherKind(wmo: code, day: day) }

    init(
        time: Date,
        temperature: Double?,
        feelsLike: Double?,
        humidity: Int?,
        wind: Double?,
        code: Int?,
        day: Bool,
        rainChance: Int?,
        rain: Double?,
        uv: Double?,
        windDirection: Double? = nil,
        pressure: Double? = nil,
        visibility: Double? = nil,
        dewPoint: Double? = nil,
        windGusts: Double? = nil,
        cloudCover: Int? = nil,
        snowfall: Double? = nil,
        shortwave: Double? = nil,
        precipType: String? = nil,
        solarRadiation: Double? = nil
    ) {
        self.time = time
        self.temperature = temperature
        self.feelsLike = feelsLike
        self.humidity = humidity
        self.wind = wind
        self.code = code
        self.day = day
        self.rainChance = rainChance
        self.rain = rain
        self.uv = uv
        self.windDirection = windDirection
        self.pressure = pressure
        self.visibility = visibility
        self.dewPoint = dewPoint
        self.windGusts = windGusts
        self.cloudCover = cloudCover
        self.snowfall = snowfall
        let syncedSolar = solarRadiation ?? shortwave
        self.shortwave = shortwave ?? syncedSolar
        self.precipType = precipType
        self.solarRadiation = syncedSolar
    }

    private enum CodingKeys: String, CodingKey {
        case time
        case temperature
        case feelsLike
        case humidity
        case wind
        case code
        case day
        case rainChance
        case rain
        case uv
        case windDirection
        case pressure
        case visibility
        case dewPoint
        case windGusts
        case cloudCover
        case snowfall
        case shortwave
        case precipType
        case solarRadiation
    }

    init(from decoder: Decoder) throws {
        let container = try decoder.container(keyedBy: CodingKeys.self)
        time = try container.decode(Date.self, forKey: .time)
        temperature = try container.decodeIfPresent(Double.self, forKey: .temperature)
        feelsLike = try container.decodeIfPresent(Double.self, forKey: .feelsLike)
        humidity = try container.decodeIfPresent(Int.self, forKey: .humidity)
        wind = try container.decodeIfPresent(Double.self, forKey: .wind)
        code = try container.decodeIfPresent(Int.self, forKey: .code)
        day = try container.decode(Bool.self, forKey: .day)
        rainChance = try container.decodeIfPresent(Int.self, forKey: .rainChance)
        rain = try container.decodeIfPresent(Double.self, forKey: .rain)
        uv = try container.decodeIfPresent(Double.self, forKey: .uv)
        windDirection = try container.decodeIfPresent(Double.self, forKey: .windDirection)
        pressure = try container.decodeIfPresent(Double.self, forKey: .pressure)
        visibility = try container.decodeIfPresent(Double.self, forKey: .visibility)
        dewPoint = try container.decodeIfPresent(Double.self, forKey: .dewPoint)
        windGusts = try container.decodeIfPresent(Double.self, forKey: .windGusts)
        cloudCover = try container.decodeIfPresent(Int.self, forKey: .cloudCover)
        snowfall = try container.decodeIfPresent(Double.self, forKey: .snowfall)
        let decodedShortwave = try container.decodeIfPresent(Double.self, forKey: .shortwave)
        let decodedSolar = try container.decodeIfPresent(Double.self, forKey: .solarRadiation)
        shortwave = decodedShortwave ?? decodedSolar
        solarRadiation = decodedSolar ?? decodedShortwave
        precipType = try container.decodeIfPresent(String.self, forKey: .precipType)
    }
}

struct DayForecast: Codable, Identifiable, Equatable, Sendable {
    let time: Date
    let sunrise: Date?
    let sunset: Date?
    let high: Double?
    let low: Double?
    let code: Int?
    let rainChanceMax: Int?
    let rainSum: Double?
    let uvMax: Double?
    let windMax: Double?
    let snowfallSum: Double?
    let precipitationHours: Double?
    let windGustsMax: Double?
    let moonPhaseName: String?
    let moonrise: Date?
    let moonset: Date?

    var id: Date { time }

    init(
        time: Date,
        sunrise: Date?,
        sunset: Date?,
        high: Double?,
        low: Double?,
        code: Int?,
        rainChanceMax: Int? = nil,
        rainSum: Double? = nil,
        uvMax: Double? = nil,
        windMax: Double? = nil,
        snowfallSum: Double? = nil,
        precipitationHours: Double? = nil,
        windGustsMax: Double? = nil,
        moonPhaseName: String? = nil,
        moonrise: Date? = nil,
        moonset: Date? = nil
    ) {
        self.time = time
        self.sunrise = sunrise
        self.sunset = sunset
        self.high = high
        self.low = low
        self.code = code
        self.rainChanceMax = rainChanceMax
        self.rainSum = rainSum
        self.uvMax = uvMax
        self.windMax = windMax
        self.snowfallSum = snowfallSum
        self.precipitationHours = precipitationHours
        self.windGustsMax = windGustsMax
        self.moonPhaseName = moonPhaseName
        self.moonrise = moonrise
        self.moonset = moonset
    }

    private enum CodingKeys: String, CodingKey {
        case time
        case sunrise
        case sunset
        case high
        case low
        case code
        case rainChanceMax
        case rainSum
        case uvMax
        case windMax
        case snowfallSum
        case precipitationHours
        case windGustsMax
        case moonPhaseName
        case moonrise
        case moonset
    }

    init(from decoder: Decoder) throws {
        let container = try decoder.container(keyedBy: CodingKeys.self)
        time = try container.decode(Date.self, forKey: .time)
        sunrise = try container.decodeIfPresent(Date.self, forKey: .sunrise)
        sunset = try container.decodeIfPresent(Date.self, forKey: .sunset)
        high = try container.decodeIfPresent(Double.self, forKey: .high)
        low = try container.decodeIfPresent(Double.self, forKey: .low)
        code = try container.decodeIfPresent(Int.self, forKey: .code)
        rainChanceMax = try container.decodeIfPresent(Int.self, forKey: .rainChanceMax)
        rainSum = try container.decodeIfPresent(Double.self, forKey: .rainSum)
        uvMax = try container.decodeIfPresent(Double.self, forKey: .uvMax)
        windMax = try container.decodeIfPresent(Double.self, forKey: .windMax)
        snowfallSum = try container.decodeIfPresent(Double.self, forKey: .snowfallSum)
        precipitationHours = try container.decodeIfPresent(Double.self, forKey: .precipitationHours)
        windGustsMax = try container.decodeIfPresent(Double.self, forKey: .windGustsMax)
        moonPhaseName = try container.decodeIfPresent(String.self, forKey: .moonPhaseName)
        moonrise = try container.decodeIfPresent(Date.self, forKey: .moonrise)
        moonset = try container.decodeIfPresent(Date.self, forKey: .moonset)
    }
}

struct Forecast: Codable, Equatable, Sendable {
    // Only persisted copies attach origin metadata. Missing means a legacy cache,
    // never permission to infer the actual supplier from the selected preference.
    var cachedProvenance: WeatherDataProvenance? = nil
    let fetched: Date
    let timezone: String
    let current: Reading
    let hours: [Reading]
    let days: [DayForecast]
    let aqi: Int?
    let pm25: Double?
    let pm10: Double?
    let europeanAqi: Int?
    let co: Double?
    let no2: Double?
    let so2: Double?
    let o3: Double?
    let aqiStandard: String?
    let aqiCategory: String?
    let primaryPollutant: String?
    let aqiObservedAt: Date?
    let minutelySummary: String?
    let minutely: [MinutelyPrecipitationPoint]
    let lifestyleIndices: [LifestyleIndexItem]

    var dataRevision: String {
        let aqiPart = aqi.map(String.init) ?? "nil"
        return "\(Int64(fetched.timeIntervalSince1970))|\(timezone)|\(Int64(current.time.timeIntervalSince1970))|\(hours.count)|\(aqiPart)"
    }

    init(
        fetched: Date,
        timezone: String,
        current: Reading,
        hours: [Reading],
        days: [DayForecast],
        aqi: Int?,
        pm25: Double? = nil,
        pm10: Double? = nil,
        europeanAqi: Int? = nil,
        co: Double? = nil,
        no2: Double? = nil,
        so2: Double? = nil,
        o3: Double? = nil,
        aqiStandard: String? = nil,
        aqiCategory: String? = nil,
        primaryPollutant: String? = nil,
        aqiObservedAt: Date? = nil,
        minutelySummary: String? = nil,
        minutely: [MinutelyPrecipitationPoint] = [],
        lifestyleIndices: [LifestyleIndexItem] = []
    ) {
        self.fetched = fetched
        self.timezone = timezone
        self.current = current
        self.hours = hours
        self.days = days
        self.aqi = aqi
        self.pm25 = pm25
        self.pm10 = pm10
        self.europeanAqi = europeanAqi
        self.co = co
        self.no2 = no2
        self.so2 = so2
        self.o3 = o3
        self.aqiStandard = aqiStandard
        self.aqiCategory = aqiCategory
        self.primaryPollutant = primaryPollutant
        self.aqiObservedAt = aqiObservedAt
        self.minutelySummary = minutelySummary
        self.minutely = minutely
        self.lifestyleIndices = lifestyleIndices
    }

    private enum CodingKeys: String, CodingKey {
        case cachedProvenance
        case fetched
        case timezone
        case current
        case hours
        case days
        case aqi
        case pm25
        case pm10
        case europeanAqi
        case co
        case no2
        case so2
        case o3
        case aqiStandard
        case aqiCategory
        case primaryPollutant
        case aqiObservedAt
        case minutelySummary
        case minutely
        case lifestyleIndices
    }

    init(from decoder: Decoder) throws {
        let container = try decoder.container(keyedBy: CodingKeys.self)
        cachedProvenance = try container.decodeIfPresent(WeatherDataProvenance.self, forKey: .cachedProvenance)
        fetched = try container.decode(Date.self, forKey: .fetched)
        timezone = try container.decode(String.self, forKey: .timezone)
        current = try container.decode(Reading.self, forKey: .current)
        hours = try container.decode([Reading].self, forKey: .hours)
        days = try container.decode([DayForecast].self, forKey: .days)
        aqi = try container.decodeIfPresent(Int.self, forKey: .aqi)
        pm25 = try container.decodeIfPresent(Double.self, forKey: .pm25)
        pm10 = try container.decodeIfPresent(Double.self, forKey: .pm10)
        europeanAqi = try container.decodeIfPresent(Int.self, forKey: .europeanAqi)
        co = try container.decodeIfPresent(Double.self, forKey: .co)
        no2 = try container.decodeIfPresent(Double.self, forKey: .no2)
        so2 = try container.decodeIfPresent(Double.self, forKey: .so2)
        o3 = try container.decodeIfPresent(Double.self, forKey: .o3)
        aqiStandard = try container.decodeIfPresent(String.self, forKey: .aqiStandard)
        aqiCategory = try container.decodeIfPresent(String.self, forKey: .aqiCategory)
        primaryPollutant = try container.decodeIfPresent(String.self, forKey: .primaryPollutant)
        aqiObservedAt = try container.decodeIfPresent(Date.self, forKey: .aqiObservedAt)
        minutelySummary = try container.decodeIfPresent(String.self, forKey: .minutelySummary)
        minutely = try container.decodeIfPresent([MinutelyPrecipitationPoint].self, forKey: .minutely) ?? []
        lifestyleIndices = try container.decodeIfPresent([LifestyleIndexItem].self, forKey: .lifestyleIndices) ?? []
    }

    /// Last-resort zone when the stored identifier is somehow invalid.
    /// Open-Meteo already validates `raw.timezone` against the city record
    /// (see `WeatherAPI.forecast`), so this should rarely trigger. Mirrors
    /// Android's `Asia/Shanghai` default rather than GMT+0.
    var zone: TimeZone { TimeZone(identifier: timezone) ?? TimeZone(identifier: "Asia/Shanghai")! }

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

    func relativeDayLabel(for date: Date) -> String {
        var calendar = Calendar(identifier: .gregorian)
        calendar.timeZone = zone
        let todayStart = calendar.startOfDay(for: current.time)
        let targetStart = calendar.startOfDay(for: date)
        let diff = calendar.dateComponents([.day], from: todayStart, to: targetStart).day ?? 0
        if diff == 0 { return "今日" }
        if diff == 1 { return "明日" }
        let weekday = calendar.component(.weekday, from: date)
        switch weekday {
        case 1: return "周日"
        case 2: return "周一"
        case 3: return "周二"
        case 4: return "周三"
        case 5: return "周四"
        case 6: return "周五"
        case 7: return "周六"
        default: return "周一"
        }
    }

    func shortDateLabel(for date: Date) -> String {
        var calendar = Calendar(identifier: .gregorian)
        calendar.timeZone = zone
        let comps = calendar.dateComponents([.month, .day], from: date)
        return "\(comps.month ?? 1)/\(comps.day ?? 1)"
    }

    func windDescription(for reading: Reading) -> String {
        guard let speed = reading.wind else { return "—" }
        guard let deg = reading.windDirection else {
            return "\(Int(speed.rounded())) km/h"
        }
        let norm = ((deg.truncatingRemainder(dividingBy: 360)) + 360).truncatingRemainder(dividingBy: 360)
        let dirs = ["北风", "东北风", "东风", "东南风", "南风", "西南风", "西风", "西北风"]
        let idx = Int(((norm + 22.5) / 45.0).rounded(.down)) % 8
        let level: Int
        switch speed {
        case ..<1: level = 0
        case 1..<6: level = 1
        case 6..<12: level = 2
        case 12..<20: level = 3
        case 20..<29: level = 4
        case 29..<39: level = 5
        case 39..<50: level = 6
        case 50..<62: level = 7
        case 62..<75: level = 8
        default: level = 9
        }
        return "\(dirs[idx]) \(level) 级"
    }

    func aqiLevelLabel() -> String? {
        guard let aqi else { return nil }
        switch aqi {
        case ...50: return "优"
        case 51...100: return "良"
        case 101...150: return "轻度污染"
        case 151...200: return "中度污染"
        case 201...300: return "重度污染"
        default: return "严重污染"
        }
    }

    /// 12-level weather trend advisory matching Android WmoWeatherMapper.buildInstrumentNote
    func instrumentNote(for reading: Reading, upcoming: [Reading], isNow: Bool) -> (text: String, isAlert: Bool) {
        let code = reading.code ?? 0
        let horizon12 = Array(upcoming.prefix(12))
        let horizon6 = Array(upcoming.prefix(6))

        if (95...99).contains(code) {
            return ("雷暴天气，注意防雷避险", true)
        }
        if let storm = horizon6.first(where: { (95...99).contains($0.code ?? 0) }) {
            return ("\(clock(storm.time)) 前后可能有雷暴，注意防范", true)
        }
        if [56, 57, 66, 67].contains(code) || ((reading.temperature ?? 10) <= 0 && ((reading.rain ?? 0) >= 0.1 || (reading.rainChance ?? 0) >= 50)) {
            return ("路面易结冰，出行注意防滑", true)
        }
        if code == 45 || code == 48 || (reading.visibility ?? 10_000) < 1_000 {
            return ("能见度较低，出行注意安全", true)
        }
        let isWet = (reading.rain ?? 0) >= 0.1 || [51, 53, 55, 61, 63, 65, 71, 73, 75, 80, 81, 82].contains(code)
        if isWet {
            if let stop = horizon12.first(where: { ($0.rain ?? 0) < 0.1 && ($0.rainChance ?? 0) < 35 }) {
                return ("降水预计 \(clock(stop.time)) 前后停歇", (reading.rain ?? 0) >= 5.0)
            }
            return ("未来数小时持续降水，外出请带伞", (reading.rain ?? 0) >= 5.0)
        }
        if let nextRain = horizon12.first(where: { ($0.rain ?? 0) >= 0.2 || ($0.rainChance ?? 0) >= 45 }) {
            return ("\(clock(nextRain.time)) 前后可能转\(nextRain.weather.label)，建议带伞", false)
        }
        if isNow, let aqi, aqi > 100, let level = aqiLevelLabel() {
            return ("空气\(level)（AQI \(aqi)），减少户外剧烈活动", aqi > 150)
        }
        if (reading.wind ?? 0) >= 35 {
            return ("风力较大（\(windDescription(for: reading))），注意防风", (reading.wind ?? 0) >= 50)
        }
        if ((reading.temperature ?? 0) >= 30 && (reading.humidity ?? 0) >= 65) || (reading.feelsLike ?? 0) >= 35 {
            return ("体感湿热，注意防暑补水", (reading.feelsLike ?? 0) >= 38)
        }
        if reading.day && (reading.uv ?? 0) >= 7 {
            return ("紫外线较强（UV \(Int((reading.uv ?? 0).rounded()))），注意防晒", (reading.uv ?? 0) >= 10)
        }
        if let d = day(for: reading.time), let hi = d.high, let lo = d.low, hi - lo >= 10 {
            return ("昼夜温差达 \(Int((hi - lo).rounded()))°，注意适时添衣", false)
        }
        return (reading.day ? "天气平稳，适宜出行" : "夜间天气平稳，适宜休息", false)
    }
}

enum WeatherKind: String, Sendable {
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

struct CityWeatherSummary: Codable, Equatable, Sendable {
    let tempC: Double?
    let highC: Double?
    let lowC: Double?
    let weatherCode: Int?
    let isDay: Bool
}

struct RadarFrameSample: Identifiable, Equatable, Sendable {
    let epochSeconds: Int64
    let labelTime: String
    let isForecast: Bool
    let intensities: [Float]
    let echo50kmMean: Float
    let echo50kmPeak: Float
    let maxRadiusKm: Float
    var id: Int64 { epochSeconds }
}

struct RadarTimeline: Equatable, Sendable {
    let frames: [RadarFrameSample]
    let nowIndex: Int
    let hasLivePast: Bool
    let isFallback: Bool
}

struct WeatherAPI: Sendable {
    private let forecastHost = "api.open-meteo.com"

    func forecast(_ city: City) async throws -> Forecast {
        async let air: AirReply? = try? request(
            "air-quality-api.open-meteo.com",
            "/v1/air-quality",
            coordinates(city) + [.init(name: "current", value: "us_aqi,european_aqi,pm2_5,pm10")]
        )
        let raw: ForecastReply = try await request(forecastHost, "/v1/forecast", coordinates(city) + [
            .init(name: "timezone", value: "auto"),
            .init(name: "timeformat", value: "unixtime"),
            .init(name: "past_days", value: "1"),
            .init(name: "forecast_days", value: "7"),
            .init(name: "current", value: "temperature_2m,apparent_temperature,relative_humidity_2m,wind_speed_10m,wind_direction_10m,wind_gusts_10m,cloud_cover,snowfall,shortwave_radiation,surface_pressure,weather_code,is_day,precipitation"),
            .init(name: "hourly", value: "temperature_2m,apparent_temperature,relative_humidity_2m,wind_speed_10m,wind_direction_10m,wind_gusts_10m,cloud_cover,snowfall,shortwave_radiation,surface_pressure,visibility,dew_point_2m,weather_code,is_day,precipitation,precipitation_probability,uv_index"),
            .init(name: "daily", value: "weather_code,temperature_2m_max,temperature_2m_min,sunrise,sunset,precipitation_probability_max,precipitation_sum,uv_index_max,wind_speed_10m_max,snowfall_sum,precipitation_hours,wind_gusts_10m_max")
        ])
        let airReply = await air
        let hour = raw.hourly
        let day = raw.daily
        // QP-04: prefer the city record's learned timezone when Open-Meteo
        // returns an invalid identifier, instead of GMT+0.
        let resolvedTimezone: String
        if TimeZone(identifier: raw.timezone) != nil {
            resolvedTimezone = raw.timezone
        } else if let learned = city.timezoneIdentifier, TimeZone(identifier: learned) != nil {
            resolvedTimezone = learned
        } else {
            resolvedTimezone = "Asia/Shanghai"
        }
        return Forecast(
            fetched: Date(),
            timezone: resolvedTimezone,
            current: raw.current.reading,
            hours: hour.time.indices.map { i in
                Reading(
                    time: Date(timeIntervalSince1970: hour.time[i]),
                    temperature: hour.temperature_2m?.value(at: i) ?? nil,
                    feelsLike: hour.apparent_temperature?.value(at: i) ?? nil,
                    humidity: hour.relative_humidity_2m?.value(at: i) ?? nil,
                    wind: hour.wind_speed_10m?.value(at: i) ?? nil,
                    code: hour.weather_code?.value(at: i) ?? nil,
                    day: hour.is_day?.value(at: i) == 1,
                    rainChance: hour.precipitation_probability?.value(at: i) ?? nil,
                    rain: hour.precipitation?.value(at: i) ?? nil,
                    uv: hour.uv_index?.value(at: i) ?? nil,
                    windDirection: hour.wind_direction_10m?.value(at: i) ?? nil,
                    pressure: hour.surface_pressure?.value(at: i) ?? nil,
                    visibility: hour.visibility?.value(at: i) ?? nil,
                    dewPoint: hour.dew_point_2m?.value(at: i) ?? nil,
                    windGusts: hour.wind_gusts_10m?.value(at: i) ?? nil,
                    cloudCover: hour.cloud_cover?.value(at: i) ?? nil,
                    snowfall: hour.snowfall?.value(at: i) ?? nil,
                    shortwave: hour.shortwave_radiation?.value(at: i) ?? nil
                )
            },
            days: day.time.indices.map { i in
                DayForecast(
                    time: Date(timeIntervalSince1970: day.time[i]),
                    sunrise: (day.sunrise?.value(at: i) ?? nil).map(Date.init(timeIntervalSince1970:)),
                    sunset: (day.sunset?.value(at: i) ?? nil).map(Date.init(timeIntervalSince1970:)),
                    high: day.temperature_2m_max?.value(at: i) ?? nil,
                    low: day.temperature_2m_min?.value(at: i) ?? nil,
                    code: day.weather_code?.value(at: i) ?? nil,
                    rainChanceMax: day.precipitation_probability_max?.value(at: i) ?? nil,
                    rainSum: day.precipitation_sum?.value(at: i) ?? nil,
                    uvMax: day.uv_index_max?.value(at: i) ?? nil,
                    windMax: day.wind_speed_10m_max?.value(at: i) ?? nil,
                    snowfallSum: day.snowfall_sum?.value(at: i) ?? nil,
                    precipitationHours: day.precipitation_hours?.value(at: i) ?? nil,
                    windGustsMax: day.wind_gusts_10m_max?.value(at: i) ?? nil
                )
            },
            aqi: airReply?.current.us_aqi,
            pm25: airReply?.current.pm2_5,
            pm10: airReply?.current.pm10,
            europeanAqi: airReply?.current.european_aqi,
            co: airReply?.current.co,
            no2: airReply?.current.no2,
            so2: airReply?.current.so2,
            o3: airReply?.current.o3,
            aqiStandard: airReply?.current.us_aqi != nil ? "US AQI" : nil
        )
    }

    func quickSummary(_ city: City) async throws -> CityWeatherSummary {
        let raw: QuickSummaryReply = try await request(forecastHost, "/v1/forecast", coordinates(city) + [
            .init(name: "timezone", value: "auto"),
            .init(name: "forecast_days", value: "1"),
            .init(name: "current", value: "temperature_2m,weather_code,is_day"),
            .init(name: "daily", value: "temperature_2m_max,temperature_2m_min")
        ])
        return CityWeatherSummary(
            tempC: raw.current?.temperature_2m,
            highC: raw.daily?.temperature_2m_max?.first ?? nil,
            lowC: raw.daily?.temperature_2m_min?.first ?? nil,
            weatherCode: raw.current?.weather_code,
            isDay: (raw.current?.is_day ?? 1) == 1
        )
    }

    func search(_ text: String) async throws -> [City] {
        let result: SearchReply = try await request("geocoding-api.open-meteo.com", "/v1/search", [
            .init(name: "name", value: text),
            .init(name: "count", value: "12"),
            .init(name: "language", value: "zh")
        ])
        return (result.results ?? []).map {
            City(
                id: "geo-\($0.id)",
                name: $0.name,
                detail: [$0.admin1, $0.country].compactMap { $0 }.joined(separator: " · "),
                latitude: $0.latitude,
                longitude: $0.longitude
            )
        }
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
        request.setValue("Vernier-iOS/7.1", forHTTPHeaderField: "User-Agent")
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
        let wind_direction_10m: Double?
        let surface_pressure: Double?
        let is_day: Int?
        let weather_code: Int?
        let precipitation: Double?
        let wind_gusts_10m: Double?
        let cloud_cover: Int?
        let snowfall: Double?
        let shortwave_radiation: Double?
        var reading: Reading {
            .init(
                time: Date(timeIntervalSince1970: time),
                temperature: temperature_2m,
                feelsLike: apparent_temperature,
                humidity: relative_humidity_2m,
                wind: wind_speed_10m,
                code: weather_code,
                day: is_day == 1,
                rainChance: nil,
                rain: precipitation,
                uv: nil,
                windDirection: wind_direction_10m,
                pressure: surface_pressure,
                windGusts: wind_gusts_10m,
                cloudCover: cloud_cover,
                snowfall: snowfall,
                shortwave: shortwave_radiation
            )
        }
    }

    struct Hourly: Decodable {
        let time: [TimeInterval]
        let temperature_2m: [Double?]?
        let apparent_temperature: [Double?]?
        let relative_humidity_2m: [Int?]?
        let wind_speed_10m: [Double?]?
        let wind_direction_10m: [Double?]?
        let surface_pressure: [Double?]?
        let visibility: [Double?]?
        let dew_point_2m: [Double?]?
        let is_day: [Int?]?
        let weather_code: [Int?]?
        let precipitation_probability: [Int?]?
        let precipitation: [Double?]?
        let uv_index: [Double?]?
        let wind_gusts_10m: [Double?]?
        let cloud_cover: [Int?]?
        let snowfall: [Double?]?
        let shortwave_radiation: [Double?]?
    }

    struct Daily: Decodable {
        let time: [TimeInterval]
        let sunrise: [TimeInterval?]?
        let sunset: [TimeInterval?]?
        let temperature_2m_max: [Double?]?
        let temperature_2m_min: [Double?]?
        let weather_code: [Int?]?
        let precipitation_probability_max: [Int?]?
        let precipitation_sum: [Double?]?
        let uv_index_max: [Double?]?
        let wind_speed_10m_max: [Double?]?
        let snowfall_sum: [Double?]?
        let precipitation_hours: [Double?]?
        let wind_gusts_10m_max: [Double?]?
    }
}

private struct QuickSummaryReply: Decodable {
    struct Current: Decodable {
        let temperature_2m: Double?
        let weather_code: Int?
        let is_day: Int?
    }
    struct Daily: Decodable {
        let temperature_2m_max: [Double?]?
        let temperature_2m_min: [Double?]?
    }
    let current: Current?
    let daily: Daily?
}

private struct AirReply: Decodable {
    struct Current: Decodable {
        let us_aqi: Int?
        let european_aqi: Int?
        let pm2_5: Double?
        let pm10: Double?
        let co: Double?
        let no2: Double?
        let so2: Double?
        let o3: Double?
    }
    let current: Current
}

extension Array {
    func value(at index: Int) -> Element? { indices.contains(index) ? self[index] : nil }
}
