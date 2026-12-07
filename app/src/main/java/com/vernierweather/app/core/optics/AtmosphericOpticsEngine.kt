package com.vernierweather.app.core.optics

import androidx.compose.runtime.Immutable
import androidx.compose.ui.graphics.Color
import com.vernierweather.app.domain.model.WeatherGlyphType
import kotlin.math.asin
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * 胶片级低饱和物理大气光学引擎（Vernier v5.2）：
 * - 精简 NOAA 太阳高度角（<0.1°）实时驱动 4 阶段摄影级自然天光（深夜 / 蓝调时刻 / 黄金时刻 / 清冽白昼）
 * - 12 态天气物理云层消光、低气压阴沉雨幕与气溶胶散射调制
 * - 硬性美学护栏：强制抑制品红/电光紫偏移（Anti-Magenta Green Floor）+ HSL 饱和度上限 ≤ 0.40，
 *   彻底杜绝刺眼荧光紫/芭比粉，呈现 Apple Weather / Leica 级沉静空气感
 */
object AtmosphericOpticsEngine {

    // 4 阶段基准摄影级低饱和 5 档天光色板（天顶 -> 地平线），每档为 [R, G, B]
    private val PALETTE_DAY = arrayOf(
        doubleArrayOf(0.29, 0.46, 0.64),
        doubleArrayOf(0.42, 0.58, 0.74),
        doubleArrayOf(0.57, 0.70, 0.82),
        doubleArrayOf(0.71, 0.79, 0.87),
        doubleArrayOf(0.80, 0.85, 0.90)
    )
    private val PALETTE_GOLDEN = arrayOf(
        doubleArrayOf(0.24, 0.34, 0.47),
        doubleArrayOf(0.38, 0.45, 0.55),
        doubleArrayOf(0.58, 0.58, 0.60),
        doubleArrayOf(0.76, 0.65, 0.54),
        doubleArrayOf(0.82, 0.67, 0.51)
    )
    private val PALETTE_BLUE_HOUR = arrayOf(
        doubleArrayOf(0.08, 0.13, 0.22),
        doubleArrayOf(0.13, 0.20, 0.31),
        doubleArrayOf(0.20, 0.28, 0.40),
        doubleArrayOf(0.31, 0.36, 0.45),
        doubleArrayOf(0.44, 0.44, 0.47)
    )
    private val PALETTE_NIGHT = arrayOf(
        doubleArrayOf(0.05, 0.08, 0.13),
        doubleArrayOf(0.07, 0.10, 0.16),
        doubleArrayOf(0.09, 0.13, 0.20),
        doubleArrayOf(0.11, 0.15, 0.23),
        doubleArrayOf(0.13, 0.18, 0.26)
    )

    @Immutable
    data class WeatherMod(
        val desat: Double,
        val dim: Double,
        val cloud: Double,
        val targetR: Double,
        val targetG: Double,
        val targetB: Double,
        val nightR: Double,
        val nightG: Double,
        val nightB: Double,
        val accentArgb: Long
    )

