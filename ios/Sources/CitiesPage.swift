import SwiftUI

struct CitiesPage: View {
    @Bindable var store: WeatherStore
    let didChoose: () -> Void
    let swipe: (Int) -> Void

    @AppStorage("vernier.units") private var units = "c"
    @Environment(\.layoutMetrics) private var metrics
    @Environment(\.colorScheme) private var scheme

    @State private var query = ""
    @State private var results: [City] = []
    @State private var searching = false
    @State private var searchFailed = false
    @FocusState private var searchFocused: Bool

    private var key: String { query.trimmingCharacters(in: .whitespacesAndNewlines) }

    var body: some View {
        ScrollView {
            VStack(alignment: .leading, spacing: 18) {
                HStack(alignment: .top) {
                    SectionHeader(title: "城市", subtitle: "已关注 \(store.saved.count) 个地点", swipe: swipe)
                    Button {
                        searchFocused = false
                        store.location.locate { city in choose(city) }
                    } label: {
                        if store.location.busy {
                            ProgressView().controlSize(.small).frame(width: 44, height: 44)
                        } else {
                            VernierIcon(.locate, size: 18).frame(width: 44, height: 44)
                        }
                    }
                    .buttonStyle(.plain)
                    .vernierGlassChrome(in: Circle(), interactive: true)
                    .disabled(store.location.busy)
                    .hoverEffect(.lift)
                    .accessibilityLabel("使用当前位置")
                }

                if let issue = store.location.issue {
                    Text(issue).font(.footnote).foregroundStyle(.primary.opacity(0.75))
                }

                HStack(spacing: 10) {
                    Image(systemName: "magnifyingglass").foregroundStyle(.primary.opacity(0.65))
                    TextField("搜索城市或区县（点击预览，右侧关注）", text: $query)
                        .focused($searchFocused)
                        .submitLabel(.search)
                        .autocorrectionDisabled()
                        .onSubmit { searchFocused = false }
                    if !query.isEmpty {
                        Button { query = "" } label: {
                            Image(systemName: "xmark.circle.fill")
                                .foregroundStyle(.primary.opacity(0.65))
                                .frame(minWidth: 36, minHeight: 36)
                        }
                        .buttonStyle(.plain)
                        .accessibilityLabel("清除搜索")
                    }
                }
                .padding(.horizontal, 14)
                .padding(.vertical, 12)
                .overlay(RoundedRectangle(cornerRadius: 0).strokeBorder(Color.primary.opacity(0.35), lineWidth: 0.5))
                .frame(maxWidth: metrics.usesSplitColumns ? 560 : .infinity)

                if key.count < 2 {
                    if !key.isEmpty {
                        Text("请输入至少两个字符").font(.footnote).foregroundStyle(.primary.opacity(0.68))
                    }
                    // 图 2 口径：扁平仪表表——行间 0.5pt 发丝线，无圆角卡（与 Android 发丝行一致）
                    LazyVStack(spacing: 0) {
                        ForEach(store.saved) { city in
                            savedCityCard(city)
                            CitiesInstrumentRule()
                        }
                    }
                } else if searching {
                    ProgressView("搜索中").frame(maxWidth: .infinity, minHeight: 120)
                } else if results.isEmpty {
                    ContentUnavailableView(
                        searchFailed ? "搜索暂不可用" : "未找到城市",
                        systemImage: "magnifyingglass",
                        description: Text(searchFailed ? "稍后再试" : "试试拼音或更大的行政区")
                    )
                } else {
                    LazyVStack(spacing: 10) {
                        ForEach(results) { city in
                            searchResultRow(city)
                            CitiesInstrumentRule()
                        }
                    }
                    .frame(maxWidth: metrics.usesSplitColumns ? 680 : .infinity)
                }
            }
            .padding(.horizontal, metrics.horizontalPadding)
            .frame(maxWidth: 1180)
            .frame(maxWidth: .infinity)
            .padding(.top, 10)
            .padding(.bottom, metrics.tier == .compact ? 88 : 28)
        }
        .scrollDismissesKeyboard(.interactively)
        .refreshable { await store.refreshCitySummaries(userInitiated: true) }
        .task { await store.refreshCitySummaries(userInitiated: false) }
        .task(id: key) { await search(for: key) }
    }

