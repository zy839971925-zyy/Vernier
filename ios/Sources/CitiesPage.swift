import SwiftUI

struct CitiesPage: View {
    let store: WeatherStore
    let width: CGFloat
    let didChoose: () -> Void
    let swipe: (Int) -> Void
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
                        if store.location.busy { ProgressView().frame(width: 44, height: 44) }
                        else { Image(systemName: "location").frame(width: 44, height: 44) }
                    }
                    .buttonStyle(.bordered)
                    .buttonBorderShape(.circle)
                    .disabled(store.location.busy)
                    .accessibilityLabel("使用当前位置")
                }
                if let issue = store.location.issue { Text(issue).font(.footnote).foregroundStyle(.secondary) }

                HStack(spacing: 10) {
                    Image(systemName: "magnifyingglass").foregroundStyle(.secondary)
                    TextField("搜索城市或区县", text: $query)
                        .focused($searchFocused)
                        .submitLabel(.search)
                        .autocorrectionDisabled()
                        .onSubmit { searchFocused = false }
                    if !query.isEmpty {
                        Button { query = "" } label: { Image(systemName: "xmark.circle.fill").frame(minWidth: 44, minHeight: 44) }
                            .buttonStyle(.plain)
                            .accessibilityLabel("清除搜索")
                    }
                }.weatherPanel()

                if key.count < 2 {
                    if !key.isEmpty { Text("请输入至少两个字符").font(.footnote).foregroundStyle(.secondary) }
                    LazyVGrid(columns: [GridItem(.adaptive(minimum: width >= 650 ? 260 : 280), spacing: 13)],
                              spacing: 13) {
                        ForEach(store.saved) { city in
                            HStack {
                                cityButton(city)
                                if store.saved.count > 1 {
                                    Button(role: .destructive) { store.remove(city) } label: {
                                        Image(systemName: "minus.circle").frame(minWidth: 44, minHeight: 44)
                                    }
                                    .buttonStyle(.plain)
                                    .accessibilityLabel("移除\(city.name)")
                                }
                            }.weatherPanel()
                        }
                    }
                } else if searching {
                    ProgressView("搜索中").frame(maxWidth: .infinity)
                } else if results.isEmpty {
                    ContentUnavailableView(searchFailed ? "搜索暂不可用" : "未找到城市",
                                           systemImage: "magnifyingglass",
                                           description: Text(searchFailed ? "稍后再试" : "试试拼音或更大的行政区"))
                } else {
                    LazyVStack(spacing: 8) {
                        ForEach(results) { city in cityButton(city).weatherPanel() }
                    }
                }
            }
            .padding(.horizontal, width >= 650 ? 28 : 18)
            .frame(maxWidth: 1060)
            .frame(maxWidth: .infinity)
            .padding(.top, 10)
            .padding(.bottom, 84)
        }
        .scrollDismissesKeyboard(.interactively)
        .task(id: key) { await search(for: key) }
    }

    private func cityButton(_ city: City) -> some View {
        let active = city.id == store.city.id
        return Button { choose(city) } label: {
            HStack {
                VStack(alignment: .leading, spacing: 4) {
                    Text(city.name).font(.headline)
                    if !city.detail.isEmpty {
                        Text(city.detail).font(.footnote).foregroundStyle(.secondary)
                    }
                }
                Spacer()
                if active { Image(systemName: "checkmark.circle.fill").foregroundStyle(Color.accentColor) }
                else { Image(systemName: "chevron.right").foregroundStyle(.secondary) }
            }
            .frame(minHeight: 48)
            .contentShape(Rectangle())
        }
        .buttonStyle(.plain)
        .accessibilityAddTraits(active ? .isSelected : [])
    }

    private func choose(_ city: City) {
        searchFocused = false
        store.choose(city)
        // The page switch provides the confirmation haptic.
        didChoose()
    }

    @MainActor private func search(for term: String) async {
        results = []
        searchFailed = false
        searching = term.count >= 2
        guard searching else { return }
        do {
            try await Task.sleep(for: .milliseconds(320))
            let matches = try await store.api.search(term)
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
