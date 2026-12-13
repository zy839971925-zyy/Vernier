import Metal
import QuartzCore
import SwiftUI
import UIKit
import simd

/// Uniform buffer layout shared identically with `AtmosphereEngine2.metal`.
/// Strictly packed with `SIMD4<Float>` (9 * 16 = 144 bytes) so Swift and MSL
/// alignment and offsets match with zero padding ambiguity.
struct VernierSkyUniforms {
    static let expectedStride = 144

    var resolutionAndTime: SIMD4<Float> // xy = drawableSize, z = elapsed, w = highlightPeak
    var sunAndWind: SIMD4<Float>        // xy = sunAnchor, z = sunElevationDeg, w = integrated eastward travel
    var weights: SIMD4<Float>           // x = dayWeight, y = twilightWeight, z = nightWeight, w = deterministicSeed
    var weather: SIMD4<Float>           // x = cloudCover, y = stratusRatio, z = hazeIntensity, w = thunderFlash
    var celestial: SIMD4<Float>         // x = lunarPhase, y = moonVisibility, z = edrEnabled, w = rainIntensity
    var zenithRGB: SIMD4<Float>         // sRGB zenith stop + pad
    var midRGB: SIMD4<Float>            // sRGB mid stop + pad
    var horizonRGB: SIMD4<Float>        // sRGB horizon stop + pad
    var sunGlowRGB: SIMD4<Float>        // sRGB sun glow stop + pad
}

/// Real `CAMetalLayer`-backed physical sky surface running Atmosphere Engine 2.0
/// into `.rgba16Float` / `extendedLinearDisplayP3` with adaptive `CADisplayLink`
/// frame-rate and resolution scaling.
struct VernierMetalSkyView: UIViewRepresentable {
    let sky: OpticalSky
    let renderState: WeatherRenderState?
    let paused: Bool
    let clockController: AtmosphereClockController

    static let isMetalAvailable: Bool = {
        guard let device = MTLCreateSystemDefaultDevice(),
              let library = device.makeDefaultLibrary(),
              library.makeFunction(name: "vernierSkyVertex") != nil,
              library.makeFunction(name: "vernierSkyFragment") != nil else {
            return false
        }
        return true
    }()

    init(
        sky: OpticalSky,
        renderState: WeatherRenderState?,
        paused: Bool,
        clockController: AtmosphereClockController = .shared
    ) {
        self.sky = sky
        self.renderState = renderState
        self.paused = paused
        self.clockController = clockController
    }

    func makeUIView(context: Context) -> VernierMetalHostView {
        let view = VernierMetalHostView(frame: .zero)
        view.configure(
            sky: sky,
            renderState: renderState,
            paused: paused,
            clockController: clockController
        )
        return view
    }

    func updateUIView(_ uiView: VernierMetalHostView, context: Context) {
        uiView.configure(
            sky: sky,
            renderState: renderState,
            paused: paused,
            clockController: clockController
        )
    }

    static func dismantleUIView(_ uiView: VernierMetalHostView, coordinator: ()) {
        uiView.tearDown()
    }
}

private final class MetalHostCleanupBag: @unchecked Sendable {
    var displayLink: CADisplayLink?
    var observers: [NSObjectProtocol] = []

    deinit {
        displayLink?.invalidate()
        displayLink = nil
        for token in observers {
            NotificationCenter.default.removeObserver(token)
        }
        observers.removeAll()
    }
}

/// Weak-proxy wrapper breaking the `CADisplayLink -> target` strong reference cycle.
@MainActor
private final class DisplayLinkProxy: NSObject {
    weak var owner: VernierMetalHostView?

    init(owner: VernierMetalHostView) {
        self.owner = owner
    }

    @objc func handleDisplayLink(_ link: CADisplayLink) {
        owner?.displayLinkTick(link)
    }
}

@MainActor
final class VernierMetalHostView: UIView {
    override class var layerClass: AnyClass { CAMetalLayer.self }

    private var metalLayer: CAMetalLayer { layer as! CAMetalLayer }

