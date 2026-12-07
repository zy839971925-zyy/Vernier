import SwiftUI

struct RadarPage: View {
    @Bindable var store: WeatherStore
    let animate: Bool
    let feedback: Bool
    let swipe: (Int) -> Void

    @Environment(\.layoutMetrics) private var metrics
    @Environment(\.colorScheme) private var scheme

    @State private var visualPos: Double = 0
    @State private var dragging = false
    @State private var playing = false
    @State private var playStartPos: Double = 0
    @State private var playStartTime: Date = .now
    // R09-08: stored tasks so basemap/refresh work can be cancelled.
    @State private var basemapTask: Task<Void, Never>?
    @State private var reloadTask: Task<Void, Never>?

    private var frames: [RadarFrameSample] { store.radarTimeline?.frames ?? [] }
    private var nowIndex: Int { store.radarTimeline?.nowIndex ?? 0 }

    private var currentIndex: Int {
        guard !frames.isEmpty else { return 0 }
        return min(frames.count - 1, max(0, Int(visualPos.rounded())))
    }

    private var currentFrame: RadarFrameSample? { frames.value(at: currentIndex) }
    private var previousFrame: RadarFrameSample? { currentIndex > 0 ? frames.value(at: currentIndex - 1) : nil }

    private var summaryText: String {
        if store.isRadarLoading && frames.isEmpty { return "正在同步降水回波与单色底图…" }
        guard let curr = currentFrame else { return "暂无雷达回波数据" }
        return RadarSummaryEngine.summarize(current: curr, previous: previousFrame)
    }

    private var dialAngleRadians: Double {
        ((visualPos - Double(nowIndex)) / 12.0) * 2.0 * .pi
    }

    var body: some View {
        TimelineView(.animation(minimumInterval: nil, paused: !playing || frames.count < 2)) { timeline in
            let activePos = resolvedPlaybackPosition(at: timeline.date)
            Group {
                if metrics.usesSplitColumns {
                    expandedInstrumentLayout(pos: activePos)
                } else {
                    verticalInstrumentLayout(pos: activePos)
                }
            }
            .onChange(of: timeline.date) { _, date in
                if playing { visualPos = resolvedPlaybackPosition(at: date) }
            }
        }
        .task(id: store.city.id) {
            await store.reloadRadar(force: false, isDark: scheme == .dark)
            syncVisualPosToNow()
        }
        .onChange(of: store.radarTimeline) { _, _ in
            if !dragging && !playing { syncVisualPosToNow() }
        }
        .onChange(of: scheme) { _, newScheme in
            basemapTask?.cancel()
            basemapTask = Task { await store.updateRadarBasemap(isDark: newScheme == .dark) }
        }
        .onDisappear {
            basemapTask?.cancel()
            reloadTask?.cancel()
        }
    }

    // MARK: - Expanded iPadOS / iPhone Duo Landscape Layout (Zero Bottom Void!)

