import CoreGraphics
import Foundation
import ImageIO

struct RadarPipeline: Sendable {
    private let session: URLSession

    init(session: URLSession? = nil) {
        if let session {
            self.session = session
        } else {
            let cfg = URLSessionConfiguration.default
            cfg.timeoutIntervalForRequest = 12
            cfg.httpMaximumConnectionsPerHost = 4
            cfg.httpAdditionalHeaders = ["User-Agent": "Vernier-iOS/1.2"]
            self.session = URLSession(configuration: cfg)
        }
    }

    /// Cancellation is propagated as `CancellationError` instead of being
    /// swallowed into an empty/fallback timeline.
    func fetchUnifiedTimeline(city: City, timezone: TimeZone) async throws -> RadarTimeline {
        let maxRadiusKm = RadarBasemapRepository.maxRadiusKm(forLatitude: city.latitude)
        async let liveTask = fetchRainViewerPast(city: city, timezone: timezone, maxRadiusKm: maxRadiusKm)
        async let futureTask = fetchOpenMeteoFuture(city: city, timezone: timezone, maxRadiusKm: maxRadiusKm)

        let liveFrames = await liveTask
        let futureFrames = await futureTask
        try Task.checkCancellation()

        var merged: [RadarFrameSample] = []
        merged.append(contentsOf: liveFrames)

        let lastLiveEpoch = liveFrames.last?.epochSeconds ?? Int64(Date().timeIntervalSince1970)
        let filteredFuture = futureFrames.filter { $0.epochSeconds > lastLiveEpoch + 600 }
        merged.append(contentsOf: filteredFuture)

        if !merged.isEmpty {
            let nowIdx = liveFrames.isEmpty ? 0 : (liveFrames.count - 1)
            return RadarTimeline(
                frames: merged,
                nowIndex: nowIdx,
                hasLivePast: !liveFrames.isEmpty,
                isFallback: false
            )
        }

        // Offline graceful fallback so radar canvas never crashes
        let nowEpoch = Int64(Date().timeIntervalSince1970)
        let emptyGrid = Array(repeating: Float(0), count: 900)
        let fallbackFrames = (0..<7).map { offset -> RadarFrameSample in
            let ts = nowEpoch + Int64(offset * 3600)
            return RadarFrameSample(
                epochSeconds: ts,
                labelTime: Self.formatClock(epoch: ts, timezone: timezone),
                isForecast: offset > 0,
                intensities: emptyGrid,
                echo50kmMean: 0,
                echo50kmPeak: 0,
                maxRadiusKm: maxRadiusKm
            )
        }
        return RadarTimeline(frames: fallbackFrames, nowIndex: 0, hasLivePast: false, isFallback: true)
    }

    // MARK: - RainViewer Live Past (6 frames, color=2 Universal Blue, 30x30 sampling)

    private func fetchRainViewerPast(city: City, timezone: TimeZone, maxRadiusKm: Float) async -> [RadarFrameSample] {
        if Task.isCancelled { return [] }
        guard let metaURL = URL(string: "https://api.rainviewer.com/public/weather-maps.json") else { return [] }
        guard let (data, resp) = try? await session.data(from: metaURL),
              let http = resp as? HTTPURLResponse, (200..<300).contains(http.statusCode),
              let reply = try? JSONDecoder().decode(RainViewerMeta.self, from: data) else {
            return []
        }

        let host = reply.host
        let past = Array((reply.radar.past ?? []).sorted { $0.time < $1.time }.suffix(6))
        guard !past.isEmpty else { return [] }

        let latStr = String(format: "%.4f", city.latitude)
        let lonStr = String(format: "%.4f", city.longitude)

        var results: [RadarFrameSample] = []
        if Task.isCancelled { return [] }
        await withTaskGroup(of: RadarFrameSample?.self) { group in
            for item in past {
                guard let url = URL(string: "\(host)\(item.path)/256/7/\(latStr)/\(lonStr)/2/0_0.png") else { continue }
                group.addTask {
                    guard let (imgData, r) = try? await self.session.data(from: url),
                          let h = r as? HTTPURLResponse, (200..<300).contains(h.statusCode),
                          let src = CGImageSourceCreateWithData(imgData as CFData, nil),
                          let cgImg = CGImageSourceCreateImageAtIndex(src, 0, nil) else {
                        return nil
                    }
                    let grid = Self.sampleRainViewerGrid(cgImg)
                    let stats = Self.compute50kmStats(grid900: grid, maxRadiusKm: maxRadiusKm)
                    let ts = Int64(item.time)
                    return RadarFrameSample(
                        epochSeconds: ts,
                        labelTime: Self.formatClock(epoch: ts, timezone: timezone),
                        isForecast: false,
                        intensities: grid,
                        echo50kmMean: stats.mean,
                        echo50kmPeak: stats.peak,
                        maxRadiusKm: maxRadiusKm
                    )
                }
            }
            for await sample in group {
                if let sample { results.append(sample) }
            }
        }
        if Task.isCancelled { return [] }
        return results.sorted { $0.epochSeconds < $1.epochSeconds }
    }