    // Persistent Metal resources initialized once
    private let device: MTLDevice?
    private let commandQueue: MTLCommandQueue?
    private let pipelineState: MTLRenderPipelineState?
    private let uniformBuffers: [MTLBuffer]
    private let inFlightSemaphore = DispatchSemaphore(value: 3)
    private var bufferIndex = 0

    // Fallback layer used only if Metal device/library/pipeline fails to initialize
    private var fallbackGradientLayer: CAGradientLayer?

    // Render state & adaptive scheduler state
    private var sky: OpticalSky?
    private var renderState: WeatherRenderState?
    private var externalPaused = true
    private var clockController: AtmosphereClockController = .shared
    private var frozenRetry: Task<Void, Never>?
#if DEBUG
    private let forceSDR = ProcessInfo.processInfo.arguments.contains("-VernierForceSDR")
#else
    private let forceSDR = false
#endif
    private var isLowPower = ProcessInfo.processInfo.isLowPowerModeEnabled
    private var thermalState = ProcessInfo.processInfo.thermalState
    private var currentDemand: AtmosphereRenderDemand = .frozen
    private var lastAppliedDrawableSize: CGSize = .zero
    private let cleanupBag = MetalHostCleanupBag()

    override init(frame: CGRect) {
        precondition(
            MemoryLayout<VernierSkyUniforms>.stride == VernierSkyUniforms.expectedStride,
            "VernierSkyUniforms stride mismatch with Metal ABI"
        )

        let mtlDevice = MTLCreateSystemDefaultDevice()
        self.device = mtlDevice
        self.commandQueue = mtlDevice?.makeCommandQueue()

        var builtPipeline: MTLRenderPipelineState? = nil
        var buffers: [MTLBuffer] = []

        if let mtlDevice,
           let library = mtlDevice.makeDefaultLibrary(),
           let vertexFn = library.makeFunction(name: "vernierSkyVertex"),
           let fragmentFn = library.makeFunction(name: "vernierSkyFragment") {
            let desc = MTLRenderPipelineDescriptor()
            desc.vertexFunction = vertexFn
            desc.fragmentFunction = fragmentFn
            desc.colorAttachments[0].pixelFormat = .rgba16Float
            desc.colorAttachments[0].isBlendingEnabled = false
            builtPipeline = try? mtlDevice.makeRenderPipelineState(descriptor: desc)

            if builtPipeline != nil {
                for _ in 0..<3 {
                    if let buf = mtlDevice.makeBuffer(
                        length: MemoryLayout<VernierSkyUniforms>.stride,
                        options: .storageModeShared
                    ) {
                        buffers.append(buf)
                    }
                }
            }
        }

        if builtPipeline != nil, buffers.count == 3 {
            self.pipelineState = builtPipeline
            self.uniformBuffers = buffers
        } else {
            self.pipelineState = nil
            self.uniformBuffers = []
        }

        super.init(frame: frame)

        isOpaque = true
        isUserInteractionEnabled = false

        metalLayer.device = mtlDevice
        metalLayer.pixelFormat = .rgba16Float
        metalLayer.colorspace = CGColorSpace(name: CGColorSpace.extendedLinearDisplayP3)
            ?? CGColorSpace(name: CGColorSpace.extendedLinearSRGB)
        metalLayer.framebufferOnly = true
        metalLayer.isOpaque = true
        metalLayer.presentsWithTransaction = false

        if self.pipelineState == nil {
            let gradient = CAGradientLayer()
            gradient.startPoint = CGPoint(x: 0.5, y: 0.0)
            gradient.endPoint = CGPoint(x: 0.5, y: 1.0)
            layer.addSublayer(gradient)
            self.fallbackGradientLayer = gradient
        }
    }

    @available(*, unavailable)
    required init?(coder: NSCoder) {
        fatalError("init(coder:) is not supported")
    }

    func tearDown() {
        frozenRetry?.cancel()
        frozenRetry = nil
        cleanupBag.displayLink?.invalidate()
        cleanupBag.displayLink = nil
        for token in cleanupBag.observers {
            NotificationCenter.default.removeObserver(token)
        }
        cleanupBag.observers.removeAll()
    }

