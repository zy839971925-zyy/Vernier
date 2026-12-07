import SwiftUI

/// Reusable 120-tick precision vernier bezel shared by WeatherDial and RadarPage.
struct VernierDialFrame<CenterFace: View>: View {
    let angleRadians: Double
    let isDragging: Bool
    let animate: Bool
    let feedback: Bool
    let onBeginDrag: () -> Void
    let onAngleDelta: (Double) -> Void
    let onEndDrag: () -> Void
    private let centerFace: () -> CenterFace

    @Environment(\.colorScheme) private var scheme
    @GestureState private var gestureActive = false
    @Environment(\.accessibilityReduceMotion) private var reduceMotion
    @State private var gestureLocked = false
    @State private var gestureRejected = false
    @State private var previousTouchAngle: Double?

    init(
        angleRadians: Double,
        isDragging: Bool,
        animate: Bool = true,
        feedback: Bool = true,
        onBeginDrag: @escaping () -> Void,
        onAngleDelta: @escaping (Double) -> Void,
        onEndDrag: @escaping () -> Void,
        @ViewBuilder centerFace: @escaping () -> CenterFace
    ) {
        self.angleRadians = angleRadians
        self.isDragging = isDragging
        self.animate = animate
        self.feedback = feedback
        self.onBeginDrag = onBeginDrag
        self.onAngleDelta = onAngleDelta
        self.onEndDrag = onEndDrag
        self.centerFace = centerFace
    }

    var body: some View {
        GeometryReader { proxy in
            let side = min(proxy.size.width, proxy.size.height)
            let center = CGPoint(x: proxy.size.width * 0.5, y: proxy.size.height * 0.5)
            let innerDiameter = side * 0.72

            ZStack {
                Circle()
                    .fill(RadialGradient(
                        colors: wellColors,
                        center: UnitPoint(x: 0.39, y: 0.24),
                        startRadius: 0,
                        endRadius: side * 0.48
                    ))
                    .overlay {
                        Circle().inset(by: 3).strokeBorder(Color.primary.opacity(0.10), lineWidth: 1)
                    }
                    .overlay {
                        Circle().strokeBorder(Color.primary.opacity(0.20), lineWidth: 1)
                    }
                    .overlay {
                        Circle().strokeBorder(
                            VernierPalette.signalOrange(for: scheme).opacity(isDragging ? 0.42 : 0.08),
                            lineWidth: isDragging ? 1.5 : 0.75
                        )
                        .animation(animate && !reduceMotion ? .easeOut(duration: 0.18) : nil, value: isDragging)
                    }
                    .frame(width: innerDiameter, height: innerDiameter)

                Canvas { context, size in
                    drawScale(in: &context, size: size)
                }
                .allowsHitTesting(false)

                centerFace()
                    .frame(width: side * 0.68, height: side * 0.68)
                    .clipShape(Circle())

                VStack {
                    Capsule()
                        .fill(VernierPalette.signalOrange(for: scheme))
                        .frame(width: isDragging ? 3.5 : 3.0, height: side * 0.056)
                    Spacer(minLength: 0)
                }
                .frame(width: side, height: side)
                .padding(.top, side * 0.004)
                .rotationEffect(.radians(angleRadians))
                .animation(animate && !reduceMotion && !isDragging ? .spring(response: 0.27, dampingFraction: 0.92) : nil, value: angleRadians)
                .allowsHitTesting(false)
            }
            .frame(maxWidth: .infinity, maxHeight: .infinity)
            .contentShape(Circle())
            .gesture(
                DragGesture(minimumDistance: 3)
                    .updating($gestureActive) { _, active, _ in active = true }
                    .onChanged { value in
                        handleDrag(value: value, center: center, side: side)
                    }
                    .onEnded { _ in
                        finishDrag()
                    }
            )
            .onChange(of: gestureActive) { _, active in
                if !active { finishDrag() }
            }
            .onDisappear { finishDrag() }
        }
        .aspectRatio(1, contentMode: .fit)
    }

