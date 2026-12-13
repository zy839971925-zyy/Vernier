package com.vernierweather.app.ui.radar

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Text
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.material3.pulltorefresh.PullToRefreshDefaults
import androidx.compose.material3.pulltorefresh.rememberPullToRefreshState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.LocalConfiguration
import android.content.res.Configuration
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.min
import androidx.compose.ui.unit.sp
import com.vernierweather.app.core.feedback.DialFeedbackEvent
import com.vernierweather.app.core.feedback.DialPhysicsController
import com.vernierweather.app.core.motion.KonghouMotionTokens
import com.vernierweather.app.core.motion.instrumentClickable
import com.vernierweather.app.core.motion.instrumentPressScale
import com.vernierweather.app.domain.RadarSummaryEngine
import com.vernierweather.app.domain.model.RadarFrameSample
import com.vernierweather.app.ui.KonghouUiState
import com.vernierweather.app.ui.WeatherViewModel
import com.vernierweather.app.ui.components.KonghouDial
import com.vernierweather.app.ui.components.RadarDotCanvas
import com.vernierweather.app.ui.components.navigationContentClearance
import com.vernierweather.app.ui.theme.KonghouTheme
import com.vernierweather.app.ui.theme.LocalVernierEffects
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.hypot
import kotlin.math.floor
import kotlin.math.pow
import kotlin.math.roundToInt

