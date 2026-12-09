import Foundation
import SwiftUI
import WidgetKit

// MARK: - Shared Snapshot Payload (Matches WeatherStore.VernierWidgetSnapshot)

struct VernierWidgetSnapshotPayload: Codable, Equatable, Sendable {
    let cityId: String
    let cityName: String
    let timezone: String
    let updatedAt: Date
    let temperatureC: Double?
    let feelsLikeC: Double?
    let highC: Double?
    let lowC: Double?
    let weatherCode: Int?
    let isDay: Bool
    let conditionLabel: String
    let aqi: Int?
    let aqiCategory: String?
    let providerName: String
    let minutelySummary: String?
    let alertHeadline: String?

    static let placeholder = VernierWidgetSnapshotPayload(
        cityId: "geo-1796236",
        cityName: "上海",
        timezone: "Asia/Shanghai",
        updatedAt: Date(),
        temperatureC: 22.0,
        feelsLikeC: 21.0,
        highC: 25.0,
        lowC: 16.0,
        weatherCode: 1,
        isDay: true,
        conditionLabel: "晴间多云",
        aqi: 38,
        aqiCategory: "优",
        providerName: "Open-Meteo",
        minutelySummary: nil,
        alertHeadline: nil
    )
}

private enum VernierWidgetSnapshotReader {
    static let appGroupIdentifier = "group.com.vernierweather.app"

    static func load() -> VernierWidgetSnapshotPayload? {
        let decoder = JSONDecoder()
        decoder.dateDecodingStrategy = .iso8601

        if let groupURL = FileManager.default
            .containerURL(forSecurityApplicationGroupIdentifier: appGroupIdentifier)?
            .appendingPathComponent("VernierWidget", isDirectory: true)
            .appendingPathComponent("snapshot.json"),
           let data = try? Data(contentsOf: groupURL),
           let decoded = try? decoder.decode(VernierWidgetSnapshotPayload.self, from: data) {
            return decoded
        }

        if let cachesDir = FileManager.default.urls(for: .cachesDirectory, in: .userDomainMask).first {
            let localURL = cachesDir
                .appendingPathComponent("VernierWidget", isDirectory: true)
                .appendingPathComponent("snapshot.json")
            if let data = try? Data(contentsOf: localURL),
               let decoded = try? decoder.decode(VernierWidgetSnapshotPayload.self, from: data) {
                return decoded
            }
        }
        return nil
    }
}

// MARK: - Timeline Entry & Provider

struct VernierWidgetEntry: TimelineEntry {
    let date: Date
    let snapshot: VernierWidgetSnapshotPayload?
    let useFahrenheit: Bool
}

struct VernierWidgetProvider: TimelineProvider {
    func placeholder(in context: Context) -> VernierWidgetEntry {
        VernierWidgetEntry(
            date: Date(),
            snapshot: .placeholder,
            useFahrenheit: UserDefaults.standard.string(forKey: "vernier.units") == "f"
        )
    }

    func getSnapshot(in context: Context, completion: @escaping (VernierWidgetEntry) -> Void) {
        let entry = VernierWidgetEntry(
            date: Date(),
            snapshot: VernierWidgetSnapshotReader.load() ?? (context.isPreview ? .placeholder : nil),
            useFahrenheit: UserDefaults.standard.string(forKey: "vernier.units") == "f"
        )
        completion(entry)
    }

    func getTimeline(in context: Context, completion: @escaping (Timeline<VernierWidgetEntry>) -> Void) {
        let now = Date()
        let entry = VernierWidgetEntry(
            date: now,
            snapshot: VernierWidgetSnapshotReader.load(),
            useFahrenheit: UserDefaults.standard.string(forKey: "vernier.units") == "f"
        )
        let nextRefresh = Calendar.current.date(byAdding: .minute, value: 30, to: now) ?? now.addingTimeInterval(1800)
        completion(Timeline(entries: [entry], policy: .after(nextRefresh)))
    }
}

// MARK: - Widget Views

struct VernierWidgetEntryView: View {
    let entry: VernierWidgetEntry

    @Environment(\.widgetFamily) private var family

    private func tempText(_ celsius: Double?) -> String {
        guard let celsius, celsius.isFinite else { return "—" }
        let value = entry.useFahrenheit ? (celsius * 9.0 / 5.0 + 32.0) : celsius
        return "\(Int(value.rounded()))°"
    }

