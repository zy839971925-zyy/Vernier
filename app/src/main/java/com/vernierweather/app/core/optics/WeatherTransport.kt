package com.vernierweather.app.core.optics

import androidx.compose.runtime.Immutable
import kotlin.math.exp

/** Unitless screen-space forcing, not a claim of measured drop terminal velocity. */
@Immutable
internal data class WeatherForcing(
    val wind: Double,
    val speed: Double,
    val intensity: Double,
    val rain: Double,
    val snow: Double
) {
    companion object {
        fun of(wind: Double, kind: WeatherPrecipitationKind, intensity: Double): WeatherForcing {
            val east = if (wind.isFinite()) wind.coerceIn(-1.0, 1.0) else 0.0
            val amount = if (intensity.isFinite()) intensity.coerceIn(0.0, 1.0) else 0.0
            val speed = when (kind) {
                WeatherPrecipitationKind.DRIZZLE -> 0.36 + 0.14 * amount
                WeatherPrecipitationKind.HEAVY_RAIN -> 0.86 + 0.34 * amount
                else -> 0.56 + 0.28 * amount
            }
            val rain = when (kind) {
                WeatherPrecipitationKind.NONE, WeatherPrecipitationKind.SNOW -> 0.0
                WeatherPrecipitationKind.SLEET -> 0.44
                else -> 1.0
            }
            val snow = if (kind == WeatherPrecipitationKind.NONE) 0.0 else 1.0 - rain
            return WeatherForcing(east, speed, amount, rain, snow)
        }
    }
}

/**
 * Integrate v'=(target-v)/tau exactly. Replacing velocity after an hour must
 * steer particles from where they are, not recompute an hour of displacement.
 * Double precision is retained until projection to pixels / shader uniforms.
 */
@Immutable
internal data class WeatherTransport(
    val flow: WeatherForcing,
    val east: Double = 0.0,
    val down: Double = 0.0,
    val elapsed: Double = 0.0
) {
    fun step(dt: Double, target: WeatherForcing): WeatherTransport {
        if (!dt.isFinite() || dt <= 0.0) return this
        val tau = 0.14
        val keep = exp(-dt / tau)
        val area = tau * (1.0 - keep)
        fun blend(a: Double, b: Double) = b + (a - b) * keep
        fun travel(a: Double, b: Double) = b * dt + (a - b) * area
        val next = if (target == flow) flow else WeatherForcing(
            blend(flow.wind, target.wind), blend(flow.speed, target.speed),
            blend(flow.intensity, target.intensity),
            blend(flow.rain, target.rain), blend(flow.snow, target.snow)
        )
        return WeatherTransport(
            next, east + travel(flow.wind, target.wind), down + travel(flow.speed, target.speed), elapsed + dt
        )
    }
}

/** A phase accumulator, not a rounded "wait one interval since the last frame" gate.
 * Modest jitter does not drop a whole refresh. Never replay missed work after a stall.
 */
internal class DisplayCadence(private val interval: Long) {
    private var previous = Long.MIN_VALUE
    private var deadline = 0L

    init { require(interval > 0 && interval <= 1_000_000_000L) }

    fun elapsed(now: Long): Double {
        if (previous == Long.MIN_VALUE || now < previous) {
            previous = now
            deadline = now + interval
            return 0.0
        }
        if (now + 250_000L < deadline || now <= previous) return 0.0
        val dt = now - previous
        previous = now
        deadline = if (now - deadline >= interval) now + interval else deadline + interval
        return dt.coerceAtMost(50_000_000L) / 1_000_000_000.0
    }
}
