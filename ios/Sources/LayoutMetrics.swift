import SwiftUI

// MARK: - Adaptive Layout & Stage Manager Architecture
//
// Design contract (supersedes legacy full-layout debounce):
// 1. REAL-TIME LAYOUT vs DEBOUNCED RENDER SURFACE:
//    - Lightweight SwiftUI layout (`VernierLayoutMetrics`) is driven immediately by
//      `liveViewportSize` in `VernierRoot.onGeometryChange` so iPadOS Stage Manager,
//      Split View, Free Window, and iPhone Duo fold/unfold drags reflow smoothly in
//      real time with ZERO clipping.
//    - Expensive GPU render surfaces (`VernierSkyBackdrop` Metal shader and
//      `WeatherAtmosphere` particle Canvas) are independently paused during active
//      resize via `isResizingRenderSurface` (150ms trailing debounce on >8pt delta),
//      preventing Stage Manager vertical stripe tearing without freezing layout.
// 2. ASYMMETRIC TIER HYSTERESIS — DO NOT REMOVE:
//      compact/medium      enter compact <540, exit when width >= 600
//      medium/standard     enter medium <=860, stay while <= 900
//      standard/ultra      enter standard <=1100, stay while <= 1140
//    Cold start (`previousTier == nil`) uses 560/880/1120 with no hysteresis.
//    Prevents column flapping when dragging across breakpoints.
// 3. ZERO DEVICE/IDIOM/SCREEN ASSUMPTIONS (iPhone Duo HIG compliant):
//    Never read `UIScreen.main`, `UIDevice.current.orientation`, or
//    `userInterfaceIdiom`. All decisions derive strictly from container geometry,
//    safe area insets, and size classes.
// 4. Dial/radar rotation MUST never call resolve().

enum VernierLayoutTier: String, Equatable, Hashable, Sendable {
    case compact          // < 560pt (iPhone, iPhone Duo outer, iPad Slide Over)
    case medium           // 560...880pt (iPhone Duo portrait 669pt, iPad half split)
    case expandedStandard // 881...1120pt (iPhone Duo landscape 951pt, 11" split)
    case expandedUltra    // > 1120pt (11"/13" iPadOS full-screen landscape)
}

struct VernierLayoutMetrics: Equatable, Sendable {
    let size: CGSize
    let tier: VernierLayoutTier
    let isShortHeight: Bool
    let isLandscapeContainer: Bool
    let isVerticalBarPose: Bool
    let hasActiveDivision: Bool
    let avoidsCenteredNavigation: Bool

    var aspectRatio: CGFloat {
        guard size.height > 1 else { return 1 }
        return size.width / size.height
    }

    var horizontalPadding: CGFloat {
        switch tier {
        case .compact: return size.width < 340 ? 12 : 18
        case .medium: return 24
        case .expandedStandard: return 26
        case .expandedUltra: return 32
        }
    }

    var usesSplitColumns: Bool {
        // Allow split cockpit on expanded tiers, or on medium landscape containers
        // with comfortable width (e.g. iPhone Duo unfolded landscape / compact iPad split).
        if hasActiveDivision && size.width >= 540 { return true }
        if tier == .expandedStandard || tier == .expandedUltra { return true }
        return tier == .medium && isLandscapeContainer && size.width >= 720
    }

    var usesTopNavigation: Bool {
        tier != .compact && !isVerticalBarPose && !avoidsCenteredNavigation
    }

    /// Clamped left cockpit width so large iPads don't stretch the dial column into dead space
    /// and narrower splits never clip the right deck.
    var leftCockpitWidth: CGFloat {
        switch tier {
        case .compact:
            return size.width
        case .medium:
            if usesSplitColumns {
                return min(max(size.width * 0.42, 290), 350)
            }
            return size.width
        case .expandedStandard:
            return min(max(size.width * 0.37, 332), 384)
        case .expandedUltra:
            return min(max(size.width * 0.31, 384), 420)
        }
    }

    var rightDeckWidth: CGFloat {
        guard usesSplitColumns else { return max(0, size.width - horizontalPadding * 2) }
        return max(0, size.width - leftCockpitWidth - horizontalPadding * 2 - 24)
    }

    var topBandSideBySide: Bool {
        rightDeckWidth >= 560
    }

    var detailColumnsCount: Int {
        switch tier {
        case .compact: return 2
        case .medium, .expandedStandard, .expandedUltra: return 3
        }
    }