    private func symbolName(code: Int?, isDay: Bool) -> String {
        guard let code else { return "cloud" }
        switch code {
        case 0: return isDay ? "sun.max.fill" : "moon.stars.fill"
        case 1, 2: return isDay ? "cloud.sun.fill" : "cloud.moon.fill"
        case 3: return "cloud.fill"
        case 45, 48: return "cloud.fog.fill"
        case 51...57, 80...82: return "cloud.drizzle.fill"
        case 61...67: return "cloud.rain.fill"
        case 71...77, 85, 86: return "cloud.snow.fill"
        case 95...99: return "cloud.bolt.rain.fill"
        default: return "cloud.fill"
        }
    }

    var body: some View {
        Group {
            if let snapshot = entry.snapshot {
                switch family {
                case .accessoryCircular:
                    accessoryCircularView(snapshot)
                case .accessoryRectangular:
                    accessoryRectangularView(snapshot)
                case .accessoryInline:
                    accessoryInlineView(snapshot)
                case .systemSmall:
                    systemSmallView(snapshot)
                case .systemMedium:
                    systemMediumView(snapshot)
                default:
                    systemSmallView(snapshot)
                }
            } else {
                emptySnapshotView
            }
        }
        .containerBackground(for: .widget) {
            if family == .systemSmall || family == .systemMedium {
                LinearGradient(
                    colors: [
                        Color(red: 0.08, green: 0.13, blue: 0.22),
                        Color(red: 0.04, green: 0.07, blue: 0.13)
                    ],
                    startPoint: .topLeading,
                    endPoint: .bottomTrailing
                )
            }
        }
    }

    private var emptySnapshotView: some View {
        VStack(alignment: .leading, spacing: 6) {
            Text("VERNIER")
                .font(.caption2.weight(.semibold))
                .tracking(1.2)
                .foregroundStyle(.secondary)
            Text("打开应用同步天气")
                .font(.caption)
                .foregroundStyle(.primary)
        }
        .frame(maxWidth: .infinity, maxHeight: .infinity, alignment: .leading)
    }

    private func accessoryCircularView(_ snapshot: VernierWidgetSnapshotPayload) -> some View {
        ZStack {
            AccessoryWidgetBackground()
            VStack(spacing: 1) {
                Image(systemName: symbolName(code: snapshot.weatherCode, isDay: snapshot.isDay))
                    .font(.caption2)
                Text(tempText(snapshot.temperatureC))
                    .font(.system(.title3, design: .monospaced).weight(.bold))
                    .minimumScaleFactor(0.7)
            }
        }
    }

    private func accessoryRectangularView(_ snapshot: VernierWidgetSnapshotPayload) -> some View {
        VStack(alignment: .leading, spacing: 2) {
            HStack(spacing: 4) {
                Text(snapshot.cityName)
                    .font(.headline)
                    .lineLimit(1)
                Spacer(minLength: 4)
                Image(systemName: symbolName(code: snapshot.weatherCode, isDay: snapshot.isDay))
                    .font(.caption)
            }
            HStack(alignment: .firstTextBaseline, spacing: 6) {
                Text(tempText(snapshot.temperatureC))
                    .font(.system(.title3, design: .monospaced).weight(.bold))
                Text(snapshot.conditionLabel)
                    .font(.caption)
                    .lineLimit(1)
            }
            if let alert = snapshot.alertHeadline, !alert.isEmpty {
                Text(alert)
                    .font(.caption2)
                    .lineLimit(1)
            } else {
                Text("高 \(tempText(snapshot.highC)) · 低 \(tempText(snapshot.lowC))")
                    .font(.caption2.monospacedDigit())
                    .foregroundStyle(.secondary)
            }
        }
    }

    private func accessoryInlineView(_ snapshot: VernierWidgetSnapshotPayload) -> some View {
        Label(
            "\(snapshot.cityName) \(tempText(snapshot.temperatureC)) · \(snapshot.conditionLabel)",
            systemImage: symbolName(code: snapshot.weatherCode, isDay: snapshot.isDay)
        )
    }

