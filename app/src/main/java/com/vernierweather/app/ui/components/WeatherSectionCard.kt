package com.vernierweather.app.ui.components

import android.graphics.Paint
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.unit.dp
import com.vernierweather.app.domain.model.GlassLevel
import com.vernierweather.app.ui.theme.KonghouTheme
import com.vernierweather.app.ui.theme.LocalKonghouColors
import com.vernierweather.app.ui.theme.LocalSkyHazeState
import com.vernierweather.app.ui.theme.LocalVernierEffects
import dev.chrisbanes.haze.HazeStyle
import dev.chrisbanes.haze.HazeTint
import dev.chrisbanes.haze.hazeEffect

/**
 * 已废弃：25.dp 圆角浮动卡与图 2 平面仪器语言割裂。
 * 天气主分区已改用 WeatherInstrumentSection；本组件仅保留给仍在使用的他页（如
 * PrecipRhythmCard 内部），新代码不得调用，待他页迁移后移除。
 */
@Deprecated(
    message = "Use WeatherInstrumentSection (flat hairline instrument) for Fig.2 unification.",
    replaceWith = ReplaceWith(
        "WeatherInstrumentSection(title = '...') { content() }",
        "com.vernierweather.app.ui.components.WeatherInstrumentSection"
    )
)
@Composable
internal fun WeatherSectionCard(content: @Composable () -> Unit) {
    val ambient = KonghouTheme.colors
    val effects = LocalVernierEffects.current
    val skyHaze = LocalSkyHazeState.current
    val isDark = ambient.isDark
    val isPhysicalSky = ambient.isPhysicalSky
    val spec = effects.resolveCardSpec(isDark = isDark, isPhysicalSky = isPhysicalSky)
    val useBackdropBlur = spec.enableBackdropBlur && skyHaze != null
    val isGlassActive = isPhysicalSky && effects.glassLevel != GlassLevel.SOLID

    val ink = if (isDark) Color(0xFFF8FAFC) else Color(0xFF0F172A)
    val secondary = if (isDark) Color(0xFFCBD5E1) else Color(0xFF334155)
    val stripWell = if (isGlassActive) {
        if (isDark) Color.White.copy(alpha = 0.08f) else Color(0xFF141B26).copy(alpha = 0.06f)
    } else {
        if (isDark) Color(0xFF272E38) else Color(0xFFECEEEB)
    }
    val hairline = if (isGlassActive) {
        if (isDark) Color.White.copy(alpha = 0.16f) else Color(0xFF0F172A).copy(alpha = 0.12f)
    } else {
        ambient.hairline
    }
    val cardPalette = ambient.copy(
        surface = spec.tintColor,
        ink = ink,
        sub = secondary,
        stripWell = stripWell,
        hairline = hairline
    )

    val cardShape = RoundedCornerShape(25.dp)
    val shadowColor = if (isDark) {
        Color.Black.copy(alpha = 0.34f)
    } else {
        Color(0xFF0F172A).copy(alpha = 0.12f)
    }

    val blurModifier = if (useBackdropBlur && skyHaze != null) {
        Modifier.hazeEffect(
            state = skyHaze,
            style = HazeStyle(
                backgroundColor = spec.backgroundColor,
                tint = HazeTint(spec.tintColor.copy(alpha = spec.tintAlpha)),
                blurRadius = spec.blurRadius,
                noiseFactor = spec.noiseFactor
            )
        )
    } else {
        Modifier
    }

    Box(
        modifier = Modifier
            .fillMaxWidth()
            .then(
                if (spec.shadowElevation > 0.dp) {
                    Modifier.shadow(
                        elevation = spec.shadowElevation,
                        shape = cardShape,
                        clip = false,
                        ambientColor = shadowColor,
                        spotColor = shadowColor
                    )
                } else {
                    Modifier
                }
            )
            .clip(cardShape)
            .then(blurModifier)
            .drawWithCache {
                val inset = 0.5.dp.toPx()
                val strokeWidth = 1f.coerceAtLeast(0.75.dp.toPx())
                val cornerPx = (25.dp.toPx() - inset).coerceAtLeast(0f)
                val corner = CornerRadius(cornerPx, cornerPx)
                val rectSize = Size(
                    width = (size.width - inset * 2f).coerceAtLeast(0f),
                    height = (size.height - inset * 2f).coerceAtLeast(0f)
                )
                val sheenBrush = Brush.verticalGradient(
                    0f to Color.White.copy(alpha = if (isDark) 0.08f else 0.22f),
                    0.38f to Color.Transparent,
                    1f to Color.Transparent
                )
                val rimBrush = Brush.verticalGradient(
                    0f to Color.White.copy(alpha = spec.topHighlightAlpha),
                    0.45f to Color.White.copy(alpha = spec.topHighlightAlpha * 0.28f),
                    1f to (if (isDark) Color.White else Color(0xFF0F172A)).copy(alpha = spec.bottomBorderAlpha)
                )
                val grainPaint = if (!useBackdropBlur && spec.noiseFactor > 0f) {
                    Paint().apply {
                        shader = FrostedGrainTexture.shader
                        alpha = (spec.noiseFactor * 255f * 2.2f).toInt().coerceIn(4, 24)
                    }
                } else {
                    null
                }

                onDrawWithContent {
                    if (!useBackdropBlur) {
                        drawRect(spec.tintColor.copy(alpha = spec.tintAlpha))
                    }
                    if (isGlassActive) {
                        drawRect(sheenBrush)
                    }
                    grainPaint?.let { paint ->
                        drawIntoCanvas { canvas ->
                            canvas.nativeCanvas.drawRect(0f, 0f, size.width, size.height, paint)
                        }
                    }
                    drawContent()
                    if (spec.topHighlightAlpha > 0f || spec.bottomBorderAlpha > 0f) {
                        drawRoundRect(
                            brush = rimBrush,
                            topLeft = Offset(inset, inset),
                            size = rectSize,
                            cornerRadius = corner,
                            style = Stroke(width = strokeWidth)
                        )
                    }
                }
            }
    ) {
        CompositionLocalProvider(LocalKonghouColors provides cardPalette) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 17.dp, vertical = 14.dp)
            ) {
                content()
            }
        }
    }
}
