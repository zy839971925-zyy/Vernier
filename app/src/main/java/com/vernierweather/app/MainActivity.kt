package com.vernierweather.app

import android.content.Context
import android.graphics.Color as AndroidColor
import android.os.Build
import android.os.Bundle
import android.os.PowerManager
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.view.WindowCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.vernierweather.app.core.feedback.DialFeedbackEvent
import com.vernierweather.app.core.optics.rememberDisplayHdrHeadroom
import com.vernierweather.app.data.location.NativeLocationProvider
import com.vernierweather.app.domain.model.AppTab
import com.vernierweather.app.domain.model.ColorMode
import com.vernierweather.app.domain.model.ThemePreference
import com.vernierweather.app.ui.WeatherViewModel
import com.vernierweather.app.ui.city.CityScreen
import com.vernierweather.app.ui.components.MinimalBottomBar
import com.vernierweather.app.ui.components.VernierNavigationHeight
import com.vernierweather.app.ui.components.swipeVernierTabs
import com.vernierweather.app.ui.now.NowScreen
import com.vernierweather.app.ui.radar.RadarScreen
import com.vernierweather.app.ui.settings.SettingsSheet
import com.vernierweather.app.ui.theme.KonghouTheme
import com.vernierweather.app.ui.theme.LocalContentHazeState
import com.vernierweather.app.ui.theme.LocalKonghouColors
import com.vernierweather.app.ui.theme.LocalSkyHazeState
import com.vernierweather.app.ui.theme.LocalVernierEffects
import com.vernierweather.app.ui.theme.SkyOverlayChromeState
import com.vernierweather.app.ui.theme.VernierEffects
import com.vernierweather.app.ui.theme.atmosphericKonghouColors
import com.vernierweather.app.ui.theme.vernierBackdrop
import dev.chrisbanes.haze.hazeSource
import dev.chrisbanes.haze.rememberHazeState

class MainActivity : ComponentActivity() {

    private val viewModel: WeatherViewModel by viewModels {
        val app = application as KonghouApp
        WeatherViewModel.Factory(
            appContext = app.applicationContext,
            repository = app.repository,
            prefsStore = app.preferencesStore,
            locationProvider = app.locationProvider,
            hapticEngine = app.hapticEngine,
            soundEngine = app.soundEngine,
            credentialStore = app.credentialStore
        )
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.auto(AndroidColor.TRANSPARENT, AndroidColor.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.auto(AndroidColor.TRANSPARENT, AndroidColor.TRANSPARENT)
        )
        super.onCreate(savedInstanceState)

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            window.isNavigationBarContrastEnforced = false
        }