    // MARK: - Open-Meteo 5x5 Grid Upsampled to 30x30 (Future 6h)

    private func fetchOpenMeteoFuture(city: City, timezone: TimeZone, maxRadiusKm: Float) async -> [RadarFrameSample] {
        if Task.isCancelled { return [] }
        let clampedLat = min(max(city.latitude, -84.0), 84.0)
        let cosLat = max(0.25, cos(clampedLat * .pi / 180.0))
        let halfDegLat = min(max(Double(maxRadiusKm) / 111.32, 0.35), 1.45)
        let halfDegLon = min(max(Double(maxRadiusKm) / (111.32 * cosLat), 0.35), 2.20)
        let stepLat = halfDegLat / 2.0
        let stepLon = halfDegLon / 2.0

        var lats: [String] = []
        var lons: [String] = []
        for row in 0..<5 {
            let lat = clampedLat + Double(2 - row) * stepLat
            for col in 0..<5 {
                let lon = city.longitude + Double(col - 2) * stepLon
                lats.append(String(format: "%.4f", lat))
                lons.append(String(format: "%.4f", lon))
            }
        }

        var comps = URLComponents(string: "https://api.open-meteo.com/v1/forecast")
        comps?.queryItems = [
            URLQueryItem(name: "latitude", value: lats.joined(separator: ",")),
            URLQueryItem(name: "longitude", value: lons.joined(separator: ",")),
            URLQueryItem(name: "hourly", value: "precipitation,precipitation_probability"),
            URLQueryItem(name: "forecast_hours", value: "7"),
            URLQueryItem(name: "timezone", value: "auto"),
            URLQueryItem(name: "timeformat", value: "unixtime"),
            URLQueryItem(name: "cell_selection", value: "nearest")
        ]
        guard let url = comps?.url,
              let (data, resp) = try? await session.data(from: url),
              let http = resp as? HTTPURLResponse, (200..<300).contains(http.statusCode),
              let replies = try? JSONDecoder().decode([OpenMeteoGridReply].self, from: data),
              replies.count == 25,
              let times = replies.first?.hourly.time else {
            return []
        }

        let hourCount = min(times.count, 7)
        var frames: [RadarFrameSample] = []

        for h in 0..<hourCount {
            var coarse = Array(repeating: Float(0), count: 25)
            for idx in 0..<25 {
                let mm = (replies[idx].hourly.precipitation?.value(at: h) ?? nil) ?? 0.0
                let prob = (replies[idx].hourly.precipitation_probability?.value(at: h) ?? nil) ?? 0
                if mm < 0.08 && prob < 35 {
                    coarse[idx] = 0
                } else {
                    let mmTier: Float
                    switch mm {
                    case 8.0...: mmTier = 0.92
                    case 3.0..<8.0: mmTier = 0.68
                    case 0.8..<3.0: mmTier = 0.44
                    case 0.1..<0.8: mmTier = 0.24
                    default: mmTier = 0.0
                    }
                    let probTier: Float = prob >= 75 ? 0.30 : (prob >= 50 ? 0.20 : 0.0)
                    coarse[idx] = max(mmTier, probTier)
                }
            }

            let grid30 = Self.upsample5x5To30x30(coarse)
            let stats = Self.compute50kmStats(grid900: grid30, maxRadiusKm: maxRadiusKm)
            let ts = Int64(times[h])
            frames.append(
                RadarFrameSample(
                    epochSeconds: ts,
                    labelTime: Self.formatClock(epoch: ts, timezone: timezone),
                    isForecast: true,
                    intensities: grid30,
                    echo50kmMean: stats.mean,
                    echo50kmPeak: stats.peak,
                    maxRadiusKm: maxRadiusKm
                )
            )
        }
        return frames
    }

    // MARK: - Signal Processing Helpers

