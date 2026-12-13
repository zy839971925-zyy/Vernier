package com.vernierweather.app.ui.now

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.draw.drawBehind
import com.vernierweather.app.ui.theme.LocalVernierEffects
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.material3.Text
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.material3.pulltorefresh.PullToRefreshDefaults
import androidx.compose.material3.pulltorefresh.rememberPullToRefreshState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.min
import androidx.compose.ui.unit.sp
import com.vernierweather.app.core.feedback.DialFeedbackEvent
import com.vernierweather.app.core.feedback.DialPhysicsController
import com.vernierweather.app.core.feedback.dialHourAxis
import com.vernierweather.app.core.feedback.dialDegreesAt
import com.vernierweather.app.core.matrix.WeatherVisualParams
import com.vernierweather.app.core.motion.KonghouMotionTokens
import com.vernierweather.app.core.motion.instrumentPressScale
import com.vernierweather.app.core.optics.AtmosphericOpticsEngine
import com.vernierweather.app.core.optics.HdrCapabilityResolver
import com.vernierweather.app.core.optics.WeatherRenderState
import com.vernierweather.app.ui.theme.VernierAndroidLayoutTier
import com.vernierweather.app.ui.theme.VernierWindowLayout
import com.vernierweather.app.domain.model.AppTab
import com.vernierweather.app.domain.model.WeatherGlyphType
import com.vernierweather.app.domain.model.WindUnit
import com.vernierweather.app.domain.model.WmoWeatherMapper
import com.vernierweather.app.ui.KonghouUiState
import com.vernierweather.app.ui.WeatherViewModel
import com.vernierweather.app.ui.components.AtmosphericInstrumentSection
import com.vernierweather.app.ui.components.DailyAdviceStrip
import com.vernierweather.app.ui.components.HourlyGlanceStrip
import com.vernierweather.app.ui.components.KonghouDial
import com.vernierweather.app.ui.components.LiveWeatherAtmosphereLayer
import com.vernierweather.app.ui.components.systemAnimationsDisabled
import com.vernierweather.app.ui.components.MinutelyPrecipStrip
import com.vernierweather.app.ui.components.MultiDayTimeTape
import com.vernierweather.app.ui.components.OdometerTempText
import com.vernierweather.app.ui.components.WeatherAlertBanner
import com.vernierweather.app.ui.components.WeatherInstrumentCell
import com.vernierweather.app.ui.components.WeatherInstrumentSection
import com.vernierweather.app.ui.components.navigationContentClearance
import com.vernierweather.app.ui.theme.SkyBlend
import com.vernierweather.app.ui.components.PrecipRhythmCard
import com.vernierweather.app.ui.components.WeatherDotMatrixCanvas
import com.vernierweather.app.ui.theme.KonghouTheme
import com.vernierweather.app.ui.theme.LocalKonghouColors
import com.vernierweather.app.ui.theme.SkyOverlayChromeState
import com.vernierweather.app.ui.theme.atmosphericKonghouColors
import kotlin.math.floor
import kotlin.math.roundToInt
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.abs

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun NowScreen(
    state: KonghouUiState,
    viewModel: WeatherViewModel,
    skyChrome: SkyOverlayChromeState = remember { SkyOverlayChromeState() },
    onRequestLocate: () -> Unit = {},
    modifier: Modifier = Modifier,
    isForeground: Boolean = true,
    hdrHeadroom: Float = HdrCapabilityResolver.SDR_HEADROOM
) {
    val baseColors = KonghouTheme.colors
    val view = LocalView.current
    val scope = rememberCoroutineScope()
    val scrollState = rememberSaveable(saver = LazyGridState.Saver) { LazyGridState() }
    val bundle = state.weatherBundle
    // A non-null bundle with no hourly payload is unrenderable: show the same
    // retry empty state as a null bundle instead of a blank page.
    if (bundle == null || bundle.hourlySlots.isEmpty()) {
        Box(
            modifier = modifier.fillMaxSize().padding(28.dp),
            contentAlignment = Alignment.Center
        ) {
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Text(
                    text = if (state.isRefreshing) "正在同步 ${state.activeCity.name} 气象数据…" else "暂无 ${state.activeCity.name} 气象数据",
                    fontSize = 16.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = baseColors.ink
                )
                if (!state.isRefreshing) {
                    Text(
                        text = "检查网络连接后重试，或前往城市页切换其他地点",
                        fontSize = 12.sp,
                        color = baseColors.sub
                    )
                    Box(
                        modifier = Modifier
                            .heightIn(min = 48.dp)
                            .clip(RoundedCornerShape(10.dp))
                            .background(baseColors.stripWell)
                            .border(1.dp, baseColors.hairline, RoundedCornerShape(10.dp))
                            .clickable { viewModel.refreshActiveCity() }
                            .padding(horizontal = 18.dp, vertical = 14.dp)
                    ) {
                        Text(text = "重新同步", fontSize = 13.sp, fontWeight = FontWeight.Medium, color = baseColors.ink)
                    }
                }
            }
        }
        return
    }
    val slots = bundle.hourlySlots
    val selectedIdx = state.selectedSlotIndex.coerceIn(0, (slots.lastIndex).coerceAtLeast(0))
    val rawSlot = slots.getOrElse(selectedIdx) { return }
    val rawNowSlot = slots.getOrElse(bundle.nowSlotIndex) { rawSlot }
    val isNow = selectedIdx == bundle.nowSlotIndex

    var lastScrollCity by rememberSaveable { mutableStateOf(bundle.city.id) }
    LaunchedEffect(bundle.city.id) {
        if (lastScrollCity != bundle.city.id) {
            scrollState.scrollToItem(0)
            lastScrollCity = bundle.city.id
        }
    }

    val activeSlot = remember(rawSlot, bundle, isNow) {
        if (isNow && bundle.fetchedAtEpochSeconds > 0L) {
            rawSlot.copy(
                tempC = bundle.currentTempC,
                apparentTempC = bundle.currentApparentC,
                humidityPercent = bundle.currentHumidity,
                precipMm = bundle.currentPrecipMm ?: rawSlot.precipMm,
                weatherCode = bundle.currentWeatherCode,
                isDay = bundle.currentIsDay,
                windSpeedKmh = bundle.currentWindKmh ?: rawSlot.windSpeedKmh,
                windDirDeg = bundle.currentWindDirDeg ?: rawSlot.windDirDeg,
                surfacePressureHpa = bundle.currentPressureHpa,
                windGustsKmh = bundle.currentWindGustsKmh ?: rawSlot.windGustsKmh,
                cloudCoverPercent = bundle.currentCloudCoverPercent ?: rawSlot.cloudCoverPercent,
                snowfallMm = bundle.currentSnowfallMm ?: rawSlot.snowfallMm
            )
        } else {
            rawSlot
        }
    }
    val nowSlot = remember(rawNowSlot, bundle) {
        if (bundle.fetchedAtEpochSeconds > 0L) {
            rawNowSlot.copy(
                tempC = bundle.currentTempC,
                weatherCode = bundle.currentWeatherCode,
                isDay = bundle.currentIsDay
            )
        } else {
            rawNowSlot
        }
    }

    val dialController = remember(bundle.city.id, slots, bundle.nowSlotIndex, bundle.fetchedAtEpochSeconds) {
        DialPhysicsController(
            minIndex = { 0 },
            maxIndex = { (slots.lastIndex).coerceAtLeast(0) },
            nowAnchorIndex = { bundle.nowSlotIndex },
            dayOffsetOf = { idx -> slots.getOrNull(idx)?.dayOffset ?: 0 },
            onDetentCommit = { idx, dir -> viewModel.onSlotSelected(idx, dir) },
            onFeedback = { ev, vel -> viewModel.dispatchFeedback(ev, view, vel) },
            initialIndex = selectedIdx
        )
    }

    val angleAxis = remember(slots) { dialHourAxis(slots.map { it.localHour }) }

    val hasDialPulse = dialController.hasActivePulse
    val allowPulse = state.preferences.motionEnabled && isForeground && !systemAnimationsDisabled()
    LaunchedEffect(dialController, hasDialPulse, allowPulse) {
        if (!hasDialPulse) return@LaunchedEffect
        if (!allowPulse) {
            dialController.decayPulses(1f)
            return@LaunchedEffect
        }
        var last = 0L
        while (isActive && dialController.hasActivePulse) {
            withFrameNanos { now ->
                if (last != 0L) {
                    val dt = ((now - last) / 1_000_000_000f).coerceAtMost(0.05f)
                    dialController.decayMidnightPulse(dt)
                }
                last = now
            }
        }
    }

    val glyphType = WmoWeatherMapper.toGlyphType(
        wmoCode = activeSlot.weatherCode,
        isDay = activeSlot.isDay,
        windSpeedKmh = activeSlot.windSpeedKmh,
        precipMm = activeSlot.precipMm
    )

    // 城市级物理天光预计算 LUT（一次性算完 48~72 槽位 <0.8ms，拖动拨盘期间 120Hz 零重组连续插值）
    val skyLut = remember(bundle.city.id, bundle.fetchedAtEpochSeconds, slots) {
        val fallbackNow = System.currentTimeMillis() / 1000L
        slots.mapIndexed { idx, slot ->
            val eff = if (idx == bundle.nowSlotIndex && bundle.fetchedAtEpochSeconds > 0L) {
                slot.copy(
                    weatherCode = bundle.currentWeatherCode,
                    isDay = bundle.currentIsDay,
                    windSpeedKmh = bundle.currentWindKmh ?: slot.windSpeedKmh,
                    precipMm = bundle.currentPrecipMm ?: slot.precipMm
                )
            } else slot
            val gType = WmoWeatherMapper.toGlyphType(
                wmoCode = eff.weatherCode,
                isDay = eff.isDay,
                windSpeedKmh = eff.windSpeedKmh,
                precipMm = eff.precipMm
            )
            AtmosphericOpticsEngine.evaluateSky(
                lat = bundle.city.latitude,
                lon = bundle.city.longitude,
                epochSeconds = if (eff.epochSeconds > 0L) eff.epochSeconds else fallbackNow,
                glyphType = gType
            )
        }
    }
    val usePhysicalSky = baseColors.isPhysicalSky && skyLut.isNotEmpty()
    val skyFrame = skyLut.getOrElse(selectedIdx) {
        AtmosphericOpticsEngine.evaluateSky(
            lat = bundle.city.latitude,
            lon = bundle.city.longitude,
            epochSeconds = activeSlot.epochSeconds.takeIf { it > 0L } ?: (System.currentTimeMillis() / 1000L),
            glyphType = glyphType
        )
    }

    // The backdrop keeps tracking the continuous position. Freeze chrome and weather
    // decoration until release, so crossing a luminance or weather boundary cannot flash.
    var settledFrame by remember(dialController) { mutableStateOf(skyFrame) }
    var settledSlot by remember(dialController) { mutableStateOf(activeSlot) }
    var settledGlyph by remember(dialController) { mutableStateOf(glyphType) }
    var settledDark by remember(dialController, usePhysicalSky) { mutableStateOf(skyFrame.isDarkSky) }
    var tapeHeld by remember(dialController) { mutableStateOf(false) }
    val scrubbing = tapeHeld || dialController.isEngaged
    val chromeFrame = if (scrubbing) settledFrame else skyFrame
    val decorSlot = if (scrubbing) settledSlot else activeSlot
    val decorGlyph = if (scrubbing) settledGlyph else glyphType
    val liveDarkSky = if (!usePhysicalSky) baseColors.isDark else if (scrubbing) {
        settledDark
    } else if (settledDark) {
        skyFrame.overallLuminance <= 0.30f
    } else {
        skyFrame.overallLuminance < 0.24f
    }

    val atmosphericColors = atmosphericKonghouColors(
        base = baseColors,
        skyFrame = chromeFrame,
        isDarkSky = liveDarkSky
    )
    val colors = atmosphericColors
    val weatherAccent = colors.signalAccent

    DisposableEffect(dialController, skyLut, usePhysicalSky) {
        val preview = if (usePhysicalSky) {
            {
                val v = dialController.visualVal.coerceIn(0f, skyLut.lastIndex.toFloat())
                val i = floor(v).toInt()
                SkyBlend(skyLut[i], skyLut[(i + 1).coerceAtMost(skyLut.lastIndex)], v - i)
            }
        } else null
        skyChrome.previewSky = preview
        onDispose { if (skyChrome.previewSky === preview) skyChrome.previewSky = null }
    }

    SideEffect {
        if (!scrubbing) {
            settledFrame = skyFrame
            settledSlot = activeSlot
            settledGlyph = glyphType
            settledDark = liveDarkSky
        }
        skyChrome.activeFrame = if (usePhysicalSky) chromeFrame else null
        skyChrome.isDarkSky = liveDarkSky
        skyChrome.isDarkTop = if (usePhysicalSky) (chromeFrame.isDarkTop || liveDarkSky) else baseColors.isDark
        skyChrome.isDarkBottom = if (usePhysicalSky) (chromeFrame.isDarkBottom || liveDarkSky) else baseColors.isDark
        skyChrome.liveFloorColor = if (usePhysicalSky) chromeFrame.extendedFloorColor else Color.Transparent
    }

    // 顶栏位于渐变的第一段。用两端中较差的对比度选字色，
    // 避免晨昏切换时在深浅字色之间插值出低对比度灰色。
    val headerInk = if (usePhysicalSky) {
        val top = chromeFrame.colorAt(0).luminance()
        val lower = chromeFrame.colorAt(1).luminance()
        val darkContrast = (minOf(top, lower) + 0.05f) / 0.05f
        val lightContrast = 1.05f / (maxOf(top, lower) + 0.05f)
        if (darkContrast >= lightContrast) Color.Black else Color.White
    } else baseColors.ink
    val headerSub = if (usePhysicalSky) headerInk else baseColors.sub

    // 拨盘划过黄金/蓝调晨昏线与落入雨雷时段的情境声触反馈
    LaunchedEffect(skyFrame.phaseTag) {
        if (dialController.isEngaged && (skyFrame.phaseTag == "蓝调时刻" || skyFrame.phaseTag == "黄金时刻")) {
            viewModel.dispatchFeedback(DialFeedbackEvent.SUN_BOUNDARY, view)
        }
    }
    LaunchedEffect(glyphType, dialController.isEngaged) {
        if (!dialController.isEngaged) {
            when (glyphType) {
                WeatherGlyphType.THUNDERSTORM -> viewModel.dispatchFeedback(DialFeedbackEvent.WEATHER_STORM, view)
                WeatherGlyphType.LIGHT_RAIN, WeatherGlyphType.HEAVY_RAIN ->
                    viewModel.dispatchFeedback(DialFeedbackEvent.WEATHER_RAIN, view)
                else -> Unit
            }
        }
    }
    val weatherName = WmoWeatherMapper.toChineseShortName(activeSlot.weatherCode, activeSlot.isDay)
    val nowWeatherName = WmoWeatherMapper.toChineseShortName(nowSlot.weatherCode, nowSlot.isDay)
    val tempDisplay = WmoWeatherMapper.formatTempNumber(activeSlot.tempC, state.preferences.tempUnit)
    val nowTempDisplay = WmoWeatherMapper.formatTempNumber(nowSlot.tempC, state.preferences.tempUnit)

    val activeDaySummary = remember(bundle.dailySummaries, activeSlot.epochSeconds, bundle.timezoneId) {
        val zone = runCatching { ZoneId.of(bundle.timezoneId) }.getOrDefault(ZoneId.of("Asia/Shanghai"))
        val iso = Instant.ofEpochSecond(activeSlot.epochSeconds).atZone(zone)
            .toLocalDate().format(DateTimeFormatter.ISO_LOCAL_DATE)
        bundle.dailySummaries.firstOrNull { it.dateIso == iso }
    }
    val dayHighC = activeDaySummary?.tempMaxC ?: bundle.todayHighC
    val dayLowC = activeDaySummary?.tempMinC ?: bundle.todayLowC
    val highDisplay = dayHighC?.let { WmoWeatherMapper.formatTempNumber(it, state.preferences.tempUnit) }
    val lowDisplay = dayLowC?.let { WmoWeatherMapper.formatTempNumber(it, state.preferences.tempUnit) }
    val apparentDisplay = WmoWeatherMapper.formatTempNumber(activeSlot.apparentTempC, state.preferences.tempUnit)
    val windDisplay = WmoWeatherMapper.formatWind(activeSlot.windSpeedKmh, activeSlot.windDirDeg, state.preferences.windUnit)

    val upcomingSlots = remember(slots, selectedIdx) {
        slots.drop(selectedIdx + 1).take(12)
    }
    val hasWeatherData = bundle.fetchedAtEpochSeconds > 0L
    val (instrumentNote, isAlertNote) = if (!hasWeatherData) {
        "预报尚未同步" to false
    } else WmoWeatherMapper.buildInstrumentNote(
        slot = activeSlot,
        todayHighC = dayHighC,
        todayLowC = dayLowC,
        unit = state.preferences.tempUnit,
        upcomingSlots = upcomingSlots,
        aqi = bundle.airQuality.takeIf { isNow }
    )

    val statusTimeText = remember(bundle.fetchedAtEpochSeconds, bundle.isCachedOffline, bundle.timezoneId, state.isRefreshing, isNow) {
        val zone = runCatching { ZoneId.of(bundle.timezoneId) }.getOrDefault(ZoneId.systemDefault())
        val zdt = Instant.ofEpochSecond(bundle.fetchedAtEpochSeconds).atZone(zone)
        val hhmm = "%02d:%02d".format(Locale.US, zdt.hour, zdt.minute)
        when {
            state.isRefreshing -> "更新中…"
            bundle.fetchedAtEpochSeconds == 0L -> "暂无实况"
            bundle.isCachedOffline -> "缓存 · $hhmm"
            isNow -> "实况更新 · $hhmm"
            else -> "预报更新 · $hhmm"
        }
    }

    val statusModeLabel = when {
        isNow -> "此刻"
        selectedIdx < bundle.nowSlotIndex -> "回看"
        else -> "预报"
    }

    val targetLedColor = when {
        isNow && !bundle.isCachedOffline -> colors.signalAccent
        bundle.isCachedOffline -> colors.sub
        else -> colors.ink
    }
    val ledColor by animateColorAsState(targetLedColor, if (state.preferences.motionEnabled) KonghouMotionTokens.ColorEffects else snap(), label = "LedColor")
    val heroTempAlpha by animateFloatAsState(if (isNow) 1f else 0.86f, if (state.preferences.motionEnabled) KonghouMotionTokens.FastEffects else snap(), label = "HeroAlpha")

    val returnNowAction: () -> Unit = {
        scope.launch {
            dialController.animateToTarget(bundle.nowSlotIndex, state.preferences.motionEnabled)
        }
    }

    val pullState = rememberPullToRefreshState()
    val hasActiveAlerts = bundle.activeAlerts.isNotEmpty()
    val animateBackdrop by remember(scrollState, hasActiveAlerts) {
        derivedStateOf {
            val overviewIdx = if (hasActiveAlerts) 1 else 0
            scrollState.firstVisibleItemIndex <= overviewIdx
        }
    }

    CompositionLocalProvider(LocalKonghouColors provides atmosphericColors) {
    PullToRefreshBox(
        isRefreshing = state.isRefreshing,
        onRefresh = {
            viewModel.dispatchFeedback(DialFeedbackEvent.PULL_REFRESH_ARM, view)
            viewModel.refreshActiveCity()
        },
        state = pullState,
        indicator = {
            PullToRefreshDefaults.Indicator(
                state = pullState,
                isRefreshing = state.isRefreshing,
                containerColor = colors.stripWell,
                color = colors.ink,
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .windowInsetsPadding(WindowInsets.statusBars.only(WindowInsetsSides.Top))
            )
        },
        modifier = modifier.fillMaxSize()
    ) {
        BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
            var lastLayoutTier by remember { mutableStateOf<VernierAndroidLayoutTier?>(null) }
            val windowLayout = remember(maxWidth, maxHeight) {
                VernierWindowLayout.resolve(maxWidth.value, maxHeight.value, lastLayoutTier)
            }
            SideEffect { lastLayoutTier = windowLayout.tier }
            val viewportH = maxHeight
            val safeDialSize = remember(windowLayout) { windowLayout.dialMaxDiameterDp }

            if (usePhysicalSky) {
                val renderState = remember(bundle.city.id, decorSlot, decorGlyph, chromeFrame, state.preferences.thunderFlashEnabled, state.preferences.motionEnabled) {
                    WeatherRenderState.resolve(
                        city = bundle.city,
                        slot = decorSlot,
                        glyphType = decorGlyph,
                        skyFrame = chromeFrame,
                        allowThunderFlash = state.preferences.thunderFlashEnabled && state.preferences.motionEnabled
                    )
                }
                LiveWeatherAtmosphereLayer(
                    glyphType = decorGlyph,
                    windSpeedKmh = decorSlot.windSpeedKmh.toFloat(),
                    isDarkSky = chromeFrame.isDarkTop,
                    isTwilight = chromeFrame.isTwilight,
                    motionEnabled = state.preferences.motionEnabled && state.preferences.ambientMotionEnabled,
                    pauseMotion = !isForeground || !animateBackdrop || scrubbing,
                    renderState = renderState,
                    skyFrame = chromeFrame,
                    hdrHeadroom = hdrHeadroom,
                    modifier = Modifier.fillMaxSize()
                )
            }

            if (usePhysicalSky && chromeFrame.isDarkTop && chromeFrame.colorAt(0).luminance() >= 0.08f) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(220.dp)
                        .background(
                            Brush.verticalGradient(
                                0.0f to Color(0xFF0B1320).copy(alpha = 0.62f),
                                0.48f to Color(0xFF0B1320).copy(alpha = 0.32f),
                                1.0f to Color.Transparent
                            )
                        )
                )
            }

            if (usePhysicalSky && chromeFrame.contentScrimAlphaBottom > 0.01f) {
                // Content-only sunny exposure veil. It sits below the LazyVerticalGrid
                // so the dial face itself is not tinted; alpha is derived from the
                // same frame the atmosphere is drawn from.
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(
                            Brush.verticalGradient(
                                0.0f to Color(0xFF0B1320).copy(alpha = chromeFrame.contentScrimAlphaTop),
                                0.58f to Color(0xFF0B1320).copy(alpha = chromeFrame.contentScrimAlphaMid),
                                1.0f to Color(0xFF0B1320).copy(alpha = chromeFrame.contentScrimAlphaBottom)
                            )
                        )
                )
            }

            val splitDeck = windowLayout.usesSplitColumns
            LazyVerticalGrid(
                columns = GridCells.Fixed(if (splitDeck) 2 else 1),
                state = scrollState,
                modifier = Modifier.fillMaxSize().windowInsetsPadding(
                    WindowInsets.statusBars.union(WindowInsets.displayCutout)
                        .only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal)
                ),
                contentPadding = PaddingValues(
                    start = windowLayout.horizontalPaddingDp,
                    end = windowLayout.horizontalPaddingDp,
                    top = 16.dp,
                    bottom = 24.dp + navigationContentClearance()
                ),
                horizontalArrangement = Arrangement.spacedBy(24.dp),
                verticalArrangement = Arrangement.spacedBy(24.dp)
            ) {
                if (hasActiveAlerts) {
                    item("alerts", span = { GridItemSpan(maxLineSpan) }) {
                        WeatherAlertBanner(
                            alerts = bundle.activeAlerts,
                            timezoneId = bundle.timezoneId,
                            accentColor = weatherAccent
                        )
                    }
                }
                item("overview") {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Spacer(modifier = Modifier.height(8.dp))

                // 1. 顶栏：可点击城市名 + 微过渡天气状态 + 40dp 精简三按钮
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.Top
                ) {
                    Column(modifier = Modifier.weight(1f).padding(end = 10.dp)) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp),
                            modifier = Modifier
                                .clip(RectangleShape)
                                .clickable { viewModel.selectTab(AppTab.CITIES, view) }
                                .padding(end = 4.dp)
                        ) {
                            Text(
                                text = bundle.city.name,
                                fontSize = 26.sp,
                                fontWeight = FontWeight.Bold,
                                color = headerInk,
                                letterSpacing = (-0.6).sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f, fill = false)
                            )
                            Text(
                                text = "⌄",
                                fontSize = 14.sp,
                                color = headerSub,
                                modifier = Modifier.padding(top = 1.dp)
                            )
                        }
                        if (bundle.city.fineLocationLabel.isNotBlank() &&
                            bundle.city.fineLocationLabel != bundle.city.name &&
                            bundle.city.fineLocationLabel != "${bundle.city.name}市"
                        ) {
                            Text(
                                text = bundle.city.fineLocationLabel,
                                fontSize = 11.5.sp,
                                fontWeight = FontWeight.Medium,
                                color = headerSub,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.padding(top = 2.dp)
                            )
                        }
                        Spacer(modifier = Modifier.height(6.dp))
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(5.dp)
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(5.dp)
                                    .clip(RectangleShape)
                                    .background(ledColor)
                            )
                            Text(
                                text = if (usePhysicalSky && skyFrame.isTwilight) "$statusModeLabel · ${skyFrame.phaseTag}" else statusModeLabel,
                                fontSize = 12.5.sp,
                                color = headerSub
                            )
                            Text(text = "·", fontSize = 12.5.sp, color = headerSub.copy(alpha = 0.6f))
                            val animateWeatherName = state.preferences.motionEnabled && !scrubbing
                            AnimatedContent(
                                targetState = weatherName,
                                transitionSpec = {
                                    if (animateWeatherName) {
                                        (fadeIn(tween(120)) + slideInVertically(tween(120)) { it / 6 })
                                            .togetherWith(fadeOut(tween(85)))
                                    } else {
                                        EnterTransition.None togetherWith ExitTransition.None
                                    }
                                },
                                label = "WeatherNameMorph"
                            ) { name ->
                                Text(text = name, fontSize = 13.5.sp, fontWeight = FontWeight.SemiBold, color = headerInk)
                            }
                        }
                        // Keep the vertical footprint when the selection passes the live anchor.
                        Box(
                            modifier = Modifier
                                .graphicsLayer { alpha = if (isNow) 0f else 1f }
                                .padding(top = 6.dp)
                                .clip(RectangleShape)
                                .background(
                                    if (colors.isPhysicalSky) Color.White.copy(alpha = if (colors.isDark) 0.05f else 0.14f)
                                    else colors.stripWell.copy(alpha = 0.65f)
                                )
                                .border(
                                    0.5.dp,
                                    if (colors.isPhysicalSky) Color.White.copy(alpha = 0.14f)
                                    else colors.hairline,
                                    RectangleShape
                                )
                                .then(if (isNow) Modifier.clearAndSetSemantics { }
                                    else Modifier.clickable(onClick = returnNowAction))
                                .padding(horizontal = 8.dp, vertical = 3.dp)
                        ) {
                            Text(
                                text = "↺ 此刻 ${nowTempDisplay}° $nowWeatherName",
                                fontSize = 11.sp,
                                fontWeight = FontWeight.Medium,
                                color = headerInk.copy(alpha = 0.88f)
                            )
                        }
                    }

                    Column(horizontalAlignment = Alignment.End) {
                        Row(horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                            HeaderVectorButton(
                                contentDesc = "定位当前城市",
                                onClick = {
                                    viewModel.dispatchFeedback(DialFeedbackEvent.CONTROL_TOGGLE, view)
                                    onRequestLocate()
                                }
                            ) {
                                val s = size.minDimension / 24f
                                val sw = 1.65.dp.toPx()
                                val col = if (state.isLocating) colors.signalAccent else headerInk
                                drawCircle(col, radius = 4.2f * s, center = Offset(12f * s, 12f * s), style = Stroke(sw))
                                drawLine(col, Offset(12f * s, 4f * s), Offset(12f * s, 7.2f * s), sw, StrokeCap.Round)
                                drawLine(col, Offset(12f * s, 16.8f * s), Offset(12f * s, 20f * s), sw, StrokeCap.Round)
                                drawLine(col, Offset(4f * s, 12f * s), Offset(7.2f * s, 12f * s), sw, StrokeCap.Round)
                                drawLine(col, Offset(16.8f * s, 12f * s), Offset(20f * s, 12f * s), sw, StrokeCap.Round)
                            }

                            HeaderVectorButton(
                                contentDesc = if (colors.isDark) "切换到纸白模式" else "切换到深黑模式",
                                onClick = { viewModel.toggleQuickTheme(colors.isDark, view) }
                            ) { drawThemeIcon(colors.isDark, headerInk) }

                            HeaderVectorButton(
                                contentDesc = "仪器偏好设置",
                                onClick = { viewModel.setShowSettings(true, view) }
                            ) { drawSettingsSlidersIcon(headerInk) }
                        }
                        Spacer(modifier = Modifier.height(5.dp))
                        Text(
                            text = statusTimeText,
                            style = KonghouTheme.tabularNumberStyle.copy(fontSize = 11.sp, color = headerSub),
                            modifier = Modifier
                                .clip(RectangleShape)
                                .clickable {
                                    viewModel.dispatchFeedback(DialFeedbackEvent.TICK_NORMAL, view)
                                    viewModel.refreshActiveCity()
                                }
                                .padding(horizontal = 4.dp, vertical = 2.dp)
                        )
                    }
                }

                Spacer(modifier = Modifier.height(6.dp))

                Box {
                    KonghouDial(
                        controller = dialController,
                        periodSteps = 24f,
                        angleFromVisual = { dialDegreesAt(angleAxis, it) },
                        motionEnabled = state.preferences.motionEnabled,
                        dialSize = safeDialSize
                    ) {
                        WeatherDotMatrixCanvas(
                            params = WeatherVisualParams(
                                type = glyphType,
                                windSpeedKmh = activeSlot.windSpeedKmh.toFloat(),
                                windDirDeg = activeSlot.windDirDeg.toFloat(),
                                precipMmHr = activeSlot.precipMm.toFloat(),
                                precipProb = (activeSlot.precipProbPercent ?: 0) / 100f,
                                isHeavySnow = activeSlot.weatherCode == 75 || activeSlot.weatherCode == 86,
                                isDust = activeSlot.windSpeedKmh >= 42.0 && (activeSlot.precipProbPercent ?: 0) < 15
                            ),
                            flowDir = state.flowDir,
                            motionEnabled = state.preferences.motionEnabled,
                            pauseMotion = !isForeground || !animateBackdrop,
                            allowThunderFlash = state.preferences.thunderFlashEnabled,
                            isScrubbing = scrubbing
                        )
                    }
                }

                Spacer(modifier = Modifier.height(8.dp))

                // 3. 主温度读数 + 右侧高低温/体感（加 weight(1f) 与单行省略防右缘裁切，彻底消除与研判行的体感重复）
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.Bottom
                ) {
                    OdometerTempText(
                        value = tempDisplay,
                        suffix = "°",
                        style = KonghouTheme.typography.heroTempStyle.copy(color = colors.ink),
                        animateRoll = state.preferences.motionEnabled && !scrubbing,
                        modifier = Modifier.graphicsLayer { alpha = heroTempAlpha }
                    )

                    Column(
                        horizontalAlignment = Alignment.End,
                        modifier = Modifier
                            .weight(1f)
                            .padding(start = 12.dp, bottom = 4.dp)
                    ) {
                        Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                            Column(horizontalAlignment = Alignment.End) {
                                Text(text = "最高", fontSize = 11.sp, color = colors.sub)
                                Text(
                                    text = highDisplay?.let { "${it}°" } ?: "—",
                                    style = KonghouTheme.tabularNumberStyle.copy(
                                        fontSize = 19.sp,
                                        fontWeight = FontWeight.Bold,
                                        color = colors.ink
                                    )
                                )
                            }
                            Column(horizontalAlignment = Alignment.End) {
                                Text(text = "最低", fontSize = 11.sp, color = colors.sub)
                                Text(
                                    text = lowDisplay?.let { "${it}°" } ?: "—",
                                    style = KonghouTheme.tabularNumberStyle.copy(
                                        fontSize = 19.sp,
                                        fontWeight = FontWeight.Bold,
                                        color = colors.ink
                                    )
                                )
                            }
                        }
                        Spacer(modifier = Modifier.height(4.dp))
                        val diff = apparentDisplay - tempDisplay
                        val feelTag = when {
                            diff >= 3 -> " · 偏闷"
                            diff <= -3 -> " · 偏凉"
                            else -> ""
                        }
                        Text(
                            text = "体感 ${apparentDisplay}°$feelTag",
                            style = KonghouTheme.tabularNumberStyle.copy(fontSize = 12.sp, color = colors.sub),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }

                    }
                }

                item("timeline") {
                    Column(verticalArrangement = Arrangement.spacedBy(24.dp)) {
                    WeatherInstrumentSection {
                        MultiDayTimeTape(
                            slots = slots,
                            nowSlotIndex = bundle.nowSlotIndex,
                            selectedIndex = selectedIdx,
                            controller = dialController,
                            motionEnabled = state.preferences.motionEnabled,
                            onReturnNow = returnNowAction,
                            onPointerHeld = { tapeHeld = it },
                            instrumentNote = instrumentNote,
                            isAlertNote = isAlertNote
                        )
                    }
                    WeatherInstrumentSection(title = "天气详情") {
                        Row(
                            Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalAlignment = Alignment.Top
                        ) {
                            val probPct = activeSlot.precipProbPercent
                            val humPct = activeSlot.humidityPercent
                            val windKmh = activeSlot.windSpeedKmh
                            WeatherInstrumentCell(
                                title = "降水概率",
                                subTag = "",
                                value = probPct?.toString() ?: "—",
                                unit = if (probPct != null) "%" else "",
                                note = when {
                                    probPct == null -> "待同步"
                                    probPct >= 70 -> "高概率 · 备雨具"
                                    probPct >= 40 -> "中概率 · 备雨具"
                                    else -> "偏低 · 维持晴好"
                                },
                                fraction = ((probPct ?: 0) / 100f).coerceIn(0f, 1f),
                                modifier = Modifier.weight(1f)
                            )
                            WeatherInstrumentCell(
                                title = "湿度",
                                subTag = "",
                                value = humPct?.toString() ?: "--",
                                unit = if (humPct != null) "%" else "",
                                note = when {
                                    humPct == null -> "待同步"
                                    humPct >= 80 -> "闷热 · 体感潮湿"
                                    humPct >= 60 -> "湿润 · 略感潮湿"
                                    humPct >= 40 -> "舒适 · 体感温和"
                                    else -> "干爽 · 体感偏干"
                                },
                                fraction = ((humPct ?: 0).toFloat() / 100f).coerceIn(0f, 1f),
                                modifier = Modifier.weight(1f)
                            )
                            // 风况拆分：方向作子标、数值作 26pt 主读数，避免“东北风 1 级”整句在窄格溢出；
                            // 内容与 windDisplay 完全等价（方向 + 等级/速度 + 单位），未丢失方向信息
                            val windDir = WmoWeatherMapper.windDirectionZh(activeSlot.windDirDeg)
                            val windUnit = state.preferences.windUnit
                            val windBeaufort = WmoWeatherMapper.toBeaufortScale(windKmh)
                            val windSubTag = if (windBeaufort == 0 && windUnit == WindUnit.BEAUFORT) "" else "$windDir 风"
                            val windValue = when (windUnit) {
                                WindUnit.BEAUFORT -> "$windBeaufort"
                                WindUnit.KMH -> "${windKmh.roundToInt()}"
                                WindUnit.MS -> "%.1f".format(Locale.US, windKmh / 3.6)
                            }
                            val windUnitText = when (windUnit) {
                                WindUnit.BEAUFORT -> "级"
                                WindUnit.KMH -> "km/h"
                                WindUnit.MS -> "m/s"
                            }
                            WeatherInstrumentCell(
                                title = "风况",
                                subTag = windSubTag,
                                value = windValue,
                                unit = windUnitText,
                                note = when {
                                    windKmh >= 40.0 -> "风力较强 · 注意出行"
                                    windKmh >= 20.0 -> "风势温和 · 体感舒适"
                                    else -> "风力微弱 · 体感平静"
                                },
                                fraction = (windKmh.toFloat() / 60f).coerceIn(0f, 1f),
                                modifier = Modifier.weight(1.25f)
                            )
                        }
                    }
                    if (hasWeatherData) {
                        WeatherInstrumentSection(title = "出行建议") {
                            DailyAdviceStrip(activeSlot, upcomingSlots, bundle.airQuality, weatherAccent)
                        }
                    }
                    }
                }
                if (hasWeatherData && bundle.minutelyPrecipitation.isNotEmpty()) {
                    item("minutely") {
                        WeatherInstrumentSection {
                            MinutelyPrecipStrip(
                                summary = bundle.minutelySummary,
                                points = bundle.minutelyPrecipitation,
                                timezoneId = bundle.timezoneId,
                                accentColor = weatherAccent
                            )
                        }
                    }
                }
                if (hasWeatherData) item("precipitation") {
                    WeatherInstrumentSection {
                    PrecipRhythmCard(
                        slots = slots,
                        nowSlotIndex = bundle.nowSlotIndex,
                        selectedIndex = selectedIdx,
                        accentColor = weatherAccent,
                        isScrubbing = scrubbing,
                        onSelectSlot = { idx ->
                            scope.launch { dialController.animateToTarget(idx, state.preferences.motionEnabled) }
                        }
                    )
                    }
                }
                item("hourly") {
                    WeatherInstrumentSection {
                        HourlyGlanceStrip(
                            slots = slots,
                            nowSlotIndex = bundle.nowSlotIndex,
                            selectedIndex = selectedIdx,
                            tempUnit = state.preferences.tempUnit,
                            accentColor = weatherAccent,
                            isScrubbing = scrubbing,
                            onSelectSlot = { idx ->
                                scope.launch { dialController.animateToTarget(idx, state.preferences.motionEnabled) }
                            }
                        )
                    }
                }
                item("instruments", span = { GridItemSpan(maxLineSpan) }) {
                    WeatherInstrumentSection {
                        AtmosphericInstrumentSection(
                            activeSlot = activeSlot,
                            currentTempC = bundle.currentTempC,
                            timezoneId = bundle.timezoneId,
                            dailySummaries = bundle.dailySummaries,
                            airQuality = bundle.airQuality,
                            tempUnit = state.preferences.tempUnit,
                            isNow = isNow,
                            stepOffset = selectedIdx - bundle.nowSlotIndex,
                            isScrubbing = scrubbing,
                            accentColor = weatherAccent,
                            lifestyleIndices = bundle.lifestyleIndices,
                            provenance = bundle.provenance ?: state.activeProvenance,
                            dataSourceMode = state.preferences.dataSourceMode,
                            fetchedAtEpochSeconds = bundle.fetchedAtEpochSeconds,
                            isCachedOffline = bundle.isCachedOffline
                        )
                    }
                }

            }
        }
    }
    }
}

