package com.vernierweather.app.ui.components

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import com.vernierweather.app.ui.theme.LocalVernierEffects
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.systemGestureExclusion
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.vernierweather.app.core.feedback.DialPhysicsController
import com.vernierweather.app.core.feedback.shortestDelta
import com.vernierweather.app.core.motion.KonghouMotionTokens
import com.vernierweather.app.ui.theme.KonghouTheme
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.sin

@OptIn(ExperimentalComposeUiApi::class)
@Composable
fun KonghouDial(
    controller: DialPhysicsController,
    periodSteps: Float,
    angleFromVisual: (Float) -> Float,
    motionEnabled: Boolean,
    dialSize: Dp = 304.dp,
    modifier: Modifier = Modifier,
    dialContentDescription: String = "",
    centerFace: @Composable BoxScope.() -> Unit
) {
    val colors = KonghouTheme.colors
    val scope = rememberCoroutineScope()

    val pressProgress by animateFloatAsState(
        targetValue = if (controller.isEngaged) 1f else 0f,
        animationSpec = if (motionEnabled) KonghouMotionTokens.DialPressSpatial else snap(),
        label = "DialPress"
    )

    val currentDialAngle = ((angleFromVisual(controller.detent.toFloat()) % 360f) + 360f) % 360f
    val derivedDialDescription = if (periodSteps == 24f) {
        "转盘当前指向 %02d:00 附近。向前一小时、向后一小时或回到此刻可调整。".format(
            kotlin.math.round(currentDialAngle / 15f).toInt() % 24
        )
    } else {
        "转盘当前刻度 ${controller.detent}。向前一小时、向后一小时或回到此刻可调整。"
    }
    val dialDescription = dialContentDescription.ifBlank { derivedDialDescription }

    val marker = remember { Path() }
    val directions = remember {
        Array(120) { i ->
            val angle = (i * 3f - 90f) * (PI.toFloat() / 180f)
            Offset(cos(angle), sin(angle))
        }
    }

    Box(
        modifier = modifier
            .size(dialSize)
            .semantics {
                contentDescription = dialDescription
                customActions = listOf(
                    CustomAccessibilityAction("向前一小时") {
                        scope.launch {
                            controller.animateToTarget(controller.detent + 1, motionEnabled)
                        }
                        true
                    },
                    CustomAccessibilityAction("向后一小时") {
                        scope.launch {
                            controller.animateToTarget(controller.detent - 1, motionEnabled)
                        }
                        true
                    },
                    CustomAccessibilityAction("回到此刻") {
                        scope.launch {
                            controller.animateToTarget(controller.nowIndex, motionEnabled)
                        }
                        true
                    }
                )
            }
            .systemGestureExclusion { coords ->
                val h = coords.size.height.toFloat()
                val w = coords.size.width.toFloat()
                val halfBand = (h * 0.28f).coerceAtMost(240f)
                Rect(0f, h * 0.5f - halfBand, w, h * 0.5f + halfBand)
            }
            .pointerInput(controller, periodSteps, motionEnabled) {
                var snapJob: Job? = null
                val touchSlopPx = viewConfiguration.touchSlop * 0.65f
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                    // R05-01: do not cancel an in-flight snap on the first down.
                    // If the radial arbitration rejects this gesture, the existing
                    // snap continues to its detent instead of leaving the needle
                    // between detents.
                    val cx = size.width * 0.5f
                    val cy = size.height * 0.5f
                    val d = size.width.toFloat()
                    val rDown = hypot(down.position.x - cx, down.position.y - cy)

                    if (rDown < d * 0.32f || rDown > d * 0.58f) return@awaitEachGesture

                    // 切向 vs 径向/垂直 slop 仲裁：仅在确认用户意图为拨动表盘时才接管事件，
                    // 允许用户在表盘顶部/底部垂直下拉刷新或滚动页面而不误触表盘
                    val radialX = (down.position.x - cx) / rDown.coerceAtLeast(1f)
                    val radialY = (down.position.y - cy) / rDown.coerceAtLeast(1f)
                    val tangX = -radialY
                    val tangY = radialX

                    var engaged = false
                    var lastTurn: Float? = null
                    var rawVal = controller.visualVal
                    var moved = false

                    fun turnAt(pos: Offset): Float? {
                        val x = pos.x - cx
                        val y = pos.y - cy
                        if (hypot(x, y) < d * 0.23f) return null
                        val rad = atan2(y, x) + (PI * 0.5).toFloat()
                        val raw = rad / (2f * PI.toFloat())
                        return ((raw % 1f) + 1f) % 1f
                    }

                    fun consumePoint(pos: Offset) {
                        val next = turnAt(pos)
                        if (next == null) {
                            lastTurn = null
                        } else {
                            if (lastTurn != null) {
                                val delta = shortestDelta(next - lastTurn!!, 1f) * periodSteps
                                if (abs(delta) > 0.001f) moved = true
                                rawVal += delta
                            }
                            lastTurn = next
                        }
                    }

                    var owner: Int? = null
                    var releaseNs: Long? = null
                    try {
                        while (true) {
                            val event = awaitPointerEvent(pass = PointerEventPass.Initial)
                            val change = event.changes.firstOrNull { it.id == down.id } ?: break
                            if (change.isConsumed && !engaged) break
                            if (!change.pressed) {
                                if (engaged) {
                                    change.consume()
                                    releaseNs = change.uptimeMillis * 1_000_000L
                                }
                                break
                            }

                            if (!engaged) {
                                val dx = change.position.x - down.position.x
                                val dy = change.position.y - down.position.y
                                val dist = hypot(dx, dy)
                                if (dist < touchSlopPx) continue

                                val tangProj = abs(dx * tangX + dy * tangY)
                                val radProj = abs(dx * radialX + dy * radialY)
                                // 明确的径向手势交还外层，避免将下拉刷新误判为拨盘。
                                if (radProj > tangProj * 1.3f) {
                                    return@awaitEachGesture
                                }

                                engaged = true
                                snapJob?.cancel()
                                owner = controller.beginPress()
                                lastTurn = turnAt(down.position)
                                rawVal = controller.visualVal
                            }

                            change.consume()
                            for (sample in change.historical) {
                                consumePoint(sample.position)
                            }
                            consumePoint(change.position)

                            if (moved) {
                                controller.updateDragRaw(rawVal, change.uptimeMillis * 1_000_000L, owner ?: break)
                            }
                        }
                    } finally {
                        val token = owner
                        val released = releaseNs
                        if (token != null && released != null) {
                            snapJob = scope.launch {
                                // A radar frame is a specific observation; never coast into another.
                                controller.release(token, released, motionEnabled, allowCoast = periodSteps == 24f)
                            }
                        } else if (token != null) {
                            controller.cancelPress(token)
                        }
                    }
                }
            },
        contentAlignment = Alignment.Center
    ) {
        Canvas(
            modifier = Modifier
                .fillMaxSize()
                .graphicsLayer {
                    val s = 1f - 0.018f * pressProgress
                    scaleX = s
                    scaleY = s
                }
        ) {
            val cx = size.width * 0.5f
            val cy = size.height * 0.5f
            val unit = size.minDimension / 360f
            val needleDeg = ((angleFromVisual(controller.visualVal) % 360f) + 360f) % 360f
            val p = pressProgress.coerceIn(0f, 1f)
            val sp = p * p * (3f - 2f * p)
            val midPulse = controller.midnightPulse.coerceIn(0f, 1f)
            val nowPulse = controller.nowAnchorPulse.coerceIn(0f, 1f)
            val signalOrange = if (colors.isDark) Color(0xFFFF5A36) else Color(0xFFD9462F)

            // 1. 按压下沉接触阴影
            if (sp > 0.01f) {
                val shadowAlpha = (if (colors.isDark) 0.28f else 0.14f) * sp
                drawCircle(
                    brush = Brush.radialGradient(
                        0.70f to Color.Transparent,
                        0.74f to colors.ink.copy(alpha = shadowAlpha),
                        0.80f to Color.Transparent,
                        center = Offset(cx, cy),
                        radius = 172f * unit
                    ),
                    radius = 172f * unit,
                    center = Offset(cx, cy)
                )
            }

            // 2a. 指针方位光学镜面高光追踪（28° 极细微顺向内圈微光）
            run {
                val rimR = 126.5f * unit
                val arcAlpha = (if (colors.isDark) 0.24f else 0.16f) + 0.18f * sp
                drawArc(
                    color = (if (colors.isDark) Color.White else colors.ink).copy(alpha = arcAlpha),
                    startAngle = needleDeg - 90f - 14f,
                    sweepAngle = 28f,
                    useCenter = false,
                    topLeft = Offset(cx - rimR, cy - rimR),
                    size = Size(rimR * 2f, rimR * 2f),
                    style = Stroke(width = (1.15f + 0.45f * sp) * unit, cap = StrokeCap.Round)
                )
            }

            // 2. 内环基准线 + 归零「此刻」双拍锁定弧
            drawCircle(
                color = colors.rim.copy(alpha = 0.18f + 0.18f * sp),
                radius = 126.5f * unit,
                center = Offset(cx, cy),
                style = Stroke(width = (0.75f + 0.25f * sp) * unit)
            )

            if (nowPulse > 0.01f) {
                val s1 = sin(nowPulse * PI.toFloat())
                val s2 = sin(nowPulse * 2f * PI.toFloat())
                val beat = (s1 * s1 + 0.55f * s2 * s2).coerceIn(0f, 1f)
                val arcR = 126.5f * unit
                val halfSweep = 14f + 4f * (1f - nowPulse)
                drawArc(
                    color = signalOrange.copy(alpha = (if (colors.isDark) 0.92f else 0.85f) * beat),
                    startAngle = needleDeg - 90f - halfSweep,
                    sweepAngle = halfSweep * 2f,
                    useCenter = false,
                    topLeft = Offset(cx - arcR, cy - arcR),
                    size = Size(arcR * 2f, arcR * 2f),
                    style = Stroke(width = (1.8f + 1.2f * beat) * unit, cap = StrokeCap.Round)
                )
            }

            // 3. 120 根高精度外圈刻度 + Gestalt 磁吸梯度 + 邻近 3-5 根信号橙微染
            val sigma = 11.5f + 9.0f * sp
            val twoSigmaSq = 2f * sigma * sigma
            val twoTintSigmaSq = 2f * 4.2f * 4.2f
            val tintCap = if (colors.isDark) 0.68f else 0.58f
            val outerR = 160f * unit

            for (i in 0 until 120) {
                val tickDeg = i * 3f
                val dDeg = abs(shortestDelta(tickDeg - needleDeg, 360f))
                val weight = if (dDeg < 68f) exp(-(dDeg * dDeg) / twoSigmaSq) else 0f

                val isMajor = i % 30 == 0
                val isMiddle = i % 5 == 0
                val baseInner = when {
                    isMajor -> 136f
                    isMiddle -> 145f
                    else -> 151f
                }
                val baseAlpha = when {
                    isMajor -> 0.94f
                    isMiddle -> 0.68f
                    else -> 0.44f
                }
                val baseWidth = when {
                    isMajor -> 2.6f
                    isMiddle -> 1.8f
                    else -> 1.4f
                }

                val midFactor = when (i) {
                    0 -> midPulse
                    1, 119 -> midPulse * 0.45f
                    else -> 0f
                }
                val tintWeight = if (sp > 0.01f && dDeg < 14f) {
                    val shifted = max(0f, dDeg - 4.8f)
                    exp(-(shifted * shifted) / twoTintSigmaSq)
                } else 0f
                val orangeMix = max(tintWeight * sp * tintCap, midFactor).coerceIn(0f, 1f)

                val alpha = (baseAlpha + (0.98f - baseAlpha) * weight * (0.38f + 0.62f * sp) + 0.18f * orangeMix).coerceIn(0f, 1f)
                val strokeW = (baseWidth + (0.32f + 0.68f * sp) * weight + 1.2f * midFactor) * unit
                val innerR = (baseInner - (1.2f + 3.6f * sp) * weight - 4.5f * midFactor) * unit

                val cosA = directions[i].x
                val sinA = directions[i].y
                val tickColor = if (orangeMix > 0.01f) lerp(colors.rim, signalOrange, orangeMix) else colors.rim

                drawLine(
                    color = tickColor.copy(alpha = alpha),
                    start = Offset(cx + cosA * innerR, cy + sinA * innerR),
                    end = Offset(cx + cosA * outerR, cy + sinA * outerR),
                    strokeWidth = strokeW,
                    cap = StrokeCap.Round
                )
            }

            if (midPulse > 0.01f) {
                val pulseR = (136f + 34f * (1f - midPulse)) * unit
                drawArc(
                    color = signalOrange.copy(alpha = 0.36f * midPulse),
                    startAngle = -100f,
                    sweepAngle = 20f,
                    useCenter = false,
                    topLeft = Offset(cx - pulseR, cy - pulseR),
                    size = Size(pulseR * 2f, pulseR * 2f),
                    style = Stroke(width = (2.2f * midPulse) * unit, cap = StrokeCap.Round)
                )
            }

            // A separate radial track keeps all 120 ticks visible, even at midnight.
            rotate(degrees = needleDeg, pivot = Offset(cx, cy)) {
                val needleMix = max(sp, max(midPulse * 0.65f, nowPulse * 0.55f))
                val halfWidth = (3.1f + 0.8f * sp) * unit
                val tipY = cy - 164f * unit
                val crownY = cy - (177f + sp) * unit
                marker.reset()
                marker.moveTo(cx - halfWidth, crownY)
                marker.lineTo(cx + halfWidth, crownY)
                marker.lineTo(cx, tipY)
                marker.close()
                drawPath(marker, lerp(colors.ink, signalOrange, needleMix))
                drawCircle(signalOrange, radius = 0.95f * unit, center = Offset(cx, tipY - 3f * unit))
            }
        }

        Box(
            modifier = Modifier
                .size(dialSize * 0.68f)
                .graphicsLayer {
                    val sc = 1f - 0.012f * pressProgress
                    scaleX = sc
                    scaleY = sc
                },
            contentAlignment = Alignment.Center
        ) {
            centerFace()
            SphericalOpticalLensOverlay(
                pressProgress = { pressProgress },
                dialAngleDeg = { angleFromVisual(controller.visualVal) },
                isDark = colors.isDark,
                modifier = Modifier.fillMaxSize()
            )
        }
    }
}