    func configure(
        sky: OpticalSky,
        renderState: WeatherRenderState?,
        paused: Bool,
        clockController: AtmosphereClockController
    ) {
        let stateChanged = (self.sky != sky)
            || (self.renderState != renderState)
            || (self.externalPaused != paused)
            || (self.clockController !== clockController)

        self.sky = sky
        self.renderState = renderState
        self.externalPaused = paused
        self.clockController = clockController

        refreshEnvironmentState()
        updateFallbackGradientIfNeeded()

        if stateChanged {
            drawFrame()
        }
    }

    override func didMoveToWindow() {
        super.didMoveToWindow()
        installObserversIfNeeded()
        if window == nil {
            cleanupBag.displayLink?.isPaused = true
            return
        }
        refreshEnvironmentState()
        updateDrawableSizeIfNeeded()
        drawFrame()
    }

    override func traitCollectionDidChange(_ previousTraitCollection: UITraitCollection?) {
        super.traitCollectionDidChange(previousTraitCollection)
        refreshEnvironmentState()
        updateDrawableSizeIfNeeded()
        if currentDemand == .frozen {
            drawFrame()
        }
    }

    override func layoutSubviews() {
        super.layoutSubviews()
        fallbackGradientLayer?.frame = bounds
        let sizeChanged = updateDrawableSizeIfNeeded()
        if sizeChanged {
            drawFrame()
        }
    }

    func displayLinkTick(_ link: CADisplayLink) {
        guard window != nil, currentDemand != .frozen else {
            link.isPaused = true
            return
        }
        drawFrame()
    }

    private func installObserversIfNeeded() {
        guard cleanupBag.observers.isEmpty else { return }
        let center = NotificationCenter.default
        let names: [Notification.Name] = [
            UIScreen.brightnessDidChangeNotification,
            .NSProcessInfoPowerStateDidChange,
            ProcessInfo.thermalStateDidChangeNotification,
        ]
        for name in names {
            let token = center.addObserver(forName: name, object: nil, queue: .main) { [weak self] _ in
                Task { @MainActor [weak self] in
                    self?.handleEnvironmentNotification()
                }
            }
            cleanupBag.observers.append(token)
        }
    }

    private func handleEnvironmentNotification() {
        refreshEnvironmentState()
        updateDrawableSizeIfNeeded()
        drawFrame()
    }

    private func refreshEnvironmentState() {
        let info = ProcessInfo.processInfo
        isLowPower = info.isLowPowerModeEnabled
        thermalState = info.thermalState
        if #available(iOS 16.0, *) {
            let potential = Double(window?.windowScene?.screen.potentialEDRHeadroom ?? 1)
            let request = !forceSDR && pipelineState != nil && VernierDynamicRange.mayRequestEDR(
                potential: potential, lowPower: isLowPower, thermal: thermalState
            )
            if metalLayer.wantsExtendedDynamicRangeContent != request {
                metalLayer.wantsExtendedDynamicRangeContent = request
            }
        }

        let effectivePaused = externalPaused || window == nil || window?.windowScene?.activationState == .background
        let nextDemand = AtmosphereRenderDemand.resolve(
            renderState: renderState,
            isPaused: effectivePaused,
            isLowPower: isLowPower,
            thermalState: thermalState
        )

