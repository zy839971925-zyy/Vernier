package com.vernierweather.app.ui.theme

import androidx.compose.runtime.Immutable
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

enum class VernierAndroidLayoutTier {
    COMPACT,          // < 600dp (phones, narrow split-screen)
    MEDIUM,           // 600..840dp (foldables unfolded portrait, half-split tablets)
    EXPANDED,         // 841..1120dp (tablets landscape, large foldables)
    ULTRA             // > 1120dp (large tablets / desktop mode)
}

/**
 * Pure, hysteresis-stabilized multi-window / foldable / tablet layout metrics for Android.
 * Mirrors iOS `VernierLayoutMetrics` so the circular vernier dial stays the primary instrument
 * across phone, foldable, split-screen, and tablet form factors without flapping during drag.
 */
@Immutable
data class VernierWindowLayout(
    val widthDp: Float,
    val heightDp: Float,
    val tier: VernierAndroidLayoutTier,
    val isShortHeight: Boolean,
    val isLandscape: Boolean
) {
    val usesSplitColumns: Boolean
        get() = tier == VernierAndroidLayoutTier.EXPANDED ||
            tier == VernierAndroidLayoutTier.ULTRA ||
            (tier == VernierAndroidLayoutTier.MEDIUM && isLandscape && widthDp >= 720f)

    val horizontalPaddingDp: Dp
        get() = when (tier) {
            VernierAndroidLayoutTier.COMPACT -> if (widthDp < 340f) 12.dp else 18.dp
            VernierAndroidLayoutTier.MEDIUM -> 24.dp
            VernierAndroidLayoutTier.EXPANDED -> 26.dp
            VernierAndroidLayoutTier.ULTRA -> 32.dp
        }

    val leftCockpitWidthDp: Dp
        get() = when (tier) {
            VernierAndroidLayoutTier.COMPACT -> widthDp.dp
            VernierAndroidLayoutTier.MEDIUM ->
                if (usesSplitColumns) (widthDp * 0.42f).coerceIn(290f, 350f).dp else widthDp.dp
            VernierAndroidLayoutTier.EXPANDED -> (widthDp * 0.37f).coerceIn(332f, 388f).dp
            VernierAndroidLayoutTier.ULTRA -> (widthDp * 0.32f).coerceIn(384f, 424f).dp
        }

    val dialMaxDiameterDp: Dp
        get() {
            val available = (widthDp - horizontalPaddingDp.value * 2f).coerceAtLeast(1f)
            // NowScreen uses two equally sized grid cells on wide windows.
            val column = if (usesSplitColumns) (available - 24f) / 2f else available
            val widthBudget = (column - 16f).coerceAtLeast(1f)
            val heightBudget = if (heightDp > 0f) {
                (heightDp * if (isShortHeight) 0.52f else 0.42f).coerceAtLeast(1f)
            } else 276f
            val tierCap = when (tier) {
                VernierAndroidLayoutTier.ULTRA -> if (isShortHeight) 260f else 360f
                VernierAndroidLayoutTier.EXPANDED -> if (isShortHeight) 236f else 328f
                VernierAndroidLayoutTier.MEDIUM -> if (isShortHeight) 224f else 320f
                VernierAndroidLayoutTier.COMPACT -> if (isShortHeight) 208f else 304f
            }
            return minOf(tierCap, widthBudget, heightBudget).dp
        }

    val cityGridColumns: Int
        get() = when (tier) {
            VernierAndroidLayoutTier.COMPACT -> 1
            VernierAndroidLayoutTier.MEDIUM -> 2
            VernierAndroidLayoutTier.EXPANDED, VernierAndroidLayoutTier.ULTRA -> 3
        }

    companion object {
        /**
         * Asymmetric breakpoint hysteresis preventing layout flapping during split-screen
         * or freeform multi-window divider drags.
         * Cold start (`previousTier == null`) uses clean 600 / 840 / 1120dp thresholds.
         */
        fun resolve(
            widthDp: Float,
            heightDp: Float,
            previousTier: VernierAndroidLayoutTier? = null
        ): VernierWindowLayout {
            val w = widthDp.coerceAtLeast(0f)
            val h = heightDp.coerceAtLeast(0f)
            val isShort = h > 0f && h < 620f
            val isLandscape = w > h && h > 0f

            val tier = if (previousTier != null) {
                when (previousTier) {
                    VernierAndroidLayoutTier.COMPACT -> when {
                        w < 620f -> VernierAndroidLayoutTier.COMPACT
                        w <= 840f -> VernierAndroidLayoutTier.MEDIUM
                        w <= 1120f -> VernierAndroidLayoutTier.EXPANDED
                        else -> VernierAndroidLayoutTier.ULTRA
                    }
                    VernierAndroidLayoutTier.MEDIUM -> when {
                        w < 580f -> VernierAndroidLayoutTier.COMPACT
                        w <= 860f -> VernierAndroidLayoutTier.MEDIUM
                        w <= 1120f -> VernierAndroidLayoutTier.EXPANDED
                        else -> VernierAndroidLayoutTier.ULTRA
                    }
                    VernierAndroidLayoutTier.EXPANDED -> when {
                        w < 580f -> VernierAndroidLayoutTier.COMPACT
                        w <= 820f -> VernierAndroidLayoutTier.MEDIUM
                        w <= 1140f -> VernierAndroidLayoutTier.EXPANDED
                        else -> VernierAndroidLayoutTier.ULTRA
                    }
                    VernierAndroidLayoutTier.ULTRA -> when {
                        w < 580f -> VernierAndroidLayoutTier.COMPACT
                        w <= 820f -> VernierAndroidLayoutTier.MEDIUM
                        w <= 1100f -> VernierAndroidLayoutTier.EXPANDED
                        else -> VernierAndroidLayoutTier.ULTRA
                    }
                }
            } else {
                when {
                    w < 600f -> VernierAndroidLayoutTier.COMPACT
                    w <= 840f -> VernierAndroidLayoutTier.MEDIUM
                    w <= 1120f -> VernierAndroidLayoutTier.EXPANDED
                    else -> VernierAndroidLayoutTier.ULTRA
                }
            }

            return VernierWindowLayout(
                widthDp = w,
                heightDp = h,
                tier = tier,
                isShortHeight = isShort,
                isLandscape = isLandscape
            )
        }
    }
}
