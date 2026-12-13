package com.vernierweather.app.ui.components

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.systemGestureExclusion
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.vernierweather.app.core.feedback.DialPhysicsController
import com.vernierweather.app.core.motion.KonghouMotionTokens
import com.vernierweather.app.core.motion.horizontalFadingEdge
import com.vernierweather.app.core.motion.instrumentPressScale
import com.vernierweather.app.domain.model.HourlyWeatherSlot
import com.vernierweather.app.ui.theme.KonghouTheme
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.roundToInt

@Composable
fun MultiDayTimeTape(
    slots: List<HourlyWeatherSlot>,
    nowSlotIndex: Int,
    selectedIndex: Int,
    controller: DialPhysicsController,
    motionEnabled: Boolean,
    onReturnNow: () -> Unit,
    instrumentNote: String = "",
    isAlertNote: Boolean = false,
    modifier: Modifier = Modifier,
    onPointerHeld: (Boolean) -> Unit = {}
) {
    if (slots.isEmpty()) return
    val colors = KonghouTheme.colors
    val textMeasurer = rememberTextMeasurer(cacheSize = 48)

    var isPointerHeld by remember(controller) { mutableStateOf(false) }
    val engagedOrHeld = controller.isEngaged || isPointerHeld

    val tapePressP by animateFloatAsState(
        targetValue = if (engagedOrHeld) 1f else 0f,
        animationSpec = if (motionEnabled) KonghouMotionTokens.DialPressSpatial else snap(),
        label = "TapePressP"
    )
    val tapeNeedleColor by animateColorAsState(
        targetValue = if (engagedOrHeld) colors.signalAccent else colors.ink,
        animationSpec = if (motionEnabled) KonghouMotionTokens.ColorEffects else snap(),
        label = "TapeNeedleColor"
    )
    val scope = rememberCoroutineScope()
    val pointerHeld by rememberUpdatedState(onPointerHeld)
    val currentSlot = slots.getOrElse(selectedIndex) { slots.first() }
    val isNow = selectedIndex == nowSlotIndex
    val animateLabels = motionEnabled && !engagedOrHeld
    val returnAlpha by animateFloatAsState(
        targetValue = if (isNow) 0f else 1f,
        animationSpec = if (motionEnabled) KonghouMotionTokens.FastEffects else snap(),
        label = "ReturnPillAlpha"
    )

    val modeLabel = when {
        isNow -> "此刻"
        currentSlot.dayOffset < 0 -> "昨日 · 回看"
        currentSlot.dayOffset == 0 && selectedIndex < nowSlotIndex -> "今日 · 回看"
        currentSlot.dayOffset == 0 -> "今日 · 预报"
        currentSlot.dayOffset == 1 -> "明日 · 预报"
        else -> "后日 · 预报"
    }

    val returnLabel = when {
        selectedIndex > nowSlotIndex -> "← 此刻"
        else -> "此刻 →"
    }

    val minT = remember(slots) { slots.minOfOrNull { it.tempC } ?: 10.0 }
    val maxT = remember(slots) { slots.maxOfOrNull { it.tempC } ?: 25.0 }
    val spanT = (maxT - minT).coerceAtLeast(1.0)
    val returnInteraction = remember { MutableInteractionSource() }

    Column(
        modifier = modifier
            .fillMaxWidth()
            .semantics {
                contentDescription = "${currentSlot.displayTime}，$modeLabel"
                customActions = listOf(
                    CustomAccessibilityAction("向后 1 小时") {
                        val next = (selectedIndex + 1).coerceAtMost(slots.lastIndex)
                        scope.launch { controller.animateToTarget(next, motionEnabled) }
                        true
                    },
                    CustomAccessibilityAction("向前 1 小时") {
                        val prev = (selectedIndex - 1).coerceAtLeast(0)
                        scope.launch { controller.animateToTarget(prev, motionEnabled) }
                        true
                    },
                    CustomAccessibilityAction("回到此刻") {
                        onReturnNow()
                        true
                    }
                )
            }
    ) {
        Spacer(modifier = Modifier.height(10.dp))

        // 固定 18dp 占位行，彻底消除 instrumentNote 显隐切换造成的布局高度跳变
        val hasNote = instrumentNote.isNotEmpty()
        val dotColor by animateColorAsState(
            targetValue = if (isAlertNote) colors.signalAccent else colors.sub.copy(alpha = 0.55f),
            animationSpec = if (animateLabels) KonghouMotionTokens.ColorEffects else snap(),
            label = "NoteDotColor"
        )
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(18.dp)
                .graphicsLayer { alpha = if (hasNote) 1f else 0f }
                .then(if (!hasNote) Modifier.clearAndSetSemantics {} else Modifier),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Box(
                modifier = Modifier
                    .size(4.5.dp)
                    .clip(CircleShape)
                    .background(dotColor)
            )
            AnimatedContent(
                targetState = instrumentNote,
                transitionSpec = {
                    if (animateLabels) {
                        (fadeIn(tween(120)) + slideInVertically(tween(120)) { it / 5 })
                            .togetherWith(fadeOut(tween(85)))
                    } else {
                        EnterTransition.None togetherWith ExitTransition.None
                    }
                },
                label = "NoteTextMorph",
                modifier = Modifier.weight(1f)
            ) { note ->
                Text(
                    text = note,
                    fontSize = 11.5.sp,
                    color = colors.sub,
                    maxLines = 1,
                    softWrap = false,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
        Spacer(modifier = Modifier.height(12.dp))

        // 2. 时刻读数 + 模式标签 + 渐隐复位胶囊
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Text(
                    text = currentSlot.displayTime,
                    style = KonghouTheme.tabularNumberStyle.copy(
                        fontSize = 18.sp,
                        fontWeight = FontWeight.Bold,
                        color = colors.ink
                    ),
                    maxLines = 1,
                    softWrap = false
                )
                AnimatedContent(
                    targetState = modeLabel,
                    transitionSpec = {
                        if (animateLabels) {
                            (fadeIn(tween(120)) + slideInVertically(tween(120)) { it / 6 })
                                .togetherWith(fadeOut(tween(85)))
                        } else {
                            EnterTransition.None togetherWith ExitTransition.None
                        }
                    },
                    label = "ModeLabelMorph"
                ) { lbl ->
                    Text(
                        text = lbl,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Medium,
                        color = colors.sub,
                        maxLines = 1,
                        softWrap = false
                    )
                }
            }

            Box(
                modifier = Modifier
                    .graphicsLayer { alpha = returnAlpha }
                    .instrumentPressScale(returnInteraction, enabled = !isNow && motionEnabled)
                    .clip(CircleShape)
                    .border(0.5.dp, colors.hairline, CircleShape)
                    .clickable(
                        interactionSource = returnInteraction,
                        indication = null,
                        enabled = !isNow,
                        onClick = onReturnNow
                    )
                    .padding(horizontal = 10.dp, vertical = 4.dp)
            ) {
                Text(
                    text = returnLabel,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = colors.ink,
                    maxLines = 1,
                    softWrap = false
                )
            }
        }

        // 3. 120Hz 连续滑动温度柱与底部连续位移时间刻度
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(68.dp)
                .systemGestureExclusion()
                .horizontalFadingEdge(0.12f)
                .pointerInput(controller, slots.size, motionEnabled) {
                    var snapJob: Job? = null
                    val touchSlopPx = viewConfiguration.touchSlop
                    val pitchPx = (size.width / 8.2f).coerceAtLeast(36f)

                    awaitEachGesture {
                        val down = awaitFirstDown(requireUnconsumed = false)
                        // R05-01: do not cancel an in-flight snap on the first down.
                        // A pure vertical rejection can leave the existing snap
                        // running to its detent; horizontal lock below performs the
                        // required cancellation immediately before taking control.
                        // Tap handling after pointer-up may still supersede the old
                        // target by launching a new animation.
                        val startPos = down.position
                        var lockedHorizontal = false
                        var originVal = controller.visualVal

                        var pressRevision: Int? = null
                        var handedOff = false
                        // M2: pointer ownership starts at horizontal lock, together with
                        // beginPress, so color change and freeze stay in sync. A plain
                        // press without horizontal intent does not mark held.
                        var heldOwned = false
                        try {
                            while (true) {
                                val event = awaitPointerEvent()
                                val change = event.changes.firstOrNull { it.id == down.id } ?: break
                                if (change.isConsumed && !lockedHorizontal) break
                                if (!change.pressed) {
                                    if (!lockedHorizontal) {
                                        val tapTravel = (change.position - startPos).getDistance()
                                        val heldMs = change.uptimeMillis - down.uptimeMillis
                                        if (tapTravel >= touchSlopPx || heldMs >= viewConfiguration.longPressTimeoutMillis) break
                                        val tapDelta = (change.position.x - size.width * 0.5f) / pitchPx
                                        val target = (controller.visualVal + tapDelta).roundToInt()
                                            .coerceIn(0, slots.lastIndex)
                                        snapJob?.cancel()
                                        snapJob = scope.launch {
                                            controller.animateToTarget(target, motionEnabled)
                                        }
                                    } else {
                                        val owner = pressRevision ?: break
                                        val up = change.uptimeMillis * 1_000_000L
                                        handedOff = true
                                        snapJob?.cancel()
                                        snapJob = scope.launch {
                                            controller.release(owner, up, motionEnabled, allowCoast = true)
                                        }
                                    }
                                    change.consume()
                                    break
                                }

                                val dx = change.position.x - startPos.x
                                val dy = change.position.y - startPos.y
                                if (!lockedHorizontal) {
                                    // M1: restore strict horizontal/vertical arbitration
                                    // (matches long-press timeline verdict): horizontal
                                    // must clearly dominate, otherwise vertical scroll
                                    // keeps priority on diagonal drags.
                                    if (abs(dx) > touchSlopPx && abs(dx) > abs(dy) * 2.0f) {
                                        lockedHorizontal = true
                                        snapJob?.cancel()
                                        pressRevision = controller.beginPress()
                                        heldOwned = true
                                        isPointerHeld = true
                                        pointerHeld(true)
                                        originVal = controller.visualVal
                                        change.consume()
                                    } else if (abs(dy) > touchSlopPx && abs(dy) > abs(dx) * 1.4f) {
                                        return@awaitEachGesture
                                    }
                                }
                                if (lockedHorizontal) {
                                    change.consume()
                                    val raw = originVal - dx / pitchPx
                                    controller.updateDragRaw(raw, change.uptimeMillis * 1_000_000L, pressRevision ?: break)
                                } else {
                                    val settled = awaitPointerEvent(PointerEventPass.Final)
                                    if (settled.changes.any { it.id == down.id && it.isConsumed }) break
                                }
                            }
                        } finally {
                            if (!handedOff) pressRevision?.let(controller::cancelPress)
                            if (heldOwned) {
                                isPointerHeld = false
                                pointerHeld(false)
                            }
                        }
                    }
                }
        ) {
            val baseLabelStyle = remember(colors.sub) {
                KonghouTheme.tabularNumberStyle.copy(fontSize = 10.5.sp, fontWeight = FontWeight.Normal)
            }
            val boldLabelStyle = remember(colors.ink) {
                KonghouTheme.tabularNumberStyle.copy(fontSize = 10.5.sp, fontWeight = FontWeight.Bold)
            }

            Canvas(modifier = Modifier.fillMaxWidth().height(68.dp)) {
                val centerX = size.width * 0.5f
                val pitch = (size.width / 8.2f).coerceAtLeast(36f)
                val vPos = controller.visualVal
                val barBottom = 45.dp.toPx()
                val maxBarH = 29.dp.toPx()
                val minBarH = 7.dp.toPx()

                val visibleHalf = (size.width / pitch * 0.65f)
                val startStep = floor((vPos - visibleHalf) * 4f).toInt().coerceAtLeast(0)
                val endStep = ((vPos + visibleHalf) * 4f).toInt().coerceAtMost((slots.size - 1) * 4)

                for (step in startStep..endStep) {
                    val slotPos = step / 4f
                    val x = centerX + (slotPos - vPos) * pitch
                    if (x < -8f || x > size.width + 8f) continue

                    val k = floor(slotPos).toInt().coerceIn(0, slots.lastIndex)
                    val kNext = (k + 1).coerceAtMost(slots.lastIndex)
                    val frac = slotPos - k
                    val temp = slots[k].tempC + (slots[kNext].tempC - slots[k].tempC) * frac
                    val norm = ((temp - minT) / spanT).toFloat().coerceIn(0f, 1f)
                    val h = minBarH + maxBarH * norm

                    val isHourTick = step % 4 == 0
                    val isMidnight = isHourTick && slots[k].localHour == 0
                    val rainProb = slots[k].precipProbPercent ?: 0
                    val hasRain = rainProb >= 30

                    val barAlpha = when {
                        isMidnight -> 0.88f
                        hasRain -> 0.82f
                        isHourTick -> 0.52f
                        else -> 0.36f
                    }
                    val strokeW = when {
                        isMidnight -> 2.0.dp.toPx()
                        hasRain && isHourTick -> 1.9.dp.toPx()
                        else -> 1.4.dp.toPx()
                    }

                    drawLine(
                        color = colors.ink.copy(alpha = barAlpha),
                        start = Offset(x, barBottom),
                        end = Offset(x, barBottom - h),
                        strokeWidth = strokeW,
                        cap = StrokeCap.Round
                    )

                    if (isHourTick && hasRain) {
                        drawCircle(
                            color = colors.ink.copy(alpha = 0.90f),
                            radius = 2.0.dp.toPx(),
                            center = Offset(x, barBottom - h - 4.5.dp.toPx())
                        )
                    }

                    if (isHourTick && k == nowSlotIndex) {
                        val tri = Path().apply {
                            moveTo(x, barBottom + 3.dp.toPx())
                            lineTo(x - 3.dp.toPx(), barBottom + 7.5.dp.toPx())
                            lineTo(x + 3.dp.toPx(), barBottom + 7.5.dp.toPx())
                            close()
                        }
                        drawPath(tri, color = colors.signalAccent.copy(alpha = 0.90f))
                    }
                }

                val startIdx = floor(vPos - visibleHalf).toInt().coerceAtLeast(0)
                val endIdx = ceil(vPos + visibleHalf).toInt().coerceAtMost(slots.lastIndex)
                val labelTopY = barBottom + 8.dp.toPx()
                for (k in startIdx..endIdx) {
                    val slot = slots[k]
                    val isMidnight = slot.localHour == 0
                    val showTick = isMidnight || (slot.localHour % 2 == 0)
                    if (!showTick) continue

                    val x = centerX + (k - vPos) * pitch
                    if (x < -28f || x > size.width + 28f) continue

                    val label = when {
                        isMidnight && slot.dayOffset == 1 -> "明日"
                        isMidnight && slot.dayOffset == 2 -> "后日"
                        isMidnight && slot.dayOffset > 2 -> "+${slot.dayOffset}日"
                        else -> slot.displayTime
                    }
                    val dist = abs(k - vPos).coerceIn(0f, 1.2f) / 1.2f
                    val col = if (isMidnight) colors.ink else lerp(colors.ink, colors.sub, dist)
                    // Stable glyph metrics; do not change weight or measure a new style
                    // halfway across a tick. Surface color and edge falloff are draw-only.
                    val style = if (isMidnight) boldLabelStyle else baseLabelStyle
                    val measured = textMeasurer.measure(label, style)
                    val fade = (minOf(x, size.width - x) / (pitch * 0.72f)).coerceIn(0f, 1f)
                    if (fade > 0f) drawText(
                        textLayoutResult = measured,
                        color = col.copy(alpha = col.alpha * fade),
                        topLeft = Offset(x - measured.size.width * 0.5f, labelTopY)
                    )
                }

                val needleW = (2.1f + 0.7f * tapePressP).dp.toPx()
                drawLine(
                    color = tapeNeedleColor,
                    start = Offset(centerX, barBottom + 2.dp.toPx()),
                    end = Offset(centerX, 6.dp.toPx()),
                    strokeWidth = needleW,
                    cap = StrokeCap.Round
                )
            }
        }
        Spacer(modifier = Modifier.height(10.dp))
    }
}
