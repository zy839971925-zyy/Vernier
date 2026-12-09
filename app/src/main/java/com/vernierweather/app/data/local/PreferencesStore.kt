package com.vernierweather.app.data.local

import android.content.Context
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.vernierweather.app.domain.model.CityRecord
import com.vernierweather.app.domain.model.ColorMode
import com.vernierweather.app.domain.model.GlassLevel
import com.vernierweather.app.domain.model.QWeatherAuthMode
import com.vernierweather.app.domain.model.TempUnit
import com.vernierweather.app.domain.model.ThemePreference
import com.vernierweather.app.domain.model.TypographyStyle
import com.vernierweather.app.domain.model.UserPreferences
import com.vernierweather.app.data.provider.WeatherProviderId
import com.vernierweather.app.domain.model.WeatherBundle
import com.vernierweather.app.domain.model.WeatherDataSourceMode
import com.vernierweather.app.domain.model.WeatherRefreshPolicy
import com.vernierweather.app.domain.model.WindUnit
import com.vernierweather.app.domain.model.deduplicateCities
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.File
import java.util.Locale
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import android.util.Log

private val Context.konghouDataStore by preferencesDataStore(name = "konghou_prefs")

class PreferencesStore(private val context: Context) {

    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }

    private object Keys {
        val THEME = stringPreferencesKey("theme")
        val COLOR_MODE = stringPreferencesKey("color_mode")
        val TYPOGRAPHY_STYLE = stringPreferencesKey("typography_style")
        val TEMP_UNIT = stringPreferencesKey("temp_unit")
        val WIND_UNIT = stringPreferencesKey("wind_unit")
        val GLASS = stringPreferencesKey("glass_level")
        val AMBIENT_MOTION = booleanPreferencesKey("ambient_motion_enabled")
        val THUNDER_FLASH = booleanPreferencesKey("thunder_flash_enabled")
        val MOTION = booleanPreferencesKey("motion_enabled")
        val HAPTICS = booleanPreferencesKey("haptics_enabled")
        val SOUND = booleanPreferencesKey("sound_enabled")
        val ACTIVE_CITY = stringPreferencesKey("active_city_id")
        val SAVED_CITIES = stringPreferencesKey("saved_cities_json")
        val HAS_PROMPTED_LOCATION_ONCE = booleanPreferencesKey("has_prompted_location_once")
        val DATA_SOURCE_MODE = stringPreferencesKey("data_source_mode")
        val QWEATHER_HOST = stringPreferencesKey("qweather_host")
        val QWEATHER_AUTH_MODE = stringPreferencesKey("qweather_auth_mode")
        val REFRESH_POLICY = stringPreferencesKey("refresh_policy")
    }

    val preferencesFlow: Flow<UserPreferences> = context.konghouDataStore.data.map { prefs ->
        UserPreferences(
            theme = prefs[Keys.THEME]?.let { runCatching { ThemePreference.valueOf(it) }.getOrNull() }
                ?: ThemePreference.SYSTEM,
            colorMode = prefs[Keys.COLOR_MODE]?.let { runCatching { ColorMode.valueOf(it) }.getOrNull() }
                ?: ColorMode.PHYSICAL_SKY,
            typographyStyle = prefs[Keys.TYPOGRAPHY_STYLE]?.let {
                runCatching { TypographyStyle.valueOf(it) }.getOrNull()
            } ?: TypographyStyle.MATRIX,
            tempUnit = prefs[Keys.TEMP_UNIT]?.let { runCatching { TempUnit.valueOf(it) }.getOrNull() }
                ?: TempUnit.CELSIUS,
            windUnit = prefs[Keys.WIND_UNIT]?.let { runCatching { WindUnit.valueOf(it) }.getOrNull() }
                ?: WindUnit.BEAUFORT,
            motionEnabled = prefs[Keys.MOTION] ?: true,
            glassLevel = prefs[Keys.GLASS]?.let { runCatching { GlassLevel.valueOf(it) }.getOrNull() }
                ?: GlassLevel.SOFT,
            ambientMotionEnabled = prefs[Keys.AMBIENT_MOTION] ?: true,
            thunderFlashEnabled = prefs[Keys.THUNDER_FLASH] ?: true,
            hapticsEnabled = prefs[Keys.HAPTICS] ?: true,
            soundEnabled = prefs[Keys.SOUND] ?: true,
            activeCityId = prefs[Keys.ACTIVE_CITY] ?: "shanghai",
            hasPromptedLocationOnce = prefs[Keys.HAS_PROMPTED_LOCATION_ONCE] ?: false,
            dataSourceMode = prefs[Keys.DATA_SOURCE_MODE]?.let {
                runCatching { WeatherDataSourceMode.valueOf(it) }.getOrNull()
            } ?: WeatherDataSourceMode.OPEN_METEO_ONLY,
            qweatherHost = prefs[Keys.QWEATHER_HOST].orEmpty(),
            qweatherAuthMode = prefs[Keys.QWEATHER_AUTH_MODE]?.let {
                runCatching { QWeatherAuthMode.valueOf(it) }.getOrNull()
            } ?: QWeatherAuthMode.API_KEY,
            refreshPolicy = prefs[Keys.REFRESH_POLICY]?.let {
                runCatching { WeatherRefreshPolicy.valueOf(it) }.getOrNull()
            } ?: WeatherRefreshPolicy.MINUTES_15
        )
    }

    val savedCitiesFlow: Flow<List<CityRecord>> = context.konghouDataStore.data.map { prefs ->
        val raw = prefs[Keys.SAVED_CITIES]
        val list = if (raw.isNullOrBlank()) {
            CityCatalog.defaultCities
        } else {
            runCatching { json.decodeFromString<List<CityRecord>>(raw) }
                .getOrNull()
                ?.takeIf { it.isNotEmpty() }
                ?: CityCatalog.defaultCities
        }
        // 自动治愈存量重复城市（如旧版定位产生的双“上海”）
        list.deduplicateCities()
    }

    suspend fun updateTheme(theme: ThemePreference) {
        context.konghouDataStore.edit { it[Keys.THEME] = theme.name }
    }

    suspend fun updateColorMode(mode: ColorMode) {
        context.konghouDataStore.edit { it[Keys.COLOR_MODE] = mode.name }
    }

    suspend fun updateTypographyStyle(style: TypographyStyle) {
        context.konghouDataStore.edit { it[Keys.TYPOGRAPHY_STYLE] = style.name }
    }

    suspend fun updateTempUnit(unit: TempUnit) {
        context.konghouDataStore.edit { it[Keys.TEMP_UNIT] = unit.name }
    }

    suspend fun updateWindUnit(unit: WindUnit) {
        context.konghouDataStore.edit { it[Keys.WIND_UNIT] = unit.name }
    }

    suspend fun updateGlassLevel(level: GlassLevel) {
        context.konghouDataStore.edit { it[Keys.GLASS] = level.name }
    }

    suspend fun updateAmbientMotion(enabled: Boolean) {
        context.konghouDataStore.edit { it[Keys.AMBIENT_MOTION] = enabled }
    }

    suspend fun updateThunderFlash(enabled: Boolean) {
        context.konghouDataStore.edit { it[Keys.THUNDER_FLASH] = enabled }
    }

    suspend fun updateMotion(enabled: Boolean) {
        context.konghouDataStore.edit { it[Keys.MOTION] = enabled }
    }

    suspend fun updateHaptics(enabled: Boolean) {
        context.konghouDataStore.edit { it[Keys.HAPTICS] = enabled }
    }

    suspend fun updateSound(enabled: Boolean) {
        context.konghouDataStore.edit { it[Keys.SOUND] = enabled }
    }

    suspend fun setActiveCity(cityId: String) {
        context.konghouDataStore.edit { it[Keys.ACTIVE_CITY] = cityId }
    }

    suspend fun markLocationPromptedOnce() {
        context.konghouDataStore.edit { it[Keys.HAS_PROMPTED_LOCATION_ONCE] = true }
    }

    suspend fun updateDataSourceMode(mode: WeatherDataSourceMode) {
        context.konghouDataStore.edit { it[Keys.DATA_SOURCE_MODE] = mode.name }
    }

    suspend fun updateQWeatherHost(host: String) {
        context.konghouDataStore.edit { it[Keys.QWEATHER_HOST] = host }
    }

    suspend fun updateQWeatherAuthMode(mode: QWeatherAuthMode) {
        context.konghouDataStore.edit { it[Keys.QWEATHER_AUTH_MODE] = mode.name }
    }

    suspend fun updateRefreshPolicy(policy: WeatherRefreshPolicy) {
        context.konghouDataStore.edit { it[Keys.REFRESH_POLICY] = policy.name }
    }

    suspend fun updateDataSourceConfig(
        mode: WeatherDataSourceMode,
        host: String,
        authMode: QWeatherAuthMode,
        refreshPolicy: WeatherRefreshPolicy
    ) {
        context.konghouDataStore.edit {
            it[Keys.DATA_SOURCE_MODE] = mode.name
            it[Keys.QWEATHER_HOST] = host
            it[Keys.QWEATHER_AUTH_MODE] = authMode.name
            it[Keys.REFRESH_POLICY] = refreshPolicy.name
        }
    }

    suspend fun setCurrentLocationCity(located: CityRecord) {
        context.konghouDataStore.edit { prefs ->
            val current = prefs[Keys.SAVED_CITIES]
                ?.let { runCatching { json.decodeFromString<List<CityRecord>>(it) }.getOrNull() }
                ?.takeIf { it.isNotEmpty() }
                ?: CityCatalog.defaultCities
            // 同城合并：过滤掉旧定位项及与定位城市同城的预设项
            val others = current.filterNot { it.isCurrentLocation || it.isSameCityAs(located) }
            val updated = (listOf(located) + others).deduplicateCities().take(12)
            prefs[Keys.SAVED_CITIES] = json.encodeToString(updated)
            prefs[Keys.ACTIVE_CITY] = located.id
        }
    }

    suspend fun saveCities(cities: List<CityRecord>) {
        context.konghouDataStore.edit {
            it[Keys.SAVED_CITIES] = json.encodeToString(cities.deduplicateCities())
        }
    }

    suspend fun getSavedCitiesOnce(): List<CityRecord> = savedCitiesFlow.first()
}

