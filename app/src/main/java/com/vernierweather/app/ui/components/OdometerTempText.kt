package com.vernierweather.app.ui.components

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.Row
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.PlatformTextStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.sp

private class PreviousIntHolder(var value: Int)

@Composable
fun OdometerTempText(
    value: Int,
    suffix: String = "°",
    style: TextStyle,
    animateRoll: Boolean,
    modifier: Modifier = Modifier
) {
    val prevHolder = remember { PreviousIntHolder(value) }
    val trend = if (value >= prevHolder.value) 1 else -1
    SideEffect { prevHolder.value = value }

    val safeLineHeight = if (style.lineHeight.isSp && style.fontSize.isSp) {
        (style.fontSize.value * 1.12f).sp
    } else {
        style.lineHeight
    }
    val safeStyle = style.copy(
        lineHeight = safeLineHeight,
        fontFeatureSettings = "tnum",
        platformStyle = PlatformTextStyle(includeFontPadding = false)
    )

    val text = value.toString()

    Row(
        modifier = modifier,
        verticalAlignment = Alignment.Top
    ) {
        text.forEachIndexed { idx, ch ->
            val placeKey = text.lastIndex - idx
            key(placeKey) {
                AnimatedContent(
                    targetState = ch,
                    transitionSpec = {
                        if (!animateRoll) {
                            fadeIn(tween(0)).togetherWith(fadeOut(tween(0)))
                                .using(SizeTransform(clip = false) { _, _ -> snap() })
                        } else {
                            val slideSpec = spring<IntOffset>(
                                dampingRatio = Spring.DampingRatioNoBouncy,
                                stiffness = 860f
                            )
                            (slideInVertically(slideSpec) { fullH -> trend * fullH } +
                                fadeIn(tween(durationMillis = 100, delayMillis = 35)))
                                .togetherWith(
                                    slideOutVertically(slideSpec) { fullH -> -trend * fullH } +
                                        fadeOut(tween(durationMillis = 65))
                                )
                                .using(SizeTransform(clip = true))
                        }
                    },
                    label = "Digit_$placeKey"
                ) { digitChar ->
                    Text(
                        text = digitChar.toString(),
                        style = safeStyle,
                        maxLines = 1,
                        softWrap = false
                    )
                }
            }
        }
        if (suffix.isNotEmpty()) {
            Text(
                text = suffix,
                style = safeStyle,
                maxLines = 1,
                softWrap = false
            )
        }
    }
}
