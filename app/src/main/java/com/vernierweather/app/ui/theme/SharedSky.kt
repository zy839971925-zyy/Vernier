package com.vernierweather.app.ui.theme

import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import com.vernierweather.app.core.optics.AtmosphericOpticsEngine

private val skyPositions = floatArrayOf(0f, 0.22f, 0.46f, 0.68f, 0.86f, 1f)

internal fun Modifier.vernierBackdrop(
    enabled: Boolean,
    fallback: Color,
    sky: SkyOverlayChromeState
): Modifier = drawWithCache {
    val last = sky.activeFrame
    val colors = if (enabled && last != null) {
        val blend = sky.previewSky?.invoke() ?: SkyBlend(last, last, 0f)
        val from = blend.from
        val to = blend.to
        List(skyPositions.size) { i ->
            val start = if (i == 5) from.extendedFloorArgb else from.stops[i]
            val end = if (i == 5) to.extendedFloorArgb else to.stops[i]
            AtmosphericOpticsEngine.lerpArgbToColor(start, end, blend.fraction)
        }
    } else null
    val skyBrush = colors?.let {
        Brush.verticalGradient(
            *Array(skyPositions.size) { i -> skyPositions[i] to it[i] },
            endY = size.height
        )
    }

    onDrawBehind {
        if (skyBrush == null) drawRect(fallback) else drawRect(skyBrush)
    }
}
