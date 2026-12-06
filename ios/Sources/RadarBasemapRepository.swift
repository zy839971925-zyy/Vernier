import CoreGraphics
import CoreImage
import Foundation
import ImageIO
import UniformTypeIdentifiers

actor RadarBasemapRepository {
    static let shared = RadarBasemapRepository()

    private let memCache = NSCache<NSString, CGImage>()
    private var inFlight: [String: Task<CGImage?, Never>] = [:]
    private let ciContext = CIContext(options: [.useSoftwareRenderer: false])
    private let session: URLSession

    init() {
        memCache.countLimit = 8
        let cfg = URLSessionConfiguration.default
        cfg.timeoutIntervalForRequest = 10
        cfg.httpMaximumConnectionsPerHost = 4
        cfg.httpAdditionalHeaders = ["User-Agent": "Vernier-iOS/1.2"]
        session = URLSession(configuration: cfg)
    }

    static func maxRadiusKm(forLatitude lat: Double) -> Float {
        let clampedLat = min(max(lat, -84.0), 84.0)
        let raw = 156.543 * cos(clampedLat * .pi / 180.0) * 0.90
        return Float(min(max(raw, 45.0), 155.0))
    }

    func basemap(lat: Double, lon: Double, isDark: Bool) async -> CGImage? {
        let latBucket = String(format: "%.2f", (lat * 100).rounded() / 100)
        let lonBucket = String(format: "%.2f", (lon * 100).rounded() / 100)
        let key = "z7_\(isDark ? "dark" : "light")_\(latBucket)_\(lonBucket)"

        if let cached = memCache.object(forKey: key as NSString) {
            return cached
        }
        if let disk = loadDiskCache(key: key) {
            memCache.setObject(disk, forKey: key as NSString)
            return disk
        }
        if let existing = inFlight[key] {
            return await existing.value
        }

        let task = Task<CGImage?, Never> {
            await self.fetchAndStitch(lat: lat, lon: lon, isDark: isDark, cacheKey: key)
        }
        inFlight[key] = task
        let result = await task.value
        inFlight[key] = nil
        return result
    }

    private func fetchAndStitch(lat: Double, lon: Double, isDark: Bool, cacheKey: String) async -> CGImage? {
        let z = 7
        let n = Double(1 << z)
        let clampedLat = min(max(lat, -84.0), 84.0)
        let latRad = clampedLat * .pi / 180.0
        let xf = ((lon + 180.0) / 360.0) * n
        let yf = (1.0 - asinh(tan(latRad)) / .pi) * 0.5 * n

        let cx = Int(floor(xf))
        let cy = Int(floor(yf))
        let fracX = xf - Double(cx)
        let fracY = yf - Double(cy)

        let baseX = fracX < 0.5 ? cx - 1 : cx
        let baseY = fracY < 0.5 ? cy - 1 : cy
        let centerPxX = Int(((xf - Double(baseX)) * 256.0).rounded())
        let centerPxY = Int(((yf - Double(baseY)) * 256.0).rounded())
        let cropX = min(max(centerPxX - 128, 0), 256)
        let cropY = min(max(centerPxY - 128, 0), 256)

        // Primary: ArcGIS World Light/Dark Gray Base; Fallback: OSM
        let esriStyle = isDark ? "Canvas/World_Dark_Gray_Base" : "Canvas/World_Light_Gray_Base"
        if let stitched = await download2x2(baseX: baseX, baseY: baseY, z: z, n: Int(n), urlBuilder: { tx, ty in
            URL(string: "https://server.arcgisonline.com/ArcGIS/rest/services/\(esriStyle)/MapServer/tile/\(z)/\(ty)/\(tx)")
        }), let cropped = stitched.cropping(to: CGRect(x: cropX, y: cropY, width: 256, height: 256)) {
            let styled = applyMonochromeMatrix(
                cropped,
                contrast: isDark ? 0.84 : 0.88,
                bias: isDark ? (-12.0 / 255.0) : (24.0 / 255.0)
            ) ?? cropped
            memCache.setObject(styled, forKey: cacheKey as NSString)
            saveDiskCache(image: styled, key: cacheKey)
            return styled
        }

        if let stitched = await download2x2(baseX: baseX, baseY: baseY, z: z, n: Int(n), urlBuilder: { tx, ty in
            URL(string: "https://tile.openstreetmap.org/\(z)/\(tx)/\(ty).png")
        }), let cropped = stitched.cropping(to: CGRect(x: cropX, y: cropY, width: 256, height: 256)) {
            let styled = applyMonochromeMatrix(
                cropped,
                contrast: isDark ? -0.48 : 0.58,
                bias: isDark ? (152.0 / 255.0) : (98.0 / 255.0)
            ) ?? cropped
            memCache.setObject(styled, forKey: cacheKey as NSString)
            saveDiskCache(image: styled, key: cacheKey)
            return styled
        }

        return nil
    }

    private func download2x2(
        baseX: Int,
        baseY: Int,
        z: Int,
        n: Int,
        urlBuilder: @escaping @Sendable (Int, Int) -> URL?
    ) async -> CGImage? {
        var tiles: [(Int, Int, CGImage)] = []
        await withTaskGroup(of: (Int, Int, CGImage?) .self) { group in
            for dy in 0..<2 {
                for dx in 0..<2 {
                    let tx = ((baseX + dx) % n + n) % n
                    let ty = min(max(baseY + dy, 0), n - 1)
                    guard let url = urlBuilder(tx, ty) else { continue }
                    group.addTask {
                        do {
                            let (data, resp) = try await self.session.data(from: url)
                            guard let http = resp as? HTTPURLResponse, (200..<300).contains(http.statusCode),
                                  let source = CGImageSourceCreateWithData(data as CFData, nil),
                                  let img = CGImageSourceCreateImageAtIndex(source, 0, nil) else {
                                return (dx, dy, nil)
                            }
                            return (dx, dy, img)
                        } catch {
                            return (dx, dy, nil)
                        }
                    }
                }
            }
            for await (dx, dy, img) in group {
                if let img { tiles.append((dx, dy, img)) }
            }
        }
        guard tiles.count == 4 else { return nil }

        let colorSpace = CGColorSpaceCreateDeviceRGB()
        guard let ctx = CGContext(
            data: nil,
            width: 512,
            height: 512,
            bitsPerComponent: 8,
            bytesPerRow: 512 * 4,
            space: colorSpace,
            bitmapInfo: CGImageAlphaInfo.premultipliedLast.rawValue
        ) else { return nil }

        for (dx, dy, img) in tiles {
            // CoreGraphics origin is bottom-left; dy=0 is north (top)
            let drawRect = CGRect(x: dx * 256, y: (1 - dy) * 256, width: 256, height: 256)
            ctx.draw(img, in: drawRect)
        }
        return ctx.makeImage()
    }

    private func applyMonochromeMatrix(_ image: CGImage, contrast: CGFloat, bias: CGFloat) -> CGImage? {
        let input = CIImage(cgImage: image)
        guard let desat = CIFilter(name: "CIColorControls") else { return nil }
        desat.setValue(input, forKey: kCIInputImageKey)
        desat.setValue(0.0, forKey: kCIInputSaturationKey)
        guard let gray = desat.outputImage,
              let matrix = CIFilter(name: "CIColorMatrix") else { return nil }
        matrix.setValue(gray, forKey: kCIInputImageKey)
        matrix.setValue(CIVector(x: contrast, y: 0, z: 0, w: 0), forKey: "inputRVector")
        matrix.setValue(CIVector(x: 0, y: contrast, z: 0, w: 0), forKey: "inputGVector")
        matrix.setValue(CIVector(x: 0, y: 0, z: contrast, w: 0), forKey: "inputBVector")
        matrix.setValue(CIVector(x: 0, y: 0, z: 0, w: 1), forKey: "inputAVector")
        matrix.setValue(CIVector(x: bias, y: bias, z: bias, w: 0), forKey: "inputBiasVector")
        guard let output = matrix.outputImage else { return nil }
        return ciContext.createCGImage(output, from: input.extent)
    }

    private func cacheFileURL(for key: String) -> URL? {
        guard let dir = try? FileManager.default.url(
            for: .cachesDirectory,
            in: .userDomainMask,
            appropriateFor: nil,
            create: true
        ).appendingPathComponent("VernierRadarBasemap", isDirectory: true) else { return nil }
        try? FileManager.default.createDirectory(at: dir, withIntermediateDirectories: true)
        let safe = key.filter { $0.isASCII && ($0.isLetter || $0.isNumber || $0 == "_" || $0 == "-" || $0 == ".") }
        return dir.appendingPathComponent(safe).appendingPathExtension("png")
    }

    private func loadDiskCache(key: String) -> CGImage? {
        guard let url = cacheFileURL(for: key),
              let attrs = try? FileManager.default.attributesOfItem(atPath: url.path),
              let modified = attrs[.modificationDate] as? Date,
              Date().timeIntervalSince(modified) < 7 * 86_400,
              let data = try? Data(contentsOf: url),
              let src = CGImageSourceCreateWithData(data as CFData, nil) else {
            return nil
        }
        return CGImageSourceCreateImageAtIndex(src, 0, nil)
    }

    private func saveDiskCache(image: CGImage, key: String) {
        guard let url = cacheFileURL(for: key),
              let dest = CGImageDestinationCreateWithURL(url as CFURL, UTType.png.identifier as CFString, 1, nil) else {
            return
        }
        CGImageDestinationAddImage(dest, image, nil)
        CGImageDestinationFinalize(dest)
    }
}
