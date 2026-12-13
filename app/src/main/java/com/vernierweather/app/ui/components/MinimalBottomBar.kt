package com.vernierweather.app.ui.components

import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.spring
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathFillType
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.layout
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import com.vernierweather.app.core.motion.instrumentPressScale
import com.vernierweather.app.domain.model.AppTab
import com.vernierweather.app.ui.theme.KonghouTheme
import com.vernierweather.app.ui.theme.LocalContentHazeState
import com.vernierweather.app.ui.theme.LocalVernierEffects
import dev.chrisbanes.haze.HazeStyle
import dev.chrisbanes.haze.HazeTint
import dev.chrisbanes.haze.hazeEffect
import kotlinx.coroutines.delay

internal val VernierNavigationHeight = 64.dp

@Composable
internal fun navigationContentClearance() = VernierNavigationHeight +
    WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()

private fun AppTab.title(): String = when (this) {
    AppTab.NOW -> "天气"
    AppTab.RADAR -> "雷达"
    AppTab.CITIES -> "城市"
}

@Composable
fun MinimalBottomBar(
    activeTab: AppTab,
    darkBackdrop: Boolean,
    motionEnabled: Boolean,
    onToggleFeedback: () -> Unit,
    onSelect: (AppTab) -> Unit,
    modifier: Modifier = Modifier
) {
    val animate = motionEnabled && !systemAnimationsDisabled()
    var expanded by remember { mutableStateOf(false) }
    var previousTab by remember { mutableStateOf(activeTab) }
    var closingTab by remember { mutableStateOf<AppTab?>(null) }
    LaunchedEffect(activeTab, closingTab, animate) {
        val tabChanged = previousTab != activeTab
        previousTab = activeTab
        if (closingTab == activeTab) {
            if (animate) delay(160)
            expanded = false
            closingTab = null
        } else if (tabChanged) {
            expanded = false
            closingTab = null
        }
    }
    BackHandler(enabled = expanded) {
        expanded = false
        closingTab = null
    }

    val effects = LocalVernierEffects.current
    val contentHaze = LocalContentHazeState.current
    val isPhysicalSky = KonghouTheme.colors.isPhysicalSky
    val spec = effects.resolveNavSpec(isDark = darkBackdrop, isPhysicalSky = isPhysicalSky)
    val useBackdropBlur = spec.enableBackdropBlur && contentHaze != null
    val glass = effects.glassLevel.amount

    val ink = if (darkBackdrop) Color(0xFFF8FAFC) else Color(0xFF0F172A)
    val transition = animateFloatAsState(
        if (expanded) 1f else 0f,
        if (animate) spring(dampingRatio = 0.95f, stiffness = 565f) else snap(),
        label = "NavigationMorph"
    )
    val selection = animateFloatAsState(
        activeTab.ordinal.toFloat(),
        if (animate) spring(dampingRatio = 0.94f, stiffness = 690f) else snap(),
        label = "NavigationGlassSelection"
    )
    val handleInteraction = remember { MutableInteractionSource() }
    val ready by remember { derivedStateOf { expanded && transition.value >= 0.70f } }
    val showHandle by remember { derivedStateOf { transition.value < 0.86f } }
    val showOptions by remember { derivedStateOf { transition.value > 0.53f } }

    val blurModifier = if (useBackdropBlur) {
        Modifier.hazeEffect(
            state = contentHaze,
            style = HazeStyle(
                backgroundColor = spec.backgroundColor,
                tint = HazeTint(spec.tintColor.copy(alpha = spec.tintAlpha)),
                blurRadius = spec.blurRadius,
                noiseFactor = spec.noiseFactor
            )
        )
    } else {
        Modifier
    }

    BoxWithConstraints(
        modifier.navigationBarsPadding().fillMaxWidth().height(VernierNavigationHeight)
            .padding(horizontal = 20.dp),
        contentAlignment = Alignment.CenterStart
    ) {
        val openWidth = minOf(207.dp, maxWidth)
        val ballDiameter = minOf(54.dp, openWidth)
        val buttonDiameter = minOf(48.dp, (openWidth / 3f - 4.dp).coerceAtLeast(0.dp))
        val margin = (ballDiameter - buttonDiameter) / 2f

        Box(
            Modifier.layout { measurable, constraints ->
                val width = (ballDiameter + (openWidth - ballDiameter) * transition.value.coerceIn(0f, 1f))
                    .roundToPx().coerceIn(constraints.minWidth, constraints.maxWidth)
                val placeable = measurable.measure(constraints.copy(minWidth = width, maxWidth = width))
                layout(placeable.width, placeable.height) { placeable.placeRelative(0, 0) }
            }
                .height(ballDiameter)
                .clip(CircleShape)
                .then(blurModifier)
                .drawWithCache {
                    val diameter = size.height.coerceAtLeast(1f)
                    val inset = 0.5.dp.toPx()
                    val strokeW = 1f.coerceAtLeast(0.8.dp.toPx())
                    val light = Brush.radialGradient(
                        listOf(Color.White.copy(alpha = glass * if (darkBackdrop) 0.24f else 0.62f), Color.Transparent),
                        center = Offset(diameter * 0.29f, diameter * 0.13f),
                        radius = diameter * 0.94f
                    )
                    val rim = Brush.verticalGradient(
                        listOf(
                            Color.White.copy(alpha = spec.topHighlightAlpha),
                            ink.copy(alpha = spec.bottomBorderAlpha)
                        )
                    )
                    val corner = CornerRadius((diameter / 2f - inset).coerceAtLeast(0f))
                    val rectSize = Size(
                        (size.width - inset * 2f).coerceAtLeast(0f),
                        (size.height - inset * 2f).coerceAtLeast(0f)
                    )
                    onDrawWithContent {
                        if (!useBackdropBlur) {
                            drawRect(spec.tintColor.copy(alpha = spec.tintAlpha))
                        }
                        if (glass > 0f) drawRect(light)
                        drawContent()
                        drawRoundRect(
                            brush = rim,
                            topLeft = Offset(inset, inset),
                            size = rectSize,
                            cornerRadius = corner,
                            style = Stroke(strokeW)
                        )
                    }
                },
            contentAlignment = Alignment.CenterStart
        ) {
            if (showHandle) {
                Box(
                    Modifier.size(ballDiameter)
                        .offset {
                            // Track the selected glyph so it never dissolves into another tab.
                            val step = (openWidth - ballDiameter) * transition.value.coerceIn(0f, 1f) / 2f
                            IntOffset((step * selection.value.coerceIn(0f, AppTab.entries.lastIndex.toFloat())).roundToPx(), 0)
                        }
                        .graphicsLayer { alpha = 1f - navigationOptionAlpha(transition.value) }
                        .then(if (ready) Modifier.clearAndSetSemantics {} else Modifier)
                        .clickable(
                            enabled = !ready,
                            interactionSource = handleInteraction,
                            indication = null,
                            role = Role.Button
                        ) {
                            closingTab = null
                            expanded = !expanded
                            onToggleFeedback()
                        }
                        .semantics {
                            contentDescription = if (expanded) "收起导航" else "展开导航，当前${activeTab.title()}"
                        },
                    contentAlignment = Alignment.Center
                ) {
                    TabGlyph(
                        activeTab, ink,
                        Modifier.instrumentPressScale(handleInteraction, enabled = animate)
                    )
                }
            }
            if (showOptions) {
                Box(Modifier.matchParentSize().selectableGroup().drawBehind {
                    val progress = transition.value.coerceIn(0f, 1f)
                    val alpha = navigationOptionAlpha(progress)
                    if (alpha > 0f) {
                        val anchor = ballDiameter.toPx() / 2f
                        val step = (openWidth - ballDiameter).toPx() * progress / 2f
                        val fromStart = anchor + step * selection.value.coerceIn(0f, AppTab.entries.lastIndex.toFloat())
                        val center = Offset(if (layoutDirection == LayoutDirection.Ltr) fromStart else size.width - fromStart, size.height / 2f)
                        val radius = buttonDiameter.toPx() / 2f
                        val fill = if (darkBackdrop) Color.White else ink
                        drawCircle(fill.copy(alpha = (0.13f + 0.08f * glass) * alpha), radius, center)
                        if (glass > 0f) {
                            drawCircle(
                                Color.White.copy(alpha = (if (darkBackdrop) 0.30f else 0.76f) * glass * alpha),
                                radius = (radius - 0.5.dp.toPx()).coerceAtLeast(0f),
                                center = center,
                                style = Stroke(0.8.dp.toPx())
                            )
                        }
                    }
                }) {
                    AppTab.entries.forEach { tab ->
                        val selected = tab == activeTab
                        val interaction = remember(tab) { MutableInteractionSource() }
                        val emphasis = animateFloatAsState(
                            if (selected) 1f else 0f,
                            if (animate) spring(dampingRatio = 0.94f, stiffness = 450f) else snap(),
                            label = "NavigationSelection"
                        )
                        Box(
                            Modifier.align(Alignment.CenterStart)
                                .offset {
                                    val step = (openWidth - ballDiameter) * transition.value.coerceIn(0f, 1f) / 2f
                                    IntOffset((margin + step * tab.ordinal.toFloat()).roundToPx(), 0)
                                }
                                .size(buttonDiameter).graphicsLayer {
                                    val progress = navigationOptionAlpha(transition.value)
                                    alpha = progress * (0.74f + 0.26f * emphasis.value)
                                    val lift = (1f - progress) * (1f - emphasis.value)
                                    scaleX = 1f - 0.08f * lift
                                    scaleY = scaleX
                                }
                                .instrumentPressScale(interaction, pressedScale = 0.94f, enabled = animate)
                                .clip(CircleShape)
                                .then(if (ready) Modifier else Modifier.clearAndSetSemantics {})
                                .selectable(
                                    selected = selected,
                                    enabled = ready,
                                    role = Role.Tab,
                                    interactionSource = interaction,
                                    indication = null,
                                    onClick = {
                                        closingTab = tab
                                        if (tab == activeTab) onToggleFeedback() else onSelect(tab)
                                    }
                                )
                                .semantics { contentDescription = tab.title() },
                            contentAlignment = Alignment.Center
                        ) {
                            TabGlyph(tab, ink, Modifier.graphicsLayer {
                                val scale = 0.94f + 0.06f * emphasis.value
                                scaleX = scale
                                scaleY = scale
                            })
                        }
                    }
                }
            }
        }
    }
}