    private func systemSmallView(_ snapshot: VernierWidgetSnapshotPayload) -> some View {
        VStack(alignment: .leading, spacing: 6) {
            HStack {
                Text(snapshot.cityName)
                    .font(.subheadline.weight(.semibold))
                    .foregroundStyle(.white)
                    .lineLimit(1)
                Spacer()
                Image(systemName: symbolName(code: snapshot.weatherCode, isDay: snapshot.isDay))
                    .font(.subheadline)
                    .foregroundStyle(.white.opacity(0.9))
            }

            Text(tempText(snapshot.temperatureC))
                .font(.system(size: 38, weight: .bold, design: .monospaced))
                .foregroundStyle(.white)
                .minimumScaleFactor(0.75)

            Spacer(minLength: 0)

            if let alert = snapshot.alertHeadline, !alert.isEmpty {
                Text(alert)
                    .font(.caption2.weight(.semibold))
                    .foregroundStyle(Color(red: 1.0, green: 0.42, blue: 0.24))
                    .lineLimit(1)
            } else {
                Text(snapshot.conditionLabel)
                    .font(.caption.weight(.medium))
                    .foregroundStyle(.white.opacity(0.86))
                    .lineLimit(1)
            }

            HStack {
                Text("高 \(tempText(snapshot.highC)) 低 \(tempText(snapshot.lowC))")
                    .font(.caption2.monospacedDigit())
                    .foregroundStyle(.white.opacity(0.72))
                Spacer()
                if let aqi = snapshot.aqi {
                    Text("AQI \(aqi)")
                        .font(.caption2.monospacedDigit())
                        .foregroundStyle(.white.opacity(0.72))
                }
            }
        }
        .frame(maxWidth: .infinity, maxHeight: .infinity, alignment: .leading)
    }

    private func systemMediumView(_ snapshot: VernierWidgetSnapshotPayload) -> some View {
        HStack(spacing: 16) {
            VStack(alignment: .leading, spacing: 4) {
                Text(snapshot.cityName)
                    .font(.headline.weight(.bold))
                    .foregroundStyle(.white)
                    .lineLimit(1)

                Text(tempText(snapshot.temperatureC))
                    .font(.system(size: 42, weight: .bold, design: .monospaced))
                    .foregroundStyle(.white)
                    .minimumScaleFactor(0.75)

                Spacer(minLength: 0)

                Text("\(snapshot.conditionLabel) · 体感 \(tempText(snapshot.feelsLikeC))")
                    .font(.caption.weight(.medium))
                    .foregroundStyle(.white.opacity(0.84))
                    .lineLimit(1)
            }

            Rectangle()
                .fill(.white.opacity(0.16))
                .frame(width: 0.5)

            VStack(alignment: .leading, spacing: 6) {
                HStack {
                    Image(systemName: symbolName(code: snapshot.weatherCode, isDay: snapshot.isDay))
                        .foregroundStyle(.white.opacity(0.9))
                    Spacer()
                    Text("高 \(tempText(snapshot.highC)) / 低 \(tempText(snapshot.lowC))")
                        .font(.caption2.monospacedDigit())
                        .foregroundStyle(.white.opacity(0.76))
                }

                if let aqi = snapshot.aqi {
                    let cat = snapshot.aqiCategory.map { " · \($0)" } ?? ""
                    Text("空气质量 AQI \(aqi)\(cat)")
                        .font(.caption2.monospacedDigit())
                        .foregroundStyle(.white.opacity(0.82))
                        .lineLimit(1)
                }

                if let alert = snapshot.alertHeadline, !alert.isEmpty {
                    Text(alert)
                        .font(.caption2.weight(.semibold))
                        .foregroundStyle(Color(red: 1.0, green: 0.42, blue: 0.24))
                        .lineLimit(2)
                } else if let minutely = snapshot.minutelySummary, !minutely.isEmpty {
                    Text(minutely)
                        .font(.caption2)
                        .foregroundStyle(.white.opacity(0.76))
                        .lineLimit(2)
                }

                Spacer(minLength: 0)

                Text(snapshot.providerName)
                    .font(.system(size: 9, weight: .medium, design: .monospaced))
                    .foregroundStyle(.white.opacity(0.55))
                    .lineLimit(1)
            }
            .frame(maxWidth: .infinity, alignment: .leading)
        }
        .frame(maxWidth: .infinity, maxHeight: .infinity, alignment: .leading)
    }
}

struct VernierWeatherWidget: Widget {
    let kind: String = "VernierWeatherWidget"

    var body: some WidgetConfiguration {
        StaticConfiguration(kind: kind, provider: VernierWidgetProvider()) { entry in
            VernierWidgetEntryView(entry: entry)
        }
        .configurationDisplayName("Vernier 实况天气")
        .description("在主屏幕与锁屏显示实时气温、预警与分钟级临近摘要。")
        .supportedFamilies([
            .accessoryCircular,
            .accessoryRectangular,
            .accessoryInline,
            .systemSmall,
            .systemMedium
        ])
    }
}

@main
struct VernierWidgetsBundle: WidgetBundle {
    var body: some Widget {
        VernierWeatherWidget()
    }
}
