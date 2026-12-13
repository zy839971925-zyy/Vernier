package com.vernierweather.app.core.matrix

import androidx.compose.runtime.Immutable
import com.vernierweather.app.domain.model.WeatherGlyphType
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.floor
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

@Immutable
data class WeatherVisualParams(
    val type: WeatherGlyphType = WeatherGlyphType.PARTLY_CLOUDY_DAY,
    val windSpeedKmh: Float = 9f,
    val windDirDeg: Float = 135f,
    val precipMmHr: Float = 0f,
    val precipProb: Float = 0.12f,
    val isHeavySnow: Boolean = false,
    val isDust: Boolean = false
)

/**
 * 视觉美学与物理精修版 12 态实时像素点阵引擎（v2.0）：
 * - 严格中心对称圆形网格（iy, ix in -17..17, step = 0.0568, r <= 0.96 -> ~901 点），消除上下平切与偏心
 * - 晴间多云与多云夜采用 1.36 pitch 真实负空间隔离带（dc - 0.34f）
 * - 雾/霾改为 4 条丝绸连续相位缓推雾带，消除电视雪花噪点
 * - 雷阵雨采用双时间常数（瞬时电弧 + 云腔慢释余晖 + 低压蓄能呼吸）
 * - 大雨底部水花按 0.81 pitch 抗走样核 + 微抛物线上跳；晴夜双高空轨道抗走样流星
 * - 大雪配备 5-9 点十字+斜叉星簇与双层表层高光微积雪
 */
class DotMatrixWeatherEngine(val stepNorm: Float = 0.0568f) {

    val count: Int
    val ux: FloatArray
    val vy: FloatArray
    val rad: FloatArray
    val ang: FloatArray

    val priorL: FloatArray
    val priorE: FloatArray
    val currentL: FloatArray
    val currentE: FloatArray

    private var smoothW: Float = -1f
    private var smoothP: Float = -1f
    private var smoothX = 0f
    private var distanceW = 0.0
    private var distanceX = 0.0
    private var distanceP = 0.0

    private fun unit(value: Float) = if (value.isFinite()) value.coerceIn(0f, 1f) else 0f

    private fun horizontal(degrees: Float, speed: Float): Float {
        if (!degrees.isFinite()) return 0f
        val component = -sin((degrees % 360f) * PI / 180.0).toFloat() * speed
        return if (abs(component) < 0.00001f) 0f else component
    }

    private var activeType: WeatherGlyphType? = null
    var morphProgress: Float = 1f
        private set
    private var sweepDir: Int = 1

    init {
        val xs = ArrayList<Float>(920)
        val ys = ArrayList<Float>(920)
        for (iy in -17..17) {
            val y = iy * stepNorm
            for (ix in -17..17) {
                val x = ix * stepNorm
                if (x * x + y * y <= 0.9216f) { // r <= 0.96f
                    xs.add(x)
                    ys.add(y)
                }
            }
        }
        count = xs.size
        ux = FloatArray(count) { xs[it] }
        vy = FloatArray(count) { ys[it] }
        rad = FloatArray(count) { hypot(xs[it], ys[it]) }
        ang = FloatArray(count) { atan2(ys[it], xs[it]) }
        priorL = FloatArray(count)
        priorE = FloatArray(count)
        currentL = FloatArray(count)
        currentE = FloatArray(count)
    }

    fun setWeatherType(type: WeatherGlyphType, flowDir: Int, animate: Boolean) {
        if (activeType == type) return
        if (activeType != null && animate) {
            System.arraycopy(currentL, 0, priorL, 0, count)
            System.arraycopy(currentE, 0, priorE, 0, count)
            morphProgress = 0f
        } else {
            morphProgress = 1f
        }
        activeType = type
        sweepDir = if (flowDir >= 0) 1 else -1
    }

    fun advanceMorph(dtSec: Float, fastMode: Boolean) {
        if (!dtSec.isFinite() || dtSec <= 0f) return
        if (morphProgress < 1f) {
            val dur = if (fastMode) 0.16f else 0.36f
            morphProgress = (morphProgress + dtSec / dur).coerceAtMost(1f)
        }
    }

