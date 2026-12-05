import MapKit
import SwiftUI

struct RadarPage: View {
    let city: City
    let forecast: Forecast?
    let width: CGFloat
    let height: CGFloat
    let animate: Bool
    let feedback: Bool
    let swipe: (Int) -> Void
    @State private var radar: RadarData?
    @State private var grid: ForecastGrid?
    @State private var page = Mode.observed
    @State private var selected = 0
    @State private var playing = false
    @State private var loading = true
    @State private var loadID = UUID()
    @Environment(\.dynamicTypeSize) private var typeSize

    private enum Mode: String, CaseIterable, Identifiable {
        case observed = "实况"
        case forecast = "推演"
        var id: Self { self }
    }

    private var frame: RadarFrame? {
        radar?.frames.value(at: selected)
    }

    private var modelTimes: [TimeInterval] {
        Array((grid?.rows.first?.first?.times ?? []).prefix(7))
    }

    private var frameCount: Int { page == .observed ? (radar?.frames.count ?? 0) : modelTimes.count }
    private var showSidePanel: Bool { width >= 650 && !typeSize.isAccessibilitySize }

    var body: some View {
        ScrollView {
            VStack(alignment: .leading, spacing: 16) {
                SectionHeader(title: "降水雷达", subtitle: city.name, swipe: swipe)
                if showSidePanel {
                    HStack(alignment: .top, spacing: 20) {
                        map.frame(maxWidth: .infinity)
                        controls.frame(width: width >= 870 ? 280 : 235)
                    }
                } else {
                    map
                    controls
                }
            }
            .padding(.horizontal, width >= 650 ? 28 : 18)
            .frame(maxWidth: 1120)
            .frame(maxWidth: .infinity)
            .padding(.top, 10)
            .padding(.bottom, 84)
        }
        .refreshable { await reload() }
        .task(id: city) { await reload() }
        .task(id: playing) {
            guard playing else { return }
            while !Task.isCancelled {
                do { try await Task.sleep(for: .milliseconds(680)) } catch { return }
                guard !Task.isCancelled, playing, frameCount > 1 else { return }
                selected = (selected + 1) % frameCount
            }
        }
        .onChange(of: page) { _, mode in
            playing = false
            selected = mode == .observed ? max(0, frameCount - 1) : 0
        }
    }

    private var map: some View {
        RadarMap(city: city,
                 tileTemplate: page == .observed ? tileTemplate : nil,
                 cells: page == .forecast ? forecastCells : [],
                 showForecast: page == .forecast)
            .frame(height: showSidePanel ? min(430, max(210, height - 105)) : 330)
            .clipShape(RoundedRectangle(cornerRadius: 24))
            .accessibilityLabel(page == .observed ? "降水实况雷达地图" : "预报降水模型地图")
    }

    private var controls: some View {
        VStack(alignment: .leading, spacing: 14) {
            Picker("雷达来源", selection: $page) {
                ForEach(Mode.allCases) { mode in Text(mode.rawValue).tag(mode) }
            }.pickerStyle(.segmented)
            if loading {
                ProgressView("读取降水数据")
            } else if frameCount == 0 {
                Text(page == .observed ? "暂无实况帧，可查看推演。" : "暂无模型网格，下拉重试。")
                    .font(.subheadline)
            } else {
                HStack {
                    Text(timeLabel).font(.title3.monospacedDigit().weight(.semibold))
                        .contentTransition(animate ? .numericText() : .identity)
                    Spacer()
                    Button {
                        playing.toggle()
                        if feedback { VernierHaptics.shared.confirm() }
                    } label: {
                        Image(systemName: playing ? "pause.fill" : "play.fill")
                            .frame(minWidth: 44, minHeight: 44)
                    }
                    .buttonStyle(.bordered)
                    .disabled(frameCount < 2)
                    .accessibilityLabel(playing ? "暂停回放" : "播放时间序列")
                }
                if frameCount > 1 {
                    Slider(value: Binding(get: { Double(selected) }, set: { value in
                        let index = Int(value.rounded())
                        guard index != selected else { return }
                        playing = false
                        selected = index
                        if feedback { VernierHaptics.shared.tick() }
                    }), in: 0...Double(frameCount - 1), step: 1)
                    .accessibilityLabel("雷达时间")
                    .accessibilityValue(timeLabel)
                }
            }
            if page == .forecast {
                Text("推演为 5×5 气象模型网格。颜色越深代表预报降水量越大。")
                    .font(.footnote).foregroundStyle(.secondary)
                Link("模型数据 · Open-Meteo", destination: URL(string: "https://open-meteo.com/")!).font(.footnote)
            } else {
                Link("实况雷达 · RainViewer", destination: URL(string: "https://www.rainviewer.com/")!).font(.footnote)
            }
        }.weatherPanel()
    }

    private var timeLabel: String {
        let stamp = page == .observed ? frame?.time : modelTimes.value(at: selected)
        guard let stamp else { return "—" }
        let date = Date(timeIntervalSince1970: stamp)
        if let forecast { return forecast.clock(date) }
        return date.formatted(.dateTime.hour().minute())
    }

    private var tileTemplate: String? {
        guard let host = radar?.host, let frame else { return nil }
        return host.absoluteString + frame.path + "/256/{z}/{x}/{y}/6/1_1.png"
    }