        setContent {
            val context = LocalContext.current
            val state by viewModel.uiState.collectAsStateWithLifecycle()
            val systemDark = isSystemInDarkTheme()
            val isDark = when (state.preferences.theme) {
                ThemePreference.SYSTEM -> systemDark
                ThemePreference.LIGHT -> false
                ThemePreference.DARK -> true
            }
            var powerSaveMode by remember(context) {
                mutableStateOf((context.getSystemService(Context.POWER_SERVICE) as? PowerManager)?.isPowerSaveMode == true)
            }
            val powerManager = remember(context) { context.getSystemService(Context.POWER_SERVICE) as? PowerManager }
            com.vernierweather.app.ui.components.ObserveVernierPowerMode(powerManager) { powerSaveMode = it }
            val lifecycleOwner = LocalLifecycleOwner.current
            DisposableEffect(lifecycleOwner, context) {
                val observer = LifecycleEventObserver { _, event ->
                    if (event == Lifecycle.Event.ON_RESUME) {
                        powerSaveMode = (context.getSystemService(Context.POWER_SERVICE) as? PowerManager)?.isPowerSaveMode == true
                    }
                }
                lifecycleOwner.lifecycle.addObserver(observer)
                onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
            }

            var pendingIsFirstLaunch by remember { mutableStateOf(false) }
            val locationPermLauncher = rememberLauncherForActivityResult(
                contract = ActivityResultContracts.RequestMultiplePermissions()
            ) { grants ->
                val granted = grants.values.any { it } || NativeLocationProvider.hasAnyLocationPermission(context)
                if (granted) {
                    viewModel.locateCurrentCity()
                } else {
                    viewModel.onLocationPermissionDenied(isFirstLaunch = pendingIsFirstLaunch)
                }
            }

            LaunchedEffect(state.isPrefsLoaded, state.preferences.hasPromptedLocationOnce) {
                if (!state.isPrefsLoaded) return@LaunchedEffect
                if (!state.preferences.hasPromptedLocationOnce) {
                    viewModel.markLocationPromptedOnce()
                    if (NativeLocationProvider.hasAnyLocationPermission(context)) {
                        viewModel.locateCurrentCity()
                    } else {
                        pendingIsFirstLaunch = true
                        locationPermLauncher.launch(NativeLocationProvider.REQUIRED_PERMISSIONS)
                    }
                }
            }

            LaunchedEffect(state.isPrefsLoaded, state.activeCity.id, isDark) {
                if (state.isPrefsLoaded) {
                    viewModel.onThemeOrCityReady(isDark)
                }
            }

            val requestLocateAction: () -> Unit = {
                if (NativeLocationProvider.hasAnyLocationPermission(context)) {
                    viewModel.locateCurrentCity()
                } else {
                    pendingIsFirstLaunch = false
                    locationPermLauncher.launch(NativeLocationProvider.REQUIRED_PERMISSIONS)
                }
            }

            val skyChrome = remember { SkyOverlayChromeState() }
            val skyHazeState = rememberHazeState()
            val contentHazeState = rememberHazeState()
            val hdrHeadroom = rememberDisplayHdrHeadroom(
                activity = this@MainActivity,
                physicalSkyActive = state.preferences.colorMode == ColorMode.PHYSICAL_SKY,
                isPowerSaveMode = powerSaveMode
            )
            val isPhysicalNow = state.preferences.colorMode == ColorMode.PHYSICAL_SKY &&
                skyChrome.activeFrame != null

            val effectiveStatusBarDark = if (isPhysicalNow) skyChrome.isDarkTop else isDark
            val effectiveNavBarDark = if (isPhysicalNow) skyChrome.isDarkBottom else isDark

            LaunchedEffect(effectiveStatusBarDark, effectiveNavBarDark) {
                WindowCompat.getInsetsController(window, window.decorView).apply {
                    isAppearanceLightStatusBars = !effectiveStatusBarDark
                    isAppearanceLightNavigationBars = !effectiveNavBarDark
                }
            }

            KonghouTheme(
                darkTheme = isDark,
                typographyStyle = state.preferences.typographyStyle,
                colorMode = state.preferences.colorMode
            ) {
                CompositionLocalProvider(
                    LocalVernierEffects provides VernierEffects(
                        glassLevel = state.preferences.glassLevel,
                        motionEnabled = state.preferences.motionEnabled,
                        powerSaveMode = powerSaveMode
                    ),
                    // M4 conservative degrade: on power-save, drop Haze entirely
                    // (no hazeSource recording; glass falls back to tint via VernierEffects).
                    LocalSkyHazeState provides if (powerSaveMode) null else skyHazeState,
                    LocalContentHazeState provides if (powerSaveMode) null else contentHazeState
                ) {
                    val view = LocalView.current
                    val baseColors = KonghouTheme.colors
                    val tabColors = atmosphericKonghouColors(baseColors, skyChrome.activeFrame, skyChrome.isDarkSky)
                    val activeTabNow by rememberUpdatedState(state.activeTab)
                    val swipeAction = remember(view, viewModel) {
                        { direction: Int ->
                            AppTab.entries.getOrNull(activeTabNow.ordinal + direction)?.let {
                                viewModel.selectTab(it, view)
                            }
                            Unit
                        }
                    }
                    Box(Modifier.fillMaxSize()) {
                        // Layer 1: Dedicated physical sky backdrop source for WeatherSectionCard (zero scroll re-recording)
                        Box(
                            Modifier
                                .fillMaxSize()
                                .then(if (powerSaveMode) Modifier else Modifier.hazeSource(state = skyHazeState))
                                .vernierBackdrop(
                                    enabled = state.preferences.colorMode == ColorMode.PHYSICAL_SKY,
                                    fallback = baseColors.surface,
                                    sky = skyChrome
                                )
                        )

                        val stateHolder = rememberSaveableStateHolder()
                        // Layer 2: Interactive page content (source for floating MinimalBottomBar)
                        AnimatedContent(
                            targetState = state.activeTab,
                            modifier = Modifier
                                .fillMaxSize()
                                .clipToBounds()
                                .then(if (powerSaveMode) Modifier else Modifier.hazeSource(state = contentHazeState)),
                            transitionSpec = {
                                if (!state.preferences.motionEnabled) {
                                    EnterTransition.None togetherWith ExitTransition.None
                                } else {
                                    val direction = if (targetState.ordinal > initialState.ordinal) 1 else -1
                                    val enter = slideInHorizontally(tween(235, easing = FastOutSlowInEasing)) {
                                        direction * (it / 13)
                                    } + fadeIn(tween(180), initialAlpha = 0.20f)
                                    val exit = slideOutHorizontally(tween(185, easing = FastOutSlowInEasing)) {
                                        -direction * (it / 20)
                                    } + fadeOut(tween(115, delayMillis = 30))
                                    enter togetherWith exit
                                }
                            },
                            label = "VernierPageChange"
                        ) { tab ->
                            val foreground = tab == state.activeTab
                            stateHolder.SaveableStateProvider(tab.name) {
                                Box(Modifier.fillMaxSize().swipeVernierTabs(foreground && !state.showSettings, swipeAction)) {
                                    when (tab) {
                                        AppTab.NOW -> NowScreen(
                                            state = state,
                                            viewModel = viewModel,
                                            skyChrome = skyChrome,
                                            onRequestLocate = requestLocateAction,
                                            isForeground = foreground,
                                            hdrHeadroom = hdrHeadroom
                                        )
                                        AppTab.RADAR -> CompositionLocalProvider(LocalKonghouColors provides tabColors) {
                                            RadarScreen(state = state, viewModel = viewModel)
                                        }
                                        AppTab.CITIES -> CompositionLocalProvider(LocalKonghouColors provides tabColors) {
                                            CityScreen(
                                                state = state,
                                                viewModel = viewModel,
                                                onRequestLocate = requestLocateAction
                                            )
                                        }
                                    }
                                }
                            }
                        }

                        // Layer 3: Floating translucent navigation capsule & toast
                        CompositionLocalProvider(LocalKonghouColors provides baseColors) {
                            MinimalBottomBar(
                                activeTab = state.activeTab,
                                darkBackdrop = effectiveNavBarDark,
                                motionEnabled = state.preferences.motionEnabled,
                                onToggleFeedback = { viewModel.dispatchFeedback(DialFeedbackEvent.CONTROL_TOGGLE, view) },
                                onSelect = { viewModel.selectTab(it, view) },
                                modifier = Modifier.align(Alignment.BottomStart)
                            )

                            AnimatedVisibility(
                                visible = state.errorHint != null,
                                enter = fadeIn(tween(150)),
                                exit = fadeOut(tween(180)),
                                modifier = Modifier
                                    .align(Alignment.BottomCenter)
                                    .navigationBarsPadding()
                                    .padding(bottom = VernierNavigationHeight + 20.dp, start = 24.dp, end = 24.dp)
                            ) {
                                Box(
                                    modifier = Modifier
                                        .clip(RoundedCornerShape(12.dp))
                                        .background(baseColors.stripWell)
                                        .border(1.dp, baseColors.hairline, RoundedCornerShape(12.dp))
                                        .padding(horizontal = 14.dp, vertical = 8.dp)
                                ) {
                                    Text(
                                        text = state.errorHint.orEmpty(),
                                        fontSize = 12.sp,
                                        color = baseColors.ink
                                    )
                                }
                            }
                        }

                        if (state.showSettings) {
                            SettingsSheet(
                                prefs = state.preferences,
                                viewModel = viewModel,
                                uiState = state,
                                onDismiss = { viewModel.setShowSettings(false) }
                            )
                        }
                    }
                }
            }
        }
    }
}