    fun advance(dtSec: Float, params: WeatherVisualParams, fastMode: Boolean) {
        if (!dtSec.isFinite() || dtSec <= 0f) return
        advanceMorph(dtSec, fastMode)
        val targetW = unit(params.windSpeedKmh / 45f)
        val targetP = max(unit(params.precipMmHr / 12f), unit(params.precipProb) * 0.7f)
        val targetX = horizontal(params.windDirDeg, targetW)
        if (smoothW < 0f) {
            smoothW = targetW
            smoothP = targetP
            smoothX = targetX
        }
        val tau = if (fastMode) 0.06 else 0.22
        val k = 1.0 - exp(-dtSec / tau)
        // Integrate the smoothed speeds before changing them. No speed * age term:
        // a wind reversal late in a session must not scatter an entire LED field.
        distanceW += targetW * dtSec + (smoothW - targetW) * tau * k
        distanceX += targetX * dtSec + (smoothX - targetX) * tau * k
        distanceP += targetP * dtSec + (smoothP - targetP) * tau * k
        smoothW += (targetW - smoothW) * k.toFloat()
        smoothP += (targetP - smoothP) * k.toFloat()
        smoothX += (targetX - smoothX) * k.toFloat()
    }

    fun evaluateFrame(params: WeatherVisualParams, timeSec: Float, motionEnabled: Boolean) {
        val t = if (motionEnabled && timeSec.isFinite()) timeSec else heroStaticTime(params.type)
        // A static frame presents the target. Never resurrect the old glyph on resume.
        if (!motionEnabled) morphProgress = 1f
        val effectiveMorph = morphProgress
        val integrated = motionEnabled && smoothW >= 0f
        val w = if (integrated) smoothW else unit(params.windSpeedKmh / 45f)
        val windX = if (integrated) smoothX else horizontal(params.windDirDeg, w)
        val pathW = if (integrated) distanceW.toFloat() else t * w
        val pathX = if (integrated) distanceX.toFloat() else t * windX
        val pathP = if (integrated) distanceP.toFloat() else t * max(unit(params.precipMmHr / 12f), unit(params.precipProb) * 0.7f)

        val tauStorm = t % 3.6f
        val boltPulse = if (params.type == WeatherGlyphType.THUNDERSTORM) {
            if (!motionEnabled) 0.50f
            else max(
                ss(0f, 0.025f, tauStorm) * exp(-11.5f * tauStorm),
                0.68f * ss(0.14f, 0.165f, tauStorm) * exp(-15.0f * max(0f, tauStorm - 0.14f))
            )
        } else 0f
        val stormAfterglow = if (params.type == WeatherGlyphType.THUNDERSTORM) {
            if (!motionEnabled) 0.24f
            else ss(0.01f, 0.06f, tauStorm) * exp(-3.0f * max(0f, tauStorm - 0.02f))
        } else 0f
        val chargeBreath = if (params.type == WeatherGlyphType.THUNDERSTORM && motionEnabled) {
            0.09f * (0.5f + 0.5f * sin(1.75f * t)).pow(2f)
        } else 0f

        for (i in 0 until count) {
            val u = ux[i]
            val v = vy[i]
            val r = rad[i]
            val a = ang[i]

            var lVal = 0f
            var eVal = 0f

            when (params.type) {
                WeatherGlyphType.CLEAR_DAY -> {
                    val res = evalSun(u, v, r, a, t, pathW)
                    lVal = res
                    eVal = ss(0.75f, 1.0f, res)
                }

                WeatherGlyphType.PARTLY_CLOUDY_DAY -> {
                    val su = (u + 0.34f) / 0.66f
                    val sv = (v + 0.34f) / 0.66f
                    val sr = hypot(su, sv)
                    val sa = atan2(sv, su)
                    val sunL = if (sr < 0.96f) evalSun(su, sv, sr, sa, t, pathW) else 0f
                    val drift = 0.055f * sin(0.42f * t) * windX
                    val dc = sdCloud((u - 0.12f - drift) / 0.88f, (v - 0.18f) / 0.88f)
                    val mCloud = soft(dc, -0.045f, 0.055f)
                    val mHalo = soft(dc - 0.22f, -0.04f, 0.06f)
                    val cloudL = mCloud * (0.68f + 0.14f * cos(3.6f * u + 1.8f * v - 1.0f * t))
                    val sunVisible = sunL * (1f - mHalo)
                    lVal = max(cloudL, sunVisible)
                    eVal = 0.72f * sunVisible
                }

                WeatherGlyphType.OVERCAST -> {
                    val breath = 0.94f + 0.06f * sin(0.55f * t)
                    val duBack = 0.05f * sin(0.28f * t) * windX
                    val dBack = sdCloud((u + 0.20f - duBack) / 0.88f, (v + 0.22f) / 0.84f)
                    val backL = soft(dBack, -0.045f, 0.055f) * (0.52f + 0.10f * cos(3.8f * u - 0.7f * t))
                    val duFront = -0.06f * sin(0.32f * t) * windX
                    val dFront = sdCloud((u - 0.14f - duFront) / 1.06f, (v - 0.18f) / 0.86f)
                    val mFront = soft(dFront, -0.045f, 0.055f)
                    val mHalo = soft(dFront - 0.18f, -0.035f, 0.055f)
                    val frontL = mFront * (0.78f + 0.14f * cos(4.0f * u + 1.6f * v + 0.7f * t))
                    lVal = max(frontL, backL * (1f - mHalo)) * breath
                }

                WeatherGlyphType.FOG_HAZE -> {
                    val barV = FOG_BAR_V; val barU0 = FOG_BAR_U0; val barU1 = FOG_BAR_U1
                    var bandMax = 0f
                    for (k in 0..3) {
                        val sk = if (k % 2 == 0) 1f else -1f
                        val shift = 0.06f * sin((0.45f * t + 0.22f * pathW) + 1.5f * k) * sk
                        val u0 = barU0[k] + shift
                        val u1 = barU1[k] + shift
                        val waveV = barV[k] + 0.020f * sin(2.6f * u + sk * 0.40f * t + k)
                        val du = max(u0 - u, max(u - u1, 0f))
                        val dv = abs(v - waveV)
                        val dBar = hypot(du, dv) - 0.036f
                        val mask = soft(dBar, -0.015f, 0.032f)
                        val psi = 0.68f + 0.28f * (0.5f + 0.5f * cos(2.6f * u - sk * (0.55f * t + 0.25f * pathW) + 1.6f * k))
                        val b = mask * psi
                        if (b > bandMax) bandMax = b
                    }
                    lVal = bandMax.coerceIn(0f, 0.96f)
                }

                WeatherGlyphType.LIGHT_RAIN, WeatherGlyphType.HEAVY_RAIN -> {
                    val heavy = params.type == WeatherGlyphType.HEAVY_RAIN
                    val dc = if (heavy) {
                        sdCloud((u - 0.04f * sin(0.5f * t)) / 1.06f, (v + 0.30f) / 0.88f)
                    } else {
                        sdCloud((u - 0.04f * sin(0.5f * t)) / 0.88f, (v + 0.28f) / 0.88f)
                    }
                    val cl = soft(dc, -0.045f, 0.055f) * ((if (heavy) 0.64f else 0.72f) + 0.12f * cos(4.2f * u - 1.3f * t))
                    val rainPack = evalRainField(u, v, t, pathP, windX, heavy)
                    lVal = max(cl, rainPack)
                    if (heavy && v > 0.74f && rainPack > 0.45f) {
                        eVal = 0.48f * rainPack
                    }
                }

                WeatherGlyphType.THUNDERSTORM -> {
                    val dc = sdCloud((u - 0.03f * sin(0.5f * t)) / 1.06f, (v + 0.30f) / 0.88f)
                    val mCloud = soft(dc, -0.045f, 0.055f)
                    val cl = mCloud * (0.62f + 0.12f * cos(4.2f * u - 1.5f * t))
                    val dBolt = min(
                        sdSeg(u, v, 0.05f, -0.06f, -0.14f, 0.24f),
                        min(
                            sdSeg(u, v, -0.14f, 0.24f, 0.09f, 0.24f),
                            sdSeg(u, v, 0.09f, 0.24f, -0.10f, 0.68f)
                        )
                    )
                    val boltHalo = 1f - ss(0.11f, 0.17f, dBolt)
                    val rainRes = evalRainField(u, v, t, pathP, windX, heavy = false) * (1f - boltHalo)
                    val boltBase = if (!motionEnabled) 0.50f else max(boltPulse, 0.74f)
                    val boltL = boltBase * (1f - ss(0.024f, 0.056f, dBolt))
                    val distCore = (u - 0.02f) * (u - 0.02f) + (v + 0.04f) * (v + 0.04f)
                    val glowL = (0.45f * stormAfterglow + chargeBreath) * exp(-3.2f * distCore) * mCloud
                    lVal = max(max((cl + glowL).coerceIn(0f, 1f), rainRes), boltL)
                    eVal = (boltL * (0.45f + 0.55f * boltPulse) + 0.60f * stormAfterglow * exp(-3.2f * distCore) * mCloud).coerceIn(0f, 1f)
                }

                WeatherGlyphType.SNOW -> {
                    val heavy = params.isHeavySnow
                    val snowRes = evalSnowField(u, v, t, pathX, heavy, minY = -0.78f)
                    val driftV = 0.80f - 0.065f * cos(2.9f * u + 0.15f * sin(0.35f * t)) - if (heavy) 0.055f else 0f
                    val crust = exp(-((v - driftV) * (v - driftV)) / 0.0022f) * 0.22f
                    val body = ss(driftV - 0.04f, driftV + 0.09f, v) * (0.58f + 0.14f * cos(5.5f * u))
                    val bank = (body + crust).coerceIn(0f, 0.82f)
                    lVal = max(snowRes, bank)
                    eVal = 0.35f * snowRes
                }

                WeatherGlyphType.SLEET -> {
                    val cl = soft(sdCloud((u - 0.04f * sin(0.5f * t)) / 0.94f, (v + 0.30f) / 0.88f), -0.045f, 0.055f) * 0.68f
                    val angle = atan(windX * 0.52f)
                    val dxR = sin(angle)
                    val dyR = cos(angle)
                    val tanA = dxR / dyR
                    var rainRes = 0f
                    for (idx in 0..2) {
                        val u0 = -0.46f + 0.42f * idx
                        val z = frac(t * 0.56f + frac(0.37f * idx + 0.12f))
                        val hx = u0 + z * 0.74f * tanA
                        val hy = 0.08f + z * 0.74f
                        val rx = hx - u
                        val ry = hy - v
                        val sr = rx * dxR + ry * dyR
                        val qr = abs(rx * dyR - ry * dxR)
                        if (sr > -0.02f && sr < 0.26f && qr < 0.052f) {
                            val d = (1f - ss(0.015f, 0.042f, qr)) * ss(-0.015f, 0.015f, sr) *
                                (1f - ss(0.05f, 0.23f, sr)) * ss(0.02f, 0.10f, z) * (1f - ss(0.84f, 0.99f, z))
                            if (d > rainRes) rainRes = d
                        }
                    }
                    var snowRes = 0f
                    if (v >= 0.02f) {
                        for (idx in 0..2) {
                            val u0 = -0.25f + 0.40f * idx
                            val z = frac(t * 0.18f + frac(0.618f * idx + 0.25f))
                            val yj = 0.10f + 0.72f * z
                            val xj = u0 + 0.045f * sin(1.3f * t + 2.1f * idx)
                            val dxs = abs(u - xj)
                            val dys = abs(v - yj)
                            if (dxs < 0.13f && dys < 0.13f) {
                                val fade = ss(0f, 0.10f, z) * (1f - ss(0.86f, 1f, z))
                                val fl = evalSnowCrystal(dxs, dys, isStar = true) * fade * 0.96f
                                if (fl > snowRes) snowRes = fl
                            }
                        }
                    }
                    lVal = max(cl, max(rainRes, snowRes))
                }

                WeatherGlyphType.WINDY_DUST -> {
                    val uu = u // The curl is a glyph; never flatten its width to zero on reversal.
                    val vks = WIND_VKS; val uStarts = WIND_USTARTS; val uEnds = WIND_UENDS; val rCurls = WIND_RCURLS; val curlDirs = WIND_CDIRS; val phases = WIND_PHASES
                    var sMax = 0f
                    for (k in 0..2) {
                        val vWave = vks[k] + 0.025f * sin(3.0f * uu - 2.4f * t + phases[k] * 6.283f)
                        val lineM = 1f - ss(0.018f, 0.048f, sdSeg(uu, v, uStarts[k], vWave, uEnds[k], vks[k]))
                        val cyC = vks[k] + curlDirs[k] * rCurls[k]
                        val duC = uu - uEnds[k]
                        val dvC = (v - cyC) * curlDirs[k]
                        val distC = abs(hypot(duC, dvC) - rCurls[k])
                        val angC = atan2(dvC, duC)
                        val curlM = if (angC in -1.62f..2.25f) 1f - ss(0.018f, 0.046f, distC) else 0f
                        val pulseU = -0.85f + 1.95f * frac(0.92f * pathX + phases[k])
                        val pulse = 0.62f + 0.38f * exp(-((uu - pulseU) * (uu - pulseU)) / 0.12f)
                        val st = max(lineM, curlM) * pulse
                        if (st > sMax) sMax = st
                    }
                    val dust = if (params.isDust) evalDustField(u, v, t, pathX) else 0f
                    lVal = max(sMax, dust)
                    eVal = 0.35f * sMax
                }

                WeatherGlyphType.CLEAR_NIGHT -> {
                    val bob = 0.015f * sin(0.5f * t)
                    val dMoon = max(
                        hypot(u + 0.02f, v + 0.02f - bob) - 0.38f,
                        -(hypot(u - 0.13f, v + 0.11f - bob) - 0.33f)
                    )
                    val moonL = soft(dMoon, -0.04f, 0.06f) * (0.82f + 0.18f * cos(4.6f * v + 0.7f * t))
                    val starsL = evalStars(u, v, t, motionEnabled, countLimit = 5)
                    val meteorL = if (motionEnabled) evalMeteor(u, v, t) else 0f
                    lVal = max(moonL, max(starsL, meteorL))
                    eVal = max(0.48f * moonL, meteorL)
                }

                WeatherGlyphType.CLOUDY_NIGHT -> {
                    val mu = (u + 0.34f) / 0.68f
                    val mv = (v + 0.32f) / 0.68f
                    val dMoon = max(
                        hypot(mu + 0.02f, mv + 0.02f) - 0.38f,
                        -(hypot(mu - 0.13f, mv + 0.11f) - 0.33f)
                    )
                    val moonL = soft(dMoon, -0.032f, 0.050f) * 0.94f
                    val starsL = evalStars(u, v, t, motionEnabled, countLimit = 3) * 0.78f
                    val drift = 0.06f * sin(0.38f * t) * windX
                    val dc = sdCloud((u - 0.10f - drift) / 0.90f, (v - 0.16f) / 0.90f)
                    val mc = soft(dc, -0.06f, 0.08f)
                    val mHalo = soft(dc - 0.24f, -0.05f, 0.08f)
                    val cloudL = mc * (0.62f + 0.14f * cos(3.8f * u + 2.0f * v - 1.0f * t))
                    val moonVisible = moonL * (1f - mHalo)
                    lVal = max(cloudL, max(moonVisible, starsL * (1f - mHalo)))
                    eVal = 0.40f * moonVisible
                }
            }

            val finalL: Float
            val finalE: Float
            if (effectiveMorph >= 1f) {
                finalL = lVal
                finalE = eVal
            } else {
                val uDir = if (sweepDir >= 0) (u + 1f) * 0.5f else (1f - u) * 0.5f
                val wDelay = 0.20f * uDir + 0.08f * ss(-0.85f, 0.85f, v)
                val waveM = ss(wDelay, wDelay + 0.68f, effectiveMorph)
                val m = 0.75f * waveM + 0.25f * effectiveMorph
                val baseL = priorL[i] + (lVal - priorL[i]) * m
                val wavePulse = 0.05f * 4f * waveM * (1f - waveM) * abs(lVal - priorL[i])
                finalL = (baseL + wavePulse).coerceIn(0f, 1f)
                finalE = (priorE[i] + (eVal - priorE[i]) * m).coerceIn(0f, 1f)
            }

            currentL[i] = finalL
            currentE[i] = finalE
        }
    }

