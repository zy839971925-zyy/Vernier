package com.vernierweather.app.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.vernierweather.app.domain.model.WeatherGlyphType
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/**
 * 12 态精密矢量气象微图标（Dieter Rams / Braun 风格，24×24 归一化网格，1.45dp 等线宽圆端点）：
 * 在 18dp–22dp 小尺寸下依然清晰锐利，让 24h 逐时速览与 7 日预报 0.5 秒扫清晴雨雪雷雾
 */
@Composable
fun WeatherMicroIcon(
    type: WeatherGlyphType,
    tint: Color,
    accent: Color = tint,
    iconSize: Dp = 18.dp,
    modifier: Modifier = Modifier
) {
    Canvas(modifier = modifier.size(iconSize)) {
        val u = size.minDimension / 24f
        val sw = 1.45.dp.toPx()
        val stroke = Stroke(width = sw, cap = StrokeCap.Round, join = StrokeJoin.Round)

        when (type) {
            WeatherGlyphType.CLEAR_DAY -> {
                drawCircle(accent, radius = 4.2f * u, center = Offset(12f * u, 12f * u), style = stroke)
                for (i in 0 until 8) {
                    val a = i * (PI.toFloat() / 4f)
                    drawLine(
                        accent,
                        Offset(12f * u + cos(a) * 7.0f * u, 12f * u + sin(a) * 7.0f * u),
                        Offset(12f * u + cos(a) * 9.5f * u, 12f * u + sin(a) * 9.5f * u),
                        sw, StrokeCap.Round
                    )
                }
            }

            WeatherGlyphType.PARTLY_CLOUDY_DAY -> {
                drawCircle(accent, radius = 2.8f * u, center = Offset(16.5f * u, 8.2f * u), style = stroke)
                for (deg in listOf(-60f, 0f, 35f)) {
                    val a = deg * (PI.toFloat() / 180f)
                    drawLine(
                        accent,
                        Offset(16.5f * u + cos(a) * 4.8f * u, 8.2f * u + sin(a) * 4.8f * u),
                        Offset(16.5f * u + cos(a) * 6.5f * u, 8.2f * u + sin(a) * 6.5f * u),
                        sw * 0.9f, StrokeCap.Round
                    )
                }
                drawCloudOutline(u, yShift = 1.5f, color = tint, stroke = stroke)
            }

            WeatherGlyphType.OVERCAST -> {
                drawCloudOutline(u, yShift = 0.5f, color = tint, stroke = stroke)
            }

            WeatherGlyphType.FOG_HAZE -> {
                drawLine(tint, Offset(4f * u, 8f * u), Offset(16f * u, 8f * u), sw, StrokeCap.Round)
                drawLine(tint, Offset(8f * u, 12.5f * u), Offset(20f * u, 12.5f * u), sw, StrokeCap.Round)
                drawLine(tint, Offset(5f * u, 17f * u), Offset(15f * u, 17f * u), sw, StrokeCap.Round)
            }

            WeatherGlyphType.LIGHT_RAIN -> {
                drawCloudOutline(u, yShift = -2f, color = tint, stroke = stroke)
                drawLine(accent, Offset(9.5f * u, 16.5f * u), Offset(8.3f * u, 19.8f * u), sw, StrokeCap.Round)
                drawLine(accent, Offset(14.5f * u, 16.5f * u), Offset(13.3f * u, 19.8f * u), sw, StrokeCap.Round)
            }

            WeatherGlyphType.HEAVY_RAIN -> {
                drawCloudOutline(u, yShift = -2f, color = tint, stroke = stroke)
                for (x in listOf(7.8f, 12.0f, 16.2f)) {
                    drawLine(accent, Offset(x * u, 16.0f * u), Offset((x - 1.5f) * u, 20.5f * u), sw, StrokeCap.Round)
                }
            }

            WeatherGlyphType.THUNDERSTORM -> {
                drawCloudOutline(u, yShift = -2.2f, color = tint, stroke = stroke)
                val bolt = Path().apply {
                    moveTo(12.8f * u, 14.8f * u)
                    lineTo(10.0f * u, 18.2f * u)
                    lineTo(13.0f * u, 18.2f * u)
                    lineTo(10.8f * u, 21.8f * u)
                }
                drawPath(bolt, accent, style = stroke)
            }

            WeatherGlyphType.SNOW -> {
                drawCloudOutline(u, yShift = -2f, color = tint, stroke = stroke)
                drawCircle(accent, radius = 1.25f * u, center = Offset(8f * u, 17.6f * u))
                drawCircle(accent, radius = 1.25f * u, center = Offset(12f * u, 20.2f * u))
                drawCircle(accent, radius = 1.25f * u, center = Offset(16f * u, 17.6f * u))
            }

            WeatherGlyphType.SLEET -> {
                drawCloudOutline(u, yShift = -2f, color = tint, stroke = stroke)
                drawLine(accent, Offset(9.2f * u, 16.5f * u), Offset(8.0f * u, 19.8f * u), sw, StrokeCap.Round)
                drawCircle(accent, radius = 1.25f * u, center = Offset(15.0f * u, 18.4f * u))
            }

            WeatherGlyphType.WINDY_DUST -> {
                drawLine(tint, Offset(3.5f * u, 8.0f * u), Offset(17.5f * u, 8.0f * u), sw, StrokeCap.Round)
                drawLine(tint, Offset(3.5f * u, 12.2f * u), Offset(20.0f * u, 12.2f * u), sw, StrokeCap.Round)
                drawLine(tint, Offset(6.0f * u, 16.4f * u), Offset(15.5f * u, 16.4f * u), sw, StrokeCap.Round)
            }

            WeatherGlyphType.CLEAR_NIGHT -> {
                val moon = Path().apply {
                    moveTo(18.2f * u, 14.8f * u)
                    cubicTo(14.4f * u, 16.2f * u, 9.8f * u, 13.6f * u, 9.3f * u, 5.6f * u)
                    cubicTo(5.2f * u, 7.2f * u, 3.8f * u, 12.2f * u, 6.2f * u, 16.1f * u)
                    cubicTo(8.6f * u, 20.0f * u, 14.2f * u, 20.1f * u, 18.2f * u, 14.8f * u)
                    close()
                }
                drawPath(moon, accent, style = stroke)
            }

            WeatherGlyphType.CLOUDY_NIGHT -> {
                val miniMoon = Path().apply {
                    moveTo(19.6f * u, 9.6f * u)
                    cubicTo(17.5f * u, 10.2f * u, 15.2f * u, 8.8f * u, 15.2f * u, 5.2f * u)
                    cubicTo(13.6f * u, 6.2f * u, 13.4f * u, 8.8f * u, 15.0f * u, 10.2f * u)
                    cubicTo(16.4f * u, 11.4f * u, 18.4f * u, 11.0f * u, 19.6f * u, 9.6f * u)
                    close()
                }
                drawPath(miniMoon, accent, style = stroke)
                drawCloudOutline(u, yShift = 1.8f, color = tint, stroke = stroke)
            }
        }
    }
}

private fun DrawScope.drawCloudOutline(u: Float, yShift: Float, color: Color, stroke: Stroke) {
    val path = Path().apply {
        val baseY = (15.0f + yShift) * u
        moveTo(6.5f * u, baseY)
        lineTo(17.5f * u, baseY)
        arcTo(
            rect = Rect(14.8f * u, (10.2f + yShift) * u, 20.0f * u, baseY),
            startAngleDegrees = 90f,
            sweepAngleDegrees = -180f,
            forceMoveTo = false
        )
        arcTo(
            rect = Rect(7.6f * u, (6.2f + yShift) * u, 16.2f * u, (14.4f + yShift) * u),
            startAngleDegrees = 0f,
            sweepAngleDegrees = -180f,
            forceMoveTo = false
        )
        arcTo(
            rect = Rect(3.6f * u, (9.4f + yShift) * u, 9.4f * u, baseY),
            startAngleDegrees = -90f,
            sweepAngleDegrees = -180f,
            forceMoveTo = false
        )
        close()
    }
    drawPath(path, color, style = stroke)
}