    private func expandedInstrumentLayout(pos: Double) -> some View {
        // Short windows (landscape phone / short iPad split): shrink the dial
        // and let content scroll instead of clipping.
        // 横屏仪表占横向主宽（iPad 横屏雷达显著放大）：宽度预算取窗口宽 0.52、上限 620。
        // 高度预算连续线性（max(220, h − 190)），550pt 处无 260 上限的跳变；
        // 宽度档位复用 LayoutMetrics 的 tier/hysteresis，不另设断点。
        let shortWindow = metrics.size.height < 550
        let contentWidth = max(1, min(1240, metrics.size.width) - metrics.horizontalPadding * 2)
        let spacing: CGFloat = 24
        let rightDeckTarget = min(520, max(0, (contentWidth - spacing) * 0.46))
        let leftBudget = max(1, contentWidth - spacing - rightDeckTarget)
        let heightBudget = max(160, metrics.size.height - 190)
        let fittedDialSize = min(leftBudget, 620, heightBudget)
        let content = VStack(alignment: .leading, spacing: 18) {
            radarHeader
            Spacer(minLength: 0)
            HStack(alignment: .center, spacing: spacing) {
                VStack(spacing: 16) {
                    radarDial(pos: pos)
                        .frame(width: fittedDialSize, height: fittedDialSize)
                    summaryPill
                }
                .frame(maxWidth: .infinity)

                VStack(alignment: .leading, spacing: 16) {
                    clockAndModeRow
                    waveformCard(pos: pos)
                    metricsAndLegendCard
                }
                .frame(width: rightDeckTarget)
            }
            Spacer(minLength: 0)
        }
        .padding(.horizontal, metrics.horizontalPadding)
        .frame(maxWidth: 1240)
        .frame(maxWidth: .infinity, maxHeight: .infinity)
        .padding(.top, 8)
        .padding(.bottom, 20)
        return Group {
            if metrics.hasActiveDivision {
                VStack(alignment: .leading, spacing: 8) {
                    radarHeader
                    VernierAdaptiveSplitContainer(spacing: spacing, primaryWidth: fittedDialSize) {
                        ScrollView {
                            VStack(spacing: 16) {
                                radarDial(pos: pos)
                                    .frame(maxWidth: min(fittedDialSize, metrics.dialMaxDiameter * 1.35))
                                summaryPill
                            }
                        }
                    } secondary: {
                        ScrollView {
                            VStack(alignment: .leading, spacing: 16) {
                                clockAndModeRow
                                waveformCard(pos: pos)
                                metricsAndLegendCard
                            }
                        }
                    }
                }
                .padding(.horizontal, metrics.horizontalPadding)
                .padding(.bottom, 88)
            } else if shortWindow {
                ScrollView { content }
                .id("radar-expanded-scroll")
            } else {
                content
            }
        }
    }

    // MARK: - Compact & Medium Vertical Layout (1:1 Android Rhythm)

    private func verticalInstrumentLayout(pos: Double) -> some View {
        ScrollView {
            VStack(alignment: .leading, spacing: 16) {
                radarHeader
                radarDial(pos: pos)
                    .frame(maxWidth: min(metrics.size.width - metrics.horizontalPadding * 2, 560))
                    .frame(maxWidth: .infinity)
                summaryPill.frame(maxWidth: .infinity)
                clockAndModeRow
                waveformCard(pos: pos)
                legendRow
                Text("默认锚定「此刻」，向右滑动波形或顺时针旋转外圈直看未来 6 小时，向左可回看实况。")
                    .font(.caption)
                    .foregroundStyle(.primary.opacity(0.68))
                    .frame(maxWidth: .infinity, alignment: .leading)
            }
            .frame(maxWidth: metrics.tier == .medium ? 640 : .infinity)
            .frame(maxWidth: .infinity)
            .padding(.horizontal, metrics.horizontalPadding)
            .padding(.top, 10)
            .padding(.bottom, metrics.tier == .compact ? 88 : 28)
        }
        .id("radar-main-scroll")
        .refreshable {
            playing = false
            await store.reloadRadar(force: true, isDark: scheme == .dark)
            syncVisualPosToNow()
        }
    }

    // MARK: - Components

    private var radarHeader: some View {
        HStack(alignment: .top) {
            SectionHeader(title: "雷达", subtitle: "\(store.city.name) · \((store.radarTimeline?.hasLivePast ?? false) ? "实况与未来 6 小时" : "未来 6 小时降水推演")", swipe: swipe)
            VStack(alignment: .trailing, spacing: 5) {
                Button {
                    playing = false
                    if feedback { VernierHaptics.shared.buttonFeedback() }
                    reloadTask?.cancel()
                    reloadTask = Task {
                        await store.reloadRadar(force: true, isDark: scheme == .dark)
                        syncVisualPosToNow()
                    }
                } label: {
                    VernierIcon(.refresh, size: 18)
                        .rotationEffect(.degrees(store.isRadarLoading ? 360 : 0))
                        .animation(store.isRadarLoading && animate ? .linear(duration: 0.9).repeatForever(autoreverses: false) : .default, value: store.isRadarLoading)
                        .frame(width: 44, height: 44)
                }
                .buttonStyle(.plain)
                .vernierGlassChrome(in: Circle(), interactive: true)
                .disabled(store.isRadarLoading)
                .hoverEffect(.lift)
                .accessibilityLabel("刷新降水雷达")

                if let updated = store.radarLastUpdatedAt {
                    let clock = store.forecast?.clock(updated) ?? updated.formatted(.dateTime.hour().minute())
                    Text("更新 · \(clock)")
                        .font(.caption2.monospacedDigit())
                        .foregroundStyle(.primary.opacity(0.72))
                }
            }
        }
    }