    private fun evalSun(u: Float, v: Float, r: Float, a: Float, t: Float, pathW: Float): Float {
        val rPrime = r + 0.006f * sin(5f * a - 1.2f * t)
        val core = soft((rPrime - 0.31f) / 0.11f, -0.04f, 0.05f) * (0.94f + 0.06f * cos(5.0f * r - 1.6f * t))
        val rayAng = ss(0.46f, 0.80f, cos(8f * a - (0.16f * t + 0.12f * pathW)))
        val rayRad = ss(0.43f, 0.48f, r) * (1f - ss(0.66f, 0.73f, r))
        val rays = rayAng * rayRad * (0.88f + 0.12f * cos(4.5f * r - 1.8f * t))
        return max(core, rays)
    }

    private fun evalSnowCrystal(dx: Float, dy: Float, isStar: Boolean): Float {
        if (!isStar) return 1f - ss(0.020f, 0.056f, hypot(dx, dy))
        val dArmH = max(dx - 0.076f, dy * 1.35f)
        val dArmV = max(dy - 0.076f, dx * 1.35f)
        val dCross = min(dArmH, dArmV)
        val core = 1f - ss(0.022f, 0.056f, hypot(dx, dy))
        val arms = 1f - ss(0.018f, 0.054f, dCross)
        return max(core, 0.90f * arms)
    }

