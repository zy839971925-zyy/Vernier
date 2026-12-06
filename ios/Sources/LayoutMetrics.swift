import SwiftUI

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

    var horizontalPadding: CGFloat {
        switch tier {
        case .compact: return 18
        case .medium: return 24
        case .expandedStandard: return 26
        case .expandedUltra: return 32
        }
    }

    var usesSplitColumns: Bool {
        tier == .expandedStandard || tier == .expandedUltra
    }

    var usesTopNavigation: Bool {
        tier != .compact
    }

    /// Clamped left cockpit width so large iPads don't stretch the dial column into dead space.
    var leftCockpitWidth: CGFloat {
        switch tier {
        case .compact, .medium:
            return size.width
        case .expandedStandard:
            return min(max(size.width * 0.37, 344), 384)
        case .expandedUltra:
            return min(max(size.width * 0.31, 388), 420)
        }
    }

    var rightDeckWidth: CGFloat {
        guard usesSplitColumns else { return size.width }
        return max(320, size.width - leftCockpitWidth - horizontalPadding * 2 - 24)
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
        switch (tier, isShortHeight) {
        case (.expandedUltra, false): return 296
        case (.expandedUltra, true): return 238
        case (.expandedStandard, false): return 260
        case (.expandedStandard, true): return 212
        case (.medium, false): return 288
        case (.medium, true): return 216
        case (.compact, false): return 276
        case (.compact, true): return 208
        }
    }

    static let defaultCompact = VernierLayoutMetrics(
        size: CGSize(width: 393, height: 852),
        tier: .compact,
        isShortHeight: false
    )

    static func resolve(
        size: CGSize,
        hSizeClass: UserInterfaceSizeClass?,
        dynamicType: DynamicTypeSize,
        previousTier: VernierLayoutTier? = nil
    ) -> VernierLayoutMetrics {
        let width = max(0, size.width)
        let height = max(0, size.height)
        let isShortHeight = height > 0 && height < 700

        let tier: VernierLayoutTier
        // P1 hysteresis: enter compact <540 / exit >600; medium/standard <860/>900; standard/ultra <1100/>1140.
        // Prevents tier flapping during Stage Manager animated resize.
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

        return VernierLayoutMetrics(size: size, tier: tier, isShortHeight: isShortHeight)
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
