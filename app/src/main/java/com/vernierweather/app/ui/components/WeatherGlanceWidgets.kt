package com.vernierweather.app.ui.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.ui.draw.drawBehind
import com.vernierweather.app.ui.theme.LocalVernierEffects
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.vernierweather.app.domain.model.AirQualitySnapshot
import com.vernierweather.app.domain.model.HourlyWeatherSlot
import com.vernierweather.app.domain.model.TempUnit
import com.vernierweather.app.domain.model.WmoWeatherMapper
import com.vernierweather.app.ui.theme.KonghouTheme
import java.util.Locale
import kotlin.math.ln
import kotlin.math.max

private enum class AdviceIconType { DRESS, UMBRELLA, UV, AIR }

/**
 * 4 维日常出行直觉标签条（Vernier v6.0 零浮岛齐边发丝线 + 4 枚 12dp 精密单色矢量微图标）
 */
@Composable
fun DailyAdviceStrip(
    activeSlot: HourlyWeatherSlot,
    upcoming12: List<HourlyWeatherSlot>,
    airQuality: AirQualitySnapshot?,
    accentColor: Color,
    modifier: Modifier = Modifier
) {
    val colors = KonghouTheme.colors
    val feelC = activeSlot.apparentTempC
    val dressText = when {
        feelC <= 5.0 -> "羽绒厚衣"
        feelC <= 13.0 -> "防风外套"
        feelC <= 20.0 -> "薄外套"
        feelC <= 26.0 -> "长袖单衣"
        else -> "轻薄透气"
    }

    val maxProb12 = upcoming12.maxOfOrNull { it.precipProbPercent } ?: activeSlot.precipProbPercent
    val maxMm12 = upcoming12.maxOfOrNull { it.precipMm } ?: activeSlot.precipMm
    val needUmbrella = maxProb12 >= 35 || maxMm12 >= 0.2
    val umbrellaText = when {
        maxMm12 >= 4.0 -> "必带雨具"
        needUmbrella -> "建议带伞"
        else -> "无需带伞"
    }

    val maxUv = max(activeSlot.uvIndex, upcoming12.take(6).maxOfOrNull { it.uvIndex } ?: 0.0)
    val uvAlert = maxUv >= 6.0
    val uvText = when {
        maxUv >= 8.0 -> "严密防晒"
        maxUv >= 5.0 -> "注意防晒"
        maxUv >= 3.0 -> "适度防晒"
        else -> "紫外线弱"
    }

    val aqiVal = airQuality?.usAqi
    val aqiAlert = (aqiVal ?: 0) > 100
    val aqiText = if (aqiVal != null) "${WmoWeatherMapper.aqiLabelZh(aqiVal)} $aqiVal" else "待同步"

    Column(
        modifier = modifier.fillMaxWidth().padding(top = 10.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            AdviceChip(AdviceIconType.DRESS, "穿衣", dressText, false, accentColor, Modifier.weight(1f))
            AdviceChip(AdviceIconType.UMBRELLA, "带伞", umbrellaText, needUmbrella, accentColor, Modifier.weight(1f))
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            AdviceChip(AdviceIconType.UV, "防晒", uvText, uvAlert, accentColor, Modifier.weight(1f))
            AdviceChip(AdviceIconType.AIR, "空气", aqiText, aqiAlert, colors.signalAccent, Modifier.weight(1f))
        }
    }
}

