import Foundation

/// Hour-domain motion shared by the dial and tape. No paths are sampled from
/// display refresh rate. A single coast can move at most one hour; pausing the
/// finger or turning on Reduce Motion suppresses it.
struct InstrumentDrag {
    private var lastDate: Date?
    private var lastPosition = 0.0
    private(set) var velocity = 0.0

    mutating func record(position: Double, at date: Date) {
        guard position.isFinite else { return }
        if let lastDate {
            let dt = date.timeIntervalSince(lastDate)
            if dt > 0 {
                let sample = min(28, max(-28, (position - lastPosition) / max(0.001, dt)))
                velocity += (sample - velocity) * (1 - exp(-dt / 0.024))
            }
        }
        lastDate = date
        lastPosition = position
    }

    static func detent(_ position: Double, from current: Int, last: Int) -> Int {
        guard position.isFinite, last > 0 else { return 0 }
        let value = min(Double(last), max(0, position))
        var candidate = Int(value.rounded())
        if candidate > current && value < Double(candidate) - 0.44 { candidate -= 1 }
        if candidate < current && value > Double(candidate) + 0.44 { candidate += 1 }
        return min(last, max(0, candidate))
    }

    func velocity(at date: Date) -> Double {
        guard let lastDate else { return 0 }
        let age = date.timeIntervalSince(lastDate)
        guard age >= 0 && age < 0.085 else { return 0 }
        return velocity * (1 - age / 0.085)
    }

    func target(position: Double, detent: Int, last: Int, at date: Date) -> Int {
        guard let lastDate, last > 0, position.isFinite else { return min(max(0, last), max(0, detent)) }
        let age = date.timeIntervalSince(lastDate)
        guard age >= 0 && age < 0.085 && abs(velocity) > 3 else { return detent }
        let lead = min(0.31, (abs(velocity) - 3) * 0.034) * (1 - age / 0.085)
        let projected = position + (velocity > 0 ? lead : -lead)
        if velocity > 0 && projected >= Double(detent) + 0.56 { return min(last, detent + 1) }
        if velocity < 0 && projected <= Double(detent) - 0.56 { return max(0, detent - 1) }
        return detent
    }
}

/// Shared, finite 180–255 ms critical-damping trajectory. Only the dial and
/// tape consume this curve; the weather store receives exactly one final hour.
struct InstrumentSnap: Equatable {
    let start: Date
    let from: Double
    let target: Int
    let velocity: Double

    var duration: Double {
        let distance = abs(Double(target) - from)
        return distance < 0.52 ? 0.18 : (distance < 1.5 ? 0.205 : 0.255)
    }

    func position(at date: Date) -> Double {
        let delta = Double(target) - from
        let t = min(1, max(0, date.timeIntervalSince(start) / duration))
        guard abs(delta) > 0.002 && t < 1 else { return Double(target) }
        let initial = min(4.8, max(0, velocity * duration / delta))
        let k = 6.6 - initial
        let u = (1 - (1 + k * t) * exp(-6.6 * t)) / (1 - (1 + k) * exp(-6.6))
        return from + delta * min(1, max(0, u))
    }
}
