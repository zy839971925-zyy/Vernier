package com.vernierweather.app.data.local

import android.content.Context
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.vernierweather.app.domain.model.CityRecord
import com.vernierweather.app.domain.model.ColorMode
import com.vernierweather.app.domain.model.GlassLevel
import com.vernierweather.app.domain.model.TempUnit
import com.vernierweather.app.domain.model.ThemePreference
import com.vernierweather.app.domain.model.TypographyStyle
import com.vernierweather.app.domain.model.UserPreferences
import com.vernierweather.app.data.provider.WeatherProviderId
import com.vernierweather.app.domain.model.WeatherBundle
import com.vernierweather.app.domain.model.WindUnit
import com.vernierweather.app.domain.model.deduplicateCities
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.File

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
            hasPromptedLocationOnce = prefs[Keys.HAS_PROMPTED_LOCATION_ONCE] ?: false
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
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }
    private val cacheDir = File(context.filesDir, "weather_cache_v1").apply { mkdirs() }

    fun saveBundle(bundle: WeatherBundle, providerId: WeatherProviderId = WeatherProviderId.OPEN_METEO) {
        runCatching {
            val key = cacheKey(providerId, bundle.city.id)
            val target = File(cacheDir, "$key.json")
            val tmp = File(cacheDir, "$key.json.tmp")
            tmp.writeText(json.encodeToString(bundle))
            if (!tmp.renameTo(target)) { tmp.copyTo(target, overwrite = true); tmp.delete() }
        }
    }

    fun loadBundle(cityId: String, providerId: WeatherProviderId = WeatherProviderId.OPEN_METEO): WeatherBundle? = runCatching {
        val scoped = File(cacheDir, "${cacheKey(providerId, cityId)}.json")
        val target = when {
            scoped.exists() -> scoped
            providerId == WeatherProviderId.OPEN_METEO -> File(cacheDir, "${sanitizeId(cityId)}.json")
            else -> return null
        }
        if (!target.exists()) return null
        json.decodeFromString<WeatherBundle>(target.readText())
    }.getOrNull()

    fun cacheKey(providerId: WeatherProviderId, cityId: String): String =
        "${providerId.wireKey}_${sanitizeId(cityId)}" 

    private fun sanitizeId(id: String): String =
        id.replace(Regex("[^a-zA-Z0-9_-]"), "_")
}
