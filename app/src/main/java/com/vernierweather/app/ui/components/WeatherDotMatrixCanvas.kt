package com.vernierweather.app.ui.components

import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.content.Context
import android.os.PowerManager
import android.os.Build
import androidx.core.content.ContextCompat
import com.vernierweather.app.core.optics.AtmosphereScheduler
import com.vernierweather.app.core.optics.DisplayCadence
import android.graphics.Shader
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import com.vernierweather.app.core.matrix.DotMatrixWeatherEngine
import com.vernierweather.app.core.matrix.WeatherVisualParams
import com.vernierweather.app.ui.theme.KonghouColors
import com.vernierweather.app.ui.theme.KonghouTheme
import com.vernierweather.app.ui.theme.LocalVernierEffects
import kotlinx.coroutines.isActive
import kotlin.coroutines.coroutineContext
import kotlin.math.max
import kotlin.math.pow

/**
 * 30Hz 零 GC 光学磨砂背投暗箱缓存：仅当画布尺寸或主题配色变更时重建 Shader。
 */
private class FrostedWellCache {
    var cachedRadius: Float = -1f
    private var cachedPalette: KonghouColors? = null
    private var cachedGlass = -1f

    val basePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    val ambientCavityPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    val innerVignettePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    val bevelCastPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    val grainPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        shader = FrostedGrainTexture.shader
    }
    val hairlinePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }

    val corePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }

    fun ensureBuilt(
        cx: Float,
        cy: Float,
        radius: Float,
        strokePx: Float,
        colors: KonghouColors,
        glass: Float
    ) {
        val old = cachedPalette
        if (cachedRadius == radius && cachedGlass == glass && old != null &&
            old.isDark == colors.isDark && old.isPhysicalSky == colors.isPhysicalSky &&
            old.dialFaceHigh == colors.dialFaceHigh && old.dialFaceMid == colors.dialFaceMid &&
            old.dialFaceLow == colors.dialFaceLow && old.dotBase == colors.dotBase &&
            old.hairline == colors.hairline
        ) return
        cachedRadius = radius
        cachedPalette = colors
        cachedGlass = glass

        val isDark = colors.isDark
        val isSky = colors.isPhysicalSky

        // L1: 磨砂哑光光学基底（物理天光下半透明通透，单色模式保持实心仪器面板）
        val aHigh = when {
            isSky && isDark -> 0.42f
            isSky -> 0.36f
            isDark -> 0.94f
            else -> 0.96f
        }
        val aMid = when {
            isSky && isDark -> 0.56f
            isSky -> 0.50f
            isDark -> 0.97f
            else -> 0.98f
        }
        val aLow = when {
            isSky && isDark -> 0.68f
            isSky -> 0.64f
            else -> 1.00f
        }
        basePaint.shader = RadialGradient(
            cx - radius * 0.20f,
            cy - radius * 0.42f,
            radius * 1.44f,
            intArrayOf(
                colors.dialFaceHigh.withAlphaArgb(1f - (1f - aHigh) * glass),
                colors.dialFaceMid.withAlphaArgb(1f - (1f - aMid) * glass),
                colors.dialFaceLow.withAlphaArgb(1f - (1f - aLow) * glass)
            ),
            floatArrayOf(0f, 0.62f, 1f),
            Shader.TileMode.CLAMP
        )

        // L2a: 背投光学腔体漫射光晕
        ambientCavityPaint.shader = RadialGradient(
            cx - radius * 0.14f,
            cy - radius * 0.24f,
            radius * 0.92f,
            intArrayOf(
                (if (isDark) colors.dotBase else Color.White).withAlphaArgb(if (isDark) 0.06f else 0.20f),
                0x00000000
            ),
            floatArrayOf(0f, 1f),
            Shader.TileMode.CLAMP
        )

        // L2b: 轻盈内凹边缘微影（去除脏黑圈）
        val vigColor = if (isDark) Color.Black else Color(0xFF1E375A)
        innerVignettePaint.shader = RadialGradient(
            cx,
            cy,
            radius,
            intArrayOf(
                0x00000000,
                0x00000000,
                vigColor.withAlphaArgb(if (isDark) 0.05f else 0.02f),
                vigColor.withAlphaArgb(if (isDark) 0.16f else 0.055f)
            ),
            floatArrayOf(0f, 0.84f, 0.94f, 1f),
            Shader.TileMode.CLAMP
        )

        // L2c: 克制左上微影 + 右下内壁漫反射回光
        bevelCastPaint.shader = LinearGradient(
            cx - radius * 0.70f,
            cy - radius * 0.70f,
            cx + radius * 0.70f,
            cy + radius * 0.70f,
            intArrayOf(
                vigColor.withAlphaArgb(if (isDark) 0.12f else 0.04f),
                0x00000000,
                0x00000000,
                Color.White.withAlphaArgb(if (isDark) 0.08f else 0.32f)
            ),
            floatArrayOf(0f, 0.20f, 0.80f, 1f),
            Shader.TileMode.CLAMP
        )

        // L3: 磨砂玻璃微粒纹理透明度
        grainPaint.alpha = if (isDark) 14 else 11

        hairlinePaint.color = colors.hairline.toArgb()
        hairlinePaint.strokeWidth = strokePx

        val dot = colors.dotBase
        corePaint.color = dot.toArgb()
    }
}