/**
 * 雷达页（v3.1 统一连续时间轴 + 此刻默认锚点 + 60/120fps 帧间插值 + 下拉刷新）：
 * - 默认落地在「此刻」（radarNowIndex），往右/顺时针直看未来 6h 推演，往左/逆时针回看过去 1h 实况
 * - 波形轴与雷达盘共享唯一浮点帧源 visualPos，回放以 650ms/帧匀速平滑插值，末帧停顿 900ms 后归此刻重播
 * - 支持下拉刷新与空态一键重试
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun RadarScreen(
    state: KonghouUiState,
    viewModel: WeatherViewModel,
    modifier: Modifier = Modifier
) {
    val colors = KonghouTheme.colors
    val view = LocalView.current
    val motion = state.preferences.motionEnabled
    val scope = rememberCoroutineScope()
    val frames = state.radarFrames
    val hasForecast = frames.any { it.isForecast }
    val sourceText = when {
        state.hasLiveRadarPast && hasForecast -> "观测 · RainViewer  /  预报 · Open-Meteo"
        state.hasLiveRadarPast -> "仅观测 · RainViewer"
        hasForecast -> "仅预报 · Open-Meteo"
        else -> "降水数据"
    }
    val maxIdx = (frames.lastIndex).coerceAtLeast(0)
    val nowIdx = state.radarNowIndex.coerceIn(0, maxIdx)
    val activeIdx = state.radarFrameIndex.coerceIn(0, maxIdx)
    val currentFrame = frames.getOrNull(activeIdx)

    val visualPos = remember { Animatable(activeIdx.toFloat()) }
    var isWaveformScrubbing by remember { mutableStateOf(false) }
    var waveformTarget by remember { mutableFloatStateOf(activeIdx.toFloat()) }

    val dialController = remember(state.activeCity.id, frames.size, nowIdx) {
        DialPhysicsController(
            minIndex = { 0 },
            maxIndex = { maxIdx },
            nowAnchorIndex = { nowIdx },
            dayOffsetOf = { idx -> if (idx > nowIdx) 1 else 0 },
            onDetentCommit = { idx, _ ->
                viewModel.stopRadarPlayback()
                viewModel.selectRadarFrame(idx)
            },
            onFeedback = { ev, vel -> viewModel.dispatchFeedback(ev, view, vel) }
        )
    }

    // 非拖动/非回放时，平滑吸附 visualPos 与拨盘到最新帧
    LaunchedEffect(activeIdx, state.isRadarPlaying, isWaveformScrubbing, dialController.isEngaged) {
        if (!state.isRadarPlaying && !isWaveformScrubbing && !dialController.isEngaged) {
            dialController.syncTo(activeIdx)
            if (state.preferences.motionEnabled) {
                visualPos.animateTo(
                    targetValue = activeIdx.toFloat(),
                    animationSpec = spring(dampingRatio = Spring.DampingRatioNoBouncy, stiffness = 820f)
                )
            } else {
                visualPos.snapTo(activeIdx.toFloat())
            }
        }
    }

    // 拨盘旋转时实时将浮点值同步到雷达帧插值
    LaunchedEffect(dialController, dialController.isEngaged) {
        if (dialController.isEngaged) {
            // The dial's frame value feeds drawing without invalidating the page composition.
            snapshotFlow { dialController.visualVal.coerceIn(0f, maxIdx.toFloat()) }
                .collectLatest { visualPos.snapTo(it) }
        }
    }

    // 60/120fps 匀速帧间插值回放（650ms/帧，末帧停顿 900ms 后直接回到此刻，绝不反向插值）
    LaunchedEffect(state.isRadarPlaying, frames, nowIdx) {
        if (!state.isRadarPlaying || frames.size <= 1) return@LaunchedEffect
        var cur = activeIdx.toFloat().coerceIn(0f, maxIdx.toFloat())
        val loopStart = if (nowIdx < maxIdx) nowIdx else 0
        if (cur >= maxIdx.toFloat()) cur = loopStart.toFloat()
        var published = activeIdx
        visualPos.snapTo(cur)
        var lastNanos = 0L
        while (isActive && state.isRadarPlaying) {
            withFrameNanos { now ->
                if (lastNanos != 0L) {
                    val dtSec = ((now - lastNanos) / 1_000_000_000f).coerceAtMost(0.05f)
                    cur += dtSec / 0.65f
                }
                lastNanos = now
            }
            if (cur >= maxIdx.toFloat()) {
                visualPos.snapTo(maxIdx.toFloat())
                viewModel.selectRadarFrame(maxIdx)
                dialController.syncTo(maxIdx)
                delay(900)
                if (!isActive) break
                cur = loopStart.toFloat()
                visualPos.snapTo(cur)
                viewModel.selectRadarFrame(loopStart)
                dialController.syncTo(loopStart)
                published = loopStart
                lastNanos = 0L
            } else {
                visualPos.snapTo(cur)
                val fl = floor(cur).toInt().coerceIn(0, maxIdx)
                if (fl != published) {
                    published = fl
                    viewModel.selectRadarFrame(fl)
                    dialController.syncTo(fl)
                }
            }
        }
    }

    val summaryLine = remember(frames, activeIdx, state.isRadarLoading) {
        if (state.isRadarLoading && frames.isEmpty()) "正在读取周边降水回波…"
        else RadarSummaryEngine.summarize(frames, activeIdx)
    }

    val stageLabel = when {
        frames.isEmpty() -> "同步中"
        activeIdx == nowIdx && state.hasLiveRadarPast -> "最新观测"
        activeIdx < nowIdx -> "观测"
        else -> "预报"
    }
    val isForecastActive = activeIdx > nowIdx || !state.hasLiveRadarPast

    val bands = if (colors.isDark) {
        listOf(Color(0xFF9A9A9A), Color(0xFFC2C2C2), Color(0xFFE6E6E6), Color(0xFFFFFFFF))
    } else {
        listOf(Color(0xFF585858), Color(0xFF343434), Color(0xFF181818), Color(0xFF0A0A0A))
    }

    val pullState = rememberPullToRefreshState()

    PullToRefreshBox(
        isRefreshing = state.isRadarLoading,
        onRefresh = { viewModel.refreshRadar() },
        state = pullState,
        indicator = {
            PullToRefreshDefaults.Indicator(
                state = pullState,
                isRefreshing = state.isRadarLoading,
                containerColor = colors.stripWell,
                color = colors.ink,
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .windowInsetsPadding(WindowInsets.statusBars.only(WindowInsetsSides.Top))
            )
        },
        modifier = modifier.fillMaxSize()
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .windowInsetsPadding(
                    WindowInsets.statusBars.union(WindowInsets.displayCutout)
                        .only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal)
                )
                .padding(horizontal = 24.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Spacer(modifier = Modifier.height(10.dp))

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.Top
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(text = "雷达", fontSize = 29.sp, fontWeight = FontWeight.Bold, color = colors.ink)
                    Spacer(modifier = Modifier.height(3.dp))
                    val sub = state.activeCity.name + " · " + sourceText
                    Text(text = sub, fontSize = 13.sp, color = colors.sub)
                }

                if (state.isRadarLoading) {
                    Text(
                        text = "同步中…",
                        fontSize = 11.sp,
                        color = colors.sub,
                        modifier = Modifier.padding(top = 8.dp)
                    )
                } else if (frames.isEmpty()) {
                    Box(
                        modifier = Modifier
                            .padding(top = 4.dp)
                            .border(0.5.dp, colors.hairline)
                            .instrumentClickable(motion) { viewModel.refreshRadar() }
                            .padding(horizontal = 10.dp, vertical = 4.dp)
                    ) {
                        Text(text = "重试", fontSize = 11.5.sp, color = colors.ink)
                    }
                }
            }

            Spacer(modifier = Modifier.height(12.dp))

            if (frames.isEmpty()) {
                Text(
                    text = if (state.isRadarLoading) "正在同步降水数据…" else "观测和预报暂不可用，无法判断是否有雨。请稍后重试。",
                    color = colors.sub,
                    modifier = Modifier.fillMaxWidth().padding(vertical = 32.dp)
                )
                return@Column
            }

            val radarConfiguration = LocalConfiguration.current
            val radarIsLandscape = radarConfiguration.orientation == Configuration.ORIENTATION_LANDSCAPE
            BoxWithConstraints(
                modifier = Modifier.fillMaxWidth(),
                contentAlignment = Alignment.Center
            ) {
                // 雷达仪表放大：竖屏全宽（上限 420dp）、宽屏/平板全宽（上限 560dp）、横屏占横向 0.46（上限 560dp）。
                // 尺寸仅随窗口宽连续变化，不另设断点，避免台前调度/分屏 resize 时跳变。
                val ramp = ((maxWidth.value - 480f) / 240f).coerceIn(0f, 1f)
                val baseCap = 420.dp + (140.dp * ramp)
                val safeDialSize = if (radarIsLandscape) min(maxWidth * 0.46f, 560.dp) else min(maxWidth - 16.dp, baseCap)
                KonghouDial(
                    controller = dialController,
                    periodSteps = 12f,
                    angleFromVisual = { v -> ((v - nowIdx) / 12f) * 360f },
                    motionEnabled = state.preferences.motionEnabled,
                    dialSize = safeDialSize
                ) {
                    RadarDotCanvas(
                        frames = frames,
                        visualFramePos = { visualPos.value },
                        basemap = state.radarBasemap,
                        isLoading = state.isRadarLoading,
                        motionEnabled = state.preferences.motionEnabled
                    )
                }
            }

            Spacer(modifier = Modifier.height(12.dp))

            // 1 行自然语言研判（平滑微过渡）
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(22.dp),
                contentAlignment = Alignment.CenterStart
            ) {
                val animateSummary = motion && !isWaveformScrubbing && !dialController.isEngaged
                AnimatedContent(
                    targetState = summaryLine,
                    transitionSpec = {
                        if (animateSummary) fadeIn(tween(140)).togetherWith(fadeOut(tween(95)))
                        else EnterTransition.None togetherWith ExitTransition.None
                    },
                    label = "RadarSummaryMorph"
                ) { line ->
                    Text(
                        text = line,
                        fontSize = 12.5.sp,
                        fontWeight = FontWeight.Medium,
                        color = colors.ink.copy(alpha = 0.86f),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }

            Spacer(modifier = Modifier.height(6.dp))

            // 严格纯数字时钟 + 同轴零重载快捷定位胶囊（此刻 / 推演）
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = currentFrame?.labelTime ?: "--:--",
                    style = KonghouTheme.typography.radarClockStyle.copy(color = colors.ink),
                    maxLines = 1,
                    softWrap = false,
                    modifier = Modifier.alpha(if (state.isRadarLoading && frames.isEmpty()) 0.35f else 1f)
                )

                Row(
                    modifier = Modifier
                        .selectableGroup()
                        .border(0.5.dp, colors.hairline)
                        .padding(4.dp)
                ) {
                    if (state.hasLiveRadarPast) SegmentButton(
                        text = "观测",
                        selected = !isForecastActive,
                        onClick = { viewModel.jumpRadarToNow(view) }
                    )
                    if (hasForecast) SegmentButton(
                        text = "预报",
                        selected = isForecastActive,
                        onClick = { viewModel.jumpRadarToForecast(view) }
                    )
                }
            }

            Spacer(modifier = Modifier.height(14.dp))

            // 精密仪器级触控波形时间轴（带「此刻」分隔锚点与 120fps 锁相游标针）
            // 图 2 口径：去圆角卡，上下 0.5dp 发丝线裸露仪表
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(vertical = 12.dp)
            ) {
                Box(modifier = Modifier.fillMaxWidth().height(0.5.dp).background(colors.hairline))
                Spacer(modifier = Modifier.height(10.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        if (activeIdx == nowIdx && state.hasLiveRadarPast) {
                            Box(
                                modifier = Modifier
                                    .size(5.dp)
                                    .clip(CircleShape)
                                    .background(colors.signalAccent)
                            )
                        }
                        Text(
                            text = "$stageLabel · ${currentFrame?.labelTime ?: "--:--"}",
                            style = KonghouTheme.tabularNumberStyle.copy(
                                fontSize = 13.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = colors.ink
                            )
                        )
                    }
                    Box(
                        modifier = Modifier
                            .border(0.5.dp, colors.hairline)
                            .instrumentClickable(motion) { viewModel.toggleRadarPlayback(view) }
                            .padding(horizontal = 12.dp, vertical = 4.dp)
                    ) {
                        AnimatedContent(
                            targetState = state.isRadarPlaying,
                            transitionSpec = {
                                if (motion) fadeIn(tween(135)).togetherWith(fadeOut(tween(90)))
                                else EnterTransition.None togetherWith ExitTransition.None
                            },
                            label = "RadarPlaybackLabel"
                        ) { playing ->
                            Text(
                                text = if (playing) "暂停" else "回放",
                                fontSize = 12.5.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = colors.ink
                            )
                        }
                    }
                }

                if (frames.size > 1) {
                    Spacer(modifier = Modifier.height(10.dp))
                    RadarWaveformScrubber(
                        frames = frames,
                        nowIndex = nowIdx,
                        visualPos = { visualPos.value },
                        onScrubStart = {
                            waveformTarget = visualPos.value
                            isWaveformScrubbing = true
                            viewModel.stopRadarPlayback()
                        },
                        onScrubFloat = { targetFloat ->
                            val previous = waveformTarget.roundToInt().coerceIn(0, maxIdx)
                            waveformTarget = targetFloat
                            scope.launch { visualPos.snapTo(targetFloat) }
                            val rounded = targetFloat.roundToInt().coerceIn(0, maxIdx)
                            if (rounded != previous) {
                                viewModel.selectRadarFrame(rounded)
                                dialController.syncTo(rounded)
                                val ev = if (rounded == nowIdx) DialFeedbackEvent.NOW_ANCHOR else DialFeedbackEvent.TICK_NORMAL
                                viewModel.dispatchFeedback(ev, view)
                            }
                        },
                        onScrubEnd = {
                            isWaveformScrubbing = false
                            val snapIdx = waveformTarget.roundToInt().coerceIn(0, maxIdx)
                            viewModel.selectRadarFrame(snapIdx)
                            dialController.syncTo(snapIdx)
                        }
                    )
                    Spacer(modifier = Modifier.height(6.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(
                            text = frames.first().labelTime,
                            style = KonghouTheme.tabularNumberStyle.copy(fontSize = 11.sp, color = colors.sub)
                        )
                        Text(
                            text = frames[frames.size / 2].labelTime,
                            style = KonghouTheme.tabularNumberStyle.copy(
                                fontSize = 11.sp,
                                fontWeight = if (state.hasLiveRadarPast) FontWeight.SemiBold else FontWeight.Normal,
                                color = if (state.hasLiveRadarPast) colors.ink else colors.sub.copy(alpha = 0.7f)
                            )
                        )
                        Text(
                            text = frames.last().labelTime,
                            style = KonghouTheme.tabularNumberStyle.copy(fontSize = 11.sp, color = colors.sub)
                        )
                    }
                    Spacer(modifier = Modifier.height(10.dp))
                    Box(modifier = Modifier.fillMaxWidth().height(0.5.dp).background(colors.hairline))
                }
            }

            Spacer(modifier = Modifier.height(14.dp))

            // 覆盖半径 / 峰值强度 / 最强方位：图 2 口径三列裸露仪表（发丝线分隔 + 刻度条）
            RadarInstrumentMetrics(currentFrame = currentFrame)

            Spacer(modifier = Modifier.height(14.dp))

            // 4 阶雨量图例（暴雨方点内嵌博朗信号橙核，与雷达盘 1:1 严格一致）
            Box(modifier = Modifier.fillMaxWidth().height(0.5.dp).background(colors.hairline))
            Spacer(modifier = Modifier.height(10.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                val labels = listOf("弱", "中", "强", "很强")
                labels.forEachIndexed { idx, label ->
                    if (idx > 0) {
                        Box(modifier = Modifier.width(0.5.dp).height(18.dp).background(colors.hairline))
                    }
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(5.dp)
                    ) {
                        val dotSize = (5.5f + idx * 1.4f).dp
                        Box(
                            modifier = Modifier
                                .size(dotSize)
                                .clip(if (idx == 3) RoundedCornerShape(1.5.dp) else CircleShape)
                                .background(bands[idx]),
                            contentAlignment = Alignment.Center
                        ) {
                            if (idx == 3) {
                                Box(
                                    modifier = Modifier
                                        .size(dotSize * 0.48f)
                                        .background(colors.signalAccent)
                                )
                            }
                        }
                        Text(text = label, fontSize = 11.5.sp, color = colors.sub)
                    }
                }
            }

            Spacer(modifier = Modifier.height(8.dp))

            Text(
                text = "滑动波形或转动外圈查看不同时间。点阵为区域示意，插值画面不是新增观测。",
                fontSize = 11.5.sp,
                color = colors.sub.copy(alpha = 0.85f),
                modifier = Modifier.fillMaxWidth()
            )
            if (state.radarBasemap != null) {
                val uriHandler = androidx.compose.ui.platform.LocalUriHandler.current
                Text(
                    text = "底图 · Esri / © OpenStreetMap contributors",
                    fontSize = 11.sp, color = colors.sub,
                    modifier = Modifier.fillMaxWidth().instrumentClickable(motion) {
                        runCatching { uriHandler.openUri("https://www.openstreetmap.org/copyright") }
                    }.padding(vertical = 12.dp)
                )
            }
            Spacer(modifier = Modifier.height(24.dp + navigationContentClearance()))
        }
    }
}

@Composable
private fun RadarWaveformScrubber(
    frames: List<RadarFrameSample>,
    nowIndex: Int,
    visualPos: () -> Float,
    onScrubStart: () -> Unit,
    onScrubFloat: (Float) -> Unit,
    onScrubEnd: () -> Unit
) {
    val colors = KonghouTheme.colors
    val maxIdx = frames.lastIndex
    val startScrub by rememberUpdatedState(onScrubStart)
    val moveScrub by rememberUpdatedState(onScrubFloat)
    val endScrub by rememberUpdatedState(onScrubEnd)
    val heights = remember(frames) {
        val intensities = frames.map { frame ->
            (0.55f * frame.echo50kmMean + 0.45f * frame.echo50kmPeak).toDouble().pow(0.72).toFloat()
        }
        FloatArray(60) { i ->
            val position = i.toFloat() * maxIdx / 59f
            val left = position.toInt()
            val right = (left + 1).coerceAtMost(maxIdx)
            val height = intensities[left] + (intensities[right] - intensities[left]) * (position - left)
            height.coerceIn(0f, 1f)
        }
    }

    Canvas(
        modifier = Modifier
            .fillMaxWidth()
            .height(44.dp)
            .pointerInput(frames.size) {
                detectTapGestures { offset ->
                    val frac = (offset.x / size.width.coerceAtLeast(1)).coerceIn(0f, 1f)
                    startScrub()
                    moveScrub(frac * maxIdx)
                    endScrub()
                }
            }
            .pointerInput(frames.size) {
                detectHorizontalDragGestures(
                    onDragStart = { startScrub() },
                    onDragEnd = { endScrub() },
                    onDragCancel = { endScrub() }
                ) { change, _ ->
                    change.consume()
                    val frac = (change.position.x / size.width.coerceAtLeast(1)).coerceIn(0f, 1f)
                    moveScrub(frac * maxIdx)
                }
            }
    ) {
        val padX = 4.dp.toPx()
        val usableW = (size.width - padX * 2f).coerceAtLeast(1f)
        val baseY = size.height - 6.dp.toPx()
        val curPos = visualPos().coerceIn(0f, maxIdx.toFloat())
        val activeFrac = (curPos / maxIdx).coerceIn(0f, 1f)
        val needleX = padX + activeFrac * usableW
        val nowX = padX + (nowIndex.toFloat() / maxIdx).coerceIn(0f, 1f) * usableW

        // 底部发丝轨
        drawLine(
            color = colors.hairline,
            start = Offset(padX, baseY),
            end = Offset(size.width - padX, baseY),
            strokeWidth = 0.75.dp.toPx()
        )

        // 「此刻」分隔垂直基准线
        if (nowIndex in 1 until maxIdx) {
            drawLine(
                color = colors.ink.copy(alpha = 0.28f),
                start = Offset(nowX, 4.dp.toPx()),
                end = Offset(nowX, baseY),
                strokeWidth = 0.9.dp.toPx()
            )
        }

        // 60 根真实 50km 回波波形条
        for (k in heights.indices) {
            val fraction = k.toFloat() / heights.lastIndex
            val hNorm = heights[k]
            val barH = 3.dp.toPx() + (baseY - 8.dp.toPx()) * hNorm
            val x = padX + fraction * usableW
            if (abs(x - needleX) < 3.dp.toPx()) continue
            val isFuture = fraction * maxIdx > nowIndex
            val alpha = if (isFuture) 0.22f + 0.42f * hNorm else 0.36f + 0.46f * hNorm
            drawLine(
                color = colors.ink.copy(alpha = alpha),
                start = Offset(x, baseY),
                end = Offset(x, baseY - barH),
                strokeWidth = 1.4.dp.toPx(),
                cap = StrokeCap.Round
            )
        }

        // 帧定位微锚（此刻锚点加粗标出）
        for (i in 0..maxIdx) {
            val fx = padX + (i.toFloat() / maxIdx) * usableW
            val isNowAnchor = i == nowIndex
            drawCircle(
                color = when {
                    isNowAnchor -> colors.ink.copy(alpha = 0.85f)
                    i < nowIndex -> colors.sub.copy(alpha = 0.50f)
                    else -> colors.sub.copy(alpha = 0.28f)
                },
                radius = if (isNowAnchor) 2.2.dp.toPx() else 1.2.dp.toPx(),
                center = Offset(fx, size.height - 2.dp.toPx())
            )
        }

        // 信号橙垂直游标播放针（与帧插值 60/120fps 严格锁相）
        drawLine(
            color = colors.signalAccent,
            start = Offset(needleX, 2.dp.toPx()),
            end = Offset(needleX, baseY + 1.dp.toPx()),
            strokeWidth = 2.dp.toPx(),
            cap = StrokeCap.Round
        )
    }
}

@Composable
private fun SegmentButton(
    text: String,
    selected: Boolean,
    onClick: () -> Unit
) {
    val colors = KonghouTheme.colors
    val motion = LocalVernierEffects.current.motionEnabled
    val interaction = remember { MutableInteractionSource() }
    val fill = animateColorAsState(
        if (selected) colors.surface else colors.surface.copy(alpha = 0f),
        if (motion) KonghouMotionTokens.ColorEffects else snap(),
        label = "RadarSegmentSelection"
    )
    Box(
        modifier = Modifier
            .selectable(selected, interaction, null, role = Role.Tab, onClick = onClick)
            .instrumentPressScale(interaction, enabled = motion)
            .drawBehind { drawRect(fill.value) }
            .padding(horizontal = 12.dp, vertical = 6.dp),
        contentAlignment = Alignment.Center
    ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Text(
                text = text,
                fontSize = 12.sp,
                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                color = if (selected) colors.ink else colors.sub
            )
            Spacer(modifier = Modifier.height(3.dp))
            Box(
                modifier = Modifier
                    .width(16.dp)
                    .height(2.dp)
                    .background(if (selected) colors.signalAccent else colors.ink.copy(alpha = 0f))
            )
        }
    }
}


// MARK: - 图 2 口径三列裸露仪表（覆盖半径 / 峰值强度 / 最强方位；阈值与 iOS RadarSummaryEngine 对齐）
@Composable
private fun RadarInstrumentMetrics(currentFrame: RadarFrameSample?) {
    val colors = KonghouTheme.colors
    val metrics = remember(currentFrame) { radarFrameMetrics(currentFrame) }
    Column(modifier = Modifier.fillMaxWidth()) {
        Box(modifier = Modifier.fillMaxWidth().height(0.5.dp).background(colors.hairline))
        Spacer(modifier = Modifier.height(12.dp))
        Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.Top) {
            RadarMetricColumn(title = "覆盖半径", value = metrics.radiusText, modifier = Modifier.weight(1f))
            Box(modifier = Modifier.width(0.5.dp).height(46.dp).background(colors.hairline))
            Spacer(modifier = Modifier.width(12.dp))
            RadarMetricColumn(title = "峰值强度", value = metrics.tierText, modifier = Modifier.weight(1f))
            Box(modifier = Modifier.width(0.5.dp).height(46.dp).background(colors.hairline))
            Spacer(modifier = Modifier.width(12.dp))
            RadarMetricColumn(title = "最强方位", value = metrics.directionText, modifier = Modifier.weight(1f))
        }
    }
}

@Composable
private fun RadarMetricColumn(title: String, value: String, modifier: Modifier = Modifier) {
    val colors = KonghouTheme.colors
    val tickHeights = remember { listOf(4f, 7f, 10f, 13f, 10f, 7f, 4f, 7f, 10f, 13f, 7f, 4f) }
    Column(modifier = modifier) {
        Text(text = title, fontSize = 11.sp, color = colors.sub)
        Spacer(modifier = Modifier.height(3.dp))
        Text(
            text = value,
            style = KonghouTheme.typography.sensorValueStyle.copy(fontSize = 20.sp, color = colors.ink),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
        Spacer(modifier = Modifier.height(5.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(2.dp), verticalAlignment = Alignment.Bottom) {
            tickHeights.forEachIndexed { i, h ->
                Box(
                    modifier = Modifier
                        .width(1.5.dp)
                        .height(h.dp)
                        .background(colors.ink.copy(alpha = if (i % 3 == 0) 0.5f else 0.28f))
                )
            }
        }
    }
}

private data class RadarMetricValues(val radiusText: String, val tierText: String, val directionText: String)

private fun radarFrameMetrics(frame: RadarFrameSample?): RadarMetricValues {
    if (frame == null) return RadarMetricValues("—", "—", "—")
    val radiusText = "${frame.maxRadiusKm.roundToInt()} km"
    val grid = frame.intensities
    if (grid.size < 900) return RadarMetricValues(radiusText, "—", "—")
    var peak = 0f
    var sumW = 0.0
    var sumU = 0.0
    var sumV = 0.0
    for (gy in 0 until 30) {
        val v = (gy + 0.5f - 15f) / 15f
        for (gx in 0 until 30) {
            val u = (gx + 0.5f - 15f) / 15f
            if (hypot(u, v) > 0.98f) continue
            val value = grid[gy * 30 + gx]
            if (value < 0.11f) continue
            if (value > peak) peak = value
            val w = value * value
            sumW += w
            sumU += u * w
            sumV += v * w
        }
    }
    val tierText = when {
        peak < 0.11f -> "未见"
        peak < 0.30f -> "弱"
        peak < 0.52f -> "中"
        peak < 0.72f -> "强"
        else -> "很强"
    }
    if (sumW <= 0.0) return RadarMetricValues(radiusText, tierText, "—")
    val cx = sumU / sumW
    val cy = sumV / sumW
    val distKm = hypot(cx, cy) * frame.maxRadiusKm
    val directionText = if (distKm <= 14.0) {
        "城区上空"
    } else {
        val bearing = ((atan2(cx, -cy) * 180.0 / PI) + 360.0) % 360.0
        val sectors = listOf("正北", "东北", "正东", "东南", "正南", "西南", "正西", "西北")
        val sector = (((bearing + 22.5) % 360.0) / 45.0).toInt() % 8
        val steppedKm = maxOf(5, ((distKm / 5.0).roundToInt() * 5))
        "${sectors[sector]} ${steppedKm}km"
    }
    return RadarMetricValues(radiusText, tierText, directionText)
}