    private func radarDial(pos: Double) -> some View {
        VernierDialFrame(
            angleRadians: ((pos - Double(nowIndex)) / 12.0) * 2.0 * .pi,
            isDragging: dragging,
            animate: animate,
            feedback: feedback,
            onBeginDrag: {
                playing = false
                dragging = true
                VernierHaptics.shared.resetThrottle()
                if feedback { VernierHaptics.shared.prepare() }
            },
            onAngleDelta: { delta in
                guard frames.count > 1 else { return }
                let stepDelta = delta / (2.0 * .pi) * 12.0
                let prevInt = Int(visualPos.rounded())
                visualPos = min(Double(frames.count - 1), max(0.0, visualPos + stepDelta))
                let nextInt = Int(visualPos.rounded())
                if feedback && nextInt != prevInt {
                    VernierHaptics.shared.hour(isNow: nextInt == nowIndex, crossedMidnight: false)
                }
            },
            onEndDrag: {
                dragging = false
                withAnimation(animate ? .spring(response: 0.22, dampingFraction: 0.88) : nil) {
                    visualPos = visualPos.rounded()
                }
            }
        ) {
            RadarDotCanvas(
                frames: frames,
                visualPos: pos,
                basemap: store.radarBasemap,
                isLoading: store.isRadarLoading,
                animate: animate
            )
        }
    }

    // 图 2 口径：裸露研判行，上下 0.5pt 发丝线，无胶囊填充
    private var summaryPill: some View {
        VStack(spacing: 0) {
            RadarInstrumentRule()
            Text(summaryText)
                .font(.subheadline.weight(.medium))
                .foregroundStyle(.primary.opacity(0.88))
                .lineLimit(1)
                .minimumScaleFactor(0.85)
                .padding(.horizontal, 14)
                .padding(.vertical, 10)
                .frame(maxWidth: .infinity, alignment: .center)
            RadarInstrumentRule()
        }
    }

    private var clockAndModeRow: some View {
        let isForecast = currentFrame?.isForecast == true
        let orange = VernierPalette.signalOrange(for: scheme)
        return HStack(alignment: .center, spacing: 12) {
            Text(currentFrame?.labelTime ?? "--:--")
                .font(.custom("KonghouMatrix-Bold", fixedSize: metrics.usesSplitColumns ? 50 : 42))
                .foregroundStyle(.primary)
                .lineLimit(1)

            Spacer()

            HStack(spacing: 4) {
                modePill(title: "此刻", active: !isForecast) {
                    playing = false
                    withAnimation(animate ? .smooth(duration: 0.22) : nil) { visualPos = Double(nowIndex) }
                    if feedback { VernierHaptics.shared.confirm() }
                }
                modePill(title: "推演", active: isForecast) {
                    playing = false
                    let target = min(max(0, frames.count - 1), nowIndex + 1)
                    withAnimation(animate ? .smooth(duration: 0.22) : nil) { visualPos = Double(target) }
                    if feedback { VernierHaptics.shared.confirm() }
                }
            }
            .padding(4)
            .overlay(RoundedRectangle(cornerRadius: 0).strokeBorder(orange.opacity(0.35), lineWidth: 0.5))
        }
    }

    private func modePill(title: String, active: Bool, action: @escaping () -> Void) -> some View {
        Button(action: action) {
            Text(title)
                .font(.subheadline.weight(active ? .semibold : .medium))
                .foregroundStyle(.primary.opacity(active ? 1.0 : 0.68))
                .padding(.horizontal, 14)
                .padding(.vertical, 7)
                .background(active ? Color.primary.opacity(0.14) : Color.clear)
                .overlay(alignment: .bottom) {
                    if active {
                        Rectangle().fill(Color.primary.opacity(0.85)).frame(width: 16, height: 2)
                    }
                }
        }
        .buttonStyle(.plain)
        .hoverEffect(.highlight)
    }