    private fun evalRainField(
        u: Float, v: Float, t: Float, pathP: Float, windX: Float, heavy: Boolean
    ): Float {
        val n = if (heavy) 11 else 6
        val travel = if (heavy) 0.86f * t + 0.30f * pathP else 0.48f * t
        val len = if (heavy) 0.36f else 0.22f
        val angle = atan(windX * (if (heavy) 0.48f else 0.62f))
        val dx = sin(angle)
        val dy = cos(angle)
        val tanA = dx / dy
        var rainMax = 0f

        for (j in 0 until n) {
            val phi = frac(0.381966f * j)
            val cycle = frac(travel * (0.88f + 0.12f * (j % 3)) + phi)
            val z = if (heavy) min(1f, cycle / 0.80f) else cycle
            val u0 = -0.58f + (1.16f * j / max(1, n - 1))
            val hx = u0 + z * 0.74f * tanA
            val hy = 0.08f + z * 0.74f

            val relX = hx - u
            val relY = hy - v
            val s = relX * dx + relY * dy
            val q = abs(relX * dy - relY * dx)

            if (s > -0.04f && s < len + 0.04f && q < 0.065f) {
                val drop = (1f - ss(0.015f, 0.044f, q)) *
                    ss(-0.02f, 0.02f, s) * (1f - ss(0.04f, len, s)) *
                    ss(0.02f, 0.12f, z) * (1f - ss(0.82f, 0.99f, z))
                if (drop > rainMax) rainMax = drop
            }

            if (heavy && cycle > 0.80f) {
                val tauS = (cycle - 0.80f) / 0.20f
                val bx = u0 + 0.74f * tanA
                val by = 0.81f - 0.045f * 4f * tauS * (1f - tauS)
                val spread = 0.115f * tauS
                val ddu = abs(abs(u - bx) - spread)
                val ddv = v - by
                val sp = 0.82f * sin(PI.toFloat() * tauS) * exp(-(ddu * ddu) / 0.0024f - (ddv * ddv) / 0.0016f)
                if (sp > rainMax) rainMax = sp
            }
        }
        return rainMax
    }