    private var forecastCells: [RadarCell] {
        guard let grid, let time = modelTimes.value(at: selected) else { return [] }
        return grid.rows.flatMap { row in
            row.compactMap { sample in
                guard let index = sample.times.firstIndex(of: time),
                      let rain = sample.rain.value(at: index) ?? nil, rain > 0.02 else { return nil }
                return RadarCell(latitude: sample.latitude, longitude: sample.longitude,
                                 radius: grid.spacing * 51_000, rain: rain)
            }
        }
    }

    @MainActor private func reload() async {
        let token = UUID()
        loadID = token
        playing = false
        loading = true
        async let observations = try? WeatherAPI().radar()
        async let model = try? WeatherAPI().grid(city)
        let data = await observations
        guard !Task.isCancelled, token == loadID else { return }
        radar = data
        selected = page == .observed ? max(0, (data?.frames.count ?? 1) - 1) : 0
        let forecast = await model
        guard !Task.isCancelled, token == loadID else { return }
        grid = forecast
        loading = false
    }
}

private struct RadarCell: Equatable {
    let latitude: Double
    let longitude: Double
    let radius: Double
    let rain: Double
}

private struct RadarMap: UIViewRepresentable {
    let city: City
    let tileTemplate: String?
    let cells: [RadarCell]
    let showForecast: Bool

    func makeCoordinator() -> Coordinator { Coordinator() }

    func makeUIView(context: Context) -> MKMapView {
        let map = MKMapView()
        map.delegate = context.coordinator
        map.pointOfInterestFilter = .excludingAll
        map.isRotateEnabled = false
        map.isPitchEnabled = false
        map.showsCompass = false
        return map
    }

    func updateUIView(_ map: MKMapView, context: Context) {
        let state = context.coordinator
        if state.city != city {
            state.city = city
            let region = MKCoordinateRegion(center: city.coordinate, latitudinalMeters: 185_000,
                                            longitudinalMeters: 185_000)
            map.setRegion(region, animated: false)
        }
        if state.tile != tileTemplate {
            if let overlay = state.tileOverlay { map.removeOverlay(overlay) }
            state.tileOverlay = nil
            state.tile = tileTemplate
            if let template = tileTemplate {
                let overlay = RainTileOverlay(urlTemplate: template)
                overlay.maximumZ = 7
                overlay.tileSize = CGSize(width: 256, height: 256)
                map.addOverlay(overlay, level: .aboveLabels)
                state.tileOverlay = overlay
            }
        }
        let next = showForecast ? cells : []
        if state.cells != next {
            map.removeOverlays(state.forecastOverlays)
            state.forecastOverlays = next.map {
                let circle = MKCircle(center: CLLocationCoordinate2D(latitude: $0.latitude, longitude: $0.longitude),
                                      radius: $0.radius)
                circle.title = String($0.rain)
                return circle
            }
            map.addOverlays(state.forecastOverlays, level: .aboveLabels)
            state.cells = next
        }
    }

    final class Coordinator: NSObject, MKMapViewDelegate {
        fileprivate var city: City?
        fileprivate var tile: String?
        fileprivate var tileOverlay: MKTileOverlay?
        fileprivate var cells: [RadarCell] = []
        fileprivate var forecastOverlays: [MKCircle] = []

        func mapView(_ mapView: MKMapView, rendererFor overlay: any MKOverlay) -> MKOverlayRenderer {
            if let tile = overlay as? MKTileOverlay {
                let renderer = MKTileOverlayRenderer(tileOverlay: tile)
                renderer.alpha = 0.73
                return renderer
            }
            if let circle = overlay as? MKCircle {
                let intensity = min(1, log1p(Double(circle.title ?? "") ?? 0) / 2.3)
                let renderer = MKCircleRenderer(circle: circle)
                renderer.fillColor = UIColor.systemBlue.withAlphaComponent(0.12 + 0.58 * intensity)
                renderer.strokeColor = UIColor.systemBlue.withAlphaComponent(0.18)
                renderer.lineWidth = 1
                return renderer
            }
            return MKOverlayRenderer(overlay: overlay)
        }
    }
}

private final class RainTileOverlay: MKTileOverlay {
    private static let session: URLSession = {
        let configuration = URLSessionConfiguration.default
        configuration.urlCache = URLCache(memoryCapacity: 12 * 1024 * 1024, diskCapacity: 42 * 1024 * 1024,
                                            diskPath: "vernier-radar")
        configuration.timeoutIntervalForRequest = 10
        configuration.httpMaximumConnectionsPerHost = 4
        configuration.httpAdditionalHeaders = ["User-Agent": "Vernier-iOS/1.0"]
        return URLSession(configuration: configuration)
    }()

    override func loadTile(at path: MKTileOverlayPath, result: @escaping (Data?, (any Error)?) -> Void) {
        Self.session.dataTask(with: url(forTilePath: path)) { data, response, error in
            if let error { result(nil, error); return }
            guard let response = response as? HTTPURLResponse, response.statusCode == 200 else {
                result(nil, URLError(.badServerResponse)); return
            }
            result(data, nil)
        }.resume()
    }
}
