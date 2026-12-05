package com.vernierweather.app.ui.components

import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.dp
import kotlin.math.abs

/**
 * Ancestor receives Main after the child. A slider, the dial, a LazyRow or a
 * vertical scroller that already consumed movement wins over page navigation.
 */
internal fun Modifier.swipeVernierTabs(enabled: Boolean, onSwipe: (Int) -> Unit): Modifier =
    pointerInput(enabled, onSwipe) {
        if (!enabled) return@pointerInput
        val threshold = 56.dp.toPx()
        val systemEdge = 24.dp.toPx()
        awaitEachGesture {
            val down = awaitFirstDown(requireUnconsumed = false)
            if (down.position.x < systemEdge || down.position.x > size.width - systemEdge) return@awaitEachGesture
            var horizontal = false
            while (true) {
                val event = awaitPointerEvent(PointerEventPass.Main)
                val change = event.changes.firstOrNull { it.id == down.id } ?: return@awaitEachGesture
                if (change.isConsumed || event.changes.any { it.id != down.id && it.pressed }) return@awaitEachGesture
                val dx = change.position.x - down.position.x
                val dy = change.position.y - down.position.y
                if (!change.pressed) {
                    if (horizontal && abs(dx) >= threshold && abs(dx) > abs(dy) * 1.35f) {
                        change.consume()
                        onSwipe(if (dx < 0f) 1 else -1)
                    }
                    return@awaitEachGesture
                }
                if (!horizontal) {
                    if (abs(dy) >= viewConfiguration.touchSlop && abs(dy) >= abs(dx)) return@awaitEachGesture
                    horizontal = abs(dx) >= viewConfiguration.touchSlop * 1.35f && abs(dx) > abs(dy) * 1.35f
                }
                if (horizontal) {
                    change.consume()
                } else {
                    val settled = awaitPointerEvent(PointerEventPass.Final)
                    if (settled.changes.any { it.id == down.id && it.isConsumed }) return@awaitEachGesture
                }
            }
        }
    }