private class LedPointBatches(capacity: Int) {
    private val levels = 12
    private val points = Array(levels) { FloatArray(capacity * 2) }
    private val sizes = IntArray(levels)
    private val widths = Array(2) { theme ->
        FloatArray(levels) { level ->
            val l = (level + 0.5f) / levels
            if (theme == 1) 2f * (0.110f + 0.275f * l.pow(0.8184f))
            else 2f * (0.105f + 0.255f * l.pow(0.8296f))
        }
    }
    private val opacities = Array(2) { theme ->
        IntArray(levels) { level ->
            val l = (level + 0.5f) / levels
            if (theme == 1) ((0.06f + 0.94f * l.pow(1.4256f)) * 255f).toInt()
            else ((0.08f + 0.90f * l.pow(1.281f)) * 255f).toInt()
        }
    }
    val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        strokeCap = Paint.Cap.ROUND
    }

    fun draw(
        canvas: android.graphics.Canvas,
        engine: DotMatrixWeatherEngine,
        cx: Float,
        cy: Float,
        radius: Float,
        pitch: Float,
        isDark: Boolean,
        showBloom: Boolean
    ) {
        sizes.fill(0)
        val floor = if (isDark) 0.12f else 0.14f
        val scale = levels / (1f - floor)
        for (i in 0 until engine.count) {
            val light = engine.currentL[i]
            if (light <= floor) continue
            val level = ((light - floor) * scale).toInt().coerceAtMost(levels - 1)
            val bucket = points[level]
            val offset = sizes[level]
            bucket[offset] = cx + engine.ux[i] * radius
            bucket[offset + 1] = cy + engine.vy[i] * radius
            sizes[level] = offset + 2
        }
        val theme = if (isDark) 1 else 0
        // Round-capped point batches keep opaque cores and the soft halo in a few hardware Canvas submissions.
        if (showBloom) {
            for (level in 5 until levels) {
                if (sizes[level] == 0) continue
                paint.alpha = if (isDark) 22 else 12
                paint.strokeWidth = widths[theme][level] * pitch * 1.8f
                canvas.drawPoints(points[level], 0, sizes[level], paint)
            }
        }
        for (level in 0 until levels) {
            if (sizes[level] == 0) continue
            paint.alpha = opacities[theme][level]
            paint.strokeWidth = widths[theme][level] * pitch
            canvas.drawPoints(points[level], 0, sizes[level], paint)
        }
    }
}

/**
 * 30Hz 零 GC 光学磨砂背投像素点阵天气屏（Vernier v5.1）：
 * - 融合磨砂玻璃光学暗箱（L1–L3）、低噪底格（L4）、背投像素漫射光晕（L5）与正 Gamma 锐利像素核心（L6）
 */
