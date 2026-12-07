package com.vernierweather.app.core.optics

import androidx.compose.runtime.Immutable
import com.vernierweather.app.domain.model.CityRecord
import com.vernierweather.app.domain.model.HourlyWeatherSlot
import com.vernierweather.app.domain.model.WeatherGlyphType
import kotlin.math.PI
import kotlin.math.exp
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

enum class WeatherPrecipitationKind {
    NONE,
    DRIZZLE,
    RAIN,
    HEAVY_RAIN,
    SNOW,
    SLEET
}

/**
 * Type-safe physical atmospheric render contract mirroring iOS `WeatherRenderState`.
 * Decouples meteorological data from platform rendering (AGSL RuntimeShader on API 33+
 * and Compose Canvas particles across API 26+).
 */
@Immutable
data class WeatherRenderState(
    val glyphType: WeatherGlyphType,
    val solarElevationDeg: Double,
    val solarAnchorX: Float,
    val solarAnchorY: Float,
    val dayWeight: Float,
    val twilightWeight: Float,
    val nightWeight: Float,
    val lunarPhase: Float,
    val moonVisibility: Float,
    val cloudCover: Float,
    val stratusRatio: Float,
    val windVectorX: Float,
    val windSpeedKmh: Float,
    val precipitationKind: WeatherPrecipitationKind,
    val precipitationIntensity: Float,
    val hazeExtinction: Float,
    val dustIntensity: Float,
    val thunderstormIntensity: Float,
    val deterministicSeed: Float
) {
    companion object {
        private const val J2000_NEW_MOON_EPOCH_SEC = 947_182_440.0
        private const val SYNODIC_MONTH_SEC = 29.53058867 * 86_400.0

        fun approximateLunarPhase(epochSeconds: Long): Float {
            val cycles = (epochSeconds.toDouble() - J2000_NEW_MOON_EPOCH_SEC) / SYNODIC_MONTH_SEC
            val frac = cycles - floor(cycles)
            return (if (frac < 0.0) frac + 1.0 else frac).toFloat()
        }

        fun resolve(
            city: CityRecord,
            slot: HourlyWeatherSlot,
            glyphType: WeatherGlyphType,
            skyFrame: AtmosphericOpticsEngine.SkyOpticalFrame,
            allowThunderFlash: Boolean = true
        ): WeatherRenderState {
            // R04 NONFINITE guard: every numeric meteorological input enters the
            // renderer only after a finite/range check. A corrupt cache or bad
            // provider payload degrades to a deterministic no-sun default instead
            // of poisoning AGSL/Metal uniforms with NaN/Inf.
            val sun = finiteOr(skyFrame.solarElevationDeg, 0.0).coerceIn(-90.0, 90.0)
            val dayWeight = smoothstep(-4.0, 12.0, sun).toFloat()
            val nightWeight = (1.0 - smoothstep(-10.0, -2.0, sun)).toFloat()
            val twilightWeight = (smoothstep(-9.0, -1.0, sun) * (1.0 - smoothstep(2.0, 14.0, sun))).toFloat()

            val modelCloud = when (glyphType) {
                WeatherGlyphType.CLEAR_DAY, WeatherGlyphType.CLEAR_NIGHT -> 0.0f
                WeatherGlyphType.PARTLY_CLOUDY_DAY -> 0.24f
                WeatherGlyphType.CLOUDY_NIGHT -> 0.38f
                WeatherGlyphType.WINDY_DUST -> 0.58f
                WeatherGlyphType.SNOW -> 0.60f
                WeatherGlyphType.FOG_HAZE -> 0.64f
                WeatherGlyphType.OVERCAST -> 0.72f
                WeatherGlyphType.LIGHT_RAIN -> 0.78f
                WeatherGlyphType.SLEET -> 0.80f
                WeatherGlyphType.HEAVY_RAIN -> 0.88f
                WeatherGlyphType.THUNDERSTORM -> 0.92f
            }
            val sanitizedCloudPct = slot.cloudCoverPercent?.let { pct ->
                finiteOr(pct.toDouble(), 0.0).coerceIn(0.0, 100.0)
            }
            val effectiveCloud = sanitizedCloudPct?.let { pct ->
                max((pct / 100.0).coerceIn(0.0, 1.0).toFloat(), modelCloud * 0.55f)
            } ?: modelCloud

            val stratusRatio = when (glyphType) {
                WeatherGlyphType.OVERCAST, WeatherGlyphType.FOG_HAZE -> 0.92f
                WeatherGlyphType.LIGHT_RAIN, WeatherGlyphType.HEAVY_RAIN,
                WeatherGlyphType.SLEET, WeatherGlyphType.THUNDERSTORM -> 0.85f
                WeatherGlyphType.SNOW -> 0.78f
                WeatherGlyphType.PARTLY_CLOUDY_DAY, WeatherGlyphType.CLOUDY_NIGHT -> 0.32f
                WeatherGlyphType.WINDY_DUST -> 0.55f
                WeatherGlyphType.CLEAR_DAY, WeatherGlyphType.CLEAR_NIGHT -> 0.15f
            }

            val windSpeed = max(0.0, finiteOr(slot.windSpeedKmh, 0.0)).toFloat()
            val windMag = (windSpeed / 45f).coerceIn(0f, 1f)
            val sanitizedWindDirDeg = finiteOr(slot.windDirDeg.toDouble(), 0.0) % 360.0
            val windVectorX = (-sin(sanitizedWindDirDeg * PI / 180.0) * windMag.toDouble()).toFloat()

            val precipKind = when (glyphType) {
                WeatherGlyphType.LIGHT_RAIN ->
                    if (slot.weatherCode in 51..57) WeatherPrecipitationKind.DRIZZLE else WeatherPrecipitationKind.RAIN
                WeatherGlyphType.HEAVY_RAIN, WeatherGlyphType.THUNDERSTORM -> WeatherPrecipitationKind.HEAVY_RAIN
                WeatherGlyphType.SNOW -> WeatherPrecipitationKind.SNOW
                WeatherGlyphType.SLEET -> WeatherPrecipitationKind.SLEET
                else -> WeatherPrecipitationKind.NONE
            }
            val rawRain = finiteOr(slot.precipMm, 0.0).toFloat().coerceAtLeast(0f)
            val rawSnow = finiteOr(slot.snowfallMm ?: 0.0, 0.0).toFloat().coerceAtLeast(0f)
            val precipIntensity = when (precipKind) {
                WeatherPrecipitationKind.NONE -> 0f
                WeatherPrecipitationKind.DRIZZLE -> (rawRain / 2.5f).coerceIn(0.28f, 1f)
                WeatherPrecipitationKind.RAIN -> (rawRain / 6.0f).coerceIn(0.45f, 1f)
                WeatherPrecipitationKind.HEAVY_RAIN -> (rawRain / 12.0f).coerceIn(0.75f, 1f)
                WeatherPrecipitationKind.SNOW -> (max(rawSnow, rawRain) / 4.0f).coerceIn(0.42f, 1f)
                WeatherPrecipitationKind.SLEET -> (rawRain / 8.0f).coerceIn(0.60f, 1f)
            }

            val baseHaze = when (glyphType) {
                WeatherGlyphType.FOG_HAZE -> 0.75f
                WeatherGlyphType.WINDY_DUST -> 0.48f
                else -> 0f
            }
            val sanitizedVisibility = finiteOr(slot.visibilityMeters, 0.0).coerceAtLeast(0.0)
            val visExtinction = if (sanitizedVisibility > 0.0) {
                val km = sanitizedVisibility / 1000.0
                (1.0 - exp(-2.2 / max(0.4, km))).toFloat().coerceIn(0f, 0.95f)
            } else 0f
            val hazeExtinction = max(baseHaze, visExtinction).coerceIn(0f, 1f)
            val dustIntensity = if (glyphType == WeatherGlyphType.WINDY_DUST) max(0.45f, windMag) else 0f

            val safeEpoch = if (slot.epochSeconds > 0L) slot.epochSeconds else System.currentTimeMillis() / 1000L
            val lunarPhase = approximateLunarPhase(safeEpoch)
            val moonVisibility = (nightWeight * (1f - effectiveCloud * 0.72f) * (1f - hazeExtinction * 0.45f))
                .coerceIn(0f, 1f)

            val sunNormY = (0.74 - max(0.0, sun) / 72.0 * 0.58).coerceIn(0.12, 0.76).toFloat()
            val sunNormX = if (skyFrame.isTwilight) 0.76f else 0.72f

            val safeLat = finiteOr(city.latitude, 0.0).coerceIn(-90.0, 90.0)
            val safeLon = finiteOr(city.longitude, 0.0).coerceIn(-180.0, 180.0)
            val seedRaw = sin(safeLat * 12.9898 + safeLon * 78.233) * 43758.5453
            val seedNorm = ((seedRaw % 1.0) + 1.0) % 1.0
            val deterministicSeed = if (seedNorm.isFinite()) seedNorm.toFloat() else 0f

            val thunder = if (glyphType == WeatherGlyphType.THUNDERSTORM && allowThunderFlash) 1f else 0f

            return WeatherRenderState(
                glyphType = glyphType,
                solarElevationDeg = sun,
                solarAnchorX = sunNormX,
                solarAnchorY = sunNormY,
                dayWeight = dayWeight,
                twilightWeight = twilightWeight,
                nightWeight = nightWeight,
                lunarPhase = lunarPhase,
                moonVisibility = moonVisibility,
                cloudCover = effectiveCloud,
                stratusRatio = stratusRatio,
                windVectorX = windVectorX,
                windSpeedKmh = windSpeed,
                precipitationKind = precipKind,
                precipitationIntensity = precipIntensity,
                hazeExtinction = hazeExtinction,
                dustIntensity = dustIntensity,
                thunderstormIntensity = thunder,
                deterministicSeed = deterministicSeed
            )
        }

        private fun smoothstep(edge0: Double, edge1: Double, x: Double): Double {
            val t = ((x - edge0) / (edge1 - edge0)).coerceIn(0.0, 1.0)
            return t * t * (3.0 - 2.0 * t)
        }

        /** Finite numeric guard shared by all render-state inputs. */
        private fun finiteOr(value: Double, fallback: Double): Double =
            if (value.isFinite()) value else fallback

        /** Finite numeric guard shared by all render-state inputs. */
        private fun finiteOr(value: Float, fallback: Float): Float =
            if (value.isFinite()) value else fallback
    }
}