    private func savedCityCard(_ city: City) -> some View {
        let active = city.id == store.city.id
        let summary = store.citySummaries[city.id]
        let orange = VernierPalette.signalOrange(for: scheme)

        return HStack(spacing: 12) {
            Rectangle()
                .fill(active ? orange : Color.clear)
                .frame(width: 3, height: 42)

            Button { choose(city) } label: {
                HStack(spacing: 10) {
                    VStack(alignment: .leading, spacing: 4) {
                        HStack(spacing: 6) {
                            Text(city.name).font(.headline).lineLimit(1)
                            if city.id == "location" {
                                Text("GPS")
                                    .font(.system(size: 9, weight: .bold, design: .monospaced))
                                    .padding(.horizontal, 5)
                                    .padding(.vertical, 2)
                                    .background(Color.primary.opacity(0.12))
                                    .overlay(RoundedRectangle(cornerRadius: 0).strokeBorder(Color.primary.opacity(0.3), lineWidth: 0.5))
                            }
                        }
                        if !city.detail.isEmpty {
                            Text(city.detail)
                                .font(.caption)
                                .foregroundStyle(.primary.opacity(0.68))
                                .lineLimit(1)
                        }
                    }
                    Spacer(minLength: 8)
                    if let summary {
                        VStack(alignment: .trailing, spacing: 2) {
                            Text(temperature(summary.tempC, unit: units))
                                .font(.custom("KonghouMatrix-Bold", fixedSize: 25))
                            HStack(spacing: 4) {
                                let kind = WeatherKind(wmo: summary.weatherCode, day: summary.isDay)
                                Text(kind.label)
                                if summary.lowC != nil || summary.highC != nil {
                                    Text("\(temperature(summary.lowC, unit: units))/\(temperature(summary.highC, unit: units))")
                                }
                            }
                            .font(.caption2.monospacedDigit())
                            .foregroundStyle(.primary.opacity(0.68))
                            CitiesTickStrip()
                        }
                    }
                }
                .contentShape(Rectangle())
            }
            .buttonStyle(.plain)
            .hoverEffect(.highlight)

            if store.saved.count > 1 {
                Button(role: .destructive) { store.remove(city) } label: {
                    Image(systemName: "minus.circle")
                        .foregroundStyle(.primary.opacity(0.55))
                        .frame(width: 44, height: 44)
                }
                .buttonStyle(.plain)
                .accessibilityLabel("移除\(city.name)")
            }
        }
        .padding(.vertical, 14)
    }

    private func searchResultRow(_ city: City) -> some View {
        let saved = store.isSaved(city)
        return HStack(spacing: 12) {
            Button {
                searchFocused = false
                store.preview(city)
                didChoose()
            } label: {
                VStack(alignment: .leading, spacing: 3) {
                    Text(city.name).font(.headline)
                    if !city.detail.isEmpty {
                        Text(city.detail).font(.caption).foregroundStyle(.primary.opacity(0.68))
                    }
                }
                .frame(maxWidth: .infinity, alignment: .leading)
                .contentShape(Rectangle())
            }
            .buttonStyle(.plain)
            .hoverEffect(.highlight)

            Button {
                store.toggleSave(city)
            } label: {
                Text(saved ? "已关注" : "+ 关注")
                    .font(.caption.weight(.semibold))
                    .padding(.horizontal, 12)
                    .padding(.vertical, 6)
                    .background(Color.primary.opacity(saved ? 0.08 : 0.14))
                    .overlay(RoundedRectangle(cornerRadius: 0).strokeBorder(Color.primary.opacity(0.3), lineWidth: 0.5))
            }
            .buttonStyle(.plain)
            .hoverEffect(.lift)
        }
        .padding(.vertical, 13)
    }

    private func choose(_ city: City) {
        searchFocused = false
        store.choose(city)
        didChoose()
    }

    @MainActor private func search(for term: String) async {
        results = []
        searchFailed = false
        searching = term.count >= 2
        guard searching else { return }
        do {
            try await Task.sleep(for: .milliseconds(320))
            let matches = try await store.searchCities(term)
            guard !Task.isCancelled, term == key else { return }
            results = matches
            searching = false
        } catch {
            guard !Task.isCancelled, term == key else { return }
            searching = false
            searchFailed = true
        }
    }
}


// MARK: - 图 2 仪表语言：行间发丝线与刻度条（城市页内私有）
private struct CitiesInstrumentRule: View {
    var body: some View {
        Rectangle().fill(Color.primary.opacity(0.22)).frame(height: 0.5)
            .frame(maxWidth: .infinity)
    }
}

private struct CitiesTickStrip: View {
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