        if nextDemand != currentDemand {
            currentDemand = nextDemand
            updateDrawableSizeIfNeeded()
        }
        updateScheduler()
    }

    private func updateScheduler() {
        guard pipelineState != nil, window != nil, currentDemand != .frozen else {
            cleanupBag.displayLink?.isPaused = true
            return
        }

        if cleanupBag.displayLink == nil {
            let proxy = DisplayLinkProxy(owner: self)
            let link = CADisplayLink(target: proxy, selector: #selector(DisplayLinkProxy.handleDisplayLink(_:)))
            link.add(to: .main, forMode: .common)
            cleanupBag.displayLink = link
        }

        guard let link = cleanupBag.displayLink else { return }
        link.preferredFrameRateRange = frameRateRange(for: currentDemand)
        link.isPaused = false
    }

    private func frameRateRange(for demand: AtmosphereRenderDemand) -> CAFrameRateRange {
        switch demand {
        case .frozen:
            return CAFrameRateRange(minimum: 0, maximum: 0, preferred: 0)
        case .calm:
            return CAFrameRateRange(minimum: 15, maximum: 24, preferred: 24)
        case .activePrecipitation:
            return CAFrameRateRange(minimum: 30, maximum: 45, preferred: 45)
        case .storm:
            return CAFrameRateRange(minimum: 48, maximum: 60, preferred: 60)
        }
    }

    @discardableResult
    private func updateDrawableSizeIfNeeded() -> Bool {
        guard bounds.width >= 1, bounds.height >= 1 else { return false }
        let displayScale = window?.windowScene?.screen.scale
            ?? max(1.0, traitCollection.displayScale)
        let resolutionScale = min(1.0, max(0.55, currentDemand.resolutionScale))
        let targetWidth = max(1.0, (bounds.width * displayScale * resolutionScale).rounded())
        let targetHeight = max(1.0, (bounds.height * displayScale * resolutionScale).rounded())
        let targetSize = CGSize(width: targetWidth, height: targetHeight)

        if abs(targetSize.width - lastAppliedDrawableSize.width) < 0.5 &&
            abs(targetSize.height - lastAppliedDrawableSize.height) < 0.5 {
            return false
        }

        lastAppliedDrawableSize = targetSize
        metalLayer.contentsScale = displayScale * resolutionScale
        metalLayer.drawableSize = targetSize
        return true
    }

    private func updateFallbackGradientIfNeeded() {
        guard let fallbackGradientLayer, let sky else { return }
        let stops = sky.stops.isEmpty ? [SkyRGB(0.29, 0.46, 0.64), SkyRGB(0.42, 0.58, 0.74)] : sky.stops
        fallbackGradientLayer.colors = stops.map {
            UIColor(red: $0.r, green: $0.g, blue: $0.b, alpha: 1.0).cgColor
        }
        if stops.count >= 6 {
            fallbackGradientLayer.locations = [0.0, 0.22, 0.46, 0.68, 0.86, 1.0]
        } else {
            fallbackGradientLayer.locations = nil
        }
    }

    // A display link will retry active frames. For one-shot frozen updates, coalesce
    // GPU back-pressure into one bounded retry task, without sleeping the main thread.
    private func retryFrozenFrame() {
        guard currentDemand == .frozen, frozenRetry == nil else { return }
        frozenRetry = Task { @MainActor [weak self] in
            defer { self?.frozenRetry = nil }
            for delay in [16, 32, 64] {
                try? await Task.sleep(for: .milliseconds(delay))
                guard !Task.isCancelled, let self, self.window != nil,
                      self.currentDemand == .frozen else { return }
                if self.inFlightSemaphore.wait(timeout: .now()) == .success {
                    self.inFlightSemaphore.signal()
                    self.drawFrame()
                    return
                }
            }
        }
    }

    private func drawFrame() {
        guard window != nil, window?.windowScene?.activationState != .background,
              bounds.width >= 1, bounds.height >= 1,
              let sky,
              let commandQueue,
              let pipelineState,
              uniformBuffers.count == 3 else {
            return
        }

        updateDrawableSizeIfNeeded()
        let drawableSize = metalLayer.drawableSize
        guard drawableSize.width >= 1, drawableSize.height >= 1 else { return }

        guard inFlightSemaphore.wait(timeout: .now()) == .success else {
            retryFrozenFrame()
            return
        }

        guard let drawable = metalLayer.nextDrawable(),
              let commandBuffer = commandQueue.makeCommandBuffer() else {
            inFlightSemaphore.signal()
            return
        }

        let semaphore = inFlightSemaphore
        commandBuffer.addCompletedHandler { _ in
            semaphore.signal()
        }

        var uniforms = buildUniforms(sky: sky, drawableSize: drawableSize)
        let buffer = uniformBuffers[bufferIndex]
        bufferIndex = (bufferIndex + 1) % uniformBuffers.count
        memcpy(buffer.contents(), &uniforms, MemoryLayout<VernierSkyUniforms>.stride)

        let passDescriptor = MTLRenderPassDescriptor()
        passDescriptor.colorAttachments[0].texture = drawable.texture
        passDescriptor.colorAttachments[0].loadAction = .dontCare
        passDescriptor.colorAttachments[0].storeAction = .store

        guard let encoder = commandBuffer.makeRenderCommandEncoder(descriptor: passDescriptor) else {
            commandBuffer.commit()
            return
        }

        encoder.setRenderPipelineState(pipelineState)
        encoder.setFragmentBuffer(buffer, offset: 0, index: 0)
        encoder.drawPrimitives(type: .triangle, vertexStart: 0, vertexCount: 3)
        encoder.endEncoding()

        commandBuffer.present(drawable)
        commandBuffer.commit()
    }

    private func buildUniforms(sky: OpticalSky, drawableSize: CGSize) -> VernierSkyUniforms {
        let now = Date.now
        let elapsed = Float(clockController.elapsed(at: now))
        let seed = renderState?.deterministicSeed ?? 0.37
        let thunderIntensity = renderState?.thunderstormIntensity ?? (sky.isThunderstorm ? 1.0 : 0.0)
        let flash = (externalPaused || currentDemand == .frozen)
            ? StormFlashSample.zero
            : clockController.stormFlash(at: now, seed: seed, intensity: thunderIntensity)

        let dayWeight = Float(renderState?.dayWeight ?? max(0.0, min(1.0, (sky.sunElevation + 8.0) / 18.0)))
        let twilightWeight = Float(renderState?.twilightWeight ?? (sky.twilight ? 0.6 : 0.0))
        let nightWeight = Float(renderState?.nightWeight ?? max(0.0, min(1.0, (-2.0 - sky.sunElevation) / 8.0)))
        let cloudCover = Float(renderState?.cloudCover ?? sky.cloudCover)
        let stratusRatio = Float(renderState?.stratusRatio ?? 0.5)
        let eastTravel = Float(clockController.transport(at: now, state: renderState).east)
        let hazeIntensity = Float(renderState?.hazeExtinction ?? sky.hazeIntensity)
        let lunarPhase = Float(renderState?.lunarPhase ?? 0.35)
        let moonVisibility = Float(renderState?.moonVisibility ?? 0.0)
        let rainIntensity = Float(renderState?.precipitationIntensity ?? sky.rainIntensity)

        // Screen headroom varies independently from changes to the brightness slider.
        let dynamicRange: VernierDynamicRange = forceSDR ? .sdrFallback : .current(for: window)
        let edrEnabled: Float = dynamicRange.supportsEDR ? 1.0 : 0.0
        let safePeak = Float(dynamicRange.supportsEDR
            ? max(1.0, min(VernierDynamicRange.maximumHighlightPeak, dynamicRange.highlightPeak))
            : 1.0)

        let z = sky.zenithRGB
        let m = sky.midRGB
        let h = sky.horizonRGB
        let g = sky.sunGlowRGB

        return VernierSkyUniforms(
            resolutionAndTime: SIMD4<Float>(
                Float(drawableSize.width),
                Float(drawableSize.height),
                elapsed,
                safePeak
            ),
            sunAndWind: SIMD4<Float>(
                Float(sky.sunAnchor.x),
                Float(sky.sunAnchor.y),
                Float(sky.sunElevation),
                eastTravel
            ),
            weights: SIMD4<Float>(dayWeight, twilightWeight, nightWeight, Float(seed)),
            weather: SIMD4<Float>(cloudCover, stratusRatio, hazeIntensity, Float(flash.cloudGlow)),
            celestial: SIMD4<Float>(lunarPhase, moonVisibility, edrEnabled, rainIntensity),
            zenithRGB: SIMD4<Float>(Float(z.r), Float(z.g), Float(z.b), 1.0),
            midRGB: SIMD4<Float>(Float(m.r), Float(m.g), Float(m.b), 1.0),
            horizonRGB: SIMD4<Float>(Float(h.r), Float(h.g), Float(h.b), 1.0),
            sunGlowRGB: SIMD4<Float>(Float(g.r), Float(g.g), Float(g.b), 1.0)
        )
    }
}