    private fun evalSnowField(
        u: Float, v: Float, t: Float, pathX: Float, heavy: Boolean, minY: Float
    ): Float {
        val n = if (heavy) 14 else 11
        val spanY = 0.86f - minY
        var sMax = 0f
        for (j in 0 until n) {
            val phi = frac(0.618034f * j + 0.13f)
            val vy = 0.12f + 0.08f * ((j * 7) % 5) / 4f
            val z = frac(t * vy + phi)
            val yj = minY + spanY * z
            val u0 = -0.78f + (1.56f * j / max(1, n - 1))
            val rawX = u0 + 0.075f * sin((1.1f + 0.25f * (j % 3)) * t + 6.283f * phi) + 0.22f * pathX
            val xj = wrapRange(rawX, -0.86f, 0.86f)
            val dx = abs(u - xj)
            val dy = abs(v - yj)
            if (dx > 0.15f || dy > 0.15f) continue

            val fade = ss(0f, 0.12f, z) * (1f - ss(0.85f, 1f, z))
            val isStar = if (heavy) j % 2 == 0 else j % 3 == 0
            val flake = evalSnowCrystal(dx, dy, isStar) * fade
            if (flake > sMax) sMax = flake
        }
        return sMax
    }

    private fun evalDustField(u: Float, v: Float, t: Float, pathX: Float): Float {
        var dMax = 0f
        for (k in 0 until 11) {
            val phi = frac(0.618f * k + 0.21f)
            val px = wrapRange(-0.85f + 1.7f * frac(0.62f * pathX + phi), -0.85f, 0.85f)
            val py = -0.58f + 1.16f * frac(0.31f * k + 0.08f * sin(1.5f * t + k))
            val d = hypot(u - px, v - py)
            if (d < 0.07f) {
                val g = 0.78f * (1f - ss(0.014f, 0.052f, d))
                if (g > dMax) dMax = g
            }
        }
        return dMax
    }