@Composable
private fun AdviceMicroIcon(
    type: AdviceIconType,
    tint: Color,
    modifier: Modifier = Modifier
) {
    Canvas(modifier = modifier.size(12.dp)) {
        val u = size.minDimension / 24f
        val sw = 1.5f * u
        val stroke = Stroke(width = sw, cap = StrokeCap.Round, join = StrokeJoin.Round)
        when (type) {
            AdviceIconType.DRESS -> {
                val coat = Path().apply {
                    moveTo(8.5f * u, 4.8f * u)
                    lineTo(5.2f * u, 7.2f * u)
                    lineTo(6.8f * u, 10.2f * u)
                    lineTo(8.4f * u, 9.2f * u)
                    lineTo(8.4f * u, 19.2f * u)
                    lineTo(15.6f * u, 19.2f * u)
                    lineTo(15.6f * u, 9.2f * u)
                    lineTo(17.2f * u, 10.2f * u)
                    lineTo(18.8f * u, 7.2f * u)
                    lineTo(15.5f * u, 4.8f * u)
                }
                drawPath(coat, color = tint, style = stroke)
                drawArc(
                    color = tint,
                    startAngle = 0f,
                    sweepAngle = 180f,
                    useCenter = false,
                    topLeft = Offset(9.6f * u, 2.8f * u),
                    size = Size(4.8f * u, 4.0f * u),
                    style = stroke
                )
            }
            AdviceIconType.UMBRELLA -> {
                val canopy = Path().apply {
                    arcTo(
                        rect = Rect(4.2f * u, 4.4f * u, 19.8f * u, 20.0f * u),
                        startAngleDegrees = 180f,
                        sweepAngleDegrees = 180f,
                        forceMoveTo = true
                    )
                    close()
                }
                drawPath(canopy, color = tint, style = stroke)
                drawLine(tint, Offset(12f * u, 12.2f * u), Offset(12f * u, 18.2f * u), sw, StrokeCap.Round)
                drawArc(
                    color = tint,
                    startAngle = 0f,
                    sweepAngle = 180f,
                    useCenter = false,
                    topLeft = Offset(8.2f * u, 16.3f * u),
                    size = Size(3.8f * u, 3.8f * u),
                    style = stroke
                )
            }
            AdviceIconType.UV -> {
                drawArc(
                    color = tint,
                    startAngle = 180f,
                    sweepAngle = 180f,
                    useCenter = false,
                    topLeft = Offset(7.5f * u, 10.3f * u),
                    size = Size(9.0f * u, 9.0f * u),
                    style = stroke
                )
                drawLine(tint, Offset(4.2f * u, 17.6f * u), Offset(19.8f * u, 17.6f * u), sw, StrokeCap.Round)
                drawLine(tint, Offset(12f * u, 5.4f * u), Offset(12f * u, 7.4f * u), sw, StrokeCap.Round)
                drawLine(tint, Offset(6.4f * u, 8.2f * u), Offset(7.8f * u, 9.6f * u), sw, StrokeCap.Round)
                drawLine(tint, Offset(17.6f * u, 8.2f * u), Offset(16.2f * u, 9.6f * u), sw, StrokeCap.Round)
            }
            AdviceIconType.AIR -> {
                drawLine(tint, Offset(4.2f * u, 9.2f * u), Offset(14.6f * u, 9.2f * u), sw, StrokeCap.Round)
                drawArc(
                    color = tint,
                    startAngle = 90f,
                    sweepAngle = -235f,
                    useCenter = false,
                    topLeft = Offset(12.6f * u, 5.2f * u),
                    size = Size(4.0f * u, 4.0f * u),
                    style = stroke
                )
                drawLine(tint, Offset(4.2f * u, 13.2f * u), Offset(17.6f * u, 13.2f * u), sw, StrokeCap.Round)
                drawArc(
                    color = tint,
                    startAngle = -90f,
                    sweepAngle = 235f,
                    useCenter = false,
                    topLeft = Offset(15.6f * u, 13.2f * u),
                    size = Size(4.0f * u, 4.0f * u),
                    style = stroke
                )
                drawCircle(tint, radius = 1.15f * u, center = Offset(7.4f * u, 17.2f * u))
            }
        }
    }
}