/**
 * 0ms 冷启动与离线天气快照缓存（基于应用私有 filesDir 的轻量 JSON 持久化）
 */
class WeatherCacheStore(private val context: Context) {
    private val delegate = WeatherCacheFileStore(File(context.filesDir, "weather_cache_v1"))

    fun saveBundle(bundle: WeatherBundle, providerId: WeatherProviderId = WeatherProviderId.OPEN_METEO): Boolean =
        delegate.saveBundle(bundle, providerId)

    fun saveBundle(
        bundle: WeatherBundle,
        providerId: WeatherProviderId,
        mode: WeatherDataSourceMode
    ): Boolean = delegate.saveBundle(bundle, providerId, mode)

    fun loadBundle(cityId: String, providerId: WeatherProviderId = WeatherProviderId.OPEN_METEO): WeatherBundle? =
        delegate.loadBundle(cityId, providerId)

    fun loadBundle(
        cityId: String,
        providerId: WeatherProviderId,
        mode: WeatherDataSourceMode
    ): WeatherBundle? = delegate.loadBundle(cityId, providerId, mode)

    fun cacheKey(providerId: WeatherProviderId, cityId: String): String =
        delegate.cacheKey(providerId, cityId)

    fun cacheKey(
        providerId: WeatherProviderId,
        mode: WeatherDataSourceMode,
        cityId: String
    ): String = delegate.cacheKey(providerId, mode, cityId)
}