    private fun evalStars(u: Float, v: Float, t: Float, motionEnabled: Boolean, countLimit: Int): Float {
        var sMax = 0f
        for (k in 0 until min(countLimit, STAR_X.size)) {
            val dist = abs(u - STAR_X[k]) + abs(v - STAR_Y[k])
            if (dist > STAR_R[k]) continue
            val pulse = if (motionEnabled) {
                val c = cos(STAR_W[k] * t + STAR_P[k])
                0.38f + 0.62f * c * c
            } else {
                STAR_STATIC[k]
            }
            val s = pulse * (1f - ss(0.22f * STAR_R[k], STAR_R[k], dist))
            if (s > sMax) sMax = s
        }
        return sMax
    }

    private fun evalMeteor(u: Float, v: Float, t: Float): Float {
        val period = 6.8f
        val dur = 0.62f
        val tau = t % period
        if (tau > dur) return 0f
        val cycle = floor(t / period).toInt() and 1
        val g = tau / dur
        val sx = if (cycle == 0) 0.72f else 0.36f
        val sy = if (cycle == 0) -0.58f else -0.78f
        val dx = -0.866f
        val dy = 0.500f
        val travel = 0.88f * (g * (1.25f - 0.25f * g))
        val hx = sx + dx * travel
        val hy = sy + dy * travel

        val rx = hx - u
        val ry = hy - v
        val s = rx * dx + ry * dy
        val q = abs(rx * dy - ry * dx)
        val tailLen = 0.30f * ss(0f, 0.25f, g)
        if (s < -0.05f || s > tailLen + 0.05f || q > 0.065f) return 0f

        val env = ss(0f, 0.14f, g) * (1f - ss(0.72f, 1f, g))
        val headTail = ss(-0.03f, 0.015f, s) * exp(-4.8f * max(0f, s) / max(0.08f, tailLen))
        val widthMask = 1f - ss(0.018f, 0.054f, q)
        return env * headTail * widthMask
    }

