package com.vernierweather.app.core.motion

import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.SpringSpec
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.InteractionSource
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.semantics.Role

/**
 * 基于 Material 3 Expressive / Standard Motion Physics 与 Apple Fluid Interfaces 标定的精密仪器动效令牌：
 * - Effects（透明度/颜色/点阵亮度）严格临界阻尼 dampingRatio = 1.0f，绝不过冲闪烁
 * - Spatial（按压/吸附/位移）保持克制硬朗阻尼（0.9f..1.0f），拒绝果冻弹跳
 */
object KonghouMotionTokens {
    val FastEffects: SpringSpec<Float> = spring(dampingRatio = 1.0f, stiffness = 3800f)
    val DefaultEffects: SpringSpec<Float> = spring(dampingRatio = 1.0f, stiffness = 1600f)
    val ColorEffects: SpringSpec<Color> = spring(dampingRatio = 1.0f, stiffness = 1600f)
    val SlowEffects: SpringSpec<Float> = spring(dampingRatio = 1.0f, stiffness = 800f)

    val PressSpatial: SpringSpec<Float> = spring(dampingRatio = 1.0f, stiffness = 1600f)
    val DialPressSpatial: SpringSpec<Float> = spring(dampingRatio = 1.0f, stiffness = 900f)
    val DetentSpatial: SpringSpec<Float> = spring(dampingRatio = Spring.DampingRatioNoBouncy, stiffness = 900f)
    val TabSpatial: SpringSpec<Float> = spring(dampingRatio = 0.92f, stiffness = 1400f)
}

/**
 * 按压变化由 graphicsLayer 读取，弹簧的逐帧值不会触发重组。
 */
fun Modifier.instrumentPressScale(
    interactionSource: InteractionSource,
    pressedScale: Float = 0.965f,
    enabled: Boolean = true
): Modifier = if (!enabled) this else composed {
    val isPressed by interactionSource.collectIsPressedAsState()
    val scale by animateFloatAsState(
        targetValue = if (isPressed) pressedScale else 1f,
        animationSpec = KonghouMotionTokens.PressSpatial,
        label = "InstrumentPressScale"
    )
    this.graphicsLayer {
        scaleX = scale
        scaleY = scale
        transformOrigin = TransformOrigin.Center
    }
}

@Composable
internal fun Modifier.instrumentClickable(
    motionEnabled: Boolean,
    enabled: Boolean = true,
    onClick: () -> Unit
): Modifier {
    val source = remember { MutableInteractionSource() }
    return clickable(
        interactionSource = source,
        indication = null,
        enabled = enabled,
        role = Role.Button,
        onClick = onClick
    ).instrumentPressScale(source, enabled = motionEnabled)
}

/**
 * 双主题通用的水平渐变边缘遮罩（Offscreen + BlendMode.DstIn），无需硬编码底色
 */
fun Modifier.horizontalFadingEdge(edgeFraction: Float = 0.14f): Modifier = this
    .graphicsLayer(compositingStrategy = CompositingStrategy.Offscreen)
    .drawWithContent {
        drawContent()
        drawRect(
            brush = Brush.horizontalGradient(
                0f to Color.Transparent,
                edgeFraction to Color.Black,
                (1f - edgeFraction) to Color.Black,
                1f to Color.Transparent
            ),
            blendMode = BlendMode.DstIn
        )
    }
