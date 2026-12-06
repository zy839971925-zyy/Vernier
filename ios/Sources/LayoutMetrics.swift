import SwiftUI

enum VernierLayoutTier: String, Equatable, Hashable, Sendable {
    case compact
    case medium
    case expanded
}

struct VernierLayoutMetrics: Equatable, Sendable {
    let size: CGSize
    let tier: VernierLayoutTier
    let isShortHeight: Bool

    var horizontalPadding: CGFloat {
        switch tier {
        case .compact: return 18
        case .medium: return 24
        case .expanded: return 32
        }
    }

    var detailColumnsCount: Int {
        switch tier {
        case .compact: return 2
        case .medium: return 3
        case .expanded: return 3
        }
    }

    var cityGridColumnsCount: Int {
        switch tier {
        case .compact: return 1
        case .medium: return 2
        case .expanded: return 3
        }
    }

    var usesSplitColumns: Bool { tier == .expanded }
    var usesTopNavigation: Bool { tier != .compact }

    static let defaultCompact = VernierLayoutMetrics(
        size: CGSize(width: 393, height: 852),
        tier: .compact,
        isShortHeight: false
    )

    static func resolve(
        size: CGSize,
        hSizeClass: UserInterfaceSizeClass?,
        dynamicType: DynamicTypeSize
    ) -> VernierLayoutMetrics {
        let width = max(0, size.width)
        let height = max(0, size.height)
        let isShortHeight = height > 0 && height < 520

        let tier: VernierLayoutTier
        if width < 560 || hSizeClass == .compact || dynamicType.isAccessibilitySize {
            tier = .compact
        } else if width <= 880 {
            tier = .medium
        } else {
            tier = .expanded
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