    private fun sdCloud(u: Float, v: Float): Float {
        var d = sdEllipse(u, v, -0.30f, 0.06f, 0.30f, 0.18f)
        d = smin(d, sdEllipse(u, v, -0.15f, -0.04f, 0.27f, 0.23f), 0.07f)
        d = smin(d, sdEllipse(u, v, 0.07f, -0.14f, 0.29f, 0.29f), 0.07f)
        d = smin(d, sdEllipse(u, v, 0.29f, 0.04f, 0.30f, 0.20f), 0.07f)
        d = smin(d, sdEllipse(u, v, 0.46f, 0.08f, 0.16f, 0.14f), 0.07f)
        d = smin(d, sdEllipse(u, v, 0.06f, 0.12f, 0.48f, 0.14f), 0.05f)
        return max(d, (v - 0.20f) / 0.18f)
    }

    private fun sdEllipse(u: Float, v: Float, cu: Float, cv: Float, ru: Float, rv: Float): Float {
        val du = (u - cu) / ru
        val dv = (v - cv) / rv
        return sqrt(du * du + dv * dv) - 1f
    }

    private fun sdSeg(px: Float, py: Float, ax: Float, ay: Float, bx: Float, by: Float): Float {
        val pax = px - ax
        val pay = py - ay
        val bax = bx - ax
        val bay = by - ay
        val denom = bax * bax + bay * bay
        val h = if (denom > 1e-6f) ((pax * bax + pay * bay) / denom).coerceIn(0f, 1f) else 0f
        return hypot(pax - bax * h, pay - bay * h)
    }

