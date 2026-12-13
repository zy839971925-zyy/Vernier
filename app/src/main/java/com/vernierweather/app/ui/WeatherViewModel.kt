package com.vernierweather.app.ui

import android.content.Context
import android.graphics.Bitmap
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.view.View
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.vernierweather.app.core.feedback.DialFeedbackEvent
import com.vernierweather.app.core.feedback.KonghouHapticEngine
import com.vernierweather.app.core.feedback.KonghouSoundEngine
import com.vernierweather.app.data.local.CityCatalog
import com.vernierweather.app.data.local.PreferencesStore
import com.vernierweather.app.data.local.QWeatherHostValidator
import com.vernierweather.app.data.local.QWeatherStoredCredentials
import com.vernierweather.app.data.local.SecureCredentialStore
import com.vernierweather.app.data.location.NativeLocationProvider
import com.vernierweather.app.data.location.NativeLocationResult
import com.vernierweather.app.data.provider.ProviderConnectionTestResult
import com.vernierweather.app.data.provider.WeatherDataProvenance
import com.vernierweather.app.data.repository.WeatherRepository
import com.vernierweather.app.domain.model.AppTab
import com.vernierweather.app.domain.model.CityRecord
import com.vernierweather.app.domain.model.ColorMode
import com.vernierweather.app.domain.model.GlassLevel
import com.vernierweather.app.domain.model.QWeatherAuthMode
import com.vernierweather.app.domain.model.selectionAfterRefresh
import com.vernierweather.app.domain.model.RadarFrameSample
import com.vernierweather.app.domain.model.RadarLayerMode
import com.vernierweather.app.domain.model.RadarTimeline
import com.vernierweather.app.domain.model.TempUnit
import com.vernierweather.app.domain.model.ThemePreference
import com.vernierweather.app.domain.model.TypographyStyle
import com.vernierweather.app.domain.model.UserPreferences
import com.vernierweather.app.domain.model.WeatherBundle
import com.vernierweather.app.domain.model.WeatherDataSourceMode
import com.vernierweather.app.domain.model.WeatherRefreshPolicy
import com.vernierweather.app.domain.model.WindUnit
import com.vernierweather.app.widget.KonghouWidgetUpdater
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.supervisorScope
import kotlinx.coroutines.withContext
import java.util.concurrent.atomic.AtomicInteger

sealed interface ProviderConnectionTestState {
    data object Idle : ProviderConnectionTestState
    data object Testing : ProviderConnectionTestState
    data class Completed(val result: ProviderConnectionTestResult) : ProviderConnectionTestState
}

data class KonghouUiState(
    val isPrefsLoaded: Boolean = false,
    val activeTab: AppTab = AppTab.NOW,
    val preferences: UserPreferences = UserPreferences(),
    val savedCities: List<CityRecord> = CityCatalog.defaultCities,
    val activeCity: CityRecord = CityCatalog.defaultCities.first(),
    val weatherBundle: WeatherBundle? = null,
    val selectedSlotIndex: Int = 6,
    val flowDir: Int = 1,
    val isRefreshing: Boolean = false,
    val errorHint: String? = null,
    val radarMode: RadarLayerMode = RadarLayerMode.LIVE_RADAR,
    val radarFrames: List<RadarFrameSample> = emptyList(),
    val radarNowIndex: Int = 0,
    val radarFrameIndex: Int = 0,
    val hasLiveRadarPast: Boolean = false,
    val radarBasemap: Bitmap? = null,
    val isRadarPlaying: Boolean = false,
    val isRadarFallback: Boolean = false,
    val isRadarLoading: Boolean = false,
    val searchQuery: String = "",
    val searchResults: List<CityRecord> = emptyList(),
    val isSearching: Boolean = false,
    val isLocating: Boolean = false,
    val citySummaries: Map<String, WeatherBundle> = emptyMap(),
    val showSettings: Boolean = false,
    val activeProvenance: WeatherDataProvenance? = null,
    val connectionTestState: ProviderConnectionTestState = ProviderConnectionTestState.Idle,
    val hasQWeatherApiKey: Boolean = false,
    val hasQWeatherJwtCredentials: Boolean = false
)

private data class RadarTimelineCacheEntry(
    val fetchedAtMs: Long,
    val timeline: RadarTimeline
)

