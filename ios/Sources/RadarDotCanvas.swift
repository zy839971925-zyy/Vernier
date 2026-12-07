import CoreGraphics
import SwiftUI

struct RadarDotCanvas: View {
    let frames: [RadarFrameSample]
    let visualPos: Double
    let basemap: CGImage?
    let isLoading: Bool
    let animate: Bool

    @Environment(\.colorScheme) private var colorScheme
    @Environment(\.accessibilityReduceMotion) private var reduceMotion

    // R09-05: cache the 1800-cell echo scan per (frames id, visualPos bucket)
    // instead of rescanning every 30Hz tick. Reference boxes avoid mutating
    // @State during body/Canvas evaluation.
    private final class EchoCache { var key: String = ""; var value: Bool = false }
    private final class GeometryCache {
        var width: CGFloat = -1; var height: CGFloat = -1
        var center: CGPoint = .zero; var plotRadius: CGFloat = -1; var maxKm: Double = -1
        var spokes: [Path] = []; var rings: [(Path, Bool, Double)] = []
    }
    @State private var echoCache = EchoCache()
    @State private var geometryCache = GeometryCache()

    private static let gridSize: Int = 30
    private static let sweepPeriod: Double = 9.0

    var body: some View {
        // Parent passes animate=false when the radar page is not visible
        // (VernierRoot gates on selectedTab), so the 30Hz sweep fully pauses off-tab.
        let shouldSweep = animate && !reduceMotion && (isLoading || !hasActiveEcho())
        TimelineView(.animation(minimumInterval: 1.0 / 30.0, paused: !shouldSweep)) { timeline in
            Canvas(opaque: false, rendersAsynchronously: false) { context, size in
                drawRadar(in: &context, size: size, date: timeline.date, isDark: colorScheme == .dark)
            }
        }
        .aspectRatio(1, contentMode: .fit)
    }

    private func hasActiveEcho() -> Bool {
        guard !frames.isEmpty else { return false }
        let key = "\(frames.count)|\(frames.first?.id ?? 0)|\(Int(visualPos * 4))"
        if key == echoCache.key { return echoCache.value }
        let clamped = min(max(visualPos, 0.0), Double(frames.count - 1))
        let i0 = Int(floor(clamped))
        let i1 = min(i0 + 1, frames.count - 1)
        let threshold = RadarSummaryEngine.echoThreshold
        var found = false
        for v in frames[i0].intensities where v >= threshold { found = true; break }
        if !found && i1 != i0 {
            for v in frames[i1].intensities where v >= threshold { found = true; break }
        }
        echoCache.key = key
        echoCache.value = found
        return found
    }

    /// Builds (and caches per size) the 12 spoke paths and 3 ring paths.
    private func cachedDialGeometry(size: CGSize, center: CGPoint, plotRadius: CGFloat, maxKm: Double) -> ([Path], [(Path, Bool, Double)]) {
        if abs(geometryCache.width - size.width) < 0.5, abs(geometryCache.height - size.height) < 0.5,
           abs(geometryCache.center.x - center.x) < 0.5, abs(geometryCache.center.y - center.y) < 0.5,
           abs(geometryCache.plotRadius - plotRadius) < 0.5, abs(geometryCache.maxKm - maxKm) < 0.01, !geometryCache.spokes.isEmpty {
            return (geometryCache.spokes, geometryCache.rings)
        }
        var spokes: [Path] = []
        for idx in 0..<12 {
            let a = Double(idx) * .pi / 6.0
            var spoke = Path()
            spoke.move(to: CGPoint(x: center.x + plotRadius * 0.09 * cos(a), y: center.y + plotRadius * 0.09 * sin(a)))
            spoke.addLine(to: CGPoint(x: center.x + plotRadius * cos(a), y: center.y + plotRadius * sin(a)))
            spokes.append(spoke)
        }
        var rings: [(Path, Bool, Double)] = []
        let defs: [(Double, Bool, Double)] = [(25, true, 0.15), (50, true, 0.22), (100, false, 0.28)]
        for (km, dashed, alpha) in defs {
            let ratio = km / maxKm
            guard ratio > 0.02, ratio <= 1.04 else { continue }
            let r = plotRadius * CGFloat(ratio)
            rings.append((Path(ellipseIn: CGRect(x: center.x - r, y: center.y - r, width: r * 2, height: r * 2)), dashed, alpha))
        }
        geometryCache.width = size.width
        geometryCache.height = size.height
        geometryCache.center = center
        geometryCache.plotRadius = plotRadius
        geometryCache.maxKm = maxKm
        geometryCache.spokes = spokes
        geometryCache.rings = rings
        return (spokes, rings)
    }