    private func drawScale(in context: inout GraphicsContext, size: CGSize) {
        let radius = min(size.width, size.height) * 0.47
        let center = CGPoint(x: size.width * 0.5, y: size.height * 0.5)
        let rawPtrDeg = angleRadians * 180.0 / .pi
        let ptrDeg = ((rawPtrDeg.truncatingRemainder(dividingBy: 360.0)) + 360.0).truncatingRemainder(dividingBy: 360.0)

        let orangeRGB: (Double, Double, Double) = scheme == .dark ? (1.0, 0.35, 0.21) : (0.85, 0.27, 0.18)
        let baseRGB: (Double, Double, Double) = scheme == .dark ? (1.0, 1.0, 1.0) : (0.08, 0.10, 0.14)

        for tick in DialGeometry.ticks.indices {
            let dir = DialGeometry.ticks[tick]
            let tickDeg = Double(tick) * 3.0
            var dDeg = abs(tickDeg - ptrDeg)
            if dDeg > 180.0 { dDeg = 360.0 - dDeg }

            // Gaussian magnetic stretch + signal-orange tint near pointer
            let gauss = exp(-(dDeg * dDeg) / (2.0 * 16.0 * 16.0))
            let major = tick.isMultiple(of: 30)
            let medium = tick.isMultiple(of: 5)
            let outer = radius * 0.94 + CGFloat(gauss * (isDragging ? 3.5 : 2.0))
            let baseLen = radius * (major ? 0.15 : medium ? 0.10 : 0.062)
            let inner = outer - baseLen - CGFloat(gauss * (isDragging ? 4.0 : 2.2))

            let tint = gauss * (isDragging ? 0.90 : 0.62)
            let r = baseRGB.0 * (1 - tint) + orangeRGB.0 * tint
            let g = baseRGB.1 * (1 - tint) + orangeRGB.1 * tint
            let b = baseRGB.2 * (1 - tint) + orangeRGB.2 * tint
            let alpha = min(1.0, (major ? 0.88 : 0.38) + gauss * 0.45)

            var path = Path()
            path.move(to: CGPoint(x: center.x + dir.x * inner, y: center.y + dir.y * inner))
            path.addLine(to: CGPoint(x: center.x + dir.x * outer, y: center.y + dir.y * outer))
            context.stroke(
                path,
                with: .color(Color(red: r, green: g, blue: b, opacity: alpha)),
                style: StrokeStyle(lineWidth: (major ? 2.0 : 1.0) + CGFloat(gauss * 0.45), lineCap: .round)
            )
        }
    }

    private func handleDrag(value: DragGesture.Value, center: CGPoint, side: CGFloat) {
        if gestureRejected { return }
        let startR = hypot(value.startLocation.x - center.x, value.startLocation.y - center.y)
        guard startR >= side * 0.28 else { return }

        let dx = Double(value.location.x - value.startLocation.x)
        let dy = Double(value.location.y - value.startLocation.y)
        if !gestureLocked {
            guard hypot(dx, dy) >= 5.0 else { return }
            let rx = Double(value.startLocation.x - center.x)
            let ry = Double(value.startLocation.y - center.y)
            let rLen = max(1.0, hypot(rx, ry))
            let radProj = abs(dx * (rx / rLen) + dy * (ry / rLen))
            let tangProj = abs(dx * (-ry / rLen) + dy * (rx / rLen))
            if radProj > tangProj * 1.3 {
                gestureRejected = true
                return
            }
            gestureLocked = true
            previousTouchAngle = atan2(Double(value.startLocation.y - center.y), Double(value.startLocation.x - center.x))
            if feedback { VernierHaptics.shared.prepare() }
            onBeginDrag()
        }

        let r = hypot(value.location.x - center.x, value.location.y - center.y)
        guard r >= side * 0.18 else { previousTouchAngle = nil; return }
        let nextAngle = atan2(Double(value.location.y - center.y), Double(value.location.x - center.x))
        if let prev = previousTouchAngle {
            let delta = atan2(sin(nextAngle - prev), cos(nextAngle - prev))
            if abs(delta) > 0.0001 { onAngleDelta(delta) }
        }
        previousTouchAngle = nextAngle
    }

    private func finishDrag() {
        if gestureLocked { onEndDrag() }
        gestureLocked = false
        gestureRejected = false
        previousTouchAngle = nil
    }

    private var wellColors: [Color] {
        if scheme == .dark {
            [Color(red: 0.10, green: 0.14, blue: 0.21).opacity(0.65),
             Color(red: 0.06, green: 0.09, blue: 0.15).opacity(0.88)]
        } else {
            [.white.opacity(0.76), Color(red: 0.78, green: 0.84, blue: 0.90).opacity(0.68)]
        }
    }
}

struct WeatherDial: View {
    let reading: Reading
    let forecast: Forecast
    @Binding var selection: Date?
    @Binding var previewIndex: Double?
    let animate: Bool
    let feedback: Bool

    @State private var floatingIndex = 0.0
    @State private var dragging = false
    /// Last mechanical 5° detent position (1/3-hour units; 1 hour = 15°),
    /// reset on every grab so page switches never replay a stale tick.
    @State private var lastDetent = 0

