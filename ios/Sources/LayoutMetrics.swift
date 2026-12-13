import SwiftUI

// MARK: - Adaptive Layout & Stage Manager Architecture
//
// Design contract:
// 1. PARENT-DRIVEN SINGLE-PASS GEOMETRY:
//    - `VernierRoot` uses a root `GeometryReader { proxy in ... }` as the single
//      source of layout truth, passing `proxy.size` and `proxy.safeAreaInsets`
//      directly into `VernierLayoutMetrics.resolve(...)` with ZERO `@State`
//      layout write-back or `onGeometryChange` feedback loop.
//    - `LayoutTierAnchor` holds `lastTier` in a `@MainActor` reference box so
//      tier hysteresis resolves cleanly without mutating `@State` during `body`.
//    - Full-screen Metal sky and atmosphere sit in a decoupled `.background`
//      layer with `.ignoresSafeArea(.all)`, while `VernierMetalHostView` updates
//      its drawable bounds natively in `layoutSubviews()`.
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

/// Reference box persisting the last resolved tier across layout passes so
/// `GeometryReader` can apply asymmetric hysteresis without writing `@State`
/// during `body` evaluation.
@MainActor
final class LayoutTierAnchor {
    var lastTier: VernierLayoutTier?
    var lastSplit: Bool?

    init(lastTier: VernierLayoutTier? = nil) {
        self.lastTier = lastTier
    }
}

struct VernierLayoutMetrics: Equatable, Sendable {
    let size: CGSize
    let safeAreaInsets: EdgeInsets
    let tier: VernierLayoutTier
    let isShortHeight: Bool
    let isLandscapeContainer: Bool
    let isVerticalBarPose: Bool
    let hasActiveDivision: Bool
    let avoidsCenteredNavigation: Bool
    /// True when Dynamic Type is an accessibility size (AX1+). In that case the
    /// tier is downgraded one step and split columns are disabled so text
    /// scaling cannot squeeze the right deck (F-Layout-04 / A11Y-02).
    let usesAccessibilityLayout: Bool
    let previousSplit: Bool?

    /// Container width minus horizontal safe area insets (landscape notches / home indicators).
    var usableWidth: CGFloat {
        let horizontalInsets = max(0, safeAreaInsets.leading) + max(0, safeAreaInsets.trailing)
        return max(0, size.width - horizontalInsets)
    }

    /// Container height minus vertical safe area insets.
    var usableHeight: CGFloat {
        let verticalInsets = max(0, safeAreaInsets.top) + max(0, safeAreaInsets.bottom)
        return max(0, size.height - verticalInsets)
    }

    var aspectRatio: CGFloat {
        guard usableHeight > 1 else { return 1 }
        return usableWidth / usableHeight
    }

    var horizontalPadding: CGFloat {
        switch tier {
        case .compact: return usableWidth < 340 ? 12 : 18
        case .medium: return 24
        case .expandedStandard: return 26
        case .expandedUltra: return 32
        }
    }

    /// Minimum usable width for the right instrument deck. Below this the
    /// split cockpit would render a ~178pt sliver (F-Layout-01), so the layout
    /// falls back to a single-column scroll instead.
    static let minimumSplitDeckWidth: CGFloat = 260

    /// Candidate left-cockpit width WITHOUT consulting usesSplitColumns
    /// (avoids recursion when probing whether a split is feasible).
    private var candidateLeftCockpitWidth: CGFloat {
        switch tier {
        case .compact: return usableWidth
        case .medium: return min(max(usableWidth * 0.42, 290), 350)
        case .expandedStandard: return min(max(usableWidth * 0.37, 332), 384)
        case .expandedUltra: return min(max(usableWidth * 0.31, 384), 420)
        }
    }

    private var candidateRightDeckWidth: CGFloat {
        max(0, usableWidth - candidateLeftCockpitWidth - horizontalPadding * 2 - 24)
    }

    var usesSplitColumns: Bool {
        // Accessibility sizes never split: scaled text would crush the right deck.
        if usesAccessibilityLayout { return false }
        // Allow split cockpit on expanded tiers, or on medium landscape containers
        // with comfortable width (e.g. iPhone Duo unfolded landscape / compact iPad split),
        // but only when the right deck can actually reach the minimum width.
        let wantsSplit: Bool
        if hasActiveDivision && usableWidth >= 540 { wantsSplit = true }
        else if tier == .expandedStandard || tier == .expandedUltra { wantsSplit = true }
        else {
            // The medium/split threshold lives inside the tier, so tier hysteresis
            // alone cannot prevent duplicate scroll/dial trees at 719 ↔ 721 pt.
            let breakpoint: CGFloat = previousSplit.map { $0 ? 704 : 736 } ?? 720
            wantsSplit = tier == .medium && isLandscapeContainer && usableWidth >= breakpoint
        }
        return wantsSplit && candidateRightDeckWidth >= Self.minimumSplitDeckWidth
    }

