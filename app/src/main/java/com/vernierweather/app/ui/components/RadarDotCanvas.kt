package com.vernierweather.app.ui.components

import android.graphics.Bitmap
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.withFrameMillis
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.vernierweather.app.domain.model.RadarFrameSample
import com.vernierweather.app.ui.theme.KonghouTheme
import kotlinx.coroutines.isActive
import kotlin.math.PI
import kotlin.math.atan2
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.hypot
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * 圆形地理底图 + 点阵降水雷达内屏（v3.1 高图底分离 + 60/120fps 帧间插值版）：
 * - 底图柔和退场（日 0.36 / 夜 0.30），绝不与回波灰阶撞色
 * - 3 层高分离回波渲染：半透明雨带轮廓衬底 -> 反色隔离晕 -> 连续渐变高对比主点；暴雨核心（>=0.72）叠博朗信号橙内核
 * - 零 GC 帧间双线性时间插值（读取 visualFramePos() 浮点帧位混合相邻两帧），回放与拖动如云带真实流淌
 */
@Composable
fun RadarDotCanvas(
    frames: List<RadarFrameSample>,
    visualFramePos: () -> Float,
    basemap: Bitmap? = null,
    isLoading: Boolean = false,
    motionEnabled: Boolean = true,
    modifier: Modifier = Modifier
) {
    val colors = KonghouTheme.colors
    val band0 = if (colors.isDark) Color(0xFF9A9A9A) else Color(0xFF585858)
    val band1 = if (colors.isDark) Color(0xFFC2C2C2) else Color(0xFF343434)
    val band2 = if (colors.isDark) Color(0xFFE6E6E6) else Color(0xFF181818)
    val band3 = if (colors.isDark) Color(0xFFFFFFFF) else Color(0xFF0A0A0A)
    val signalOrange = colors.signalAccent

    val basemapImg = remember(basemap) {
        basemap?.takeIf { !it.isRecycled }?.asImageBitmap()
    }

    val isClearSky = remember(frames) {
        frames.isNotEmpty() && frames.all { f -> (f.intensities.maxOrNull() ?: 0f) < 0.12f }
    }
    val clockMs = remember { mutableLongStateOf(0L) }

    LaunchedEffect(motionEnabled, isClearSky, isLoading) {
        if (!motionEnabled || (!isClearSky && !isLoading)) return@LaunchedEffect
        while (isActive) {
            withFrameMillis { ms -> clockMs.longValue = ms }
        }
    }

    val clipCircle = remember { Path() }
    val ringSpecs = remember { listOf(25f to true, 50f to true, 100f to false) }

    Box(modifier = modifier.fillMaxSize()) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            val cx = size.width * 0.5f
            val cy = size.height * 0.5f
            val radius = size.minDimension * 0.5f
            val nowMs = clockMs.longValue

            val maxIdx = (frames.lastIndex).coerceAtLeast(0)
            val pos = visualFramePos().coerceIn(0f, maxIdx.toFloat())
            val i0 = floor(pos).toInt().coerceIn(0, maxIdx)
            val i1 = ceil(pos).toInt().coerceIn(0, maxIdx)
            val frac = (pos - i0).coerceIn(0f, 1f)
            val f0 = frames.getOrNull(i0)
            val f1 = frames.getOrNull(i1)
            val g0 = f0?.intensities
            val g1 = f1?.intensities
            val rMaxKm = (f0?.maxRadiusKm ?: 120f).coerceIn(45f, 160f)

            // 1. 表盘基底
            drawCircle(
                brush = Brush.radialGradient(
                    0f to colors.dialFaceHigh,
                    1f to colors.dialFaceLow,
                    center = Offset(size.width * 0.42f, size.height * 0.30f),
                    radius = size.minDimension * 0.72f
                ),
                radius = radius,
                center = Offset(cx, cy)
            )

            // 2. 退让式极简黑白地理底图（0.90R 像素对齐，日 0.36 / 夜 0.30，不与回波抢视觉）
            if (basemapImg != null) {
                clipCircle.reset()
                clipCircle.addOval(Rect(cx - radius * 0.96f, cy - radius * 0.96f, cx + radius * 0.96f, cy + radius * 0.96f))
                clipPath(clipCircle) {
                    val mapHalf = radius * 0.90f
                    val dstLeft = (cx - mapHalf).roundToInt()
                    val dstTop = (cy - mapHalf).roundToInt()
                    val dstSize = (mapHalf * 2f).roundToInt().coerceAtLeast(1)
                    drawImage(
                        image = basemapImg,
                        dstOffset = IntOffset(dstLeft, dstTop),
                        dstSize = IntSize(dstSize, dstSize),
                        alpha = if (colors.isDark) 0.36f else 0.42f
                    )
                    drawCircle(
                        brush = Brush.radialGradient(
                            0.0f to Color.Transparent,
                            0.80f to Color.Transparent,
                            0.94f to colors.dialFaceLow.copy(alpha = 0.88f),
                            1.0f to colors.dialFaceLow,
                            center = Offset(cx, cy),
                            radius = radius
                        ),
                        radius = radius,
                        center = Offset(cx, cy)
                    )
                }
            }

            // 3. 提清后的物理测距环（1.dp，日夜强光均清晰）
            val dash = PathEffect.dashPathEffect(floatArrayOf(2.5.dp.toPx(), 3.dp.toPx()))
            ringSpecs.forEach { (km, dashed) ->
                val ringFrac = (km / rMaxKm) * 0.90f
                if (ringFrac in 0.08f..0.94f) {
                    drawCircle(
                        color = colors.rim.copy(alpha = if (dashed) 0.44f else 0.56f),
                        radius = radius * ringFrac,
                        center = Offset(cx, cy),
                        style = Stroke(width = 0.95.dp.toPx(), pathEffect = if (dashed) dash else null)
                    )
                }
            }

            // 4. 外缘方位刻度
            for (deg in 0 until 360 step 30) {
                val rad = (deg - 90f) * (PI.toFloat() / 180f)
                val len = if (deg % 90 == 0) 5.5.dp.toPx() else 2.5.dp.toPx()
                drawLine(
                    color = colors.rim.copy(alpha = if (deg % 90 == 0) 0.52f else 0.22f),
                    start = Offset(cx + cos(rad) * (radius - len), cy + sin(rad) * (radius - len)),
                    end = Offset(cx + cos(rad) * radius, cy + sin(rad) * radius),
                    strokeWidth = 0.95.dp.toPx()
                )
            }

            // 5. 30×30 零 GC 帧间插值 + 3 层高分离回波渲染
            val cellSpan = (radius * 1.80f) / 30f
            val startX = cx - radius * 0.90f + cellSpan * 0.5f
            val startY = cy - radius * 0.90f + cellSpan * 0.5f
            val sweepAngle = ((nowMs % 9000L) / 9000f) * (2f * PI.toFloat())
            val trailRad = 0.48f
            val haloPad = 1.0.dp.toPx()
            val haloColor = colors.dialFaceHigh.copy(alpha = if (colors.isDark) 0.68f else 0.76f)

            for (gy in 0 until 30) {
                val py = startY + gy * cellSpan
                for (gx in 0 until 30) {
                    val px = startX + gx * cellSpan
                    val dx = px - cx
                    val dy = py - cy
                    if (hypot(dx, dy) > radius * 0.88f) continue

                    val idx = gy * 30 + gx
                    val v0 = if (g0 != null && g0.size == 900) g0[idx] else 0f
                    val v1 = if (g1 != null && g1.size == 900) g1[idx] else v0
                    val v = v0 + (v1 - v0) * frac

                    if (v < 0.11f) {
                        var baseAlpha = if (basemapImg != null) 0.04f else 0.075f
                        if ((isClearSky || isLoading) && motionEnabled) {
                            var a = atan2(dy, dx)
                            if (a < 0f) a += 2f * PI.toFloat()
                            var diff = sweepAngle - a
                            if (diff < 0f) diff += 2f * PI.toFloat()
                            if (diff < trailRad) {
                                val k = 1f - diff / trailRad
                                baseAlpha += 0.16f * k * k
                            }
                        }
                        drawCircle(
                            color = colors.ink.copy(alpha = baseAlpha),
                            radius = cellSpan * 0.105f,
                            center = Offset(px, py)
                        )
                    } else {
                        val fadeIn = ((v - 0.11f) / 0.06f).coerceIn(0f, 1f)
                        val dotColor = when {
                            v < 0.30f -> lerp(band0, band1, ((v - 0.11f) / 0.19f).coerceIn(0f, 1f))
                            v < 0.55f -> lerp(band1, band2, ((v - 0.30f) / 0.25f).coerceIn(0f, 1f))
                            else -> lerp(band2, band3, ((v - 0.55f) / 0.25f).coerceIn(0f, 1f))
                        }

                        // 层 A：半透明雨带衬底，让成片雨区连贯可辨
                        drawCircle(
                            color = dotColor.copy(alpha = (0.08f + v * 0.11f) * fadeIn),
                            radius = cellSpan * 0.74f,
                            center = Offset(px, py)
                        )

                        if (v >= 0.72f) {
                            // 暴雨最高阶：反色微框 + 黑白实心方点 + 博朗信号橙双核
                            val half = cellSpan * 0.40f
                            drawRect(
                                color = haloColor.copy(alpha = haloColor.alpha * fadeIn),
                                topLeft = Offset(px - half - haloPad * 0.7f, py - half - haloPad * 0.7f),
                                size = Size((half + haloPad * 0.7f) * 2f, (half + haloPad * 0.7f) * 2f)
                            )
                            drawRect(
                                color = dotColor.copy(alpha = 0.96f * fadeIn),
                                topLeft = Offset(px - half, py - half),
                                size = Size(half * 2f, half * 2f)
                            )
                            val coreHalf = half * 0.48f
                            drawRect(
                                color = signalOrange.copy(alpha = 0.95f * fadeIn),
                                topLeft = Offset(px - coreHalf, py - coreHalf),
                                size = Size(coreHalf * 2f, coreHalf * 2f)
                            )
                        } else {
                            val dotR = (0.28f + v * 0.36f) * cellSpan * 0.78f
                            // 层 B：反色隔离晕，彻底把点阵从海岸线/水系中托起
                            drawCircle(
                                color = haloColor.copy(alpha = haloColor.alpha * fadeIn),
                                radius = dotR + haloPad,
                                center = Offset(px, py)
                            )
                            // 层 C：高对比主回波点
                            drawCircle(
                                color = dotColor.copy(alpha = (0.82f + v * 0.16f).coerceIn(0f, 0.98f) * fadeIn),
                                radius = dotR,
                                center = Offset(px, py)
                            )
                        }
                    }
                }
            }

            // 6. 城市中心准星 + 极小信号橙中心定位点
            val gap = 3.dp.toPx()
            val arm = 7.dp.toPx()
            val crossColor = colors.ink.copy(alpha = 0.72f)
            drawLine(crossColor, Offset(cx - arm, cy), Offset(cx - gap, cy), 1.15.dp.toPx())
            drawLine(crossColor, Offset(cx + gap, cy), Offset(cx + arm, cy), 1.15.dp.toPx())
            drawLine(crossColor, Offset(cx, cy - arm), Offset(cx, cy - gap), 1.15.dp.toPx())
            drawLine(crossColor, Offset(cx, cy + gap), Offset(cx, cy + arm), 1.15.dp.toPx())
            drawCircle(
                color = signalOrange,
                radius = 1.8.dp.toPx(),
                center = Offset(cx, cy)
            )

            // 7. 表盘内圈细描边
            drawCircle(
                color = colors.hairline,
                radius = radius - 0.5f,
                center = Offset(cx, cy),
                style = Stroke(width = 1.dp.toPx())
            )
        }

        // 提清后的四向方位微标 N / E / S / W（配轻柔微底防与底图相融）
        val badgeBg = colors.dialFaceLow.copy(alpha = 0.68f)
        CompassBadge("N", colors.ink.copy(alpha = 0.85f), badgeBg, Modifier.align(Alignment.TopCenter).padding(top = 5.dp))
        CompassBadge("S", colors.ink.copy(alpha = 0.62f), badgeBg, Modifier.align(Alignment.BottomCenter).padding(bottom = 5.dp))
        CompassBadge("W", colors.ink.copy(alpha = 0.62f), badgeBg, Modifier.align(Alignment.CenterStart).padding(start = 5.dp))
        CompassBadge("E", colors.ink.copy(alpha = 0.62f), badgeBg, Modifier.align(Alignment.CenterEnd).padding(end = 5.dp))

        // 底部测距比例尺微标
        Box(
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .padding(bottom = 20.dp)
                .clip(RoundedCornerShape(4.dp))
                .background(badgeBg)
                .padding(horizontal = 4.dp, vertical = 1.dp)
        ) {
            Text(
                text = "50·100km",
                style = KonghouTheme.tabularNumberStyle.copy(
                    fontSize = 8.5.sp,
                    fontWeight = FontWeight.Medium,
                    color = colors.sub.copy(alpha = 0.88f)
                )
            )
        }
    }
}

@Composable
private fun CompassBadge(
    label: String,
    textColor: Color,
    bgColor: Color,
    modifier: Modifier = Modifier
) {
    Box(
        modifier = modifier
            .clip(RoundedCornerShape(4.dp))
            .background(bgColor)
            .padding(horizontal = 3.dp, vertical = 0.5.dp)
    ) {
        Text(
            text = label,
            style = KonghouTheme.tabularNumberStyle.copy(
                fontSize = 9.5.sp,
                fontWeight = FontWeight.Medium,
                color = textColor
            )
        )
    }
}