/**
 * Pure-JVM file cache (no Context) so JVM tests can exercise save/load,
 * corrupt fallback and legacy migration against a temp directory.
 */
class WeatherCacheFileStore(cacheDir: File) {
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }
    private val dir: File = cacheDir.apply { mkdirs() }
    private val locks = ConcurrentHashMap<String, Any>()

    private fun lockFor(key: String): Any = locks.computeIfAbsent(key) { Any() }

    fun saveBundle(bundle: WeatherBundle, providerId: WeatherProviderId = WeatherProviderId.OPEN_METEO): Boolean =
        saveBundleByKey(cacheKey(providerId, bundle.city.id), bundle)

    fun saveBundle(
        bundle: WeatherBundle,
        providerId: WeatherProviderId,
        mode: WeatherDataSourceMode
    ): Boolean = saveBundleByKey(cacheKey(providerId, mode, bundle.city.id), bundle)

    private fun saveBundleByKey(key: String, bundle: WeatherBundle): Boolean {
        synchronized(lockFor(key)) {
            var tmp: File? = null
            try {
                val target = File(dir, "$key.json")
                tmp = File(dir, "$key.${UUID.randomUUID()}.tmp")
                File(dir, "$key.json.tmp").takeIf { it.exists() }?.delete()
                tmp.writeText(json.encodeToString(bundle))
                if (!tmp.renameTo(target)) {
                    tmp.copyTo(target, overwrite = true)
                }
                return true
            } catch (e: Throwable) {
                Log.w("WeatherCacheStore", "saveBundle failed for $key", e)
                return false
            } finally {
                tmp?.takeIf { it.exists() }?.delete()
            }
        }
    }

    fun loadBundle(
        cityId: String,
        providerId: WeatherProviderId,
        mode: WeatherDataSourceMode
    ): WeatherBundle? {
        val modeKey = cacheKey(providerId, mode, cityId)
        val modeScoped = File(dir, "$modeKey.json")
        if (modeScoped.exists()) {
            val decoded = runCatching {
                json.decodeFromString<WeatherBundle>(modeScoped.readText())
            }.getOrNull()
            if (decoded != null) return decoded
        }
        if (mode == WeatherDataSourceMode.OPEN_METEO_ONLY && providerId == WeatherProviderId.OPEN_METEO) {
            return loadBundle(cityId, providerId)
        }
        return null
    }

    fun loadBundle(cityId: String, providerId: WeatherProviderId = WeatherProviderId.OPEN_METEO): WeatherBundle? {
        val key = cacheKey(providerId, cityId)
        val scoped = File(dir, "$key.json")
        // Legacy probe: pre-fix build wrote "$key .json" (trailing space bug).
        val legacySpaced = File(dir, "$key .json")
        val legacyUnscoped = if (providerId == WeatherProviderId.OPEN_METEO) {
            File(dir, "${sanitizeId(cityId)}.json")
        } else {
            null
        }
        for (candidate in listOfNotNull(scoped, legacySpaced, legacyUnscoped)) {
            if (!candidate.exists()) continue
            val decoded = runCatching {
                json.decodeFromString<WeatherBundle>(candidate.readText())
            }.getOrNull() ?: continue
            if (candidate == legacySpaced && !scoped.exists()) {
                synchronized(lockFor(key)) {
                    if (!scoped.exists()) {
                        runCatching { candidate.copyTo(scoped, overwrite = true) }
                    }
                }
            }
            return decoded
        }
        return null
    }

    fun cacheKey(providerId: WeatherProviderId, cityId: String): String =
        "${providerId.wireKey}_${sanitizeId(cityId)}"

    fun cacheKey(
        providerId: WeatherProviderId,
        mode: WeatherDataSourceMode,
        cityId: String
    ): String = "${providerId.wireKey}_${mode.name.lowercase(Locale.US)}_${sanitizeId(cityId)}"

    private fun sanitizeId(id: String): String =
        id.replace(Regex("[^a-zA-Z0-9_-]"), "_")
}