private class OpticalLensCache {
    var cachedRadius: Float = -1f
    var cachedIsDark: Boolean? = null

    val clipPath = android.graphics.Path()
    val sheenPaint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
        style = android.graphics.Paint.Style.FILL
    }
    val outerRimPaint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
        style = android.graphics.Paint.Style.STROKE
    }
    val innerGroovePaint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
        style = android.graphics.Paint.Style.STROKE
    }

    fun ensureBuilt(cx: Float, cy: Float, radius: Float, rimPx: Float, isDark: Boolean) {
        if (cachedRadius == radius && cachedIsDark == isDark) return
        cachedRadius = radius
        cachedIsDark = isDark

        clipPath.reset()
        clipPath.addCircle(cx, cy, radius, android.graphics.Path.Direction.CW)

        // 极克制的 45° 精密光学平面玻璃微光带（彻底告别廉价塑料球大白斑与粗白弧）
        sheenPaint.shader = android.graphics.LinearGradient(
            cx - radius, cy - radius, cx + radius * 0.55f, cy + radius * 0.55f,
            intArrayOf(
                Color.White.withAlphaArgb(if (isDark) 0.065f else 0.16f),
                Color.White.withAlphaArgb(if (isDark) 0.018f else 0.045f),
                0x00000000
            ),
            floatArrayOf(0f, 0.42f, 1f),
            android.graphics.Shader.TileMode.CLAMP
        )

        outerRimPaint.strokeWidth = rimPx
        outerRimPaint.shader = android.graphics.LinearGradient(
            cx - radius, cy - radius, cx + radius, cy + radius,
            intArrayOf(
                Color.White.withAlphaArgb(if (isDark) 0.28f else 0.62f),
                Color.White.withAlphaArgb(if (isDark) 0.08f else 0.14f),
                Color.White.withAlphaArgb(if (isDark) 0.16f else 0.34f)
            ),
            floatArrayOf(0f, 0.52f, 1f),
            android.graphics.Shader.TileMode.CLAMP
        )

        innerGroovePaint.strokeWidth = rimPx
        innerGroovePaint.color = Color.Black.withAlphaArgb(if (isDark) 0.24f else 0.08f)
    }
}