    private static func sampleRainViewerGrid(_ image: CGImage) -> [Float] {
        let w = 256
        let h = 256
        var pixels = [UInt8](repeating: 0, count: w * h * 4)
        let cs = CGColorSpaceCreateDeviceRGB()
        guard let ctx = CGContext(
            data: &pixels,
            width: w,
            height: h,
            bitsPerComponent: 8,
            bytesPerRow: w * 4,
            space: cs,
            bitmapInfo: CGImageAlphaInfo.premultipliedLast.rawValue
        ) else {
            return Array(repeating: 0, count: 900)
        }
        ctx.draw(image, in: CGRect(x: 0, y: 0, width: w, height: h))

        var grid = [Float](repeating: 0, count: 900)
        for gy in 0..<30 {
            let py = min(h - 1, max(0, Int(((Float(gy) + 0.5) / 30.0) * Float(h))))
            for gx in 0..<30 {
                let px = min(w - 1, max(0, Int(((Float(gx) + 0.5) / 30.0) * Float(w))))
                let offset = (py * w + px) * 4
                let r = pixels[offset]
                let g = pixels[offset + 1]
                let b = pixels[offset + 2]
                let a = pixels[offset + 3]
                grid[gy * 30 + gx] = decodeUniversalBlueIntensity(r: r, g: g, b: b, a: a)
            }
        }
        return grid
    }

    private static func decodeUniversalBlueIntensity(r: UInt8, g: UInt8, b: UInt8, a: UInt8) -> Float {
        guard a >= 28 else { return 0 }
        let rf = Float(r) / 255.0
        let gf = Float(g) / 255.0
        let bf = Float(b) / 255.0
        // Universal Blue scheme: light cyan -> deep blue -> yellow -> red -> magenta
        if rf > 0.72 && gf < 0.35 { return 0.90 }        // red / magenta extreme
        if rf > 0.70 && gf > 0.45 && bf < 0.35 { return 0.74 } // orange / yellow heavy
        if bf > 0.55 && rf < 0.40 {
            let depth = 1.0 - gf * 0.65
            return min(0.65, max(0.18, 0.22 + depth * 0.42))
        }
        let luma = 0.299 * rf + 0.587 * gf + 0.114 * bf
        return luma > 0.12 ? min(0.45, luma * 0.6) : 0
    }

    private static func upsample5x5To30x30(_ coarse: [Float]) -> [Float] {
        var out = [Float](repeating: 0, count: 900)
        for gy in 0..<30 {
            let fy = (Float(gy) + 0.5) / 30.0 * 4.0
            let y0 = min(3, Int(floor(fy)))
            let y1 = min(4, y0 + 1)
            let ty = fy - Float(y0)
            for gx in 0..<30 {
                let fx = (Float(gx) + 0.5) / 30.0 * 4.0
                let x0 = min(3, Int(floor(fx)))
                let x1 = min(4, x0 + 1)
                let tx = fx - Float(x0)

                let c00 = coarse[y0 * 5 + x0]
                let c10 = coarse[y0 * 5 + x1]
                let c01 = coarse[y1 * 5 + x0]
                let c11 = coarse[y1 * 5 + x1]
                let top = c00 + (c10 - c00) * tx
                let bot = c01 + (c11 - c01) * tx
                let val = top + (bot - top) * ty
                out[gy * 30 + gx] = val < 0.14 ? 0 : min(1.0, val)
            }
        }
        return out
    }

    private static func compute50kmStats(grid900: [Float], maxRadiusKm: Float) -> (mean: Float, peak: Float) {
        let half = 15.0 as Float
        let sigma: Float = 25.0
        var sumW: Float = 0
        var sumV: Float = 0
        var samples: [Float] = []
        samples.reserveCapacity(120)

        for gy in 0..<30 {
            let ny = (Float(gy) + 0.5 - half) / half
            for gx in 0..<30 {
                let nx = (Float(gx) + 0.5 - half) / half
                let dKm = hypot(nx, ny) * maxRadiusKm
                guard dKm <= 50.0 else { continue }
                let v = grid900[gy * 30 + gx]
                let w = exp(-(dKm * dKm) / (2.0 * sigma * sigma))
                sumW += w
                sumV += v * w
                samples.append(v)
            }
        }
        let mean = sumW > 0 ? (sumV / sumW) : 0
        guard !samples.isEmpty else { return (mean, 0) }
        samples.sort()
        let p95Index = Int(Float(samples.count - 1) * 0.95)
        return (mean, samples[p95Index])
    }

    private static func formatClock(epoch: Int64, timezone: TimeZone) -> String {
        var cal = Calendar(identifier: .gregorian)
        cal.timeZone = timezone
        let parts = cal.dateComponents([.hour, .minute], from: Date(timeIntervalSince1970: TimeInterval(epoch)))
        return String(format: "%02d:%02d", parts.hour ?? 0, parts.minute ?? 0)
    }
}

private struct RainViewerMeta: Decodable {
    struct Radar: Decodable {
        struct Item: Decodable {
            let time: TimeInterval
            let path: String
        }
        let past: [Item]?
    }
    let host: String
    let radar: Radar
}

private struct OpenMeteoGridReply: Decodable {
    struct Hourly: Decodable {
        let time: [TimeInterval]
        let precipitation: [Double?]?
        let precipitation_probability: [Int?]?
    }
    let hourly: Hourly
}
