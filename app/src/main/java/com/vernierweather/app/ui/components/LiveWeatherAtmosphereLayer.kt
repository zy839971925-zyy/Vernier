package com.vernierweather.app.ui.components

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.rememberUpdatedState
import android.os.Build
import android.os.PowerManager
import androidx.compose.foundation.Canvas
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.MotionDurationScale
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.ShaderBrush
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.vernierweather.app.core.optics.AtmosphereScheduler
import com.vernierweather.app.core.optics.AtmosphericOpticsEngine
import com.vernierweather.app.core.optics.AtmosphericSkyShader
import com.vernierweather.app.core.optics.HdrCapabilityResolver
import com.vernierweather.app.core.optics.StormFlashSample
import com.vernierweather.app.core.optics.StormFlashTimeline
import com.vernierweather.app.core.optics.WeatherRenderState
import com.vernierweather.app.core.optics.WeatherForcing
import com.vernierweather.app.core.optics.WeatherTransport
import com.vernierweather.app.core.optics.WeatherPrecipitationKind
import com.vernierweather.app.core.optics.DisplayCadence
import com.vernierweather.app.domain.model.WeatherGlyphType
import kotlinx.coroutines.isActive
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.sin

/**
 * Motion guards (Android equivalent of iOS WeatherAtmosphere / Stage Manager) — DO NOT REMOVE.
 * The A1245891 stripe tearing has an Android twin: a full-screen 120Hz particle layer
 * while a multi-window/split-screen divider drags the window size every frame. The guards
 * below keep that class of bug shut the same way iOS does:
 *  1. Throttle: while running, the frame loop below wakes at display cadence
 *     but advances [transport] via [AtmosphereScheduler] adaptive frame budgets
 *     ([MIN_FRAME_INTERVAL_NANOS] 32ms ≈ 31Hz calm/moderate baseline, 60fps active
 *     precipitation on nominal thermal, 20fps under severe thermal). Do NOT remove the check.
 *  2. Freeze, don't degrade: low power, lifecycle < RESUMED, caller pause
 *     (tab background / scrolled away / dial scrubbing), narrow windows
 *     (<360dp, iOS static-frame threshold), and a zero system MotionDurationScale
 *     all PAUSE the clock. In those states the Canvas draws ONE static frame
 *     from the frozen [transport], never resetting a visible field on a settings change,
 *     and no frame callbacks are requested.
 *  3. Snapshot lifecycle: [transport] is remember'ed across glyph changes, so
 *     weather changes never reset animation time to 0. Keep it that way.
 *  4. Dial/radar rotation MUST NOT feed this layer.
 *  5. Flattening migration (Fig. 2): do NOT add a full-screen backdrop blur,
 *     heavy shadow, or a second large sky/atmosphere repaint behind the flat
 *     instrument panels.
 */
// GUARD: calm/thermal baseline wall time between clock advances. 32ms ≈ 31Hz.
private const val MIN_FRAME_INTERVAL_NANOS = 32_000_000L
// GUARD: windows narrower than this freeze (iOS static-frame threshold).
private const val NARROW_STATIC_WIDTH_DP = 360

/** Project a normalized displacement into the actual viewport, not an assumed square. */
internal fun rainTrailOffset(length: Float, travelXFraction: Float, width: Float, travelY: Float): Float =
    length * travelXFraction * width / travelY.coerceAtLeast(0.001f)

@Composable
internal fun systemAnimationsDisabled(): Boolean {
    var disabled by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        val scale = coroutineContext[MotionDurationScale]
        snapshotFlow { (scale?.scaleFactor ?: 1f) <= 0f }.collect { disabled = it }
    }
    return disabled
}

