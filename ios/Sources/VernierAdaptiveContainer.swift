import SwiftUI

/// Parent-proposed dual-pane SwiftUI `Layout` (iOS 16+) that places `primary` and
/// `secondary` side-by-side when `splitEnabled` using exact parent-proposed
/// `ProposedViewSize` bounds, or stacks them vertically when collapsed.
struct VernierCockpitLayout: Layout {
    var splitEnabled: Bool
    var spacing: CGFloat = 24
    var primaryWidth: CGFloat? = nil

    func sizeThatFits(
        proposal: ProposedViewSize,
        subviews: Subviews,
        cache: inout ()
    ) -> CGSize {
        guard !subviews.isEmpty else { return .zero }
        if subviews.count == 1 {
            return subviews[0].sizeThatFits(proposal)
        }

        if splitEnabled {
            if let totalWidth = proposal.width, totalWidth > 0 {
                let leftW = resolvedPrimaryWidth(for: totalWidth)
                let rightW = max(0, totalWidth - leftW - spacing)
                let pSize = subviews[0].sizeThatFits(ProposedViewSize(width: leftW, height: proposal.height))
                let sSize = subviews[1].sizeThatFits(ProposedViewSize(width: rightW, height: proposal.height))
                return CGSize(
                    width: totalWidth,
                    height: proposal.height ?? max(pSize.height, sSize.height)
                )
            } else {
                let pSize = subviews[0].sizeThatFits(ProposedViewSize(width: primaryWidth, height: proposal.height))
                let sSize = subviews[1].sizeThatFits(ProposedViewSize(width: nil, height: proposal.height))
                return CGSize(
                    width: pSize.width + spacing + sSize.width,
                    height: proposal.height ?? max(pSize.height, sSize.height)
                )
            }
        } else {
            let pSize = subviews[0].sizeThatFits(ProposedViewSize(width: proposal.width, height: nil))
            let sSize = subviews[1].sizeThatFits(ProposedViewSize(width: proposal.width, height: nil))
            return CGSize(
                width: proposal.width ?? max(pSize.width, sSize.width),
                height: pSize.height + spacing + sSize.height
            )
        }
    }

    func placeSubviews(
        in bounds: CGRect,
        proposal: ProposedViewSize,
        subviews: Subviews,
        cache: inout ()
    ) {
        guard !subviews.isEmpty else { return }
        if subviews.count == 1 {
            subviews[0].place(
                at: bounds.origin,
                anchor: .topLeading,
                proposal: ProposedViewSize(bounds.size)
            )
            return
        }

        if splitEnabled {
            let leftW = resolvedPrimaryWidth(for: bounds.width)
            let rightW = max(0, bounds.width - leftW - spacing)
            subviews[0].place(
                at: CGPoint(x: bounds.minX, y: bounds.minY),
                anchor: .topLeading,
                proposal: ProposedViewSize(width: leftW, height: bounds.height)
            )
            subviews[1].place(
                at: CGPoint(x: bounds.minX + leftW + spacing, y: bounds.minY),
                anchor: .topLeading,
                proposal: ProposedViewSize(width: rightW, height: bounds.height)
            )
        } else {
            let pSize = subviews[0].sizeThatFits(ProposedViewSize(width: bounds.width, height: nil))
            subviews[0].place(
                at: CGPoint(x: bounds.minX, y: bounds.minY),
                anchor: .topLeading,
                proposal: ProposedViewSize(width: bounds.width, height: pSize.height)
            )
            let sSize = subviews[1].sizeThatFits(ProposedViewSize(width: bounds.width, height: nil))
            subviews[1].place(
                at: CGPoint(x: bounds.minX, y: bounds.minY + pSize.height + spacing),
                anchor: .topLeading,
                proposal: ProposedViewSize(width: bounds.width, height: sSize.height)
            )
        }
    }

    private func resolvedPrimaryWidth(for totalWidth: CGFloat) -> CGFloat {
        let available = max(0, totalWidth - spacing)
        if let primaryWidth {
            return min(max(0, primaryWidth), available)
        }
        return available * 0.42
    }
}

/// Adaptive dual-pane container. Use the native arrangement on an active fold;
/// otherwise preserve the existing instrument/data proportions via `VernierCockpitLayout`.
///
/// Architectural notes:
/// - The `VERNIER_DUO_SDK` flag is intentionally OFF by default (it is not set in
///   project.yml). Until the native ArrangementView path is compiled and verified
///   against a real iOS 27.1+ SDK, Duo support is NOT claimed; `primaryWidth` only
///   affects this layout proportion, it does not enable Duo layout.
/// - On Xcode 27.1 / iOS 27.1+ SDK (`VERNIER_DUO_SDK` + `@available(iOS 27.1, *)`),
///   this container can delegate directly to SwiftUI's native `ArrangementView(.split)`
///   so primary (instrument cockpit) and secondary (data deck) panes automatically align
///   around the center hinge and reserved regions in book / partially-folded poses.
/// - On iOS 17–26 SDKs, it falls back cleanly to `VernierCockpitLayout` driven by
///   exact parent-proposed bounds without any `UIScreen.main`, `UIDevice.orientation`, or
///   `userInterfaceIdiom` assumptions.
struct VernierAdaptiveSplitContainer<Primary: View, Secondary: View>: View {
    @Environment(\.layoutMetrics) private var metrics
    let spacing: CGFloat
    let primaryWidth: CGFloat?
    let splitEnabled: Bool?
    @ViewBuilder let primary: () -> Primary
    @ViewBuilder let secondary: () -> Secondary

    init(
        spacing: CGFloat = 24,
        primaryWidth: CGFloat? = nil,
        splitEnabled: Bool? = nil,
        @ViewBuilder primary: @escaping () -> Primary,
        @ViewBuilder secondary: @escaping () -> Secondary
    ) {
        self.spacing = spacing
        self.primaryWidth = primaryWidth
        self.splitEnabled = splitEnabled
        self.primary = primary
        self.secondary = secondary
    }

    var body: some View {
        #if VERNIER_DUO_SDK
        if #available(iOS 27.1, *), metrics.hasActiveDivision {
            ArrangementView {
                primary()
            } secondary: {
                secondary()
            }
            .arrangementViewStyle(.split)
        } else {
            cockpitLayoutBody
        }
        #else
        cockpitLayoutBody
        #endif
    }

    private var cockpitLayoutBody: some View {
        VernierCockpitLayout(
            splitEnabled: splitEnabled ?? (metrics.usesSplitColumns || metrics.hasActiveDivision),
            spacing: spacing,
            primaryWidth: primaryWidth
        ) {
            primary()
            secondary()
        }
    }
}

// Native probe, not a placeholder padding modifier. The SDK flag is enabled only
// when building with the iOS 27.1+ SDK; older SDKs retain the measured layout.
struct VernierReservedLayout: Equatable, Sendable {
    var hasDivision = false
    var hasOcclusion = false
}

extension View {
    @ViewBuilder
    func vernierReadReservedLayout(_ changed: @escaping (VernierReservedLayout) -> Void) -> some View {
        #if VERNIER_DUO_SDK
        if #available(iOS 27.1, *) {
            self.onGeometryChange(for: VernierReservedLayout.self) { proxy in
                VernierReservedLayout(
                    hasDivision: !proxy.reservedRegions(kind: .division).isEmpty,
                    hasOcclusion: !proxy.reservedRegions(kind: .occlusion).isEmpty
                )
            } action: { value in
                changed(value)
            }
        } else {
            self
        }
        #else
        self
        #endif
    }
}