    private var index: Int {
        if let selection, let i = forecast.hours.firstIndex(where: { $0.time == selection }) { return i }
        return forecast.hours.lastIndex(where: { $0.time <= forecast.current.time }) ?? 0
    }

    private var nowIndex: Int {
        forecast.hours.lastIndex { $0.time <= forecast.current.time } ?? 0
    }

    /// 5° mechanical detent in 1/3-hour units (1 hour = 15° on this dial).
    private func detent(of position: Double) -> Int { Int((position * 3.0).rounded()) }

    private func dayOffset(of hourIndex: Int) -> Int {
        guard let hour = forecast.hours.value(at: hourIndex) else { return 0 }
        var cal = Calendar(identifier: .gregorian)
        cal.timeZone = forecast.zone
        return cal.dateComponents([.day],
            from: cal.startOfDay(for: forecast.current.time),
            to: cal.startOfDay(for: hour.time)).day ?? 0
    }

    /// Classify an hour-crossing as now-anchor / midnight-cross / plain tick
    /// (Android `NOW_ANCHOR` / `MIDNIGHT_CROSS` / `TICK_NORMAL` parity).
    private func fireHourFeedback(target: Int) {
        guard feedback, target != index, forecast.hours.value(at: target) != nil else { return }
        if target == nowIndex {
            VernierHaptics.shared.anchor()
        } else if dayOffset(of: target) != dayOffset(of: index) {
            VernierHaptics.shared.midnight()
        } else {
            VernierHaptics.shared.tick()
        }
    }

    private var angle: Double {
        if let previewIndex, !forecast.hours.isEmpty {
            let pos = min(Double(forecast.hours.count - 1), max(0, previewIndex))
            let left = Int(pos)
            let right = min(left + 1, forecast.hours.count - 1)
            let a = phase(at: forecast.hours[left].time)
            let b = phase(at: forecast.hours[right].time)
            return (a + (b - a) * (pos - Double(left))) * .pi / 12
        }
        let date = forecast.hours.value(at: index)?.time ?? reading.time
        return phase(at: date) * .pi / 12
    }

    private func phase(at date: Date) -> Double {
        let local = date.timeIntervalSince1970 + Double(forecast.zone.secondsFromGMT(for: date))
        let day = floor((forecast.current.time.timeIntervalSince1970
                         + Double(forecast.zone.secondsFromGMT(for: forecast.current.time))) / 86_400)
        return local / 3_600 - day * 24
    }

    var body: some View {
        VernierDialFrame(
            angleRadians: angle,
            isDragging: dragging,
            animate: animate,
            feedback: feedback,
            onBeginDrag: {
                floatingIndex = Double(index)
                dragging = true
                previewIndex = floatingIndex
                lastDetent = detent(of: floatingIndex)
                VernierHaptics.shared.resetThrottle()
            },
            onAngleDelta: { delta in
                guard !forecast.hours.isEmpty else { return }
                floatingIndex = min(Double(forecast.hours.count - 1), max(0, floatingIndex + delta * 12 / .pi))
                previewIndex = floatingIndex
                let detent = detent(of: floatingIndex)
                if detent != lastDetent {
                    lastDetent = detent
                    let target = Int(floatingIndex.rounded())
                    if target != index { fireHourFeedback(target: target) }
                    else if feedback { VernierHaptics.shared.tick() }
                }
                commit(Int(floatingIndex.rounded()))
            },
            onEndDrag: {
                if dragging { previewIndex = nil }
                dragging = false
            }
        ) {
            FlowingWeatherMatrix(reading: reading, animate: animate, scrubbing: previewIndex != nil)
        }
        .accessibilityElement(children: .ignore)
        .accessibilityLabel("天气时间拨盘")
        .accessibilityValue("\(forecast.clock(reading.time))，\(reading.weather.label)")
        .accessibilityAdjustableAction { direction in
            switch direction {
            case .increment: fireHourFeedback(target: index + 1); commit(index + 1)
            case .decrement: fireHourFeedback(target: index - 1); commit(index - 1)
            @unknown default: break
            }
        }
    }

    /// Selection update only — feedback is dispatched by the detent path
    /// (`onAngleDelta` / accessibility) so one crossing fires exactly once.
    private func commit(_ target: Int) {
        guard let hour = forecast.hours.value(at: target), hour.id != selection, target != index else { return }
        selection = hour.id
    }
}

private enum DialGeometry {
    static let ticks: [CGPoint] = (0..<120).map {
        let angle = Double($0) * .pi / 60
        return CGPoint(x: sin(angle), y: -cos(angle))
    }
}