    private fun smin(a: Float, b: Float, k: Float): Float {
        val h = max(k - abs(a - b), 0f)
        return min(a, b) - h * h / (4f * k)
    }

    private fun ss(a: Float, b: Float, x: Float): Float {
        val n = ((x - a) / (b - a)).coerceIn(0f, 1f)
        return n * n * (3f - 2f * n)
    }

    private fun soft(d: Float, e0: Float = -0.055f, e1: Float = 0.065f): Float = 1f - ss(e0, e1, d)
    private fun frac(x: Float): Float = x - floor(x)
    private fun wrapRange(v: Float, lo: Float, hi: Float): Float {
        val span = hi - lo
        return lo + (((v - lo) % span) + span) % span
    }

    private fun heroStaticTime(type: WeatherGlyphType): Float = when (type) {
        WeatherGlyphType.LIGHT_RAIN, WeatherGlyphType.HEAVY_RAIN, WeatherGlyphType.SLEET -> 1.35f
        WeatherGlyphType.WINDY_DUST -> 0.82f
        WeatherGlyphType.FOG_HAZE -> 0.60f
        else -> 0.45f
    }

    companion object {
        private val FOG_BAR_V = floatArrayOf(-0.46f, -0.15f, 0.16f, 0.47f)
        private val FOG_BAR_U0 = floatArrayOf(-0.62f, -0.76f, -0.54f, -0.68f)
        private val FOG_BAR_U1 = floatArrayOf(0.54f, 0.68f, 0.74f, 0.46f)
        private val WIND_VKS = floatArrayOf(-0.36f, 0.02f, 0.38f)
        private val WIND_USTARTS = floatArrayOf(-0.58f, -0.70f, -0.52f)
        private val WIND_UENDS = floatArrayOf(0.26f, 0.44f, 0.22f)
        private val WIND_RCURLS = floatArrayOf(0.14f, 0.15f, 0.13f)
        private val WIND_CDIRS = floatArrayOf(-1f, -1f, 1f)
        private val WIND_PHASES = floatArrayOf(0.0f, 0.35f, 0.68f)
        private val STAR_X = floatArrayOf(0.42f, 0.62f, -0.54f, 0.20f, 0.56f)
        private val STAR_Y = floatArrayOf(-0.48f, -0.16f, 0.42f, -0.62f, 0.34f)
        private val STAR_R = floatArrayOf(0.115f, 0.092f, 0.092f, 0.085f, 0.088f)
        private val STAR_W = floatArrayOf(0.75f, 1.15f, 1.48f, 0.92f, 1.73f)
        private val STAR_P = floatArrayOf(0.3f, 1.6f, 2.5f, 3.2f, 0.9f)
        private val STAR_STATIC = floatArrayOf(0.95f, 0.72f, 0.85f, 0.58f, 0.68f)
    }
}