    /// 3x2 sensor matrix on ultra-wide iPadOS, 2x3 elsewhere.
    var sensorColumnsCount: Int {
        (tier == .expandedUltra || rightDeckWidth >= 680) ? 3 : 2
    }

    var cityGridColumnsCount: Int {
        switch tier {
        case .compact: return 1
        case .medium: return 2
        case .expandedStandard, .expandedUltra: return 3
        }
    }

    var dialMaxDiameter: CGFloat {
        // Keep the circular vernier dial as the unmistakable primary instrument across all sizes,
        // dynamically scaling to container bounds so narrow or short windows never clip it.
        let widthCap = usesSplitColumns
            ? max(1, leftCockpitWidth - 16)
            : max(1, size.width - horizontalPadding * 2 - 16)
        let heightCap: CGFloat = size.height > 0 ? max(1, size.height * (isShortHeight ? 0.50 : 0.42)) : 304
        let tierTarget: CGFloat = {
            switch (tier, isShortHeight) {
            case (.expandedUltra, false): return 352
            case (.expandedUltra, true): return 260
            case (.expandedStandard, false): return 320
            case (.expandedStandard, true): return 236
            case (.medium, false): return 304
            case (.medium, true): return 224
            case (.compact, false): return 304
            case (.compact, true): return 208
            }
        }()
        return min(tierTarget, widthCap, heightCap)
    }

    static let defaultCompact = VernierLayoutMetrics(
        size: CGSize(width: 393, height: 852),
        tier: .compact,
        isShortHeight: false,
        isLandscapeContainer: false,
        isVerticalBarPose: false,
        hasActiveDivision: false,
        avoidsCenteredNavigation: false
    )

    /// Pure, O(1) tier resolution safe to call on every live geometry change.
    /// Asymmetric hysteresis prevents tier flapping across breakpoints.
    static func resolve(
        size: CGSize,
        hSizeClass: UserInterfaceSizeClass?,
        dynamicType: DynamicTypeSize,
        previousTier: VernierLayoutTier? = nil,
        hasActiveDivision: Bool = false,
        avoidsCenteredNavigation: Bool = false
    ) -> VernierLayoutMetrics {
        let width = max(0, size.width)
        let height = max(0, size.height)
        let isShortHeight = height > 0 && height < 700
        let isLandscapeContainer = width > height && height > 0
        // iPhone Duo outer display or compact landscape: wider than tall but short vertical height
        // where system toolbars/tab bars sit vertically on the side to maximize vertical content space.
        let isVerticalBarPose = isLandscapeContainer && height < 460 && width < 920

        let tier: VernierLayoutTier
        if let prev = previousTier {
            switch prev {
            case .compact:
                if width < 600 { tier = .compact }
                else if width <= 880 { tier = .medium }
                else if width <= 1120 { tier = .expandedStandard } else { tier = .expandedUltra }
            case .medium:
                if width < 540 { tier = .compact }
                else if width <= 900 { tier = .medium }
                else if width <= 1120 { tier = .expandedStandard } else { tier = .expandedUltra }
            case .expandedStandard:
                if width < 540 { tier = .compact }
                else if width <= 860 { tier = .medium }
                else if width <= 1140 { tier = .expandedStandard } else { tier = .expandedUltra }
            case .expandedUltra:
                if width < 540 { tier = .compact }
                else if width <= 860 { tier = .medium }
                else if width <= 1100 { tier = .expandedStandard } else { tier = .expandedUltra }
            }
        } else {
            if width < 560 {
                tier = .compact
            } else if width <= 880 {
                tier = .medium
            } else if width <= 1120 {
                tier = .expandedStandard
            } else {
                tier = .expandedUltra
            }
        }

        return VernierLayoutMetrics(
            size: size,
            tier: tier,
            isShortHeight: isShortHeight,
            isLandscapeContainer: isLandscapeContainer,
            isVerticalBarPose: isVerticalBarPose,
            hasActiveDivision: hasActiveDivision,
            avoidsCenteredNavigation: avoidsCenteredNavigation
        )
    }
}

private struct VernierLayoutMetricsKey: EnvironmentKey {
    static let defaultValue: VernierLayoutMetrics = .defaultCompact
}

extension EnvironmentValues {
    var layoutMetrics: VernierLayoutMetrics {
        get { self[VernierLayoutMetricsKey.self] }
        set { self[VernierLayoutMetricsKey.self] = newValue }
    }
}
