package com.vernierweather.app.ui.components

import android.content.Context
import android.os.PowerManager
import androidx.compose.foundation.Canvas
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.MotionDurationScale
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.ShaderBrush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.dp
import android.os.Build
import com.vernierweather.app.core.optics.AtmosphericOpticsEngine
import com.vernierweather.app.core.optics.AtmosphericSkyShader
import com.vernierweather.app.core.optics.WeatherRenderState
import com.vernierweather.app.domain.model.WeatherGlyphType
import kotlinx.coroutines.isActive
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/**
 * Motion guards (Android equivalent of iOS WeatherAtmosphere / Stage Manager) — DO NOT REMOVE.
 * The A1245891 stripe tearing has an Android twin: a full-screen 120Hz particle layer
 * while a multi-window/split-screen divider drags the window size every frame. The guards
 * below keep that class of bug shut the same way iOS does:
 *  1. Throttle: while running, the frame loop below wakes at display cadence
 *     but may advance [clockSec] at most once per [MIN_FRAME_INTERVAL_NANOS]
 *     (32ms ≈ 31Hz, iOS 30Hz cap path — the header's "120Hz" is a legacy
 *     label, not the real budget). Do NOT remove the check.
 *  2. Freeze, don't degrade: low power, lifecycle < RESUMED, caller pause
 *     (tab background / scrolled away / dial scrubbing), narrow windows
 *     (<360dp, iOS static-frame threshold), and a zero system MotionDurationScale
 *     all PAUSE the clock. In those states the Canvas draws ONE static frame
 *     from the frozen [clockSec] (or the canonical 2.4f pose when motion is off)
 *     and no frame callbacks are requested. Replacing a freeze with a lower
 *     particle count while frames keep running is NOT equivalent — frames are
 *     the cost.
 *  3. Snapshot lifecycle: [clockSec] is remember'ed across glyph changes, so
 *     weather changes never reset animation time to 0. Keep it that way.
 *  4. Dial/radar rotation MUST NOT feed this layer. This composable reads no
 *     dial angle, no radar playback position, and no size from a BoxWith-
 *     Constraints of a dial/radar layout — rotation therefore cannot restart
 *     the particle clock or re-layout this Canvas. The haptics/sound engine
 *     thresholds live elsewhere and are untouched here.
 *  5. Flattening migration (Fig. 2): do NOT add a full-screen backdrop blur,
 *     heavy shadow, or a second large sky/atmosphere repaint behind the flat
 *     instrument panels. The flat language is hairlines + dot matrix on the
 *     single existing atmosphere layer. Power-save haze removal in MainActivity
 *     stays the only blur-adjacent degrade; do not re-add haze here.
 *
 * 零 GC 全屏实时气象粒子与大气光效层（Vernier v5.0）：
 * - SoA 定长 FloatArray(48) 静态粒子池，帧内零对象分配
 * - 12 种天气态各自拥有独特动态光效（体积光束、微闪星野+流星、漂移云絮、风偏雨丝+水花、远空闪电余晖、正弦雪晶、薄雾带、气动风迹）
 * - motionEnabled == false 时自动冻结为静态高级构图，零持续功耗
 */
// GUARD: minimum wall time between clock advances. 32ms ≈ 31Hz; the iOS cap is
// 1/30s. Do NOT lower this to audit "smoothness" — the Stage Manager / divider
// drag striping returns when the layer ticks at display rate during resize.
private const val MIN_FRAME_INTERVAL_NANOS = 32_000_000L
// GUARD: windows narrower than this freeze (iOS static-frame threshold).
private const val NARROW_STATIC_WIDTH_DP = 360

