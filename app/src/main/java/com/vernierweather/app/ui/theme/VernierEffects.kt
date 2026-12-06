package com.vernierweather.app.ui.theme

import android.os.Build
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.vernierweather.app.domain.model.GlassLevel
import dev.chrisbanes.haze.HazeState

enum class GlassRenderTier {
    RENDER_EFFECT,
    FALLBACK_TINT
}

@Immutable
data class GlassSurfaceSpec(
    val tier: GlassRenderTier,
    val enableBackdropBlur: Boolean,
    val blurRadius: Dp,
    val backgroundColor: Color,
    val tintColor: Color,
    val tintAlpha: Float,
    val topHighlightAlpha: Float,
    val bottomBorderAlpha: Float,
    val noiseFactor: Float,
    val shadowElevation: Dp
)

@Immutable
data class VernierEffects(
    val glassLevel: GlassLevel = GlassLevel.SOFT,
    val motionEnabled: Boolean = true,
    val powerSaveMode: Boolean = false
) {
    val renderTier: GlassRenderTier
        get() = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && !powerSaveMode) {
            GlassRenderTier.RENDER_EFFECT
        } else {
            GlassRenderTier.FALLBACK_TINT
        }

    fun resolveCardSpec(isDark: Boolean, isPhysicalSky: Boolean): GlassSurfaceSpec {
        val solidSurface = if (isDark) Color(0xFF1B2028) else Color(0xFFF8F8F4)
        val glassTint = if (isDark) Color(0xFF0E1522) else Color.White
        val hazeBackdrop = if (isDark) Color(0xFF0E1522) else Color(0xFFF2F6FA)

        if (!isPhysicalSky || glassLevel == GlassLevel.SOLID) {
            return GlassSurfaceSpec(
                tier = GlassRenderTier.FALLBACK_TINT,
                enableBackdropBlur = false,
                blurRadius = 0.dp,
                backgroundColor = solidSurface,
                tintColor = solidSurface,
                tintAlpha = if (isPhysicalSky) (if (isDark) 0.94f else 0.96f) else 1f,
                topHighlightAlpha = if (isDark) 0.14f else 0.36f,
                bottomBorderAlpha = if (isDark) 0.06f else 0.08f,
                noiseFactor = 0f,
                shadowElevation = if (isPhysicalSky) 4.dp else 0.dp
            )
        }

        val canBlur = renderTier == GlassRenderTier.RENDER_EFFECT
        return when (glassLevel) {
            GlassLevel.SOFT -> if (canBlur) {
                GlassSurfaceSpec(
                    tier = GlassRenderTier.RENDER_EFFECT,
                    enableBackdropBlur = true,
                    blurRadius = 22.dp,
                    backgroundColor = hazeBackdrop,
                    tintColor = glassTint,
                    tintAlpha = if (isDark) 0.38f else 0.30f,
                    topHighlightAlpha = if (isDark) 0.28f else 0.68f,
                    bottomBorderAlpha = if (isDark) 0.09f else 0.16f,
                    noiseFactor = 0.035f,
                    shadowElevation = 6.dp
                )
            } else {
                GlassSurfaceSpec(
                    tier = GlassRenderTier.FALLBACK_TINT,
                    enableBackdropBlur = false,
                    blurRadius = 0.dp,
                    backgroundColor = glassTint,
                    tintColor = glassTint,
                    tintAlpha = if (isDark) 0.78f else 0.72f,
                    topHighlightAlpha = if (isDark) 0.24f else 0.62f,
                    bottomBorderAlpha = if (isDark) 0.08f else 0.14f,
                    noiseFactor = 0.03f,
                    shadowElevation = 4.dp
                )
            }

            GlassLevel.CLEAR -> if (canBlur) {
                GlassSurfaceSpec(
                    tier = GlassRenderTier.RENDER_EFFECT,
                    enableBackdropBlur = true,
                    blurRadius = 16.dp,
                    backgroundColor = hazeBackdrop,
                    tintColor = glassTint,
                    tintAlpha = if (isDark) 0.26f else 0.18f,
                    topHighlightAlpha = if (isDark) 0.34f else 0.78f,
                    bottomBorderAlpha = if (isDark) 0.11f else 0.20f,
                    noiseFactor = 0.025f,
                    shadowElevation = 5.dp
                )
            } else {
                GlassSurfaceSpec(
                    tier = GlassRenderTier.FALLBACK_TINT,
                    enableBackdropBlur = false,
                    blurRadius = 0.dp,
                    backgroundColor = glassTint,
                    tintColor = glassTint,
                    tintAlpha = if (isDark) 0.66f else 0.58f,
                    topHighlightAlpha = if (isDark) 0.30f else 0.70f,
                    bottomBorderAlpha = if (isDark) 0.10f else 0.16f,
                    noiseFactor = 0.02f,
                    shadowElevation = 4.dp
                )
            }

            GlassLevel.SOLID -> GlassSurfaceSpec(
                tier = GlassRenderTier.FALLBACK_TINT,
                enableBackdropBlur = false,
                blurRadius = 0.dp,
                backgroundColor = solidSurface,
                tintColor = solidSurface,
                tintAlpha = 1f,
                topHighlightAlpha = 0f,
                bottomBorderAlpha = 0.08f,
                noiseFactor = 0f,
                shadowElevation = 0.dp
            )
        }
    }

    fun resolveNavSpec(isDark: Boolean, isPhysicalSky: Boolean): GlassSurfaceSpec {
        val solidNav = if (isDark) Color(0xFF1F2733) else Color(0xFFF5F7FA)
        val glassTint = if (isDark) Color(0xFF121A28) else Color(0xFFF4F7FC)
        val hazeBackdrop = if (isDark) Color(0xFF101724) else Color(0xFFEEF3F9)

        if (glassLevel == GlassLevel.SOLID) {
            return GlassSurfaceSpec(
                tier = GlassRenderTier.FALLBACK_TINT,
                enableBackdropBlur = false,
                blurRadius = 0.dp,
                backgroundColor = solidNav,
                tintColor = solidNav,
                tintAlpha = 0.96f,
                topHighlightAlpha = if (isDark) 0.22f else 0.54f,
                bottomBorderAlpha = if (isDark) 0.10f else 0.14f,
                noiseFactor = 0f,
                shadowElevation = 6.dp
            )
        }

        val canBlur = renderTier == GlassRenderTier.RENDER_EFFECT
        val isClear = glassLevel == GlassLevel.CLEAR
        return if (canBlur) {
            GlassSurfaceSpec(
                tier = GlassRenderTier.RENDER_EFFECT,
                enableBackdropBlur = true,
                blurRadius = if (isClear) 18.dp else 22.dp,
                backgroundColor = hazeBackdrop,
                tintColor = glassTint,
                tintAlpha = when {
                    isDark && isClear -> 0.34f
                    isDark -> 0.44f
                    isClear -> 0.24f
                    else -> if (isPhysicalSky) 0.34f else 0.46f
                },
                topHighlightAlpha = if (isDark) (if (isClear) 0.40f else 0.34f) else (if (isClear) 0.84f else 0.74f),
                bottomBorderAlpha = if (isDark) 0.12f else 0.18f,
                noiseFactor = if (isClear) 0.02f else 0.03f,
                shadowElevation = 8.dp
            )
        } else {
            GlassSurfaceSpec(
                tier = GlassRenderTier.FALLBACK_TINT,
                enableBackdropBlur = false,
                blurRadius = 0.dp,
                backgroundColor = glassTint,
                tintColor = glassTint,
                tintAlpha = when {
                    isDark && isClear -> 0.70f
                    isDark -> 0.80f
                    isClear -> 0.64f
                    else -> 0.76f
                },
                topHighlightAlpha = if (isDark) 0.30f else 0.72f,
                bottomBorderAlpha = if (isDark) 0.12f else 0.16f,
                noiseFactor = 0.02f,
                shadowElevation = 6.dp
            )
        }
    }
}

val LocalVernierEffects = staticCompositionLocalOf { VernierEffects() }
val LocalSkyHazeState = compositionLocalOf<HazeState?> { null }
val LocalContentHazeState = compositionLocalOf<HazeState?> { null }