internal fun navigationOptionAlpha(progress: Float): Float {
    val t = ((progress - 0.53f) / 0.33f).coerceIn(0f, 1f)
    return t * t * (3f - 2f * t)
}

@Composable
private fun TabGlyph(tab: AppTab, iconColor: Color, modifier: Modifier = Modifier) {
    Canvas(modifier = modifier.size(23.dp)) {
        val u = size.minDimension / 24f
        val stroke = Stroke(width = 1.65f * u, cap = StrokeCap.Round, join = StrokeJoin.Round)
        when (tab) {
            AppTab.NOW -> {
                drawCircle(
                    color = iconColor,
                    radius = 4.6f * u,
                    center = Offset(12f * u, 12f * u),
                    style = stroke
                )
                val rays = listOf(
                    Offset(12f, 3.2f) to Offset(12f, 5.4f),
                    Offset(12f, 18.6f) to Offset(12f, 20.8f),
                    Offset(3.2f, 12f) to Offset(5.4f, 12f),
                    Offset(18.6f, 12f) to Offset(20.8f, 12f),
                    Offset(5.8f, 5.8f) to Offset(7.3f, 7.3f),
                    Offset(16.7f, 16.7f) to Offset(18.2f, 18.2f),
                    Offset(18.2f, 5.8f) to Offset(16.7f, 7.3f),
                    Offset(7.3f, 16.7f) to Offset(5.8f, 18.2f)
                )
                for ((a, b) in rays) {
                    drawLine(
                        color = iconColor,
                        start = Offset(a.x * u, a.y * u),
                        end = Offset(b.x * u, b.y * u),
                        strokeWidth = 1.65f * u,
                        cap = StrokeCap.Round
                    )
                }
            }

            AppTab.RADAR -> {
                val dropPath = Path().apply {
                    moveTo(10.5f * u, 4.2f * u)
                    cubicTo(10.5f * u, 4.2f * u, 4.6f * u, 11.4f * u, 4.6f * u, 14.8f * u)
                    cubicTo(4.6f * u, 18.1f * u, 7.2f * u, 20.5f * u, 10.5f * u, 20.5f * u)
                    cubicTo(13.8f * u, 20.5f * u, 16.4f * u, 18.1f * u, 16.4f * u, 14.8f * u)
                    cubicTo(16.4f * u, 11.4f * u, 10.5f * u, 4.2f * u, 10.5f * u, 4.2f * u)
                    close()
                }
                drawPath(dropPath, color = iconColor, style = stroke)
                drawArc(
                    color = iconColor,
                    startAngle = -60f,
                    sweepAngle = 70f,
                    useCenter = false,
                    topLeft = Offset(13.5f * u, 4.5f * u),
                    size = Size(7f * u, 7f * u),
                    style = stroke
                )
            }

            AppTab.CITIES -> {
                val pinPath = Path().apply {
                    fillType = PathFillType.EvenOdd
                    moveTo(12f * u, 21f * u)
                    cubicTo(12f * u, 21f * u, 18.2f * u, 15.1f * u, 18.2f * u, 10.2f * u)
                    cubicTo(18.2f * u, 6.6f * u, 15.4f * u, 3.8f * u, 12f * u, 3.8f * u)
                    cubicTo(8.6f * u, 3.8f * u, 5.8f * u, 6.6f * u, 5.8f * u, 10.2f * u)
                    cubicTo(5.8f * u, 15.1f * u, 12f * u, 21f * u, 12f * u, 21f * u)
                    close()
                    addOval(Rect(9.7f * u, 7.8f * u, 14.3f * u, 12.4f * u))
                }
                drawPath(pinPath, color = iconColor, style = stroke)
            }
        }
    }
}
