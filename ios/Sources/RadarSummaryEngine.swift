import Foundation

struct RadarFrameMetrics: Equatable, Sendable {
    let hasEcho: Bool
    let strongestDistanceKm: Int
    let compassDirection: String
    let peakIntensity: Float
    let tierLabel: String
}

enum RadarSummaryEngine {
    static let gridSize: Int = 30
    static let echoThreshold: Float = 0.11
    static let urbanCoreRadiusKm: Double = 14.0

    private static let compassLabels: [String] = [
        "正北", "东北", "正东", "东南", "正南", "西南", "正西", "西北"
    ]

    static func tierLabel(for intensity: Float) -> String {
        switch intensity {
        case ..<echoThreshold: return "未见"
        case ..<0.30: return "弱"
        case ..<0.52: return "中"
        case ..<0.72: return "强"
        default: return "很强"
        }
    }

    static func analyze(frame: RadarFrameSample) -> RadarFrameMetrics {
        analyzeDetailed(frame: frame).metrics
    }

    static func summarize(current: RadarFrameSample, previous: RadarFrameSample?) -> String {
        let currDetail = analyzeDetailed(frame: current)
        let curr = currDetail.metrics

        guard curr.hasEcho else {
            let radius = max(10, Int(current.maxRadiusKm.rounded()))
            return current.isForecast ? "周边 \(radius)km 预计无明显降水" : "周边 \(radius)km 内暂无明显降水回波"
        }

        // Model probability and observation reflectivity do not support a shared trend.
        if current.isForecast {
            return curr.compassDirection == "城区" ? "模式预报：城区附近可能有降水"
                : "模式预报：城区\(curr.compassDirection)方向可能有降水"
        }

        let locationClause = curr.compassDirection == "城区"
            ? "城区上空有\(curr.tierLabel)回波"
            : "\(curr.compassDirection)方向约 \(curr.strongestDistanceKm)km 处有\(curr.tierLabel)回波"

        guard let previous else {
            return "\(locationClause) · 实况监测"
        }

        let prevDetail = analyzeDetailed(frame: previous)
        let prev = prevDetail.metrics
        if !prev.hasEcho { return "\(locationClause) · 正在生成" }

        let deltaPeak = curr.peakIntensity - prev.peakIntensity
        let deltaDistKm = currDetail.rawDistanceKm - prevDetail.rawDistanceKm

        let trend: String
        if deltaPeak >= 0.08 { trend = "正在增强" }
        else if deltaPeak <= -0.08 { trend = "正在减弱" }
        else if curr.compassDirection != "城区" && deltaDistKm <= -4.0 { trend = "向城区靠近" }
        else if curr.compassDirection != "城区" && deltaDistKm >= 4.0 { trend = "逐步远离" }
        else { trend = "移动缓慢" }

        return "\(locationClause) · \(trend)"
    }

    private struct DetailedMetrics {
        let metrics: RadarFrameMetrics
        let rawDistanceKm: Double
    }

    private static func analyzeDetailed(frame: RadarFrameSample) -> DetailedMetrics {
        guard frame.intensities.count >= gridSize * gridSize else {
            return DetailedMetrics(
                metrics: RadarFrameMetrics(hasEcho: false, strongestDistanceKm: 0, compassDirection: "", peakIntensity: 0, tierLabel: "无回波"),
                rawDistanceKm: 0
            )
        }

        let maxRadius = max(10.0, Double(frame.maxRadiusKm))
        let halfGrid = Double(gridSize) * 0.5
        var peak: Float = 0
        var sumW: Double = 0
        var sumX: Double = 0
        var sumY: Double = 0

        for row in 0..<gridSize {
            let ny = (Double(row) + 0.5 - halfGrid) / halfGrid
            let rowOffset = row * gridSize
            for col in 0..<gridSize {
                let nx = (Double(col) + 0.5 - halfGrid) / halfGrid
                let rNorm = hypot(nx, ny)
                if rNorm > 0.98 { continue }
                let v = frame.intensities[rowOffset + col]
                if v < echoThreshold { continue }
                if v > peak { peak = v }
                let w = Double(v) * Double(v)
                sumW += w
                sumX += nx * w
                sumY += ny * w
            }
        }

        guard sumW > 0, peak >= echoThreshold else {
            return DetailedMetrics(
                metrics: RadarFrameMetrics(hasEcho: false, strongestDistanceKm: 0, compassDirection: "", peakIntensity: peak, tierLabel: "无回波"),
                rawDistanceKm: 0
            )
        }

        let cx = sumX / sumW
        let cy = sumY / sumW
        let rawDistKm = hypot(cx, cy) * maxRadius
        let tier = tierLabel(for: peak)

        if rawDistKm <= urbanCoreRadiusKm {
            return DetailedMetrics(
                metrics: RadarFrameMetrics(hasEcho: true, strongestDistanceKm: 0, compassDirection: "城区", peakIntensity: peak, tierLabel: tier),
                rawDistanceKm: rawDistKm
            )
        }

        let steppedKm = max(5, Int((rawDistKm / 5.0).rounded()) * 5)
        var bearingDeg = atan2(cx, -cy) * 180.0 / .pi
        if bearingDeg < 0 { bearingDeg += 360.0 }
        let sector = Int(((bearingDeg + 22.5).truncatingRemainder(dividingBy: 360.0)) / 45.0) % 8

        return DetailedMetrics(
            metrics: RadarFrameMetrics(hasEcho: true, strongestDistanceKm: steppedKm, compassDirection: compassLabels[sector], peakIntensity: peak, tierLabel: tier),
            rawDistanceKm: rawDistKm
        )
    }
}