@Composable
fun WeatherDotMatrixCanvas(
    params: WeatherVisualParams,
    flowDir: Int,
    motionEnabled: Boolean,
    isScrubbing: Boolean,
    modifier: Modifier = Modifier,
    pauseMotion: Boolean = false,
    allowThunderFlash: Boolean = true
) {
    val colors = KonghouTheme.colors
    val glass = LocalVernierEffects.current.glassLevel.amount
    val engine = remember { DotMatrixWeatherEngine() }
    val frameTimeSec = remember { mutableFloatStateOf(0f) }
    val renderGeneration = remember { androidx.compose.runtime.mutableIntStateOf(0) }
    val latestParams = rememberUpdatedState(params)
    val latestScrubbing = rememberUpdatedState(isScrubbing)
    val systemMotionOff = systemAnimationsDisabled()

    // R09-01: stop frame callbacks when the app is no longer visible/resumed or
    // in system power-save mode. The canvas still draws the last evaluated frame.
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val powerManager = remember(context) {
        runCatching { context.getSystemService(Context.POWER_SERVICE) as? PowerManager }.getOrNull()
    }
    var isPowerSaveMode by remember(powerManager) {
        mutableStateOf(powerManager?.isPowerSaveMode == true)
    }
    ObserveVernierPowerMode(powerManager) { isPowerSaveMode = it }
    var isResumed by remember(lifecycleOwner) {
        mutableStateOf(lifecycleOwner.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED))
    }
    DisposableEffect(lifecycleOwner, powerManager) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_RESUME -> {
                    isResumed = true
                    isPowerSaveMode = powerManager?.isPowerSaveMode == true
                }
                Lifecycle.Event.ON_PAUSE, Lifecycle.Event.ON_STOP -> isResumed = false
                else -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }
    var thermal by remember { androidx.compose.runtime.mutableIntStateOf(AtmosphereScheduler.currentThermalStatus(context)) }
    DisposableEffect(context, powerManager) {
        val listener = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q && powerManager != null) {
            PowerManager.OnThermalStatusChangedListener { thermal = it }.also {
                runCatching { powerManager.addThermalStatusListener(ContextCompat.getMainExecutor(context), it) }
            }
        } else null
        onDispose {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q && listener != null && powerManager != null) {
                runCatching { powerManager.removeThermalStatusListener(listener) }
            }
        }
    }
    val hardPaused = pauseMotion || !isResumed || isPowerSaveMode || thermal >= 4
    val flashRestricted = params.type == com.vernierweather.app.domain.model.WeatherGlyphType.THUNDERSTORM && !allowThunderFlash

    val wellCache = remember { FrostedWellCache() }
    val ledPoints = remember(engine) { LedPointBatches(engine.count) }
    val emptyPath = remember { Path() }
    val lastBuiltSize = remember { mutableFloatStateOf(-1f) }
    val lastBuiltDark = remember { mutableStateOf<Boolean?>(null) }

    val animationAllowed = motionEnabled && !systemMotionOff && !flashRestricted
    val runMotion = animationAllowed && !hardPaused
    val interval = if (thermal >= 3) 50_000_000L else 33_333_333L
    LaunchedEffect(params, flowDir, animationAllowed) {
        // Pausing a visible scene alone must retain the current LED snapshot.
        engine.setWeatherType(params.type, flowDir, animate = runMotion)
        engine.evaluateFrame(params, timeSec = frameTimeSec.floatValue, motionEnabled = runMotion)
        renderGeneration.intValue++
    }

    LaunchedEffect(runMotion, interval) {
        if (!runMotion) return@LaunchedEffect
        val cadence = DisplayCadence(interval)
        while (isActive) {
            withFrameNanos { now ->
                val dt = cadence.elapsed(now).toFloat()
                if (dt > 0f) {
                    val input = latestParams.value
                    val time = frameTimeSec.floatValue + dt
                    engine.advance(dt, input, fastMode = latestScrubbing.value)
                    engine.evaluateFrame(input, timeSec = time, motionEnabled = true)
                    frameTimeSec.floatValue = time
                    renderGeneration.intValue++
                }
            }
        }
    }

    // The matrix is a decorative rendering of the dial state; the parent dial
    // exposes the actual TalkBack description and navigation actions.
    Canvas(modifier = modifier.fillMaxSize().clearAndSetSemantics {}) {
        // Observe the published frame without evaluating the weather engine during drawing.
        renderGeneration.intValue
        val cx = size.width * 0.5f
        val cy = size.height * 0.5f
        val radius = size.minDimension * 0.5f
        if (radius <= 1f) return@Canvas

        val isDark = colors.isDark
        wellCache.ensureBuilt(cx, cy, radius, strokePx = 1.dp.toPx(), colors = colors, glass = glass)

        val matrixR = radius * 0.88f
        val pitch = engine.stepNorm * matrixR

        if (lastBuiltSize.floatValue != matrixR || lastBuiltDark.value != isDark) {
            lastBuiltSize.floatValue = matrixR
            lastBuiltDark.value = isDark
            emptyPath.reset()
            // 压低未点亮底孔存在感，拉开前景与底板分离度
            val baseDotR = pitch * if (isDark) 0.082f else 0.076f
            for (i in 0 until engine.count) {
                emptyPath.addCircle(
                    cx + engine.ux[i] * matrixR,
                    cy + engine.vy[i] * matrixR,
                    baseDotR,
                    Path.Direction.CW
                )
            }
        }


        drawIntoCanvas { canvas ->
            val native = canvas.nativeCanvas

            // L1–L3: 磨砂背投暗箱基底 + 内凹倒角阴影 + 确定性磨砂微粒
            native.drawCircle(cx, cy, radius, wellCache.basePaint)
            if (glass > 0f) {
                native.drawCircle(cx, cy, radius, wellCache.ambientCavityPaint)
                native.drawCircle(cx, cy, radius, wellCache.innerVignettePaint)
                native.drawCircle(cx, cy, radius, wellCache.bevelCastPaint)
                native.drawCircle(cx, cy, radius, wellCache.grainPaint)
            }
            native.drawCircle(cx, cy, radius - 0.5f, wellCache.hairlinePaint)

            // L4: 低噪底格微孔阵列
            val corePaint = wellCache.corePaint
            corePaint.alpha = if (isDark) 14 else 16
            native.drawPath(emptyPath, corePaint)

            ledPoints.paint.color = colors.dotBase.toArgb()
            ledPoints.draw(
                native, engine, cx, cy, matrixR, pitch, isDark,
                runMotion && thermal < 2 && !latestScrubbing.value
            )
        }
    }
}
