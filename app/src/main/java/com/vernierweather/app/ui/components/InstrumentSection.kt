package com.vernierweather.app.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.vernierweather.app.ui.theme.KonghouTheme
import kotlin.math.floor

/**
 * 图 2 平面仪器节（WeatherInstrumentSection）。
 *
 * 与 WeatherSectionCard 的 25.dp 圆角浮动卡彻底区分：
 * - 无填充（透明）、无投影、无模糊、无圆角（0）
 * - 仅一条横向 0.5.dp 发丝线分隔上一个仪器段，段间距由调用方 LazyColumn 20.dp 统一提供
 * - 内容头沿用 AtmosphericPanel.SectionSilkscreenHeader 的字号/色值（标题 12sp / meta 11sp）
 * - 数值行由 WeatherInstrumentCell 用空洞 25–26pt 传感器字号 + 微刻度 + 注记组成四层仪器格
 * 本组件仅是外壳，不接管内部业务排版：timeline / hourly / instruments 的内部头保持原调用，
 * conditions / advice 的标题从内部 Text 提升为此处 title，视觉与图 2 对齐且不重复。
 */
@Composable
fun WeatherInstrumentSection(
    title: String? = null,
    meta: String = "",
    modifier: Modifier = Modifier,
    content: @Composable ColumnScope.() -> Unit
) {
    val colors = KonghouTheme.colors
    Column(modifier = modifier.fillMaxWidth()) {
        // 段间发丝分隔线：发丝 0.5pt，hairline 26% alpha（深浅色一致），仅作分隔不承载文字
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(0.5.dp)
                .background(colors.hairline)
        )
        Spacer(modifier = Modifier.height(12.dp))
        if (title != null) {
            WeatherInstrumentHeader(title = title, meta = meta)
        }
        Column(content = content)
    }
}

@Composable
internal fun WeatherInstrumentHeader(title: String, meta: String) {
    val colors = KonghouTheme.colors
    Row(
        modifier = Modifier.fillMaxWidth().padding(bottom = 12.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = title,
            fontSize = 12.sp,
            fontWeight = FontWeight.SemiBold,
            letterSpacing = 0.6.sp,
            color = colors.ink.copy(alpha = 0.78f)
        )
        if (meta.isNotEmpty()) {
            Text(
                text = meta,
                style = KonghouTheme.tabularNumberStyle.copy(
                    fontSize = 11.sp,
                    color = colors.sub.copy(alpha = 0.85f)
                )
            )
        }
    }
}

/**
 * 微刻度尺（复用 AtmosphericPanel.MicroTickRangeStrip 几何）：
 * pitch 4.0dp / active 1.5dp / base 1.0dp / active 半高 6dp / inactive 半高 3dp /
 * 当前位加高 19dp 全高（半高 9.5dp、宽 2dp）。fraction 0..1 决定已激活刻度与加高标记位置。
 */
@Composable
fun WeatherMicroScale(
    fraction: Float,
    modifier: Modifier = Modifier
) {
    val colors = KonghouTheme.colors
    val frac = fraction.coerceIn(0f, 1f)
    Canvas(modifier = modifier.fillMaxWidth().height(19.dp)) {
        val pitch = 4.dp.toPx()
        val actW = 1.5.dp.toPx()
        val baseW = 1.0.dp.toPx()
        val count = floor((size.width - actW) / pitch).toInt() + 1
        if (count < 2) return@Canvas
        val usedW = (count - 1) * pitch + actW
        val offX = (size.width - usedW) * 0.5f
        val cy = size.height * 0.5f
        val markerX = offX + actW * 0.5f + frac * (count - 1) * pitch
        val activeIdx = (frac * (count - 1)).toInt()
        for (i in 0 until count) {
            val x = offX + actW * 0.5f + i * pitch
            val isActive = i <= activeIdx
            val halfH = if (isActive) 6.dp.toPx() else 3.dp.toPx()
            // 加高标记位留空，只画加高刻度（与 MicroTickRangeStrip 的 moat 一致）
            if (i == activeIdx) continue
            drawLine(
                color = colors.ink.copy(alpha = if (isActive) 0.72f else 0.16f),
                start = Offset(x, cy - halfH),
                end = Offset(x, cy + halfH),
                strokeWidth = if (isActive) actW else baseW,
                cap = StrokeCap.Butt
            )
        }
        drawLine(
            color = colors.ink,
            start = Offset(markerX, cy - 9.5.dp.toPx()),
            end = Offset(markerX, cy + 9.5.dp.toPx()),
            strokeWidth = 2.dp.toPx(),
            cap = StrokeCap.Butt
        )
    }
}

/**
 * 四层仪器格（与 AtmosphericPanel.SensorCell 同构，用于天气详情三格）：
 * 头（标题 + 子标） / 点阵值（空洞 25–26pt） / 微刻度 / 注记。
 * unit 为空时不渲染，否则 11sp 次级字在数值基线附近。
 */
@Composable
fun WeatherInstrumentCell(
    title: String,
    subTag: String,
    value: String,
    unit: String,
    note: String,
    fraction: Float,
    modifier: Modifier = Modifier
) {
    val colors = KonghouTheme.colors
    Column(modifier = modifier) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = title,
                fontSize = 11.sp,
                color = colors.sub,
                maxLines = 1,
                softWrap = false
            )
            if (subTag.isNotEmpty()) {
                Text(
                    text = subTag,
                    style = TextStyle(
                        fontFamily = FontFamily.Monospace,
                        fontSize = 10.sp,
                        color = colors.sub.copy(alpha = 0.78f)
                    ),
                    maxLines = 1,
                    softWrap = false
                )
            }
        }
        Spacer(modifier = Modifier.height(7.dp))
        Row(
            verticalAlignment = Alignment.Bottom,
            horizontalArrangement = Arrangement.spacedBy(5.dp),
            modifier = Modifier.fillMaxWidth()
        ) {
            Text(
                text = value,
                style = KonghouTheme.typography.sensorValueStyle.copy(
                    fontSize = 26.sp,
                    lineHeight = 30.sp,
                    color = colors.ink
                ),
                maxLines = 1,
                softWrap = false,
                overflow = TextOverflow.Ellipsis
            )
            if (unit.isNotEmpty()) {
                Text(
                    text = unit,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Medium,
                    color = colors.sub,
                    maxLines = 1,
                    softWrap = false,
                    modifier = Modifier.padding(bottom = 2.dp)
                )
            }
        }
        Spacer(modifier = Modifier.height(11.dp))
        WeatherMicroScale(fraction = fraction)
        Spacer(modifier = Modifier.height(7.dp))
        Text(
            text = note,
            fontSize = 11.sp,
            color = colors.sub.copy(alpha = 0.88f),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}