    private func drawRadar(in context: inout GraphicsContext, size: CGSize, date: Date, isDark: Bool) {
        let side = min(size.width, size.height)
        guard side > 8 else { return }
        let radius = side * 0.5
        let center = CGPoint(x: size.width * 0.5, y: size.height * 0.5)
        let plotRadius = radius * 0.90

        // 1. Dial surface
        let dialRect = CGRect(x: center.x - radius, y: center.y - radius, width: radius * 2, height: radius * 2)
        let dialPath = Path(ellipseIn: dialRect)
        let gradCenter = CGPoint(x: dialRect.minX + dialRect.width * 0.42, y: dialRect.minY + dialRect.height * 0.30)
        let bgStops: [Gradient.Stop] = isDark
            ? [.init(color: Color(red: 0.12, green: 0.13, blue: 0.15), location: 0),
               .init(color: Color(red: 0.07, green: 0.08, blue: 0.10), location: 0.65),
               .init(color: Color(red: 0.04, green: 0.05, blue: 0.06), location: 1)]
            : [.init(color: Color(red: 0.97, green: 0.97, blue: 0.96), location: 0),
               .init(color: Color(red: 0.92, green: 0.92, blue: 0.91), location: 0.65),
               .init(color: Color(red: 0.87, green: 0.87, blue: 0.86), location: 1)]
        context.fill(dialPath, with: .radialGradient(Gradient(stops: bgStops), center: gradCenter, startRadius: 0, endRadius: radius * 1.25))

        // 2. Monochrome basemap + edge vignette
        let clipR = radius * 0.96
        let clipPath = Path(ellipseIn: CGRect(x: center.x - clipR, y: center.y - clipR, width: clipR * 2, height: clipR * 2))
        context.drawLayer { mapCtx in
            mapCtx.clip(to: clipPath)
            if let basemap {
                let mapRect = CGRect(x: center.x - plotRadius, y: center.y - plotRadius, width: plotRadius * 2, height: plotRadius * 2)
                mapCtx.opacity = isDark ? 0.36 : 0.42
                mapCtx.draw(Image(decorative: basemap, scale: 1.0), in: mapRect)
            }
            mapCtx.opacity = 1.0
            let edge = isDark ? Color(red: 0.04, green: 0.05, blue: 0.06) : Color(red: 0.87, green: 0.87, blue: 0.86)
            mapCtx.fill(clipPath, with: .radialGradient(
                Gradient(stops: [.init(color: edge.opacity(0), location: 0), .init(color: edge.opacity(0.82), location: 1)]),
                center: center, startRadius: radius * 0.80, endRadius: radius
            ))
        }

        // Resolve frame pair
        let maxKm: Double
        let f0: RadarFrameSample?
        let f1: RadarFrameSample?
        let frac: Float
        if !frames.isEmpty {
            let clamped = min(max(visualPos, 0.0), Double(frames.count - 1))
            let i0 = Int(floor(clamped))
            let i1 = min(i0 + 1, frames.count - 1)
            f0 = frames[i0]; f1 = frames[i1]; frac = Float(clamped - Double(i0))
            maxKm = max(25.0, Double(frames[i0].maxRadiusKm))
        } else {
            f0 = nil; f1 = nil; frac = 0; maxKm = 120.0
        }

        // 3. Range rings (25km dashed, 50km dashed, 100km solid) & 12 azimuth spokes
        let inkBase: Color = isDark ? .white : .black
        let (spokes, rings) = cachedDialGeometry(size: size, center: center, plotRadius: plotRadius, maxKm: maxKm)
        for (idx, spoke) in spokes.enumerated() {
            let isCard = idx % 3 == 0
            context.stroke(spoke, with: .color(inkBase.opacity(isCard ? 0.16 : 0.08)), style: StrokeStyle(lineWidth: isCard ? 0.8 : 0.6))
        }
        for (p, dashed, alpha) in rings {
            context.stroke(p, with: .color(inkBase.opacity(alpha)),
                           style: dashed ? StrokeStyle(lineWidth: 0.85, dash: [3, 3.5]) : StrokeStyle(lineWidth: 0.95))
        }

        // 4. 30x30 3-layer interpolated dot-matrix echoes
        var drewEcho = false
        if let f0, let f1, f0.intensities.count >= 900, f1.intensities.count >= 900 {
            let n = Self.gridSize
            let half = Double(n) * 0.5
            let cell = (plotRadius * 2.0) / CGFloat(n)
            let dotInk: Color = isDark ? .white : Color(red: 0.08, green: 0.09, blue: 0.11)
            let halo: Color = isDark ? Color(red: 0.05, green: 0.06, blue: 0.07) : Color(red: 0.96, green: 0.96, blue: 0.95)
            let orange = VernierPalette.signalOrange(for: colorScheme)

            for row in 0..<n {
                let ny = (Double(row) + 0.5 - half) / half
                let py = center.y + CGFloat(ny) * plotRadius
                for col in 0..<n {
                    let nx = (Double(col) + 0.5 - half) / half
                    if hypot(nx, ny) > 0.92 { continue }
                    let idx = row * n + col
                    let v = f0.intensities[idx] + (f1.intensities[idx] - f0.intensities[idx]) * frac
                    let px = center.x + CGFloat(nx) * plotRadius

                    if v < RadarSummaryEngine.echoThreshold {
                        let baseR = cell * 0.09
                        context.fill(Path(ellipseIn: CGRect(x: px - baseR, y: py - baseR, width: baseR * 2, height: baseR * 2)),
                                     with: .color(dotInk.opacity(0.06)))
                        continue
                    }

                    drewEcho = true
                    // Layer A: soft rainband underlay
                    let underR = cell * 0.72
                    context.fill(Path(ellipseIn: CGRect(x: px - underR, y: py - underR, width: underR * 2, height: underR * 2)),
                                 with: .color(dotInk.opacity(0.06 + Double(v) * 0.10)))

                    if v >= 0.72 {
                        // Extreme storm: inverse halo + solid square + signal orange core
                        let haloSide = cell * 0.88
                        context.fill(Path(roundedRect: CGRect(x: px - haloSide * 0.5, y: py - haloSide * 0.5, width: haloSide, height: haloSide), cornerRadius: 1.5),
                                     with: .color(halo.opacity(0.92)))
                        let sq = cell * 0.72
                        context.fill(Path(roundedRect: CGRect(x: px - sq * 0.5, y: py - sq * 0.5, width: sq, height: sq), cornerRadius: 1.0),
                                     with: .color(dotInk.opacity(0.96)))
                        let core = max(2.2, cell * 0.34)
                        context.fill(Path(roundedRect: CGRect(x: px - core * 0.5, y: py - core * 0.5, width: core, height: core), cornerRadius: 0.6),
                                     with: .color(orange))
                    } else {
                        // Layer B: inverse halo + Layer C: 3-tier monochrome dot
                        let dotR = cell * (v >= 0.52 ? 0.38 : v >= 0.30 ? 0.31 : 0.23)
                        let hR = dotR + 1.1
                        context.fill(Path(ellipseIn: CGRect(x: px - hR, y: py - hR, width: hR * 2, height: hR * 2)),
                                     with: .color(halo.opacity(0.86)))
                        let alpha = v >= 0.52 ? 0.94 : v >= 0.30 ? 0.74 : 0.50
                        context.fill(Path(ellipseIn: CGRect(x: px - dotR, y: py - dotR, width: dotR * 2, height: dotR * 2)),
                                     with: .color(dotInk.opacity(alpha)))
                    }
                }
            }
        }

        // Sweep beam when clear or loading
        if isLoading || !drewEcho {
            let phase = (date.timeIntervalSinceReferenceDate.truncatingRemainder(dividingBy: Self.sweepPeriod)) / Self.sweepPeriod
            let angle = phase * 2.0 * .pi - .pi * 0.5
            var wedge = Path()
            wedge.move(to: center)
            wedge.addArc(center: center, radius: plotRadius, startAngle: .radians(angle - 0.45), endAngle: .radians(angle), clockwise: false)
            wedge.closeSubpath()
            let sweepColor = isDark ? Color.white : Color.black
            context.fill(wedge, with: .color(sweepColor.opacity(isLoading ? 0.09 : 0.045)))
        }

        // 5. Center crosshair + signal orange dot + N/E/S/W badges + 50·100km scale pill
        let orange = VernierPalette.signalOrange(for: colorScheme)
        var cross = Path()
        cross.move(to: CGPoint(x: center.x - 10, y: center.y)); cross.addLine(to: CGPoint(x: center.x - 3.5, y: center.y))
        cross.move(to: CGPoint(x: center.x + 3.5, y: center.y)); cross.addLine(to: CGPoint(x: center.x + 10, y: center.y))
        cross.move(to: CGPoint(x: center.x, y: center.y - 10)); cross.addLine(to: CGPoint(x: center.x, y: center.y - 3.5))
        cross.move(to: CGPoint(x: center.x, y: center.y + 3.5)); cross.addLine(to: CGPoint(x: center.x, y: center.y + 10))
        context.stroke(cross, with: .color(inkBase.opacity(0.65)), style: StrokeStyle(lineWidth: 1.1, lineCap: .round))
        context.fill(Path(ellipseIn: CGRect(x: center.x - 2.0, y: center.y - 2.0, width: 4.0, height: 4.0)), with: .color(orange))

        let pillBg = isDark ? Color.black.opacity(0.55) : Color.white.opacity(0.75)
        let cardinals: [(String, CGPoint)] = [
            ("N", CGPoint(x: center.x, y: center.y - plotRadius + 10)),
            ("S", CGPoint(x: center.x, y: center.y + plotRadius - 10)),
            ("W", CGPoint(x: center.x - plotRadius + 10, y: center.y)),
            ("E", CGPoint(x: center.x + plotRadius - 10, y: center.y))
        ]
        for (txt, pt) in cardinals {
            let box = CGRect(x: pt.x - 9, y: pt.y - 8, width: 18, height: 16)
            context.fill(Path(roundedRect: box, cornerRadius: 4), with: .color(pillBg))
            let label = Text(txt).font(.system(size: 10, weight: .bold, design: .monospaced)).foregroundColor(inkBase.opacity(0.85))
            context.draw(label, at: pt)
        }

        let scalePt = CGPoint(x: center.x, y: center.y + plotRadius - 27)
        let scaleRect = CGRect(x: scalePt.x - 32, y: scalePt.y - 8, width: 64, height: 16)
        context.fill(Path(roundedRect: scaleRect, cornerRadius: 5), with: .color(pillBg))
        let scaleLabel = Text("50·100km").font(.system(size: 9.5, weight: .semibold, design: .monospaced)).foregroundColor(inkBase.opacity(0.82))
        context.draw(scaleLabel, at: scalePt)
    }
}
