package com.vernierweather.app.core.optics

import android.content.Context
import android.os.Build
import android.os.PowerManager
import androidx.compose.runtime.Immutable
import com.vernierweather.app.domain.model.WeatherGlyphType

enum class AtmosphereDemand {
    FROZEN,
    CALM,
    ACTIVE_PRECIP,
    STORM
}

@Immutable
data class AtmosphereFrameBudget(
    val demand: AtmosphereDemand,
    val minIntervalNanos: Long,
    val isFrozen: Boolean
)

/**
 * Adaptive frame-rate scheduler for the physical atmosphere layer.
 * Balances crisp 60fps precipitation/storm motion on nominal thermals against 31fps calm
 * skies, 20fps severe-thermal throttling, and total clock freeze when paused/low-power/narrow.
 */
object AtmosphereScheduler {
    const val INTERVAL_60FPS_NANOS = 16_666_666L
    const val INTERVAL_31FPS_NANOS = 32_000_000L
    const val INTERVAL_20FPS_NANOS = 50_000_000L

    // Mirror PowerManager.THERMAL_STATUS_* integer codes for pure JVM testability.
    private const val THERMAL_STATUS_MODERATE = 2
    private const val THERMAL_STATUS_SEVERE = 3
    private const val THERMAL_STATUS_CRITICAL = 4

    fun currentThermalStatus(context: Context): Int {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return 0
        val pm = context.getSystemService(Context.POWER_SERVICE) as? PowerManager ?: return 0
        return pm.currentThermalStatus
    }

    fun resolveDemand(
        glyphType: WeatherGlyphType,
        motionEnabled: Boolean,
        isPaused: Boolean
    ): AtmosphereDemand {
        if (!motionEnabled || isPaused) return AtmosphereDemand.FROZEN
        return when (glyphType) {
            WeatherGlyphType.THUNDERSTORM -> AtmosphereDemand.STORM
            WeatherGlyphType.LIGHT_RAIN,
            WeatherGlyphType.HEAVY_RAIN,
            WeatherGlyphType.SNOW,
            WeatherGlyphType.SLEET,
            WeatherGlyphType.WINDY_DUST -> AtmosphereDemand.ACTIVE_PRECIP
            WeatherGlyphType.CLEAR_DAY,
            WeatherGlyphType.PARTLY_CLOUDY_DAY,
            WeatherGlyphType.OVERCAST,
            WeatherGlyphType.FOG_HAZE,
            WeatherGlyphType.CLEAR_NIGHT,
            WeatherGlyphType.CLOUDY_NIGHT -> AtmosphereDemand.CALM
        }
    }

    fun computeFrameBudget(
        demand: AtmosphereDemand,
        thermalStatus: Int,
        isPowerSaveMode: Boolean,
        isPaused: Boolean
    ): AtmosphereFrameBudget {
        if (isPaused || isPowerSaveMode || thermalStatus >= THERMAL_STATUS_CRITICAL || demand == AtmosphereDemand.FROZEN) {
            return AtmosphereFrameBudget(
                demand = AtmosphereDemand.FROZEN,
                minIntervalNanos = Long.MAX_VALUE,
                isFrozen = true
            )
        }
        val minIntervalNanos = when {
            thermalStatus >= THERMAL_STATUS_SEVERE -> INTERVAL_20FPS_NANOS
            thermalStatus >= THERMAL_STATUS_MODERATE -> INTERVAL_31FPS_NANOS
            demand == AtmosphereDemand.STORM || demand == AtmosphereDemand.ACTIVE_PRECIP -> INTERVAL_60FPS_NANOS
            else -> INTERVAL_31FPS_NANOS
        }
        return AtmosphereFrameBudget(
            demand = demand,
            minIntervalNanos = minIntervalNanos,
            isFrozen = false
        )
    }

    fun evaluate(
        context: Context,
        glyphType: WeatherGlyphType,
        motionEnabled: Boolean,
        isPowerSaveMode: Boolean,
        isPaused: Boolean,
        thermalStatus: Int = currentThermalStatus(context)
    ): AtmosphereFrameBudget {
        val demand = resolveDemand(glyphType, motionEnabled, isPaused)
        return computeFrameBudget(
            demand = demand,
            thermalStatus = thermalStatus,
            isPowerSaveMode = isPowerSaveMode,
            isPaused = isPaused
        )
    }
}
