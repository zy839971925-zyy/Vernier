import SwiftUI

/// Adaptive dual-pane container. Use the native arrangement on an active fold;
/// otherwise preserve the existing instrument/data proportions.
///
/// Architectural notes:
/// - The `VERNIER_DUO_SDK` flag is intentionally OFF by default (it is not set in
///   project.yml). Until the native ArrangementView path is compiled and verified
///   against a real iOS 27.1+ SDK, Duo support is NOT claimed; `primaryWidth` only
///   affects this fallback HStack proportion, it does not enable Duo layout.
/// - On Xcode 27.1 / iOS 27.1+ SDK (`VERNIER_DUO_SDK` + `@available(iOS 27.1, *)`),
///   this container can delegate directly to SwiftUI's native `ArrangementView(.split)`
///   so primary (instrument cockpit) and secondary (data deck) panes automatically align
///   around the center hinge and reserved regions in book / partially-folded poses.
/// - On iOS 17–26 SDKs, it falls back cleanly to a live-resized `HStack` driven by
///   `VernierLayoutMetrics` without any `UIScreen.main`, `UIDevice.orientation`, or
///   `userInterfaceIdiom` assumptions.
struct VernierAdaptiveSplitContainer<Primary: View, Secondary: View>: View {
    @Environment(\.layoutMetrics) private var metrics
    let spacing: CGFloat
    let primaryWidth: CGFloat?
    @ViewBuilder let primary: () -> Primary
    @ViewBuilder let secondary: () -> Secondary

    init(
        spacing: CGFloat = 24,
        primaryWidth: CGFloat? = nil,
        @ViewBuilder primary: @escaping () -> Primary,
        @ViewBuilder secondary: @escaping () -> Secondary
    ) {
        self.spacing = spacing
        self.primaryWidth = primaryWidth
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
            legacySplitBody
        }
        #else
        legacySplitBody
        #endif
    }

    private var legacySplitBody: some View {
        HStack(alignment: .top, spacing: spacing) {
            if let primaryWidth {
                primary().frame(width: primaryWidth)
            } else {
                primary().frame(maxWidth: .infinity)
            }
            secondary().frame(maxWidth: .infinity)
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