class WeatherViewModel(
    private val appContext: Context,
    private val repository: WeatherRepository,
    private val prefsStore: PreferencesStore,
    private val locationProvider: NativeLocationProvider,
    private val hapticEngine: KonghouHapticEngine,
    private val soundEngine: KonghouSoundEngine,
    private val credentialStore: SecureCredentialStore? = null
) : ViewModel() {

    private val _uiState = MutableStateFlow(KonghouUiState())
    val uiState: StateFlow<KonghouUiState> = _uiState.asStateFlow()

    @OptIn(ExperimentalCoroutinesApi::class)
    private val cityWarmDispatcher = Dispatchers.IO.limitedParallelism(3)

    private var weatherJob: Job? = null
    private var selectJob: Job? = null
    private var radarLoadJob: Job? = null
    private var basemapJob: Job? = null
    private var preloadJob: Job? = null
    private var cityWarmJob: Job? = null
    private var searchJob: Job? = null
    private var toastJob: Job? = null
    private var connectionTestJob: Job? = null
    private var previewCity: CityRecord? = null
    private var networkCallback: ConnectivityManager.NetworkCallback? = null
    private var lastNetworkAvailable: Boolean = true
    private var lastKnownDark: Boolean = false
    private val cityEpoch = AtomicInteger(0)
    private val radarTimelineCache = mutableMapOf<String, RadarTimelineCacheEntry>()

    init {
        viewModelScope.launch { soundEngine.warmUp() }
        refreshCredentialFlags()
        registerNetworkReconnectCallback()

        viewModelScope.launch {
            combine(prefsStore.preferencesFlow, prefsStore.savedCitiesFlow) { prefs, cities ->
                prefs to cities
            }.collect { (prefs, cities) ->
                val prevPrefs = _uiState.value.preferences
                val wasLoaded = _uiState.value.isPrefsLoaded
                val dataSourceChanged = !wasLoaded ||
                    prevPrefs.dataSourceMode != prefs.dataSourceMode ||
                    prevPrefs.qweatherHost != prefs.qweatherHost ||
                    prevPrefs.qweatherAuthMode != prefs.qweatherAuthMode ||
                    prevPrefs.refreshPolicy != prefs.refreshPolicy

                if (dataSourceChanged) {
                    repository.updateDataSource(
                        mode = prefs.dataSourceMode,
                        qweatherHost = prefs.qweatherHost,
                        authMode = prefs.qweatherAuthMode,
                        refreshPolicy = prefs.refreshPolicy
                    )
                }

                val active = previewCity
                    ?: cities.firstOrNull { it.id == prefs.activeCityId }
                    ?: cities.first()
                val cur = _uiState.value.activeCity
                val cityChanged = cur.id != active.id ||
                    cur.latitude != active.latitude ||
                    cur.longitude != active.longitude
                val providerSwitched = wasLoaded && (
                    prevPrefs.dataSourceMode != prefs.dataSourceMode ||
                        prevPrefs.qweatherHost != prefs.qweatherHost ||
                        prevPrefs.qweatherAuthMode != prefs.qweatherAuthMode
                    )
                val shouldLoad = _uiState.value.weatherBundle == null || cityChanged || providerSwitched

                _uiState.update {
                    it.copy(
                        isPrefsLoaded = true,
                        preferences = prefs,
                        savedCities = cities,
                        activeCity = active
                    )
                }
                if (shouldLoad) {
                    val epoch = cityEpoch.incrementAndGet()
                    loadCityWeather(active, forceNetwork = providerSwitched)
                    scheduleBackgroundPreload(active, lastKnownDark, epoch)
                }
            }
        }
    }

    /**
     * 启动即在后台静默并行预加载（首帧 250ms 后不抢占主屏）：
     * 1. 当前城市像素对齐地理底图 + 统一连续雷达时间轴（过去1h + 此刻 + 未来6h）
     * 2. 前 4 座关注城市的实时天气摘要（并发度限 3，不浪费流量）
     */
    fun onThemeOrCityReady(isDark: Boolean) {
        val themeChanged = lastKnownDark != isDark
        lastKnownDark = isDark
        val city = _uiState.value.activeCity
        if (themeChanged || _uiState.value.radarBasemap == null) {
            ensureRadarBasemap(city, isDark, cityEpoch.get())
        }
        if (_uiState.value.radarFrames.isEmpty() && !_uiState.value.isRadarLoading) {
            scheduleBackgroundPreload(city, isDark, cityEpoch.get())
        }
    }

    private fun scheduleBackgroundPreload(city: CityRecord, isDark: Boolean, epoch: Int) {
        preloadJob?.cancel()
        preloadJob = viewModelScope.launch {
            delay(250)
            if (cityEpoch.get() != epoch) return@launch
            supervisorScope {
                launch { ensureRadarBasemap(city, isDark, epoch) }
                launch { loadUnifiedRadar(city, forceRefresh = false, silent = true, epoch = epoch) }
                launch {
                    delay(450)
                    if (cityEpoch.get() == epoch) {
                        warmSavedCitySummaries(limit = 4, isUserInitiated = false)
                    }
                }
            }
        }
    }

    private fun ensureRadarBasemap(city: CityRecord, isDark: Boolean, epoch: Int) {
        basemapJob?.cancel()
        basemapJob = viewModelScope.launch {
            val bmp = repository.getRadarBasemap(city.latitude, city.longitude, isDark)
            if (cityEpoch.get() == epoch && bmp != null) {
                _uiState.update { it.copy(radarBasemap = bmp) }
            }
        }
    }

    private fun registerNetworkReconnectCallback() {
        val cm = appContext.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager ?: return
        val cb = object : ConnectivityManager.NetworkCallback() {
            override fun onLost(network: Network) {
                lastNetworkAvailable = false
            }

            override fun onCapabilitiesChanged(network: Network, caps: NetworkCapabilities) {
                val validated = caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
                if (validated && !lastNetworkAvailable) {
                    lastNetworkAvailable = true
                    viewModelScope.launch {
                        val st = _uiState.value
                        val b = st.weatherBundle
                        if (st.preferences.refreshPolicy != WeatherRefreshPolicy.MANUAL_ONLY &&
                            (b == null || b.isCachedOffline || !repository.isCacheFresh(b))
                        ) {
                            loadCityWeather(st.activeCity, forceNetwork = true)
                        }
                        if (st.isRadarFallback || st.radarFrames.isEmpty()) {
                            loadUnifiedRadar(st.activeCity, forceRefresh = true, silent = false, epoch = cityEpoch.get())
                        }
                    }
                }
            }
        }
        runCatching {
            cm.registerDefaultNetworkCallback(cb)
            networkCallback = cb
        }
    }

    override fun onCleared() {
        soundEngine.release()
        networkCallback?.let { cb ->
            val cm = appContext.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
            runCatching { cm?.unregisterNetworkCallback(cb) }
        }
        networkCallback = null
    }

    fun dispatchFeedback(event: DialFeedbackEvent, hostView: View? = null, velocity: Float = 0f) {
        val prefs = _uiState.value.preferences
        hapticEngine.trigger(event, hostView, prefs.hapticsEnabled, velocity)
        soundEngine.play(event, prefs.soundEnabled, velocity)
    }

    fun showToast(message: String) {
        toastJob?.cancel()
        _uiState.update { it.copy(errorHint = message) }
        toastJob = viewModelScope.launch {
            delay(2600)
            _uiState.update { it.copy(errorHint = null) }
        }
    }

    fun markLocationPromptedOnce() {
        viewModelScope.launch { prefsStore.markLocationPromptedOnce() }
    }

    fun onLocationPermissionDenied(isFirstLaunch: Boolean) {
        val defaultCity = CityCatalog.defaultCities.first()
        if (isFirstLaunch) {
            if (_uiState.value.weatherBundle == null) {
                loadCityWeather(defaultCity, forceNetwork = true)
            }
            showToast("未授予定位权限，已默认显示${defaultCity.name}，可随时搜索或重新定位")
        } else {
            showToast("未授予定位权限，请在系统设置中开启或手动搜索城市")
        }
    }

    fun selectTab(tab: AppTab, hostView: View? = null) {
        if (_uiState.value.activeTab == tab) return
        stopRadarPlayback()
        dispatchFeedback(DialFeedbackEvent.CONTROL_TOGGLE, hostView)
        _uiState.update { it.copy(activeTab = tab) }
        if (tab == AppTab.RADAR) {
            val st = _uiState.value
            if (st.radarFrames.isEmpty()) {
                loadUnifiedRadar(st.activeCity, forceRefresh = false, silent = false, epoch = cityEpoch.get())
            }
            if (st.radarBasemap == null) {
                ensureRadarBasemap(st.activeCity, lastKnownDark, cityEpoch.get())
            }
        } else if (tab == AppTab.CITIES) {
            warmSavedCitySummaries(limit = 12, isUserInitiated = true)
        }
    }

    fun onSlotSelected(index: Int, flowDir: Int) {
        _uiState.update { state ->
            val max = (state.weatherBundle?.hourlySlots?.lastIndex ?: 0).coerceAtLeast(0)
            state.copy(selectedSlotIndex = index.coerceIn(0, max), flowDir = flowDir)
        }
    }

    fun refreshActiveCity() {
        loadCityWeather(_uiState.value.activeCity, forceNetwork = true)
    }

    fun refreshRadar() {
        val st = _uiState.value
        val epoch = cityEpoch.get()
        ensureRadarBasemap(st.activeCity, lastKnownDark, epoch)
        loadUnifiedRadar(st.activeCity, forceRefresh = true, silent = false, epoch = epoch)
    }

    fun selectCity(city: CityRecord, saveToList: Boolean = false) {
        stopRadarPlayback()
        radarLoadJob?.cancel()
        preloadJob?.cancel()
        selectJob?.cancel()
        val epoch = cityEpoch.incrementAndGet()
        selectJob = viewModelScope.launch {
            val existingMatch = _uiState.value.savedCities.firstOrNull { it.isSameCityAs(city) }
            val targetCity = existingMatch ?: city
            val isSaved = saveToList || existingMatch != null
            previewCity = if (isSaved) null else targetCity
            val cachedRadar = radarTimelineCache[targetCity.id]?.timeline
            _uiState.update {
                it.copy(
                    activeCity = targetCity,
                    activeTab = AppTab.NOW,
                    // Never show the previous city's bundle under the new city:
                    // clear it synchronously with the switch and mark loading.
                    weatherBundle = null,
                    isRefreshing = true,
                    errorHint = null,
                    selectedSlotIndex = 0,
                    radarFrames = cachedRadar?.frames.orEmpty(),
                    radarNowIndex = cachedRadar?.nowIndex ?: 0,
                    radarFrameIndex = cachedRadar?.nowIndex ?: 0,
                    hasLiveRadarPast = cachedRadar?.hasLivePast ?: false,
                    radarBasemap = null,
                    searchQuery = "",
                    searchResults = emptyList()
                )
            }
            if (saveToList && existingMatch == null) {
                val cur = _uiState.value.savedCities
                if (cur.size < 12) {
                    prefsStore.saveCities(cur + targetCity)
                }
            }
            if (cityEpoch.get() != epoch) return@launch
            if (isSaved) {
                prefsStore.setActiveCity(targetCity.id)
            }
            if (cityEpoch.get() != epoch) return@launch
            loadCityWeather(targetCity, forceNetwork = true)
            if (cityEpoch.get() != epoch) return@launch
            scheduleBackgroundPreload(targetCity, lastKnownDark, epoch)
            KonghouWidgetUpdater.refreshAll(appContext)
        }
    }

    fun addCity(city: CityRecord) {
        viewModelScope.launch {
            val cur = _uiState.value.savedCities
            if (cur.none { it.isSameCityAs(city) } && cur.size < 12) {
                prefsStore.saveCities(cur + city)
                if (previewCity?.isSameCityAs(city) == true) {
                    previewCity = null
                    prefsStore.setActiveCity(city.id)
                }
                showToast("已关注「${city.name}」")
            }
        }
    }

    fun removeCity(cityId: String) {
        viewModelScope.launch {
            val cur = _uiState.value.savedCities
            if (cur.size <= 1) return@launch
            val removed = cur.firstOrNull { it.id == cityId }
            val updated = cur.filterNot { it.id == cityId }
            prefsStore.saveCities(updated)
            if (removed != null) showToast("已移除「${removed.name}」")
            if (_uiState.value.activeCity.id == cityId) {
                selectCity(updated.first())
            } else {
                KonghouWidgetUpdater.refreshAll(appContext)
            }
        }
    }

    fun onSearchQueryChanged(query: String) {
        _uiState.update { it.copy(searchQuery = query) }
        searchJob?.cancel()
        if (query.isBlank()) {
            _uiState.update { it.copy(searchResults = emptyList(), isSearching = false) }
            return
        }
        searchJob = viewModelScope.launch {
            _uiState.update { it.copy(isSearching = true) }
            delay(220)
            val results = repository.searchCities(query)
            _uiState.update { it.copy(searchResults = results, isSearching = false) }
        }
    }

    fun locateCurrentCity() {
        if (_uiState.value.isLocating) return
        viewModelScope.launch {
            _uiState.update { it.copy(isLocating = true) }
            val result = locationProvider.locateCurrentCity()
            _uiState.update { it.copy(isLocating = false) }
            when (result) {
                is NativeLocationResult.Success -> {
                    val located = result.city
                    previewCity = null
                    val epoch = cityEpoch.incrementAndGet()
                    prefsStore.setCurrentLocationCity(located)
                    _uiState.update {
                        it.copy(
                            activeCity = located,
                            activeTab = AppTab.NOW,
                            radarFrames = emptyList(),
                            radarNowIndex = 0,
                            radarFrameIndex = 0,
                            radarBasemap = null
                        )
                    }
                    loadCityWeather(located, forceNetwork = true)
                    scheduleBackgroundPreload(located, lastKnownDark, epoch)
                    val fine = located.fineLocationLabel
                    showToast(if (fine.isNotBlank()) "已定位至「${located.name} · $fine」" else "已定位至「${located.name}」")
                }
                NativeLocationResult.PermissionDenied -> {
                    showToast("未授予定位权限，可手动搜索城市")
                }
                NativeLocationResult.LocationServiceDisabled -> {
                    showToast("系统定位服务未开启，可先搜索城市")
                }
                NativeLocationResult.Unavailable -> {
                    showToast("暂未获取到定位信号，请稍后重试或搜索城市")
                }
            }
        }
    }

    fun selectRadarFrame(index: Int) {
        val frames = _uiState.value.radarFrames
        if (frames.isEmpty()) return
        val clamped = index.coerceIn(0, frames.lastIndex)
        val nowIdx = _uiState.value.radarNowIndex
        _uiState.update {
            it.copy(
                radarFrameIndex = clamped,
                radarMode = if (clamped > nowIdx) RadarLayerMode.FORECAST_GRID else RadarLayerMode.LIVE_RADAR
            )
        }
    }

    fun jumpRadarToNow(hostView: View? = null) {
        stopRadarPlayback()
        dispatchFeedback(DialFeedbackEvent.NOW_ANCHOR, hostView)
        selectRadarFrame(_uiState.value.radarNowIndex)
    }

    fun jumpRadarToForecast(hostView: View? = null) {
        stopRadarPlayback()
        dispatchFeedback(DialFeedbackEvent.CONTROL_TOGGLE, hostView)
        val st = _uiState.value
        val target = st.radarFrames.indexOfFirst { it.isForecast }.takeIf { it >= 0 } ?: return
        selectRadarFrame(target)
    }

    fun toggleRadarPlayback(hostView: View? = null) {
        dispatchFeedback(DialFeedbackEvent.CONTROL_TOGGLE, hostView)
        val st = _uiState.value
        if (st.isRadarPlaying) {
            stopRadarPlayback()
            return
        }
        if (st.radarFrames.size <= 1) return
        _uiState.update {
            val startIdx = if (it.radarFrameIndex >= it.radarFrames.lastIndex) it.radarNowIndex else it.radarFrameIndex
            it.copy(isRadarPlaying = true, radarFrameIndex = startIdx)
        }
    }

    fun stopRadarPlayback() {
        if (_uiState.value.isRadarPlaying) {
            _uiState.update { it.copy(isRadarPlaying = false) }
        }
    }

    fun toggleQuickTheme(isCurrentlyDark: Boolean, hostView: View? = null) {
        dispatchFeedback(DialFeedbackEvent.CONTROL_TOGGLE, hostView)
        val next = if (isCurrentlyDark) ThemePreference.LIGHT else ThemePreference.DARK
        viewModelScope.launch {
            prefsStore.updateTheme(next)
            KonghouWidgetUpdater.refreshAll(appContext)
        }
    }

    fun setShowSettings(show: Boolean, hostView: View? = null) {
        if (show) dispatchFeedback(DialFeedbackEvent.CONTROL_TOGGLE, hostView)
        _uiState.update { it.copy(showSettings = show) }
    }

    fun updateTheme(theme: ThemePreference, hostView: View? = null) {
        dispatchFeedback(DialFeedbackEvent.SWITCH_DETENT, hostView)
        viewModelScope.launch {
            prefsStore.updateTheme(theme)
            KonghouWidgetUpdater.refreshAll(appContext)
        }
    }

    fun updateColorMode(mode: ColorMode, hostView: View? = null) {
        dispatchFeedback(DialFeedbackEvent.SWITCH_DETENT, hostView)
        viewModelScope.launch {
            prefsStore.updateColorMode(mode)
        }
    }

    fun updateTypographyStyle(style: TypographyStyle, hostView: View? = null) {
        dispatchFeedback(DialFeedbackEvent.CONTROL_TOGGLE, hostView)
        viewModelScope.launch {
            prefsStore.updateTypographyStyle(style)
            KonghouWidgetUpdater.refreshAll(appContext)
        }
    }

    fun updateTempUnit(unit: TempUnit, hostView: View? = null) {
        dispatchFeedback(DialFeedbackEvent.CONTROL_TOGGLE, hostView)
        viewModelScope.launch {
            prefsStore.updateTempUnit(unit)
            KonghouWidgetUpdater.refreshAll(appContext)
        }
    }

    fun updateWindUnit(unit: WindUnit, hostView: View? = null) {
        dispatchFeedback(DialFeedbackEvent.CONTROL_TOGGLE, hostView)
        viewModelScope.launch { prefsStore.updateWindUnit(unit) }
    }

    fun updateGlassLevel(level: GlassLevel, hostView: View? = null) {
        dispatchFeedback(DialFeedbackEvent.CONTROL_TOGGLE, hostView)
        viewModelScope.launch { prefsStore.updateGlassLevel(level) }
    }

    fun updateAmbientMotion(enabled: Boolean, hostView: View? = null) {
        dispatchFeedback(DialFeedbackEvent.CONTROL_TOGGLE, hostView)
        viewModelScope.launch { prefsStore.updateAmbientMotion(enabled) }
    }

    fun updateThunderFlash(enabled: Boolean, hostView: View? = null) {
        dispatchFeedback(DialFeedbackEvent.CONTROL_TOGGLE, hostView)
        viewModelScope.launch { prefsStore.updateThunderFlash(enabled) }
    }

    fun updateMotion(enabled: Boolean, hostView: View? = null) {
        dispatchFeedback(DialFeedbackEvent.CONTROL_TOGGLE, hostView)
        viewModelScope.launch { prefsStore.updateMotion(enabled) }
    }

    fun updateHaptics(enabled: Boolean, hostView: View? = null) {
        viewModelScope.launch { prefsStore.updateHaptics(enabled) }
        if (enabled) hapticEngine.trigger(DialFeedbackEvent.CONTROL_TOGGLE, hostView, true)
    }

    fun updateSound(enabled: Boolean, hostView: View? = null) {
        viewModelScope.launch { prefsStore.updateSound(enabled) }
        if (enabled) soundEngine.play(DialFeedbackEvent.CONTROL_TOGGLE, true)
    }

    fun updateDataSourceConfig(
        mode: WeatherDataSourceMode,
        host: String,
        authMode: QWeatherAuthMode,
        refreshPolicy: WeatherRefreshPolicy,
        apiKey: String? = null,
        jwtKeyId: String? = null,
        jwtProjectId: String? = null,
        jwtPrivateKeyPem: String? = null,
        hostView: View? = null
    ) {
        dispatchFeedback(DialFeedbackEvent.CONTROL_TOGGLE, hostView)
        viewModelScope.launch {
            val normalizedHost = if (host.isNotBlank() || mode != WeatherDataSourceMode.OPEN_METEO_ONLY) {
                val res = QWeatherHostValidator.validateAndNormalize(host)
                if (res.isFailure) {
                    showToast(res.exceptionOrNull()?.message ?: "和风天气 API Host 无效")
                    return@launch
                }
                res.getOrThrow()
            } else {
                ""
            }

            if (credentialStore != null &&
                (apiKey != null || jwtKeyId != null || jwtProjectId != null || jwtPrivateKeyPem != null)
            ) {
                val savedCreds = withContext(Dispatchers.IO) {
                    val existing = credentialStore.load()
                    val updated = QWeatherStoredCredentials(
                        apiKey = apiKey?.trim() ?: existing.apiKey,
                        jwtKeyId = jwtKeyId?.trim() ?: existing.jwtKeyId,
                        jwtProjectId = jwtProjectId?.trim() ?: existing.jwtProjectId,
                        jwtPrivateKeyPem = jwtPrivateKeyPem?.trim() ?: existing.jwtPrivateKeyPem
                    )
                    credentialStore.save(updated)
                    updated
                }
                _uiState.update {
                    it.copy(
                        hasQWeatherApiKey = savedCreds.hasApiKey(),
                        hasQWeatherJwtCredentials = savedCreds.hasJwtCredentials()
                    )
                }
            }

            repository.resetQWeatherAuthState()
            repository.updateDataSource(mode, normalizedHost, authMode, refreshPolicy)
            prefsStore.updateDataSourceConfig(mode, normalizedHost, authMode, refreshPolicy)
            _uiState.update { it.copy(connectionTestState = ProviderConnectionTestState.Idle) }
            loadCityWeather(_uiState.value.activeCity, forceNetwork = true)
            KonghouWidgetUpdater.refreshAll(appContext)
        }
    }

    fun clearQWeatherCredentials(hostView: View? = null) {
        dispatchFeedback(DialFeedbackEvent.CONTROL_TOGGLE, hostView)
        viewModelScope.launch {
            withContext(Dispatchers.IO) {
                credentialStore?.clear()
            }
            repository.resetQWeatherAuthState()
            _uiState.update {
                it.copy(
                    hasQWeatherApiKey = false,
                    hasQWeatherJwtCredentials = false,
                    connectionTestState = ProviderConnectionTestState.Idle
                )
            }
            showToast("已清除和风天气安全凭据")
            if (_uiState.value.preferences.dataSourceMode != WeatherDataSourceMode.OPEN_METEO_ONLY) {
                loadCityWeather(_uiState.value.activeCity, forceNetwork = true)
            }
        }
    }

    fun testQWeatherConnection(hostView: View? = null) {
        dispatchFeedback(DialFeedbackEvent.CONTROL_TOGGLE, hostView)
        connectionTestJob?.cancel()
        connectionTestJob = viewModelScope.launch {
            _uiState.update { it.copy(connectionTestState = ProviderConnectionTestState.Testing) }
            val result = repository.testQWeatherConnection(_uiState.value.activeCity)
            _uiState.update { it.copy(connectionTestState = ProviderConnectionTestState.Completed(result)) }
        }
    }

    fun resetConnectionTestState() {
        _uiState.update { it.copy(connectionTestState = ProviderConnectionTestState.Idle) }
    }

    private fun refreshCredentialFlags() {
        val store = credentialStore ?: return
        viewModelScope.launch {
            val creds = withContext(Dispatchers.IO) { store.load() }
            _uiState.update {
                it.copy(
                    hasQWeatherApiKey = creds.hasApiKey(),
                    hasQWeatherJwtCredentials = creds.hasJwtCredentials()
                )
            }
        }
    }

    private fun loadCityWeather(city: CityRecord, forceNetwork: Boolean) {
        weatherJob?.cancel()
        weatherJob = viewModelScope.launch {
            val cachedOnly = withContext(Dispatchers.IO) {
                repository.loadCachedOnly(city)
            }
            val needNetwork = forceNetwork || cachedOnly == null || !repository.isCacheFresh(cachedOnly)
            _uiState.update { state ->
                if (state.activeCity.id != city.id) return@update state
                val nextSummaries = if (cachedOnly != null) {
                    state.citySummaries + (city.id to cachedOnly)
                } else {
                    state.citySummaries
                }
                val previous = state.weatherBundle?.takeIf { it.city.id == city.id }
                val visible = previous?.takeIf {
                    cachedOnly == null || it.fetchedAtEpochSeconds >= cachedOnly.fetchedAtEpochSeconds
                } ?: cachedOnly
                state.copy(
                    weatherBundle = visible,
                    selectedSlotIndex = visible?.selectionAfterRefresh(previous, state.selectedSlotIndex) ?: 0,
                    isRefreshing = needNetwork,
                    citySummaries = nextSummaries,
                    activeProvenance = visible?.provenance ?: state.activeProvenance
                )
            }
            if (!needNetwork) return@launch

            val result = repository.refreshWeather(city)
            result.onSuccess { fresh ->
                _uiState.update {
                    if (it.activeCity.id != city.id) return@update it
                    it.copy(
                        weatherBundle = fresh,
                        selectedSlotIndex = fresh.selectionAfterRefresh(it.weatherBundle, it.selectedSlotIndex),
                        isRefreshing = false,
                        citySummaries = it.citySummaries + (city.id to fresh),
                        activeProvenance = fresh.provenance ?: repository.lastProvenance
                    )
                }
                KonghouWidgetUpdater.refreshAll(appContext)
            }.onFailure {
                _uiState.update { state ->
                    if (state.activeCity.id != city.id) return@update state
                    state.copy(isRefreshing = false, weatherBundle = state.weatherBundle?.copy(isCachedOffline = true))
                }
                showToast("暂时无法刷新天气")
            }
        }
    }

    private fun loadUnifiedRadar(
        city: CityRecord,
        forceRefresh: Boolean,
        silent: Boolean,
        epoch: Int
    ) {
        val nowMs = System.currentTimeMillis()
        val cached = radarTimelineCache[city.id]
        val isFresh = cached != null && (nowMs - cached.fetchedAtMs) < 5 * 60 * 1000L

        // Never put an expired unlabelled observation back on the instrument.
        if (isFresh && _uiState.value.radarFrames.isEmpty()) {
            val tl = cached.timeline
            _uiState.update {
                it.copy(
                    radarFrames = tl.frames,
                    radarNowIndex = tl.nowIndex,
                    radarFrameIndex = tl.nowIndex,
                    hasLiveRadarPast = tl.hasLivePast,
                    isRadarFallback = tl.isFallback,
                    isRadarLoading = false
                )
            }
        }
        if (!forceRefresh && isFresh) return

        radarLoadJob?.cancel()
        radarLoadJob = viewModelScope.launch {
            if (!silent && _uiState.value.radarFrames.isEmpty()) {
                _uiState.update { it.copy(isRadarLoading = true) }
            }
            val timeline = repository.fetchUnifiedRadarTimeline(city)
            if (cityEpoch.get() != epoch) return@launch
            if (timeline.frames.isNotEmpty()) {
                radarTimelineCache[city.id] = RadarTimelineCacheEntry(System.currentTimeMillis(), timeline)
            } else {
                radarTimelineCache.remove(city.id)
            }
            _uiState.update { st ->
                val keepUserPos = st.activeTab == AppTab.RADAR && st.radarFrames.isNotEmpty() && !forceRefresh
                val nextIdx = if (keepUserPos) {
                    st.radarFrameIndex.coerceIn(0, (timeline.frames.lastIndex).coerceAtLeast(0))
                } else {
                    timeline.nowIndex
                }
                st.copy(
                    radarFrames = timeline.frames,
                    isRadarPlaying = st.isRadarPlaying && timeline.frames.size > 1,
                    radarNowIndex = timeline.nowIndex,
                    radarFrameIndex = nextIdx,
                    hasLiveRadarPast = timeline.hasLivePast,
                    isRadarFallback = timeline.isFallback,
                    isRadarLoading = false
                )
            }
        }
    }

    private fun warmSavedCitySummaries(limit: Int = 12, isUserInitiated: Boolean = false) {
        // The active city is refreshed by loadCityWeather; warming it here with
        // a concurrent refreshWeather would race on the same cache file.
        val activeId = _uiState.value.activeCity.id
        val cities = _uiState.value.savedCities.filterNot { it.id == activeId }.take(limit)
        val prefs = _uiState.value.preferences
        cityWarmJob?.cancel()
        cityWarmJob = viewModelScope.launch {
            val cachedMap = withContext(Dispatchers.IO) {
                cities.mapNotNull { c -> repository.loadCachedOnly(c)?.let { c.id to it } }.toMap()
            }
            if (cachedMap.isNotEmpty()) {
                _uiState.update { it.copy(citySummaries = it.citySummaries + cachedMap) }
            }
            if (!isUserInitiated && prefs.dataSourceMode == WeatherDataSourceMode.QWEATHER_PRIMARY) {
                // Protect QWeather API quota: skip background warming unless user opens Cities or manually refreshes.
                return@launch
            }
            if (!isUserInitiated && prefs.refreshPolicy == WeatherRefreshPolicy.MANUAL_ONLY) {
                return@launch
            }
            val staleCities = cities.filter { c ->
                val b = cachedMap[c.id] ?: _uiState.value.citySummaries[c.id]
                b == null || !repository.isCacheFresh(b)
            }
            if (staleCities.isEmpty()) return@launch
            supervisorScope {
                staleCities.map { city ->
                    async(cityWarmDispatcher) {
                        if (prefs.dataSourceMode == WeatherDataSourceMode.QWEATHER_PRIMARY) {
                            val quick = repository.fetchQuickSummary(city)
                            if (quick != null) {
                                val prev = cachedMap[city.id] ?: _uiState.value.citySummaries[city.id]
                                val merged = if (prev != null) {
                                    quick.copy(
                                        todayHighC = quick.todayHighC ?: prev.todayHighC,
                                        todayLowC = quick.todayLowC ?: prev.todayLowC
                                    )
                                } else {
                                    quick
                                }
                                _uiState.update { st ->
                                    st.copy(citySummaries = st.citySummaries + (city.id to merged))
                                }
                                return@async
                            }
                        }
                        repository.refreshWeather(city).onSuccess { fresh ->
                            _uiState.update { st ->
                                st.copy(citySummaries = st.citySummaries + (city.id to fresh))
                            }
                        }
                    }
                }.awaitAll()
            }
        }
    }

    class Factory(
        private val appContext: Context,
        private val repository: WeatherRepository,
        private val prefsStore: PreferencesStore,
        private val locationProvider: NativeLocationProvider,
        private val hapticEngine: KonghouHapticEngine,
        private val soundEngine: KonghouSoundEngine,
        private val credentialStore: SecureCredentialStore? = null
    ) : ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST")
        override fun <T : ViewModel> create(modelClass: Class<T>): T {
            return WeatherViewModel(
                appContext = appContext,
                repository = repository,
                prefsStore = prefsStore,
                locationProvider = locationProvider,
                hapticEngine = hapticEngine,
                soundEngine = soundEngine,
                credentialStore = credentialStore
            ) as T
        }
    }
}
