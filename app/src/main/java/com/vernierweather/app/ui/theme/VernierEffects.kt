package com.vernierweather.app.ui.theme

import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import com.vernierweather.app.domain.model.GlassLevel

@Immutable
data class VernierEffects(
    val glassLevel: GlassLevel = GlassLevel.SOFT,
    val motionEnabled: Boolean = true
)

val LocalVernierEffects = staticCompositionLocalOf { VernierEffects() }