    @Immutable
    data class SkyOpticalFrame(
        val solarElevationDeg: Double,
        val stops: IntArray,
        val extendedFloorArgb: Int,
        val accentColor: Color,
        val topLuminance: Float,
        val midLuminance: Float,
        val bottomLuminance: Float,
        val overallLuminance: Float,
        val isDarkTop: Boolean,
        val isDarkBottom: Boolean,
        val isDarkSky: Boolean,
        val isTwilight: Boolean,
        val phaseTag: String,
        // Content-only exposure/contrast load. The dial itself is not tinted by
        // this layer; the values shape the backdrop behind the reading surface.
        val contentScrimAlphaTop: Float = 0f,
        val contentScrimAlphaMid: Float = 0f,
        val contentScrimAlphaBottom: Float = 0f,
        val contentUsesLightInk: Boolean = false,
        val contentContrastRatio: Float = 0f
    ) {
        fun colorAt(index: Int): Color = Color(stops[index.coerceIn(0, stops.lastIndex)])
        val extendedFloorColor: Color get() = Color(extendedFloorArgb)

        override fun equals(other: Any?): Boolean {
            if (this === other) return true
            if (other !is SkyOpticalFrame) return false
            return solarElevationDeg == other.solarElevationDeg &&
                extendedFloorArgb == other.extendedFloorArgb &&
                accentColor == other.accentColor &&
                contentScrimAlphaTop == other.contentScrimAlphaTop &&
                contentScrimAlphaMid == other.contentScrimAlphaMid &&
                contentScrimAlphaBottom == other.contentScrimAlphaBottom &&
                contentUsesLightInk == other.contentUsesLightInk &&
                contentContrastRatio == other.contentContrastRatio &&
                stops.contentEquals(other.stops)
        }

        override fun hashCode(): Int {
            var r = solarElevationDeg.hashCode()
            r = 31 * r + extendedFloorArgb
            r = 31 * r + accentColor.hashCode()
            r = 31 * r + contentScrimAlphaTop.hashCode()
            r = 31 * r + contentScrimAlphaMid.hashCode()
            r = 31 * r + contentScrimAlphaBottom.hashCode()
            r = 31 * r + contentUsesLightInk.hashCode()
            r = 31 * r + contentContrastRatio.hashCode()
            return 31 * r + stops.contentHashCode()
        }
    }

    private fun modFor(type: WeatherGlyphType): WeatherMod = when (type) {
        WeatherGlyphType.CLEAR_DAY ->
            WeatherMod(0.00, 1.00, 0.00, 0.80, 0.85, 0.90, 0.95, 1.00, 1.06, 0xFF3B82F6)
        WeatherGlyphType.PARTLY_CLOUDY_DAY ->
            WeatherMod(0.18, 0.97, 0.24, 0.76, 0.81, 0.86, 0.96, 1.00, 1.04, 0xFF60A5FA)
        WeatherGlyphType.OVERCAST ->
            WeatherMod(0.74, 0.86, 0.72, 0.65, 0.69, 0.73, 0.95, 0.98, 1.02, 0xFF64748B)
        WeatherGlyphType.FOG_HAZE ->
            WeatherMod(0.64, 0.90, 0.64, 0.75, 0.73, 0.68, 1.04, 1.00, 0.92, 0xFFB48A5A)
        WeatherGlyphType.LIGHT_RAIN ->
            WeatherMod(0.68, 0.68, 0.78, 0.34, 0.42, 0.50, 0.88, 0.98, 1.06, 0xFF7DD3FC)
        WeatherGlyphType.HEAVY_RAIN ->
            WeatherMod(0.74, 0.50, 0.88, 0.24, 0.30, 0.38, 0.86, 0.94, 1.04, 0xFF93C5FD)
        WeatherGlyphType.THUNDERSTORM ->
            WeatherMod(0.66, 0.38, 0.92, 0.17, 0.21, 0.30, 0.88, 0.92, 1.08, 0xFFA5B4FC)
        WeatherGlyphType.SNOW ->
            WeatherMod(0.66, 0.95, 0.60, 0.78, 0.83, 0.87, 0.96, 1.02, 1.08, 0xFF7DD3FC)
        WeatherGlyphType.SLEET ->
            WeatherMod(0.74, 0.64, 0.80, 0.36, 0.42, 0.49, 0.92, 0.98, 1.05, 0xFFBAE6FD)
        WeatherGlyphType.WINDY_DUST ->
            WeatherMod(0.46, 0.82, 0.58, 0.72, 0.65, 0.56, 1.06, 0.98, 0.86, 0xFFD97706)
        WeatherGlyphType.CLEAR_NIGHT ->
            WeatherMod(0.06, 1.00, 0.00, 0.10, 0.14, 0.21, 0.95, 1.00, 1.06, 0xFF93C5FD)
        WeatherGlyphType.CLOUDY_NIGHT ->
            WeatherMod(0.46, 0.92, 0.38, 0.15, 0.18, 0.24, 0.96, 0.99, 1.03, 0xFF94A3B8)
    }