@Composable
private fun SphericalOpticalLensOverlay(
    pressProgress: () -> Float,
    dialAngleDeg: () -> Float,
    isDark: Boolean,
    modifier: Modifier = Modifier
) {
    val glass = LocalVernierEffects.current.glassLevel.amount
    if (glass <= 0f) return
    val cache = remember { OpticalLensCache() }
    Canvas(modifier = modifier) {
        val cx = size.width * 0.5f
        val cy = size.height * 0.5f
        val radius = size.minDimension * 0.5f
        if (radius <= 1f) return@Canvas

        cache.ensureBuilt(cx, cy, radius, rimPx = 1.dp.toPx(), isDark = isDark)
        val rad = dialAngleDeg() * (PI.toFloat() / 180f)
        val shiftX = cos(rad) * 0.014f * radius
        val shiftY = sin(rad) * 0.014f * radius

        drawIntoCanvas { canvas ->
            val native = canvas.nativeCanvas
            native.save()
            native.clipPath(cache.clipPath)
            native.save()
            native.translate(shiftX, shiftY)
            cache.sheenPaint.alpha = ((210f + 45f * pressProgress()) * glass).toInt().coerceIn(0, 255)
            native.drawCircle(cx, cy, radius, cache.sheenPaint)
            native.restore()
            native.drawCircle(cx, cy, radius - 0.6.dp.toPx(), cache.outerRimPaint)
            native.drawCircle(cx, cy, radius - 1.6.dp.toPx(), cache.innerGroovePaint)
            native.restore()
        }
    }
}