    private func waveformCard(pos: Double) -> some View {
        let isForecast = currentFrame?.isForecast == true
        let phaseLabel = currentIndex == nowIndex ? "此刻" : (isForecast ? "推演" : "实况")
        let orange = VernierPalette.signalOrange(for: scheme)

        return VStack(alignment: .leading, spacing: 12) {
            HStack {
                HStack(spacing: 6) {
                    Circle().fill(orange).frame(width: 6, height: 6)
                    Text("\(phaseLabel) · \(currentFrame?.labelTime ?? "--:--")")
                        .font(.subheadline.monospacedDigit().weight(.semibold))
                }
                Spacer()
                Button {
                    togglePlayback()
                } label: {
                    HStack(spacing: 5) {
                        Image(systemName: playing ? "pause.fill" : "play.fill")
                            .font(.system(size: 11, weight: .bold))
                        Text(playing ? "暂停" : "回放")
                            .font(.caption.weight(.semibold))
                    }
                    .padding(.horizontal, 12)
                    .padding(.vertical, 6)
                    .overlay(RoundedRectangle(cornerRadius: 0).strokeBorder(Color.primary.opacity(0.35), lineWidth: 0.5))
                }
                .buttonStyle(.plain)
                .disabled(frames.count < 2)
                .hoverEffect(.lift)
            }

            RadarWaveformScrubber(
                frames: frames,
                nowIndex: nowIndex,
                visualPos: pos,
                feedback: feedback,
                onScrub: { newPos in
                    playing = false
                    dragging = true
                    visualPos = newPos
                },
                onScrubEnd: {
                    dragging = false
                    withAnimation(animate ? .spring(response: 0.22, dampingFraction: 0.88) : nil) {
                        visualPos = visualPos.rounded()
                    }
                }
            )

            HStack {
                Text(frames.first?.labelTime ?? "--:--")
                Spacer()
                Text("此刻").fontWeight(.semibold).foregroundStyle(.primary)
                Spacer()
                Text(frames.last?.labelTime ?? "--:--")
            }
            .font(.caption2.monospacedDigit())
            .foregroundStyle(.primary.opacity(0.68))
        }
        // 图 2 口径：波形轴去圆角卡，上下 0.5pt 发丝线裸露仪表
        .padding(.top, 14)
        .overlay(alignment: .top) { RadarInstrumentRule() }
        .overlay(alignment: .bottom) { RadarInstrumentRule() }
    }

    // 图 2 口径：三列裸露仪表（发丝线竖分隔）+ 发丝线分割的图例行，去圆角卡
    private var metricsAndLegendCard: some View {
        let metricsInfo = currentFrame.map { RadarSummaryEngine.analyze(frame: $0) }
        return VStack(alignment: .leading, spacing: 14) {
            HStack(spacing: 12) {
                radarMetric("覆盖半径", currentFrame.map { "\(Int($0.maxRadiusKm.rounded())) km" } ?? "—")
                RadarInstrumentVRule()
                radarMetric("峰值强度", metricsInfo?.tierLabel ?? "—")
                RadarInstrumentVRule()
                radarMetric("最强方位", metricsInfo?.hasEcho == true
                            ? (metricsInfo!.compassDirection == "城区" ? "城区上空" : "\(metricsInfo!.compassDirection) \(metricsInfo!.strongestDistanceKm)km")
                            : "晴空")
            }
            RadarInstrumentRule()
            legendRow
            Text("实况 · RainViewer · 推演 · Open-Meteo · 底图 · ArcGIS")
                .font(.caption2)
                .foregroundStyle(.primary.opacity(0.58))
        }
        .padding(.top, 14)
        .overlay(alignment: .top) { RadarInstrumentRule() }
    }

    private func radarMetric(_ title: String, _ value: String) -> some View {
        VStack(alignment: .leading, spacing: 4) {
            Text(title).font(.caption2).foregroundStyle(.primary.opacity(0.65))
            Text(value)
                .font(.custom("KonghouMatrix-Bold", fixedSize: 22))
                .foregroundStyle(.primary)
                .lineLimit(1)
                .minimumScaleFactor(0.8)
            RadarTickStrip()
        }
        .frame(maxWidth: .infinity, alignment: .leading)
    }