    var usesTopNavigation: Bool {
        tier != .compact && !isVerticalBarPose && !avoidsCenteredNavigation
    }

    /// Clamped left cockpit width so large iPads don't stretch the dial column into dead space
    /// and narrower splits never clip the right deck.
    var leftCockpitWidth: CGFloat {
        switch tier {
        case .compact:
            return usableWidth
        case .medium:
            if usesSplitColumns {
                return min(max(usableWidth * 0.42, 290), 350)
            }
            return usableWidth
        case .expandedStandard:
            return min(max(usableWidth * 0.37, 332), 384)
        case .expandedUltra:
            return min(max(usableWidth * 0.31, 384), 420)
        }
    }

    var rightDeckWidth: CGFloat {
        guard usesSplitColumns else { return max(0, usableWidth - horizontalPadding * 2) }
        return max(0, usableWidth - leftCockpitWidth - horizontalPadding * 2 - 24)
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
        // dynamically scaling to safe-area-bounded container dimensions so narrow or short windows never clip it.
        let widthCap = usesSplitColumns
            ? max(1, leftCockpitWidth - 16)
            : max(1, usableWidth - horizontalPadding * 2 - 16)
        let heightCap: CGFloat = usableHeight > 0 ? max(1, usableHeight * (isShortHeight ? 0.50 : 0.42)) : 304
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
        safeAreaInsets: EdgeInsets(),
        tier: .compact,
        isShortHeight: false,
        isLandscapeContainer: false,
        isVerticalBarPose: false,
        hasActiveDivision: false,
        avoidsCenteredNavigation: false,
        usesAccessibilityLayout: false,
        previousSplit: nil
    )

    /// Pure, O(1) tier resolution safe to call directly from parent `GeometryReader`.
    /// Asymmetric hysteresis prevents tier flapping across breakpoints.
    static func resolve(
        size: CGSize,
        safeAreaInsets: EdgeInsets = EdgeInsets(),
        hSizeClass: UserInterfaceSizeClass?,
        dynamicType: DynamicTypeSize,
        previousTier: VernierLayoutTier? = nil,
        previousSplit: Bool? = nil,
        hasActiveDivision: Bool = false,
        avoidsCenteredNavigation: Bool = false
    ) -> VernierLayoutMetrics {
        let horizontalInsets = max(0, safeAreaInsets.leading) + max(0, safeAreaInsets.trailing)
        let verticalInsets = max(0, safeAreaInsets.top) + max(0, safeAreaInsets.bottom)
        let width = max(0, size.width - horizontalInsets)
        let height = max(0, size.height - verticalInsets)
        let isShortHeight = height > 0 && height < 700
        let isLandscapeContainer = width > height && height > 0
        // iPhone Duo outer display or compact landscape: wider than tall but short vertical height
        // where system toolbars/tab bars sit vertically on the side to maximize vertical content space.
        let isVerticalBarPose = isLandscapeContainer && height < 460 && width < 920

        var tier: VernierLayoutTier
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

        // F-Layout-04 / A11Y-02: actually consume Dynamic Type. Accessibility
        // sizes (AX1 and larger) drop one tier so scaled text keeps room; normal
        // tiers are unchanged. Split columns are additionally disabled via
        // usesAccessibilityLayout in usesSplitColumns.
        let accessibilityLayout = dynamicType.isAccessibilitySize
        if accessibilityLayout {
            switch tier {
            case .compact: break
            case .medium: tier = .compact
            case .expandedStandard: tier = .medium
            case .expandedUltra: tier = .expandedStandard
            }
        }

        return VernierLayoutMetrics(
            size: size,
            safeAreaInsets: safeAreaInsets,
            tier: tier,
            isShortHeight: isShortHeight,
            isLandscapeContainer: isLandscapeContainer,
            isVerticalBarPose: isVerticalBarPose,
            hasActiveDivision: hasActiveDivision,
            avoidsCenteredNavigation: avoidsCenteredNavigation,
            usesAccessibilityLayout: accessibilityLayout,
            previousSplit: previousSplit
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
