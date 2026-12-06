package com.vernierweather.app.ui.components

import android.content.res.Configuration
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathFillType
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.vernierweather.app.core.motion.instrumentPressScale
import com.vernierweather.app.domain.model.AppTab
import com.vernierweather.app.ui.theme.KonghouTheme

internal val VernierNavigationHeight = 64.dp

@Composable
internal fun navigationContentClearance() = VernierNavigationHeight +
    WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()

private fun AppTab.title(): String = when (this) {
    AppTab.NOW -> "天气"
    AppTab.RADAR -> "雷达"
    AppTab.CITIES -> "城市"
}

/**
 * 图2仪器语言的整行三段选择器：紧贴内容的全宽三段，无胶囊外壳、无投影、无磨砂；
 * 段间 0.5dp 发丝分隔，顶部 0.5dp 发丝顶线，选中仅靠文字加粗 + 底部 2dp 下划线指示。
 * 签名保持与旧 MinimalBottomBar 一致，调用点（MainActivity）无需改动；
 * 状态由外部 activeTab 驱动，切换即时生效且不重建页面（MainActivity 侧仍复用既有
 * SaveableStateProvider / AnimatedContent 常驻页）。
 */
@Composable
fun MinimalBottomBar(
    activeTab: AppTab,
    darkBackdrop: Boolean,
    motionEnabled: Boolean,
    onToggleFeedback: () -> Unit,
    onSelect: (AppTab) -> Unit,
    modifier: Modifier = Modifier
) {
    val configuration = LocalConfiguration.current
    val isCompact = configuration.screenWidthDp < 360 ||
        configuration.screenHeightDp <= 420 ||
        (configuration.orientation == Configuration.ORIENTATION_LANDSCAPE && configuration.screenHeightDp < 500)
    val barHeight = if (isCompact) 52.dp else VernierNavigationHeight
    val iconSize = if (isCompact) 18.dp else 20.dp
    val labelSize = if (isCompact) 10.sp else 11.sp

    val palette = KonghouTheme.colors
    val ink = palette.ink
    val sub = palette.sub
    val hairline = palette.hairline
    // 平面底色：用主题 surface（图2式扁平），不做玻璃/磨砂/投影。
    val surface = palette.surface

    Box(
        modifier = modifier
            .navigationBarsPadding()
            .fillMaxWidth()
            .height(barHeight)
            .background(surface)
    ) {
        // 顶部 0.5dp 发丝线（整行）
        Box(
            Modifier
                .fillMaxWidth()
                .height(0.5.dp)
                .background(hairline)
                .align(Alignment.TopCenter)
        )
        Row(
            Modifier
                .fillMaxWidth()
                .fillMaxHeight()
                .selectableGroup(),
            verticalAlignment = Alignment.CenterVertically
        ) {
            AppTab.entries.forEachIndexed { index, tab ->
                if (index > 0) {
                    // 段间 0.5dp 发丝分隔线
                    Box(
                        Modifier
                            .fillMaxHeight()
                            .width(0.5.dp)
                            .background(hairline)
                    )
                }
                val selected = tab == activeTab
                val interaction = remember(tab) { MutableInteractionSource() }
                Box(
                    Modifier
                        .weight(1f)
                        .fillMaxHeight()
                        .instrumentPressScale(interaction, pressedScale = 0.96f, enabled = motionEnabled)
                        .selectable(
                            selected = selected,
                            enabled = true,
                            role = Role.Tab,
                            interactionSource = interaction,
                            indication = null,
                            onClick = {
                                if (tab == activeTab) onToggleFeedback() else onSelect(tab)
                            }
                        )
                        .semantics { contentDescription = tab.title() }
                        .padding(vertical = if (isCompact) 6.dp else 8.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        TabGlyph(
                            tab,
                            if (selected) ink else sub,
                            Modifier.size(iconSize)
                        )
                        Spacer(Modifier.height(if (isCompact) 2.dp else 3.dp))
                        Text(
                            text = tab.title(),
                            fontSize = labelSize,
                            fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal,
                            color = if (selected) ink else sub,
                            maxLines = 1
                        )
                        // 选中指示：仅底部 2dp 下划线（宽度 24dp），未选中保留占位避免跳动
                        Box(
                            Modifier
                                .padding(top = if (isCompact) 2.dp else 3.dp)
                                .height(2.dp)
                                .width(if (isCompact) 20.dp else 24.dp)
                                .background(if (selected) ink else androidx.compose.ui.graphics.Color.Transparent)
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun TabGlyph(tab: AppTab, iconColor: androidx.compose.ui.graphics.Color, modifier: Modifier = Modifier) {
    Canvas(modifier = modifier) {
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