@Composable
private fun AdviceChip(
    iconType: AdviceIconType,
    label: String,
    value: String,
    highlight: Boolean,
    highlightColor: Color,
    modifier: Modifier = Modifier
) {
    val colors = KonghouTheme.colors
    Column(
        modifier = modifier.clip(RoundedCornerShape(12.dp)).background(colors.stripWell).border(0.5.dp, if (highlight) highlightColor.copy(alpha = 0.35f) else colors.hairline, RoundedCornerShape(12.dp)).padding(horizontal = 3.dp, vertical = 9.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(3.dp)
        ) {
            AdviceMicroIcon(type = iconType, tint = if (highlight) highlightColor else colors.sub)
            Text(text = label, fontSize = 10.sp, color = colors.sub)
        }
        Spacer(modifier = Modifier.height(3.dp))
        Text(
            text = value,
            fontSize = 12.sp,
            fontWeight = if (highlight) FontWeight.SemiBold else FontWeight.Medium,
            color = colors.ink,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

/**
 * 未来 24 小时逐时速览带（Vernier v6.0 零浮岛开放式无框列，仅选中列轻洗底 + 14dp×2dp 信号橙底部指示条）
 */
@Composable
fun HourlyGlanceStrip(
    slots: List<HourlyWeatherSlot>,
    nowSlotIndex: Int,
    selectedIndex: Int,
    tempUnit: TempUnit,
    accentColor: Color,
    onSelectSlot: (Int) -> Unit,
    isScrubbing: Boolean = false,
    modifier: Modifier = Modifier
) {
    if (slots.isEmpty()) return
    val colors = KonghouTheme.colors
    val baseStart = nowSlotIndex.coerceIn(0, slots.lastIndex)
    val startIdx = when {
        selectedIndex < baseStart -> selectedIndex.coerceAtLeast(0)
        selectedIndex > baseStart + 23 -> (selectedIndex - 12).coerceIn(0, (slots.lastIndex - 23).coerceAtLeast(0))
        else -> baseStart
    }
    val endIdx = (startIdx + 23).coerceAtMost(slots.lastIndex)
    val window = remember(slots, startIdx, endIdx) { slots.subList(startIdx, endIdx + 1) }
    val listState = rememberLazyListState()

    val localSelected = selectedIndex - startIdx
    LaunchedEffect(localSelected) {
        if (localSelected in window.indices && !listState.isScrollInProgress &&
            listState.layoutInfo.visibleItemsInfo.none { it.index == localSelected }) {
            listState.scrollToItem((localSelected - 2).coerceAtLeast(0))
        }
    }

    val selectedWash = if (colors.isDark) {
        Color.White.copy(alpha = 0.12f)
    } else {
        Color(0xFF141B26).copy(alpha = 0.07f)
    }

    Column(modifier = modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(bottom = 8.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = "24 小时逐时",
                fontSize = 12.sp,
                fontWeight = FontWeight.SemiBold,
                letterSpacing = 0.6.sp,
                color = colors.ink.copy(alpha = 0.78f)
            )
            Text(
                text = "点击任意时刻同步拨盘",
                fontSize = 10.5.sp,
                color = colors.sub.copy(alpha = 0.75f)
            )
        }

        LazyRow(
            state = listState,
            horizontalArrangement = Arrangement.spacedBy(4.dp),
            contentPadding = PaddingValues(horizontal = 2.dp),
            modifier = Modifier.fillMaxWidth()
        ) {
            itemsIndexed(window, key = { _, s -> s.epochSeconds }) { offset, slot ->
                val absIdx = startIdx + offset
                val isSel = absIdx == selectedIndex
                val isNowItem = absIdx == nowSlotIndex
                val glyph = WmoWeatherMapper.toGlyphType(
                    slot.weatherCode, slot.isDay, slot.windSpeedKmh, slot.precipMm
                )
                val motion = LocalVernierEffects.current.motionEnabled
                val bgColor = animateColorAsState(
                    targetValue = if (isSel) selectedWash else Color.Transparent,
                    animationSpec = if (motion) tween(175) else snap(),
                    label = "HourlyBg"
                )

                Column(
                    modifier = Modifier
                        .width(50.dp)
                        .clip(RoundedCornerShape(10.dp))
                        .drawBehind { drawRect(bgColor.value) }
                        .clickable(enabled = !isScrubbing) { onSelectSlot(absIdx) }
                        .padding(top = 8.dp, bottom = 6.dp, start = 4.dp, end = 4.dp),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    Text(
                        text = if (isNowItem) "此刻" else slot.displayTime.substringBefore(":"),
                        style = KonghouTheme.tabularNumberStyle.copy(
                            fontSize = 11.sp,
                            fontWeight = if (isSel || isNowItem) FontWeight.Bold else FontWeight.Normal,
                            color = if (isSel) colors.ink else colors.sub
                        ),
                        maxLines = 1
                    )
                    Spacer(modifier = Modifier.height(6.dp))
                    WeatherMicroIcon(
                        type = glyph,
                        tint = if (isSel) colors.ink else colors.ink.copy(alpha = 0.82f),
                        accent = if (isSel) colors.signalAccent else colors.ink.copy(alpha = 0.85f),
                        iconSize = 18.dp
                    )
                    Spacer(modifier = Modifier.height(5.dp))
                    Text(
                        text = "${WmoWeatherMapper.formatTempNumber(slot.tempC, tempUnit)}°",
                        style = KonghouTheme.tabularNumberStyle.copy(
                            fontSize = 13.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = colors.ink
                        ),
                        maxLines = 1
                    )
                    Spacer(modifier = Modifier.height(2.dp))
                    Text(
                        text = if (slot.precipProbPercent >= 20) "${slot.precipProbPercent}%" else "",
                        style = KonghouTheme.tabularNumberStyle.copy(
                            fontSize = 9.5.sp,
                            fontWeight = FontWeight.Medium,
                            color = accentColor.copy(alpha = 0.90f)
                        ),
                        maxLines = 1
                    )
                    Spacer(modifier = Modifier.height(4.dp))
                    Box(
                        modifier = Modifier
                            .width(14.dp)
                            .height(2.dp)
                            .clip(RoundedCornerShape(1.dp))
                            .background(if (isSel) colors.signalAccent else Color.Transparent)
                    )
                }
            }
        }
    }
}

/**
 * 未来 12 小时降水节奏条（Vernier v6.0 零浮岛上下 0.5dp 发丝线，晴天占 0 空间）
 */
@Composable
fun PrecipRhythmCard(
    slots: List<HourlyWeatherSlot>,
    nowSlotIndex: Int,
    selectedIndex: Int,
    accentColor: Color,
    onSelectSlot: (Int) -> Unit,
    isScrubbing: Boolean = false,
    modifier: Modifier = Modifier
) {
    if (slots.isEmpty()) return
    val startIdx = nowSlotIndex.coerceIn(0, slots.lastIndex)
    val next12 = remember(slots, startIdx) {
        slots.subList(startIdx, (startIdx + 12).coerceAtMost(slots.size))
    }
    val hasRainRisk = remember(next12) {
        next12.any { it.precipProbPercent >= 30 || it.precipMm >= 0.1 }
    }

    val motion = LocalVernierEffects.current.motionEnabled
    AnimatedVisibility(
        visible = hasRainRisk,
        enter = if (!motion) androidx.compose.animation.EnterTransition.None else expandVertically(spring(0.84f, Spring.StiffnessMediumLow)) + fadeIn(),
        exit = if (!motion) androidx.compose.animation.ExitTransition.None else shrinkVertically() + fadeOut(),
        modifier = modifier
    ) {
        val colors = KonghouTheme.colors
        val totalMm = remember(next12) { next12.sumOf { it.precipMm } }
        val firstWet = remember(next12) { next12.firstOrNull { it.precipMm >= 0.1 || it.precipProbPercent >= 35 } }
        val lastWet = remember(next12) { next12.lastOrNull { it.precipMm >= 0.1 || it.precipProbPercent >= 35 } }

        val headline = remember(next12, totalMm, firstWet, lastWet) {
            val sumTag = if (totalMm >= 0.1) " · 累计 ${"%.1f".format(Locale.US, totalMm)} mm" else ""
            when {
                firstWet == null -> "未来 12 小时局部零星降水风险$sumTag"
                firstWet == next12.first() && lastWet != null && lastWet != next12.last() ->
                    "正在降水，预计 ${lastWet.displayTime} 后趋停$sumTag"
                firstWet == next12.first() -> "未来数小时持续有降水$sumTag"
                else -> "${firstWet.displayTime} 前后起雨$sumTag"
            }
        }

        WeatherSectionCard {
            val colors = KonghouTheme.colors
            Column(modifier = Modifier.fillMaxWidth()) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = headline,
                        style = KonghouTheme.tabularNumberStyle.copy(
                            fontSize = 12.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = colors.ink
                        ),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f)
                    )
                }

                Spacer(modifier = Modifier.height(10.dp))

                Canvas(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(44.dp)
                        .pointerInput(next12, startIdx, isScrubbing) {
                            detectTapGestures { offset ->
                                // M2: while tape/dial owns a held gesture, ignore taps here
                                if (isScrubbing) return@detectTapGestures
                                val n = next12.size.coerceAtLeast(1)
                                val idx = (offset.x / (size.width.toFloat() / n)).toInt().coerceIn(0, n - 1)
                                onSelectSlot(startIdx + idx)
                            }
                        }
                ) {
                    val n = next12.size.coerceAtLeast(1)
                    val step = size.width / n
                    val barW = 5.dp.toPx()
                    val baseY = size.height - 2.dp.toPx()
                    val maxH = size.height - 6.dp.toPx()

                    drawLine(
                        color = colors.hairline,
                        start = Offset(0f, baseY),
                        end = Offset(size.width, baseY),
                        strokeWidth = 0.75.dp.toPx()
                    )

                    next12.forEachIndexed { i, slot ->
                        val cx = step * (i + 0.5f)
                        val isSel = (startIdx + i) == selectedIndex
                        val norm = if (slot.precipMm >= 0.1) {
                            (0.22f + (ln(1.0 + slot.precipMm) / ln(16.0)).toFloat() * 0.78f).coerceIn(0.22f, 1f)
                        } else {
                            ((slot.precipProbPercent / 100f) * 0.45f).coerceIn(0.05f, 0.45f)
                        }
                        val bh = maxH * norm
                        val barAlpha = when {
                            isSel -> 1f
                            slot.precipMm >= 8.0 -> 0.95f
                            slot.precipMm >= 2.5 -> 0.72f
                            slot.precipMm >= 0.1 -> 0.48f
                            else -> 0.25f
                        }
                        val col = if (isSel) colors.signalAccent else accentColor.copy(alpha = barAlpha)
                        drawRoundRect(
                            color = col,
                            topLeft = Offset(cx - barW * 0.5f, baseY - bh),
                            size = Size(barW, bh),
                            cornerRadius = CornerRadius(2.5.dp.toPx(), 2.5.dp.toPx())
                        )
                    }
                }

                Spacer(modifier = Modifier.height(4.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    listOf(0, 3, 6, 9, next12.lastIndex).distinct().forEach { idx ->
                        val s = next12.getOrNull(idx) ?: return@forEach
                        Text(
                            text = if (idx == 0) "此刻" else s.displayTime,
                            style = KonghouTheme.tabularNumberStyle.copy(fontSize = 10.sp, color = colors.sub),
                            modifier = Modifier.clickable(enabled = !isScrubbing) { onSelectSlot(startIdx + idx) }
                        )
                    }
                }
            }
        }
    }
}