    private var legendRow: some View {
        let orange = VernierPalette.signalOrange(for: scheme)
        return VStack(spacing: 10) {
            RadarInstrumentRule()
            HStack {
                legendItem("小雨", size: 5, opacity: 0.45, storm: false, orange: orange)
                Spacer()
                RadarInstrumentVRule(height: 20)
                Spacer()
                legendItem("中雨", size: 7, opacity: 0.72, storm: false, orange: orange)
                Spacer()
                RadarInstrumentVRule(height: 20)
                Spacer()
                legendItem("大雨", size: 9, opacity: 0.94, storm: false, orange: orange)
                Spacer()
                RadarInstrumentVRule(height: 20)
                Spacer()
                legendItem("暴雨", size: 9, opacity: 0.96, storm: true, orange: orange)
            }
            RadarInstrumentRule()
        }
    }

    private func legendItem(_ title: String, size: CGFloat, opacity: Double, storm: Bool, orange: Color) -> some View {
        HStack(spacing: 6) {
            if storm {
                ZStack {
                    RoundedRectangle(cornerRadius: 1.5).fill(Color.primary.opacity(opacity)).frame(width: size, height: size)
                    RoundedRectangle(cornerRadius: 0.5).fill(orange).frame(width: 4, height: 4)
                }
            } else {
                Circle().fill(Color.primary.opacity(opacity)).frame(width: size, height: size)
            }
            Text(title).font(.caption.weight(.medium)).foregroundStyle(.primary.opacity(0.80))
        }
    }

    // MARK: - 120fps Phase-Locked Playback

    private func togglePlayback() {
        guard frames.count > 1 else { return }
        if feedback { VernierHaptics.shared.confirm() }
        if playing {
            playing = false
            visualPos = visualPos.rounded()
        } else {
            if visualPos >= Double(frames.count - 1) - 0.05 {
                visualPos = Double(nowIndex)
            }
            playStartPos = visualPos
            playStartTime = Date()
            playing = true
        }
    }

    private func resolvedPlaybackPosition(at date: Date) -> Double {
        guard playing, frames.count > 1 else { return visualPos }
        let maxIdx = Double(frames.count - 1)
        let elapsed = max(0, date.timeIntervalSince(playStartTime))
        let stepDuration = 0.65
        let endHold = 0.90

        let firstSpan = max(0.01, (maxIdx - playStartPos) * stepDuration)
        if elapsed < firstSpan {
            return min(maxIdx, playStartPos + elapsed / stepDuration)
        }
        if elapsed < firstSpan + endHold {
            return maxIdx
        }
        // Loop from nowIndex -> maxIdx cleanly (never reverse interpolate)
        let loopElapsed = elapsed - firstSpan - endHold
        let loopRange = max(1.0, maxIdx - Double(nowIndex))
        let cycle = loopRange * stepDuration + endHold
        let phase = loopElapsed.truncatingRemainder(dividingBy: cycle)
        if phase < loopRange * stepDuration {
            return min(maxIdx, Double(nowIndex) + phase / stepDuration)
        }
        return maxIdx
    }

    private func syncVisualPosToNow() {
        visualPos = Double(nowIndex)
    }
}


// MARK: - 图 2 仪表语言：发丝线分割与刻度条（雷达页内私有，不触碰共享拨盘）
private struct RadarInstrumentRule: View {
    var body: some View {
        Rectangle().fill(Color.primary.opacity(0.22)).frame(height: 0.5)
            .frame(maxWidth: .infinity)
    }
}

private struct RadarInstrumentVRule: View {
    let height: CGFloat
    init(height: CGFloat = 44) { self.height = height }
    var body: some View {
        Rectangle().fill(Color.primary.opacity(0.18)).frame(width: 0.5, height: height)
    }
}

private struct RadarTickStrip: View {
    private static let heights: [CGFloat] = [4, 7, 10, 13, 10, 7, 4, 7, 10, 13, 7, 4]
    var body: some View {
        HStack(alignment: .bottom, spacing: 2) {
            ForEach(0..<Self.heights.count, id: \.self) { i in
                Rectangle()
                    .fill(Color.primary.opacity(i % 3 == 0 ? 0.55 : 0.3))
                    .frame(width: 1.5, height: Self.heights[i])
            }
        }
        .frame(height: 13, alignment: .bottom)
    }
}