    fun solarElevationDeg(lat: Double, lon: Double, epochSeconds: Long): Double {
        val n = epochSeconds / 86400.0 - 10957.5
        val meanLon = (280.460 + 0.9856474 * n) % 360.0
        val gRad = Math.toRadians((357.528 + 0.9856003 * n) % 360.0)
        val eclipticLon = Math.toRadians(meanLon + 1.915 * sin(gRad) + 0.020 * sin(2.0 * gRad))
        val obliquity = Math.toRadians(23.439 - 0.0000004 * n)
        val sinDec = sin(obliquity) * sin(eclipticLon)
        val dec = asin(sinDec.coerceIn(-1.0, 1.0))
        val ra = atan2(cos(obliquity) * sin(eclipticLon), cos(eclipticLon))
        val gmstDeg = (280.46061837 + 360.98564736629 * n) % 360.0
        val hourAngle = Math.toRadians(gmstDeg + lon) - ra
        val phi = Math.toRadians(lat)
        val sinElev = (sin(phi) * sin(dec) + cos(phi) * cos(dec) * cos(hourAngle)).coerceIn(-1.0, 1.0)
        return Math.toDegrees(asin(sinElev))
    }

    private fun smoothstep(a: Double, b: Double, x: Double): Double {
        val t = ((x - a) / (b - a)).coerceIn(0.0, 1.0)
        return t * t * (3.0 - 2.0 * t)
    }

    private fun lerp(a: Double, b: Double, t: Double): Double = a + (b - a) * t

    private fun srgbToLinearWcag(c: Double): Double =
        if (c <= 0.04045) c / 12.92 else ((c + 0.055) / 1.055).pow(2.4)