@Composable
private fun HeaderVectorButton(
    contentDesc: String,
    onClick: () -> Unit,
    drawIcon: DrawScope.() -> Unit
) {
    val colors = KonghouTheme.colors
    val interaction = remember { MutableInteractionSource() }
    val isPressed by interaction.collectIsPressedAsState()
    val motion = LocalVernierEffects.current.motionEnabled
    val wash = if (colors.isDark) Color.White else Color(0xFF141B26)
    val pressAlpha = animateFloatAsState(
        if (isPressed) 0.14f else 0f,
        if (motion) KonghouMotionTokens.FastEffects else snap(),
        label = "HeaderPress"
    )
    Box(
        modifier = Modifier
            .instrumentPressScale(interaction, pressedScale = 0.92f, enabled = motion)
            .size(44.dp)
            .clip(CircleShape)
            .drawBehind { drawCircle(wash.copy(alpha = pressAlpha.value.coerceIn(0f, 1f))) }
            .clickable(interactionSource = interaction, indication = null, onClick = onClick)
            .semantics { contentDescription = contentDesc },
        contentAlignment = Alignment.Center
    ) {
        Canvas(modifier = Modifier.size(17.dp), onDraw = drawIcon)
    }
}

/** 极简半圆明暗双色对比图标（彻底区分于底栏「天气」太阳图标，夜间不再撞脸） */
private fun DrawScope.drawThemeIcon(isDark: Boolean, color: Color) {
    val u = size.minDimension / 24f
    val stroke = Stroke(width = 1.65.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round)
    if (isDark) {
        // 半圆明暗对比环：直观代表切换浅色
        drawCircle(color, radius = 6.8f * u, center = Offset(12f * u, 12f * u), style = stroke)
        val half = Path().apply {
            moveTo(12f * u, 5.2f * u)
            cubicTo(15.8f * u, 5.2f * u, 18.8f * u, 8.2f * u, 18.8f * u, 12f * u)
            cubicTo(18.8f * u, 15.8f * u, 15.8f * u, 18.8f * u, 12f * u, 18.8f * u)
            close()
        }
        drawPath(half, color = color)
    } else {
        val moon = Path().apply {
            moveTo(18.8f * u, 15f * u)
            cubicTo(14.6f * u, 16.5f * u, 9.6f * u, 13.8f * u, 9.1f * u, 5.3f * u)
            cubicTo(4.8f * u, 6.9f * u, 3.3f * u, 12.2f * u, 5.9f * u, 16.3f * u)
            cubicTo(8.5f * u, 20.4f * u, 14.4f * u, 20.6f * u, 18.8f * u, 15f * u)
            close()
        }
        drawPath(moon, color, style = stroke)
    }
}

private fun DrawScope.drawSettingsSlidersIcon(color: Color) {
    val u = size.minDimension / 24f
    val w = 1.65.dp.toPx()
    val stroke = Stroke(width = w, cap = StrokeCap.Round)
    drawLine(color, Offset(4f * u, 8.5f * u), Offset(10.5f * u, 8.5f * u), w, StrokeCap.Round)
    drawLine(color, Offset(15.5f * u, 8.5f * u), Offset(20f * u, 8.5f * u), w, StrokeCap.Round)
    drawCircle(color, radius = 2.3f * u, center = Offset(13f * u, 8.5f * u), style = stroke)

    drawLine(color, Offset(4f * u, 15.5f * u), Offset(8.5f * u, 15.5f * u), w, StrokeCap.Round)
    drawLine(color, Offset(13.5f * u, 15.5f * u), Offset(20f * u, 15.5f * u), w, StrokeCap.Round)
    drawCircle(color, radius = 2.3f * u, center = Offset(11f * u, 15.5f * u), style = stroke)
}

