import SwiftUI

enum SkyPalette {
    private struct RGB {
        let red: Double
        let green: Double
        let blue: Double
        var color: Color { Color(red: red, green: green, blue: blue) }

        func mix(_ next: RGB, _ weight: Double) -> RGB {
            RGB(red: red + (next.red - red) * weight,
                green: green + (next.green - green) * weight,
                blue: blue + (next.blue - blue) * weight)
        }
    }

    // J2000 solar elevation, ported from the Android AtmosphericOpticsEngine.
    static func colors(for city: City, reading: Reading) -> [Color] {
        let elevation = solarElevation(date: reading.time, city: city)
        let dawn = smooth(-15, -3, elevation)
        let daylight = smooth(-5, 20, elevation)
        let wet = [.rain, .drizzle, .fog, .snow, .storm].contains(reading.weather) ? 0.69 : 0.0
        let zenith = RGB(red: 0.04, green: 0.06, blue: 0.11)
            .mix(RGB(red: 0.15, green: 0.18, blue: 0.30), dawn)
            .mix(RGB(red: 0.12, green: 0.24, blue: 0.38), daylight)
            .mix(RGB(red: 0.12, green: 0.16, blue: 0.20), wet * dawn)
        let horizon = RGB(red: 0.10, green: 0.14, blue: 0.23)
            .mix(RGB(red: 0.40, green: 0.24, blue: 0.26), dawn)
            .mix(RGB(red: 0.25, green: 0.37, blue: 0.47), daylight)
            .mix(RGB(red: 0.24, green: 0.30, blue: 0.35), wet * dawn)
        return [zenith.color, zenith.mix(horizon, 0.47).color, horizon.color]
    }

    private static func solarElevation(date: Date, city: City) -> Double {
        let n = date.timeIntervalSince1970 / 86_400 - 10_957.5
        let radians = Double.pi / 180
        let mean = (280.460 + 0.9856474 * n).truncatingRemainder(dividingBy: 360)
        let anomaly = (357.528 + 0.9856003 * n).truncatingRemainder(dividingBy: 360) * radians
        let longitude = (mean + 1.915 * sin(anomaly) + 0.020 * sin(2 * anomaly)) * radians
        let tilt = (23.439 - 0.0000004 * n) * radians
        let declination = asin(sin(tilt) * sin(longitude))
        let rightAscension = atan2(cos(tilt) * sin(longitude), cos(longitude))
        let sidereal = (280.46061837 + 360.98564736629 * n).truncatingRemainder(dividingBy: 360)
        let angle = (sidereal + city.longitude) * radians - rightAscension
        let latitude = city.latitude * radians
        let sine = sin(latitude) * sin(declination) + cos(latitude) * cos(declination) * cos(angle)
        return asin(min(1, max(-1, sine))) / radians
    }

    private static func smooth(_ from: Double, _ to: Double, _ value: Double) -> Double {
        let x = min(1, max(0, (value - from) / (to - from)))
        return x * x * (3 - 2 * x)
    }
}