    fun evaluateSky(
        lat: Double,
        lon: Double,
        epochSeconds: Long,
        glyphType: WeatherGlyphType,
        overrideSolarElevDeg: Double? = null
    ): SkyOpticalFrame {
        val safeEpoch = if (epochSeconds > 0L) epochSeconds else System.currentTimeMillis() / 1000L
        val ts = overrideSolarElevDeg ?: solarElevationDeg(lat, lon, safeEpoch)
        val m = modFor(glyphType)

        var wBlue = smoothstep(-11.0, -4.5, ts) * (1.0 - smoothstep(-3.0, 3.5, ts))
        var wGold = smoothstep(-3.5, 2.5, ts) * (1.0 - smoothstep(4.5, 14.5, ts))
        var wDay = smoothstep(5.0, 15.0, ts)
        var wNight = 1.0 - smoothstep(-10.5, -3.5, ts)
        val wSum = (wNight + wBlue + wGold + wDay).coerceAtLeast(1e-5)
        wNight /= wSum
        wBlue /= wSum
        wGold /= wSum
        wDay /= wSum

        val stops = IntArray(5)
        var topLum = 0.0
        var midLum = 0.0
        var bottomLum = 0.0

        for (i in 0 until 5) {
            val gradK = 0.72 + 0.38 * (i / 4.0)
            val dayBlend = m.cloud * (1.0 - wNight * 0.72)
            val dimEff = lerp(1.0, m.dim, 1.0 - wNight * 0.80)

            val bR = PALETTE_NIGHT[i][0] * wNight + PALETTE_BLUE_HOUR[i][0] * wBlue +
                PALETTE_GOLDEN[i][0] * wGold + PALETTE_DAY[i][0] * wDay
            val bG = PALETTE_NIGHT[i][1] * wNight + PALETTE_BLUE_HOUR[i][1] * wBlue +
                PALETTE_GOLDEN[i][1] * wGold + PALETTE_DAY[i][1] * wDay
            val bB = PALETTE_NIGHT[i][2] * wNight + PALETTE_BLUE_HOUR[i][2] * wBlue +
                PALETTE_GOLDEN[i][2] * wGold + PALETTE_DAY[i][2] * wDay

            var r = lerp(bR, m.targetR * gradK, dayBlend) * dimEff
            var g = lerp(bG, m.targetG * gradK, dayBlend) * dimEff
            var b = lerp(bB, m.targetB * gradK, dayBlend) * dimEff

            val luma = 0.2126 * r + 0.7152 * g + 0.0722 * b
            r = lerp(r, luma, m.desat * 0.55)
            g = lerp(g, luma, m.desat * 0.55)
            b = lerp(b, luma, m.desat * 0.55)

            if (wNight > 0.01) {
                r *= lerp(1.0, m.nightR, wNight)
                g *= lerp(1.0, m.nightG, wNight)
                b *= lerp(1.0, m.nightB, wNight)
            }

            r = r.coerceIn(0.0, 1.0)
            g = g.coerceIn(0.0, 1.0)
            b = b.coerceIn(0.0, 1.0)

            // 硬性防品红/电光紫护栏：禁止绿通道塌陷形成刺眼紫色
            if (b > g && r > g) {
                g = max(g, min(r, b) * 0.94)
            }
            // 硬性低饱和护栏：压缩过高色度，保持胶片级克制空气感
            val cMax = max(r, max(g, b))
            val cMin = min(r, min(g, b))
            val delta = cMax - cMin
            val lMid = (cMax + cMin) * 0.5
            val sat = if (delta < 1e-5) 0.0 else delta / (1.0 - kotlin.math.abs(2.0 * lMid - 1.0)).coerceAtLeast(1e-4)
            if (sat > 0.40) {
                val keep = 0.40 / sat
                r = lerp(lMid, r, keep).coerceIn(0.0, 1.0)
                g = lerp(lMid, g, keep).coerceIn(0.0, 1.0)
                b = lerp(lMid, b, keep).coerceIn(0.0, 1.0)
            }

            // Sunny-day exposure ceiling: never let a PALETTE_DAY stop become
            // near-white before the shader's soft tone map. Night/twilight stops
            // are far below this ceiling and are unchanged.
            val channelMax = max(r, max(g, b))
            if (channelMax > 0.82) {
                val scale = 0.82 / channelMax
                r *= scale
                g *= scale
                b *= scale
            }
            val wcagLum = 0.2126 * srgbToLinearWcag(r) +
                0.7152 * srgbToLinearWcag(g) +
                0.0722 * srgbToLinearWcag(b)
            if (i <= 1) topLum += wcagLum * 0.5
            if (i == 2) midLum = wcagLum
            if (i >= 3) bottomLum += wcagLum * 0.5

            val rInt = (r * 255.0).roundToInt().coerceIn(0, 255)
            val gInt = (g * 255.0).roundToInt().coerceIn(0, 255)
            val bInt = (b * 255.0).roundToInt().coerceIn(0, 255)
            stops[i] = (0xFF shl 24) or (rInt shl 16) or (gInt shl 8) or bInt
        }

        val overallLum = (0.28 * topLum + 0.44 * midLum + 0.28 * bottomLum).toFloat()
        val isDarkBottom = bottomLum < 0.24
        val isDarkSky = overallLum < 0.26f
        val daylight = smoothstep(0.42, 0.82, bottomLum)
        // The 4.5:1 body-text target is solved, not guessed. contentContrastDecision
        // compares dark ink 0x141B26 (relative luminance 0.0097) with the
        // *darkest* blended band, so the top band must stay bright enough for
        // dark ink: blended >= 4.5 * (0.0097 + 0.05) - 0.05 = 0.21865. At day
        // skies the raw top band is already close to that floor, so the top
        // veil is kept tiny (its job is smoothing, not darkening) while the
        // mid/bottom veils carry the exposure load below it. The 0.82 ceiling
        // above keeps the brightest stop out of near-white while leaving the
        // night/twilight palettes (all below the ceiling) unchanged.
        val contentScrimAlphaTop = (if (daylight <= 0.001 || isDarkBottom) 0.0 else 0.015 + daylight * 0.02)
        val contentScrimAlphaMid = (if (daylight <= 0.001 || isDarkBottom) 0.0 else 0.20 + daylight * 0.12)
        val contentScrimAlphaBottom = (if (daylight <= 0.001 || isDarkBottom) 0.0 else 0.28 + daylight * 0.16)
        val contrastDecision = contentContrastDecision(
            topLum = topLum,
            midLum = midLum,
            bottomLum = bottomLum,
            alphaTop = contentScrimAlphaTop,
            alphaMid = contentScrimAlphaMid,
            alphaBottom = contentScrimAlphaBottom
        )
        val floorArgb = deriveExtendedFloorArgb(stops[4], isDarkBottom)

        val phase = when {
            ts in -7.8..-1.0 -> "蓝调时刻"
            ts in -1.0..8.5 -> "黄金时刻"
            ts < -7.8 -> "星夜"
            else -> "白昼"
        }

        return SkyOpticalFrame(
            solarElevationDeg = ts,
            stops = stops,
            extendedFloorArgb = floorArgb,
            accentColor = Color(m.accentArgb),
            topLuminance = topLum.toFloat(),
            midLuminance = midLum.toFloat(),
            bottomLuminance = bottomLum.toFloat(),
            overallLuminance = overallLum,
            isDarkTop = topLum < 0.20,
            isDarkBottom = isDarkBottom,
            isDarkSky = isDarkSky,
            isTwilight = ts in -7.8..8.5,
            phaseTag = phase,
            contentScrimAlphaTop = contentScrimAlphaTop.toFloat(),
            contentScrimAlphaMid = contentScrimAlphaMid.toFloat(),
            contentScrimAlphaBottom = contentScrimAlphaBottom.toFloat(),
            contentUsesLightInk = contrastDecision.first,
            contentContrastRatio = contrastDecision.second.toFloat()
        )
    }

