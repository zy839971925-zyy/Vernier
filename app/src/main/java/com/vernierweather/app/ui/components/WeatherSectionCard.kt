package com.vernierweather.app.ui.components

import android.graphics.Paint
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.ui.graphics.lerp
import com.vernierweather.app.ui.theme.LocalVernierEffects
import androidx.compose.foundation.layout.Column
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import com.vernierweather.app.ui.theme.KonghouTheme
import com.vernierweather.app.ui.theme.LocalKonghouColors

@Composable
internal fun WeatherSectionCard(content: @Composable () -> Unit) {
    val ambient = KonghouTheme.colors
    val effects = LocalVernierEffects.current
    val glass = animateFloatAsState(
        effects.glassLevel.amount,
        if (effects.motionEnabled) tween(180) else snap(),
        label = "CardFrost"
    )
    val panel = if (ambient.isDark) Color(0xFF1B2028) else Color(0xFFF8F8F4)
    val ink = if (ambient.isDark) Color(0xFFF5F6F7) else Color(0xFF181C21)
    val secondary = if (ambient.isDark) Color(0xFFBBC3CE) else Color(0xFF49535E)
    val subPanel = if (ambient.isDark) Color(0xFF272E38) else Color(0xFFECEEEB)
    val cardPalette = ambient.copy(surface = panel, ink = ink, sub = secondary, stripWell = subPanel)
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(25.dp),
        colors = CardDefaults.cardColors(containerColor = Color.Transparent, contentColor = ink)
    ) {
        CompositionLocalProvider(LocalKonghouColors provides cardPalette) {
            Column(
                Modifier.fillMaxWidth().drawWithCache {
                    val veil = Brush.verticalGradient(
                        listOf(
                            lerp(panel, Color.White, if (ambient.isDark) 0.10f else 0.24f).copy(alpha = 0.14f),
                            Color.Transparent
                        )
                    )
                    val grain = Paint().apply {
                        shader = FrostedGrainTexture.shader
                        alpha = if (ambient.isDark) 22 else 16
                    }
                    val rim = Color.White.copy(alpha = if (ambient.isDark) 0.15f else 0.42f)
                    val corner = CornerRadius(25.dp.toPx())
                    onDrawBehind {
                        val amount = glass.value.coerceIn(0f, 1f)
                        drawRect(panel.copy(alpha = 1f - amount * if (ambient.isDark) 0.49f else 0.43f))
                        if (amount > 0.001f) {
                            drawRect(veil, alpha = amount)
                            grain.alpha = (amount * if (ambient.isDark) 21 else 16).toInt()
                            drawIntoCanvas { it.nativeCanvas.drawRect(0f, 0f, size.width, size.height, grain) }
                            drawRoundRect(rim, alpha = amount, cornerRadius = corner, style = Stroke(width = 1.dp.toPx()))
                        }
                    }
                }.padding(horizontal = 17.dp, vertical = 14.dp)
            ) {
                content()
            }
        }
    }
}