@Composable
internal fun ObserveVernierPowerMode(pm: PowerManager?, onChange: (Boolean) -> Unit) {
    val context = LocalContext.current
    val latest by rememberUpdatedState(onChange)
    DisposableEffect(context, pm) {
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) {
                latest(pm?.isPowerSaveMode == true)
            }
        }
        ContextCompat.registerReceiver(
            context, receiver, IntentFilter(PowerManager.ACTION_POWER_SAVE_MODE_CHANGED),
            ContextCompat.RECEIVER_NOT_EXPORTED
        )
        latest(pm?.isPowerSaveMode == true)
        onDispose { context.unregisterReceiver(receiver) }
    }
}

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
    skyFrame: AtmosphericOpticsEngine.SkyOpticalFrame? = null,
    hdrHeadroom: Float = HdrCapabilityResolver.SDR_HEADROOM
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
    val systemMotionScaleZero = systemAnimationsDisabled()

    val count = 64
    // Preallocated SoA deterministic particle pools (zero per-frame GC)
    val seedX = remember { FloatArray(count) { i -> ((i * 37 + 13) % 97) / 97f } }
    val seedY = remember { FloatArray(count) { i -> ((i * 53 + 29) % 89) / 89f } }
    val seedZ = remember { FloatArray(count) { i -> 0.35f + (((i * 19 + 7) % 17) / 17f) * 0.65f } }
    val seedPh = remember { FloatArray(count) { i -> ((i * 23) % 628) / 100f } }
    val lightningPath = remember { Path() }
    val lightningBranchPath = remember { Path() }

    // A new station receives a fresh phase; hourly changes retain the same particle identities.
    val forcing = remember(renderState, glyphType, windSpeedKmh) {
        val kind = renderState?.precipitationKind ?: when (glyphType) {
            WeatherGlyphType.LIGHT_RAIN -> WeatherPrecipitationKind.RAIN
            WeatherGlyphType.HEAVY_RAIN, WeatherGlyphType.THUNDERSTORM -> WeatherPrecipitationKind.HEAVY_RAIN
            WeatherGlyphType.SLEET -> WeatherPrecipitationKind.SLEET
            WeatherGlyphType.SNOW -> WeatherPrecipitationKind.SNOW
            else -> WeatherPrecipitationKind.NONE
        }
        // Wind speed without a bearing does not imply an eastward wind.
        WeatherForcing.of(renderState?.windVectorX?.toDouble() ?: 0.0, kind,
            renderState?.precipitationIntensity?.toDouble() ?: 0.55)
    }
    val latestForcing by rememberUpdatedState(forcing)
    val transport = remember(renderState?.deterministicSeed) { mutableStateOf(WeatherTransport(forcing)) }
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val powerManager = remember(context) {
        context.getSystemService(Context.POWER_SERVICE) as? PowerManager
    }
    var isPowerSaveMode by remember { mutableStateOf(powerManager?.isPowerSaveMode == true) }
    var thermalStatus by remember { mutableIntStateOf(AtmosphereScheduler.currentThermalStatus(context)) }
    ObserveVernierPowerMode(powerManager) { isPowerSaveMode = it }
    var isResumed by remember(lifecycleOwner) {
        mutableStateOf(lifecycleOwner.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED))
    }

    DisposableEffect(lifecycleOwner, context, powerManager) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_RESUME -> {
                    isResumed = true
                    isPowerSaveMode = powerManager?.isPowerSaveMode == true
                    thermalStatus = AtmosphereScheduler.currentThermalStatus(context)
                }
                Lifecycle.Event.ON_PAUSE, Lifecycle.Event.ON_STOP -> isResumed = false
                else -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)

        val thermalListener = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q && powerManager != null) {
            PowerManager.OnThermalStatusChangedListener { status ->
                thermalStatus = status
            }.also { listener ->
                runCatching {
                    powerManager.addThermalStatusListener(ContextCompat.getMainExecutor(context), listener)
                }
            }
        } else null

        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q && thermalListener != null && powerManager != null) {
                runCatching { powerManager.removeThermalStatusListener(thermalListener) }
            }
        }
    }

    val density = LocalDensity.current
    var isNarrow by remember { mutableStateOf(false) }
    val effectivelyPaused = pauseMotion || isPowerSaveMode || !isResumed || isNarrow || systemMotionScaleZero

    val frameBudget = AtmosphereScheduler.evaluate(
        context = context,
        glyphType = glyphType,
        motionEnabled = motionEnabled,
        isPowerSaveMode = isPowerSaveMode,
        isPaused = effectivelyPaused,
        thermalStatus = thermalStatus
    )

    val lightningStroke = remember(density) {
        Stroke(width = with(density) { 1.45.dp.toPx() }, cap = StrokeCap.Round, join = StrokeJoin.Round)
    }
    val lightningGlowStroke = remember(density) {
        Stroke(width = with(density) { 4.2.dp.toPx() }, cap = StrokeCap.Round, join = StrokeJoin.Round)
    }
    val lightningBranchStroke = remember(density) {
        Stroke(width = with(density) { 0.85.dp.toPx() }, cap = StrokeCap.Round, join = StrokeJoin.Round)
    }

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

    val staticTarget = !motionEnabled || systemMotionScaleZero || isPowerSaveMode || isNarrow || thermalStatus >= 4
    LaunchedEffect(transport, forcing, staticTarget) {
        // In a static mode the new reading should remain the starting pose on resume.
        if (staticTarget) transport.value = transport.value.copy(flow = forcing)
    }
    LaunchedEffect(transport, motionEnabled, effectivelyPaused, frameBudget.isFrozen, frameBudget.minIntervalNanos) {
        if (!motionEnabled || effectivelyPaused || frameBudget.isFrozen) return@LaunchedEffect
        val targetIntervalNanos = if (frameBudget.minIntervalNanos == Long.MAX_VALUE) {
            MIN_FRAME_INTERVAL_NANOS
        } else {
            frameBudget.minIntervalNanos.coerceAtLeast(AtmosphereScheduler.INTERVAL_60FPS_NANOS)
        }
        // 32 ms is a ceiling on cadence, not a demand to draw 31.25 times a
        // second. A 30 Hz divisor avoids a periodic one-refresh hiccup.
        val cadence = DisplayCadence(if (targetIntervalNanos == MIN_FRAME_INTERVAL_NANOS) 33_333_333L else targetIntervalNanos)
        while (isActive) {
            withFrameNanos { now ->
                val dt = cadence.elapsed(now)
                if (dt > 0.0) transport.value = transport.value.step(dt, latestForcing)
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
        val pose = transport.value
        val flow = if (staticTarget) forcing else pose.flow
        val t = pose.elapsed.toFloat()

        val deterministicSeed = renderState?.deterministicSeed ?: 0f
        val allowStormFlash = glyphType == WeatherGlyphType.THUNDERSTORM &&
            motionEnabled && !frameBudget.isFrozen &&
            (renderState == null || renderState.thunderstormIntensity > 0.01f)
        val stormSample = if (allowStormFlash) {
            StormFlashTimeline.sample(t.toDouble(), deterministicSeed.toDouble())
        } else {
            StormFlashSample(0f, 0f, 0f)
        }
        val stormThunderGlow = stormSample.cloudGlow * (renderState?.thunderstormIntensity ?: 1f)

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            agslShader != null && agslShaderBrush != null &&
            !isPowerSaveMode && skyFrame != null && renderState != null
        ) {
            AtmosphericSkyShader.updateUniforms(
                shader = agslShader,
                width = w,
                height = h,
                timeSec = t,
                eastTravel = pose.east.toFloat(),
                skyFrame = skyFrame,
                state = if (motionEnabled && !frameBudget.isFrozen) renderState
                else renderState.copy(thunderstormIntensity = 0f),
                hdrHeadroom = hdrHeadroom,
                thunderGlow = stormThunderGlow
            )
            drawRect(brush = agslShaderBrush, size = Size(w, h))
        }

        val windX = flow.wind.toFloat()
        val windTravel = pose.east.toFloat()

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
                // The bloom must stay on the same solar axis as the shader, not orbit a second sun.
                val sx = w * (renderState?.solarAnchorX ?: 0.86f)
                val sy = h * (renderState?.solarAnchorY ?: 0.06f)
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
                val starCount = if (glyphType == WeatherGlyphType.CLEAR_NIGHT) 44 else 20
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
                if (glyphType == WeatherGlyphType.CLEAR_NIGHT && motionEnabled && !frameBudget.isFrozen) {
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
                val cloudCol = if (isDarkSky) Color(0xFFDDE6F2) else Color.White
                val baseAlpha = if (glyphType == WeatherGlyphType.OVERCAST) 0.09f else 0.07f
                for (i in 0 until 3) {
                    val speed = 0.008f * (0.7f + i * 0.22f)
                    // Wrap only when the whole disc has left the viewport (max radius 1.05 w).
                    val phase = seedX[i] + windTravel * speed / 3.2f
                    val cx = ((phase - floor(phase)) * 3.2f - 1.1f) * w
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

                // Synced distant lightning fork driven by the exact StormFlashTimeline sample
                if (isStorm && stormSample.forkAlpha > 0.01f) {
                    val forkSeed = stormSample.forkSeed
                    val baseX = w * (0.20f + fractF(sin(forkSeed * 91.7f) * 437.58f) * 0.60f)
                    var fx = baseX
                    var fy = h * 0.03f
                    lightningPath.reset()
                    lightningPath.moveTo(fx, fy)
                    var branchStartX = fx
                    var branchStartY = fy
                    for (seg in 1..7) {
                        val jitter = (fractF(sin((forkSeed * 19f + seg) * 78.233f) * 193.41f) - 0.5f) * w * 0.085f
                        fx += jitter
                        fy += h * 0.044f
                        lightningPath.lineTo(fx, fy)
                        if (seg == 3) {
                            branchStartX = fx
                            branchStartY = fy
                        }
                    }
                    lightningBranchPath.reset()
                    var bx = branchStartX
                    var by = branchStartY
                    lightningBranchPath.moveTo(bx, by)
                    val branchDir = if (forkSeed > 0.5f) 1f else -1f
                    for (seg in 1..3) {
                        bx += branchDir * w * (0.025f + seg * 0.012f)
                        by += h * 0.034f
                        lightningBranchPath.lineTo(bx, by)
                    }

                    val forkAlpha = stormSample.forkAlpha
                    drawPath(
                        path = lightningPath,
                        color = Color(0xFF93B8FF).copy(alpha = (forkAlpha * 0.28f).coerceIn(0f, 1f)),
                        style = lightningGlowStroke
                    )
                    drawPath(
                        path = lightningPath,
                        color = Color(0xFFEAF2FF).copy(alpha = forkAlpha),
                        style = lightningStroke
                    )
                    drawPath(
                        path = lightningBranchPath,
                        color = Color(0xFFD6E6FF).copy(alpha = (forkAlpha * 0.65f).coerceIn(0f, 1f)),
                        style = lightningBranchStroke
                    )
                }

                // Ambient rain mist + ground mist strata
                val mistAlpha = (0.06f + 0.10f * flow.intensity.toFloat()) * flow.rain.toFloat()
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
                val groundMistTop = h * 0.78f
                drawRect(
                    brush = Brush.verticalGradient(
                        0f to Color.Transparent,
                        0.65f to rainMistColor.copy(alpha = mistAlpha * 0.55f),
                        1f to rainMistColor.copy(alpha = mistAlpha * 0.85f),
                        startY = groundMistTop,
                        endY = h
                    ),
                    topLeft = Offset(0f, groundMistTop),
                    size = Size(w, h - groundMistTop)
                )

            }

            // Both phases are drawn from one deterministic pool below, including sleet.
            WeatherGlyphType.SNOW, WeatherGlyphType.SLEET -> Unit

            WeatherGlyphType.FOG_HAZE -> {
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
                val streakCol = if (isDarkSky) Color(0xFFF3D5A5) else Color(0xFF926232)
                val dustFactor = (renderState?.dustIntensity ?: 0.65f).coerceIn(0.35f, 1f)
                for (k in 0 until 10) {
                    val len = w * (0.16f + seedZ[k] * 0.18f) * dustFactor
                    val span = w + len
                    val progress = seedX[k] + windTravel * (0.38f + seedZ[k] * 0.26f) * w / span
                    val x0 = fractF(progress) * span - len
                    val y0 = h * (0.09f + k * 0.082f) + sin(t * 1.9f + seedPh[k]) * 6.dp.toPx()
                    drawLine(
                        brush = Brush.horizontalGradient(
                            0f to Color.Transparent,
                            0.5f to streakCol.copy(alpha = 0.24f * dustFactor),
                            1f to Color.Transparent,
                            startX = x0,
                            endX = x0 + len
                        ),
                        start = Offset(x0, y0),
                        end = Offset(x0 + len, y0 - 4.dp.toPx() * windX),
                        strokeWidth = (1.0f + seedZ[k] * 0.6f).dp.toPx(),
                        cap = StrokeCap.Round
                    )
                }
                for (i in 10 until 34) {
                    val rawX = (seedX[i] + windTravel * (0.24f + seedZ[i] * 0.20f)) % 1f
                    val px = ((rawX + 1f) % 1f) * w
                    val py = seedY[i] * h * 0.84f + sin(t * 2.1f + seedPh[i]) * 5.dp.toPx()
                    drawCircle(
                        color = streakCol.copy(alpha = (0.26f * seedZ[i] * dustFactor).coerceIn(0f, 1f)),
                        radius = (0.9f + seedZ[i] * 1.4f).dp.toPx(),
                        center = Offset(px, py)
                    )
                }
            }
        }

        // Cohorts are independent of intensity, wind, and viewport. No second sky pass:
        // one loop blends the liquid and frozen phases and gradually admits the last few drops.
        val rain = flow.rain.toFloat()
        val snow = flow.snow.toFloat()
        if (rain + snow < 0.004f) return@Canvas
        val amount = flow.intensity.toFloat()
        val budget = if (thermalStatus >= 3 || isPowerSaveMode) 28 else count
        val densityTarget = 18f + (budget - 18f) * amount
        val nearWeight = ((flow.speed.toFloat() - 0.42f) / 0.70f).coerceIn(0f, 1f)
        val baseRain = if (isDarkSky) Color(0xFFC6DFF6) else Color(0xFF334E68)
        val rainColor = lerp(baseRain, Color(0xFFE6F0FF), (stormSample.cloudGlow * 0.55f).coerceIn(0f, 0.55f))
        val snowColor = if (isDarkSky) Color(0xFFF0F8FF) else Color.White

        for (i in 0 until budget) {
            val visibility = ((densityTarget - i) / 3f).coerceIn(0f, 1f)
            if (visibility <= 0f) break
            val layer = (i * 5) % 8
            val far = layer < 3
            val near = layer >= 6
            val z = seedZ[i]
            val depth = (if (far) 0.56f else if (near) 1.37f else 0.92f) * (0.82f + z * 0.28f)
            val origin = seedX[i] + deterministicSeed

            if (rain > 0.003f) {
                // Keep a fixed impact interval for the front curtain, even in drizzle.
                // Otherwise changing from drizzle to a shower resets all nearby drops.
                val fall = if (near) 0.80f else 1f
                val progress = seedY[i] + pose.down * depth * fall
                val cycle = (progress - floor(progress)).toFloat()
                val f = (cycle / fall).coerceAtMost(1f)
                val travel = h * (0.90f + z * 0.07f)
                val drift = if (far) 0.14f else if (near) 0.20f else 0.17f
                val slope = windX * drift / flow.speed.toFloat()
                val phase = origin + pose.east * depth * drift
                val x = (phase - floor(phase)).toFloat() * w
                val len = ((6.2f + 15f * nearWeight) * depth + 2.2f).dp.toPx()
                val dx = rainTrailOffset(len, slope, w, travel)
                val edge = (minOf(x, w - x) / (kotlin.math.abs(dx) + 2.dp.toPx())).coerceIn(0f, 1f)
                val fade = edge * rain * visibility
                if (cycle < fall) {
                    val y = f * travel
                    val clip = minOf(1f, f / 0.06f, (1f - f) / 0.04f)
                    val opacity = (0.085f + depth * 0.20f) * (0.64f + 0.36f * nearWeight)
                    drawLine(
                        color = rainColor.copy(alpha = (opacity * clip * fade).coerceIn(0f, 1f)),
                        start = Offset(x, y), end = Offset(x - dx, y - len),
                        strokeWidth = (0.42f + depth * (0.48f + nearWeight * 0.24f)).dp.toPx(),
                        cap = StrokeCap.Round
                    )
                } else if (near && nearWeight > 0.02f) {
                    val p = ((cycle - fall) / (1f - fall)).coerceIn(0f, 1f)
                    val impactX = x - slope * w * ((cycle - fall) / fall)
                    val kick = (if (i % 2 == 0) 1f else -1f) + slope
                    val lift = 4f * p * (1f - p) * (2.4f + z * 2.4f).dp.toPx()
                    drawCircle(
                        color = rainColor.copy(alpha = 0.24f * fade * nearWeight * (1f - p)),
                        radius = (0.75f + p * 0.85f).dp.toPx(),
                        center = Offset(impactX + kick * p * 3.4.dp.toPx(), travel - lift)
                    )
                }
            }

            if (snow > 0.003f) {
                val rate = 0.032 + 0.090 * depth
                val progress = seedY[i] + pose.elapsed * rate
                val f = (progress - floor(progress)).toFloat()
                val flutter = sin(t * (1.1f + z * 0.9f) + seedPh[i]) +
                    0.42f * sin(t * 2.3f + seedPh[i] * 1.7f)
                val sway = flutter * (4f + 7.5f * depth).dp.toPx()
                val phase = origin + pose.east * 0.060 * depth + sway / w
                val x = (phase - floor(phase)).toFloat() * w
                val y = f * (h + 10.dp.toPx()) - 5.dp.toPx()
                val r = (0.52f + depth * 1.82f).dp.toPx()
                val edge = (minOf(x, w - x) / (r * 2f)).coerceIn(0f, 1f)
                val opacity = (0.20f + depth * 0.33f) * edge * snow * visibility
                drawCircle(color = snowColor.copy(alpha = opacity), radius = r, center = Offset(x, y))
            }
        }
    }
}

private fun fractF(value: Float): Float = value - floor(value)