    /** WCAG-style relative luminance for one packed AARRGGBB stop. */
    fun relativeLuminanceArgb(argb: Int): Double {
        val r = ((argb ushr 16) and 0xFF) / 255.0
        val g = ((argb ushr 8) and 0xFF) / 255.0
        val b = (argb and 0xFF) / 255.0
        return 0.2126 * srgbToLinearWcag(r) +
            0.7152 * srgbToLinearWcag(g) +
            0.0722 * srgbToLinearWcag(b)
    }

    private fun contentContrastDecision(
        topLum: Double,
        midLum: Double,
        bottomLum: Double,
        alphaTop: Double,
        alphaMid: Double,
        alphaBottom: Double
    ): Pair<Boolean, Double> {
        // 0x0B1320 content scrim: its relative luminance is ~0.006. Blending is
        // done only here, as a decision model; NowScreen draws the same dark
        // overlay over the physical sky.
        val scrimLum = 0.006
        val blendedTop = (1.0 - alphaTop) * topLum + alphaTop * scrimLum
        val blendedMid = (1.0 - alphaMid) * midLum + alphaMid * scrimLum
        val blendedBottom = (1.0 - alphaBottom) * bottomLum + alphaBottom * scrimLum
        val darkInkLum = 0.0097 // 0x141B26
        val lightInkLum = 0.9320 // 0xF6F8FC
        val darkRatio = (minOf(blendedTop, blendedMid, blendedBottom) + 0.05) /
            (darkInkLum + 0.05)
        val lightRatio = (lightInkLum + 0.05) /
            (maxOf(blendedTop, blendedMid, blendedBottom) + 0.05)
        return if (lightRatio >= darkRatio) {
            true to lightRatio
        } else {
            false to darkRatio
        }
    }

    private fun deriveExtendedFloorArgb(horizonArgb: Int, isDarkBottom: Boolean): Int {
        val scale = if (isDarkBottom) 0.80f else 0.92f
        val r = (((horizonArgb ushr 16) and 0xFF) * scale).roundToInt().coerceIn(0, 255)
        val g = (((horizonArgb ushr 8) and 0xFF) * scale).roundToInt().coerceIn(0, 255)
        val b = ((horizonArgb and 0xFF) * scale).roundToInt().coerceIn(0, 255)
        return (0xFF shl 24) or (r shl 16) or (g shl 8) or b
    }

    /** 120Hz DrawScope 零分配线性插值 */
    fun lerpArgbToColor(argbA: Int, argbB: Int, t: Float): Color {
        val f = t.coerceIn(0f, 1f)
        val inv = 1f - f
        val r = (((argbA ushr 16) and 0xFF) * inv + ((argbB ushr 16) and 0xFF) * f).roundToInt()
        val g = (((argbA ushr 8) and 0xFF) * inv + ((argbB ushr 8) and 0xFF) * f).roundToInt()
        val b = ((argbA and 0xFF) * inv + (argbB and 0xFF) * f).roundToInt()
        return Color((0xFF shl 24) or (r shl 16) or (g shl 8) or b)
    }
}