@Composable
fun LiveWeatherAtmosphereLayer(
    glyphType: WeatherGlyphType,
    windSpeedKmh: Float,
    isDarkSky: Boolean,
    isTwilight: Boolean,
    motionEnabled: Boolean,
    modifier: Modifier = Modifier,
    pauseMotion: Boolean = false,
    renderState: WeatherRenderState? = null,
    skyFrame: AtmosphericOpticsEngine.SkyOpticalFrame? = null
) {
    val agslShader = remember {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            runCatching { AtmosphericSkyShader.createRuntimeShader() }.getOrNull()
        } else null
    }
    // R09-09: remember the brush together with its shader so frame drawing
    // performs only uniform updates, not shader/brush reallocation.
    val agslShaderBrush = remember(agslShader) {
        agslShader?.let { shader -> ShaderBrush(shader) }
    }
    var systemMotionScaleZero by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        systemMotionScaleZero = (coroutineContext[MotionDurationScale]?.scaleFactor ?: 1f) <= 0f
    }
    val count = 48
    // 确定性伪随机种子初始化 48 槽静态粒子池
    val seedX = remember { FloatArray(count) { i -> ((i * 37 + 13) % 97) / 97f } }
    val seedY = remember { FloatArray(count) { i -> ((i * 53 + 29) % 89) / 89f } }
    val seedZ = remember { FloatArray(count) { i -> 0.35f + (((i * 19 + 7) % 17) / 17f) * 0.65f } }
    val seedPh = remember { FloatArray(count) { i -> ((i * 23) % 628) / 100f } }

    val clockSec = remember { mutableFloatStateOf(0f) }
    // GUARD (power/lifecycle): read PowerManager once, then re-read on every
    // RESUME via the lifecycle observer — a plain remember(context) would go
    // stale if the user toggles power-save while the app is alive (the
    // MainActivity companion remember has the same staleness; do not copy it).
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    var isPowerSaveMode by remember { mutableStateOf((context.getSystemService(Context.POWER_SERVICE) as? PowerManager)?.isPowerSaveMode == true) }
    var isResumed by remember { mutableStateOf(true) }
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_RESUME -> {
                    isResumed = true
                    isPowerSaveMode = (context.getSystemService(Context.POWER_SERVICE) as? PowerManager)?.isPowerSaveMode == true
                }
                Lifecycle.Event.ON_PAUSE, Lifecycle.Event.ON_STOP -> isResumed = false
                else -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }
    // GUARD: narrow-window static frame (multi-window / split-screen drag).
    // onGloballyPositioned observes THIS layer's settled size only; dial and
    // radar rotation do not resize this Canvas, so turning them never toggles
    // this and never restarts the clock. The assignment is idempotent — only
    // a threshold crossing recomposes.
    val density = LocalDensity.current
    var isNarrow by remember { mutableStateOf(false) }
    // GUARD (snapshot): freeze while any non-critical reason holds. The frozen
    // Canvas below keeps drawing from the frozen clockSec; no frame callbacks
    // run while paused, so background/low-power cost is zero.
    val effectivelyPaused = pauseMotion || isPowerSaveMode || !isResumed || isNarrow || systemMotionScaleZero
    val stormCanopyColor = remember(glyphType) {
        when (glyphType) {
            WeatherGlyphType.THUNDERSTORM -> Color(0xFF0A0B1E)
            WeatherGlyphType.HEAVY_RAIN -> Color(0xFF101622)
            WeatherGlyphType.LIGHT_RAIN -> Color(0xFF182433)
            WeatherGlyphType.SLEET -> Color(0xFF1F2834)
            WeatherGlyphType.OVERCAST -> Color(0xFF475569)
            else -> Color.Transparent
        }
    }
    val stormCanopyAlpha = remember(glyphType) {
        when (glyphType) {
            WeatherGlyphType.THUNDERSTORM -> 0.56f
            WeatherGlyphType.HEAVY_RAIN -> 0.44f
            WeatherGlyphType.LIGHT_RAIN -> 0.30f
            WeatherGlyphType.SLEET -> 0.24f
            WeatherGlyphType.OVERCAST -> 0.14f
            else -> 0f
        }
    }
    val rainMistColor = remember(glyphType) {
        when (glyphType) {
            WeatherGlyphType.THUNDERSTORM -> Color(0xFF3E4266)
            WeatherGlyphType.HEAVY_RAIN -> Color(0xFF53667D)
            else -> Color(0xFF7B95AE)
        }
    }

    LaunchedEffect(motionEnabled, effectivelyPaused) {
        if (!motionEnabled || effectivelyPaused) return@LaunchedEffect
        var lastNanos = 0L
        while (isActive) {
            withFrameNanos { now ->
                if (lastNanos == 0L) lastNanos = now
                if (now - lastNanos >= MIN_FRAME_INTERVAL_NANOS) {
                    val dt = ((now - lastNanos) / 1_000_000_000f).coerceAtMost(0.05f)
                    clockSec.floatValue += dt
                    lastNanos = now
                }
            }
        }
    }

    Canvas(
        modifier = modifier.graphicsLayer().onGloballyPositioned { coordinates ->
            val widthDp = with(density) { coordinates.size.width.toDp() }
            val narrow = widthDp < NARROW_STATIC_WIDTH_DP.dp
            if (narrow != isNarrow) isNarrow = narrow
        }
    ) {
        val w = size.width
        val h = size.height
        if (w <= 1f || h <= 1f) return@Canvas
        val t = if (motionEnabled && !systemMotionScaleZero) clockSec.floatValue else 2.4f
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            agslShader != null && agslShaderBrush != null &&
            !isPowerSaveMode && skyFrame != null && renderState != null) {
            AtmosphericSkyShader.updateUniforms(
                shader = agslShader,
                width = w,
                height = h,
                timeSec = t,
                skyFrame = skyFrame,
                state = if (motionEnabled && !effectivelyPaused) renderState
                    else renderState.copy(thunderstormIntensity = 0f)
            )
            drawRect(brush = agslShaderBrush, size = Size(w, h))
        }
        val windTilt = renderState?.windVectorX?.times(0.65f)
            ?: (windSpeedKmh / 40f).coerceIn(0f, 0.65f)
        val lightTint = if (isDarkSky) Color.White else Color(0xFF1E293B)

        if (stormCanopyAlpha > 0f) {
            val canopyH = h * (if (glyphType == WeatherGlyphType.THUNDERSTORM) 0.46f else 0.38f)
            drawRect(
                brush = Brush.verticalGradient(
                    0f to stormCanopyColor.copy(alpha = stormCanopyAlpha),
                    0.55f to stormCanopyColor.copy(alpha = stormCanopyAlpha * 0.42f),
                    1f to Color.Transparent,
                    startY = 0f,
                    endY = canopyH
                ),
                size = Size(w, canopyH)
            )
        }

        when (glyphType) {
            WeatherGlyphType.CLEAR_DAY -> {
                // Apple Weather 风格：三层超柔太阳漫射光晕 + 4 枚克制光学镜头眩光（零硬边斜条纹）
                val sx = w * (0.86f + 0.012f * sin(t * 0.35f))
                val sy = h * (0.06f + 0.008f * cos(t * 0.28f))
                val breath = 1f + 0.04f * sin(t * 0.7f)
                val sunCore = if (isTwilight) Color(0xFFFFE5B8) else Color(0xFFFFF8E7)
                val sunMid = if (isTwilight) Color(0xFFFFD8A0) else Color(0xFFFFF3D6)
                val sunWide = if (isTwilight) Color(0xFFFFC98B) else Color(0xFFFFECC4)

                drawCircle(
                    brush = Brush.radialGradient(
                        0f to sunWide.copy(alpha = 0.06f),
                        0.65f to sunWide.copy(alpha = 0.02f),
                        1f to Color.Transparent,
                        center = Offset(sx, sy),
                        radius = w * 0.88f * breath
                    ),
                    radius = w * 0.88f * breath,
                    center = Offset(sx, sy)
                )
                drawCircle(
                    brush = Brush.radialGradient(
                        0f to sunMid.copy(alpha = 0.14f),
                        0.55f to sunMid.copy(alpha = 0.05f),
                        1f to Color.Transparent,
                        center = Offset(sx, sy),
                        radius = w * 0.42f * breath
                    ),
                    radius = w * 0.42f * breath,
                    center = Offset(sx, sy)
                )
                drawCircle(
                    brush = Brush.radialGradient(
                        0f to sunCore.copy(alpha = 0.28f),
                        0.50f to sunCore.copy(alpha = 0.10f),
                        1f to Color.Transparent,
                        center = Offset(sx, sy),
                        radius = w * 0.14f * breath
                    ),
                    radius = w * 0.14f * breath,
                    center = Offset(sx, sy)
                )

                val tx = w * 0.22f
                val ty = h * 0.72f
                val fk0 = 0.28f + 0.015f * sin(t * 0.5f)
                val fk1 = 0.48f + 0.015f * sin(t * 0.5f + 1.0f)
                val fk2 = 0.68f + 0.015f * sin(t * 0.5f + 2.0f)
                val fk3 = 0.88f + 0.015f * sin(t * 0.5f + 3.0f)

                val fx0 = sx + (tx - sx) * fk0; val fy0 = sy + (ty - sy) * fk0; val fr0 = w * 0.045f
                drawCircle(Brush.radialGradient(0f to Color(0xFFFFF7E0).copy(alpha = 0.08f), 1f to Color.Transparent, center = Offset(fx0, fy0), radius = fr0), fr0, Offset(fx0, fy0))
                val fx1 = sx + (tx - sx) * fk1; val fy1 = sy + (ty - sy) * fk1; val fr1 = w * 0.095f
                drawCircle(Brush.radialGradient(0f to Color(0xFFE8F4FF).copy(alpha = 0.05f), 1f to Color.Transparent, center = Offset(fx1, fy1), radius = fr1), fr1, Offset(fx1, fy1))
                val fx2 = sx + (tx - sx) * fk2; val fy2 = sy + (ty - sy) * fk2; val fr2 = w * 0.032f
                drawCircle(Brush.radialGradient(0f to Color(0xFFFFF4D2).copy(alpha = 0.09f), 1f to Color.Transparent, center = Offset(fx2, fy2), radius = fr2), fr2, Offset(fx2, fy2))
                val fx3 = sx + (tx - sx) * fk3; val fy3 = sy + (ty - sy) * fk3; val fr3 = w * 0.13f
                drawCircle(Brush.radialGradient(0f to Color(0xFFDCEEFF).copy(alpha = 0.04f), 1f to Color.Transparent, center = Offset(fx3, fy3), radius = fr3), fr3, Offset(fx3, fy3))
            }

            WeatherGlyphType.CLEAR_NIGHT, WeatherGlyphType.CLOUDY_NIGHT -> {
                // 三层深邃微闪星野 + 偶发流星
                val starCount = if (glyphType == WeatherGlyphType.CLEAR_NIGHT) 42 else 20
                for (i in 0 until starCount) {
                    val px = seedX[i] * w
                    val py = seedY[i] * h * 0.58f
                    val twinkle = 0.35f + 0.65f * (0.5f + 0.5f * sin(t * (1.2f + seedZ[i] * 2.2f) + seedPh[i]))
                    val r = (0.75f + seedZ[i] * 1.25f).dp.toPx()
                    drawCircle(
                        color = Color(0xFFEAF2FF).copy(alpha = 0.68f * twinkle * (1f - py / (h * 0.7f))),
                        radius = r,
                        center = Offset(px, py)
                    )
                }
                // 每 7 秒划过一颗克制流星
                if (glyphType == WeatherGlyphType.CLEAR_NIGHT && motionEnabled) {
                    val cycle = t % 7.0f
                    if (cycle < 0.75f) {
                        val p = cycle / 0.75f
                        val mx = w * (0.78f - p * 0.48f)
                        val my = h * (0.09f + p * 0.16f)
                        val tail = w * 0.14f * sin(p * PI.toFloat())
                        drawLine(
                            brush = Brush.linearGradient(
                                0f to Color.White.copy(alpha = 0.72f * sin(p * PI.toFloat())),
                                1f to Color.Transparent,
                                start = Offset(mx, my),
                                end = Offset(mx + tail, my - tail * 0.36f)
                            ),
                            start = Offset(mx, my),
                            end = Offset(mx + tail, my - tail * 0.36f),
                            strokeWidth = 1.4.dp.toPx(),
                            cap = StrokeCap.Round
                        )
                    }
                }
            }

            WeatherGlyphType.PARTLY_CLOUDY_DAY, WeatherGlyphType.OVERCAST -> {
                // 3 层超大半径超柔云气漫射（彻底消除小圆斑感）
                val cloudCol = if (isDarkSky) Color(0xFFDDE6F2) else Color.White
                val baseAlpha = if (glyphType == WeatherGlyphType.OVERCAST) 0.09f else 0.07f
                for (i in 0 until 3) {
                    val speed = 0.008f * (0.7f + i * 0.22f)
                    val cx = (((seedX[i] + t * speed) % 1.50f) - 0.25f) * w
                    val cy = h * (0.06f + i * 0.14f)
                    val rx = w * (0.85f + i * 0.10f)
                    drawCircle(
                        brush = Brush.radialGradient(
                            0f to cloudCol.copy(alpha = baseAlpha),
                            0.55f to cloudCol.copy(alpha = baseAlpha * 0.35f),
                            1f to Color.Transparent,
                            center = Offset(cx, cy),
                            radius = rx
                        ),
                        radius = rx,
                        center = Offset(cx, cy)
                    )
                }
            }

            WeatherGlyphType.LIGHT_RAIN, WeatherGlyphType.HEAVY_RAIN, WeatherGlyphType.THUNDERSTORM -> {
                val isStorm = glyphType == WeatherGlyphType.THUNDERSTORM
                val isHeavy = glyphType != WeatherGlyphType.LIGHT_RAIN
                val intensity = renderState?.precipitationIntensity ?: if (isHeavy) 1f else 0.55f
                val dropCount = (12 + 36 * intensity).toInt().coerceIn(12, count)
                val rainColor = if (isDarkSky) {
                    if (isStorm) Color(0xFFD2DEFA) else Color(0xFFC6DFF6)
                } else {
                    Color(0xFF334E68)
                }



                val mistAlpha = if (isHeavy) 0.16f else 0.12f
                for (m in 0 until 2) {
                    val mx = w * (0.35f + m * 0.30f + 0.14f * sin(t * (0.14f + m * 0.05f) + m * 2.1f))
                    val my = h * (0.52f + m * 0.22f)
                    val mr = w * (0.58f + m * 0.14f)
                    drawCircle(
                        brush = Brush.radialGradient(
                            0f to rainMistColor.copy(alpha = mistAlpha),
                            1f to Color.Transparent,
                            center = Offset(mx, my),
                            radius = mr
                        ),
                        radius = mr,
                        center = Offset(mx, my)
                    )
                }

                val farLimit = (dropCount * 0.38f).toInt()
                val midLimit = (dropCount * 0.78f).toInt()
                val baseSpeed = if (isHeavy) 1.38f else 0.88f

                for (i in 0 until dropCount) {
                    val layerSpeed: Float
                    val layerLenDp: Float
                    val layerStrokeDp: Float
                    val layerAlpha: Float
                    val layerTilt: Float
                    when {
                        i < farLimit -> {
                            layerSpeed = baseSpeed * 0.58f
                            layerLenDp = if (isHeavy) 14f else 11f
                            layerStrokeDp = 0.65f
                            layerAlpha = if (isHeavy) 0.14f else 0.11f
                            layerTilt = windTilt * 0.24f
                        }
                        i < midLimit -> {
                            layerSpeed = baseSpeed * 1.00f
                            layerLenDp = if (isHeavy) 24f else 18f
                            layerStrokeDp = if (isHeavy) 1.05f else 0.85f
                            layerAlpha = if (isHeavy) 0.26f else 0.20f
                            layerTilt = windTilt * 0.34f
                        }
                        else -> {
                            layerSpeed = baseSpeed * 1.48f
                            layerLenDp = if (isHeavy) 36f else 26f
                            layerStrokeDp = if (isHeavy) 1.50f else 1.15f
                            layerAlpha = if (isHeavy) 0.38f else 0.28f
                            layerTilt = windTilt * 0.42f
                        }
                    }

                    val speed = layerSpeed * (0.82f + seedZ[i] * 0.36f)
                    val prog = (seedY[i] + t * speed) % 1f
                    val py = prog * h * 0.92f
                    val phase = seedX[i] + (renderState?.deterministicSeed ?: 0f) + prog * layerTilt
                    val px = (((phase % 1f) + 1f) % 1f) * w
                    val len = layerLenDp.dp.toPx() * (0.80f + seedZ[i] * 0.35f)
                    val dx = len * layerTilt
                    val fadeEdge = (1f - prog * 0.25f) * (if (prog < 0.08f) prog / 0.08f else 1f)

                    drawLine(
                        color = rainColor.copy(alpha = (layerAlpha * (0.75f + seedZ[i] * 0.25f) * fadeEdge).coerceIn(0f, 1f)),
                        start = Offset(px, py),
                        end = Offset(px - dx, py - len),
                        strokeWidth = layerStrokeDp.dp.toPx(),
                        cap = StrokeCap.Round
                    )
                }
            }

            WeatherGlyphType.SNOW, WeatherGlyphType.SLEET -> {
                val snowCol = if (isDarkSky) Color(0xFFF0F8FF) else Color.White
                val snowCount = (12 + 36 * (renderState?.precipitationIntensity ?: 0.8f)).toInt().coerceIn(12, count)
                for (i in 0 until snowCount) {
                    val isRainMix = glyphType == WeatherGlyphType.SLEET && i % 3 == 0
                    if (isRainMix) {
                        val prog = (seedY[i] + t * 0.95f) % 1f
                        val py = prog * h * 0.86f
                        val px = seedX[i] * w
                        drawLine(
                            color = lightTint.copy(alpha = 0.22f),
                            start = Offset(px, py),
                            end = Offset(px - 3.dp.toPx(), py - 14.dp.toPx()),
                            strokeWidth = 1.dp.toPx(),
                            cap = StrokeCap.Round
                        )
                    } else {
                        val prog = (seedY[i] + t * (0.09f + seedZ[i] * 0.08f)) % 1f
                        val py = prog * h * 0.88f
                        val sway = sin(t * (1.2f + seedZ[i]) + seedPh[i]) * 14.dp.toPx()
                        val phase = seedX[i] + (renderState?.deterministicSeed ?: 0f) + t * windTilt * 0.05f + sway / w
                        val px = (((phase % 1f) + 1f) % 1f) * w
                        val r = (1.3f + seedZ[i] * 2.2f).dp.toPx()
                        drawCircle(
                            color = snowCol.copy(alpha = (0.42f + seedZ[i] * 0.42f) * (1f - prog * 0.35f)),
                            radius = r,
                            center = Offset(px, py)
                        )
                    }
                }
            }

            WeatherGlyphType.FOG_HAZE -> {
                // 2 条全宽纵向三段渐变薄雾层（零圆斑）
                val mistCol = if (isDarkSky) Color(0xFFD5DCE6) else Color(0xFFFFFAF2)
                for (k in 0 until 2) {
                    val yTop = h * (0.12f + k * 0.32f) + sin(t * 0.28f + k * 2.0f) * 14.dp.toPx()
                    val bandH = h * 0.34f
                    drawRect(
                        brush = Brush.verticalGradient(
                            0f to Color.Transparent,
                            0.5f to mistCol.copy(alpha = 0.10f),
                            1f to Color.Transparent,
                            startY = yTop,
                            endY = yTop + bandH
                        ),
                        topLeft = Offset(0f, yTop),
                        size = Size(w, bandH)
                    )
                }
            }

            WeatherGlyphType.WINDY_DUST -> {
                // 气动风迹线 + 暖赭飘尘
                val streakCol = if (isDarkSky) Color(0xFFF3D5A5) else Color(0xFF926232)
                for (k in 0 until 7) {
                    val prog = (seedX[k] + t * (0.42f + seedZ[k] * 0.25f)) % 1.3f - 0.15f
                    val x0 = prog * w
                    val y0 = h * (0.10f + k * 0.10f) + sin(t * 2.0f + k) * 6.dp.toPx()
                    val len = w * (0.18f + seedZ[k] * 0.16f)
                    drawLine(
                        brush = Brush.horizontalGradient(
                            0f to Color.Transparent,
                            0.5f to streakCol.copy(alpha = 0.24f),
                            1f to Color.Transparent,
                            startX = x0,
                            endX = x0 + len
                        ),
                        start = Offset(x0, y0),
                        end = Offset(x0 + len, y0 - 4.dp.toPx()),
                        strokeWidth = 1.2.dp.toPx(),
                        cap = StrokeCap.Round
                    )
                }
                for (i in 7 until 28) {
                    val px = ((seedX[i] + t * (0.28f + seedZ[i] * 0.18f)) % 1f) * w
                    val py = (seedY[i] * h * 0.80f + sin(t * 2.2f + seedPh[i]) * 5.dp.toPx())
                    drawCircle(
                        color = streakCol.copy(alpha = 0.26f * seedZ[i]),
                        radius = (1.0f + seedZ[i] * 1.4f).dp.toPx(),
                        center = Offset(px, py)
                    )
                }
            }
        }
    }
}
