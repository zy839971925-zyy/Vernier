package com.vernierweather.app.data.provider

import androidx.compose.runtime.Immutable
import com.vernierweather.app.data.remote.OpenMeteoApi
import com.vernierweather.app.domain.model.CityRecord
import com.vernierweather.app.domain.model.isFreshAt
import com.vernierweather.app.domain.model.WeatherBundle
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.serialization.Serializable

@Serializable
enum class WeatherProviderId(val wireKey: String, val displayName: String) {
    OPEN_METEO("open_meteo", "Open-Meteo"),
    QWEATHER("qweather", "和风天气 (QWeather)")
}

enum class WeatherProviderCapability {
    CURRENT,
    HOURLY_FORECAST,
    DAILY_FORECAST,
    MINUTELY_PRECIPITATION,
    AIR_QUALITY,
    WEATHER_ALERTS,
    ASTRONOMY,
    LIFESTYLE_INDICES,
    CITY_SEARCH
}

@Immutable
@Serializable
data class WeatherDataProvenance(
    val providerId: WeatherProviderId,
    val displayName: String,
    val attributions: List<String>,
    val fetchedAtEpochSeconds: Long,
    val validUntilEpochSeconds: Long? = null,
    val resolutionNote: String? = null
)

@Immutable
@Serializable
data class WeatherAlertItem(
    val id: String,
    val headline: String,
    val severity: String? = null,
    val eventType: String? = null,
    val description: String? = null,
    val issuedEpochSeconds: Long? = null,
    val expiresEpochSeconds: Long? = null,
    val senderName: String? = null
)

@Immutable
@Serializable
data class MinutelyPrecipitationPoint(
    val epochSeconds: Long,
    val precipMm: Double,
    val type: String? = null
)

@Immutable
data class WeatherProviderResult(
    val bundle: WeatherBundle,
    val provenance: WeatherDataProvenance,
    val alerts: List<WeatherAlertItem> = emptyList(),
    val minutely: List<MinutelyPrecipitationPoint> = emptyList(),
    // Degrade signal: provider data is fresh in memory but could not be
    // persisted to this provider's cache namespace (see WeatherRepository).
    val cacheWriteFailed: Boolean = false
)

class WeatherProviderNotConfiguredException(val providerId: WeatherProviderId) :
    IllegalStateException("${providerId.displayName} is not configured")

/**
 * Type-safe weather data provider contract.
 * RainViewer radar & map tiles remain independent of forecast providers.
 */
interface WeatherProvider {
    val id: WeatherProviderId
    val capabilities: Set<WeatherProviderCapability>
    val isConfigured: Boolean

    suspend fun fetchWeather(city: CityRecord, previousAqiFallback: com.vernierweather.app.domain.model.AirQualitySnapshot? = null): WeatherProviderResult
    suspend fun searchCities(query: String): List<CityRecord>
}

/**
 * Default zero-config Open-Meteo provider preserving 100% existing behavior.
 */
class OpenMeteoWeatherProvider(
    private val api: OpenMeteoApi
) : WeatherProvider {
    override val id: WeatherProviderId = WeatherProviderId.OPEN_METEO
    override val isConfigured: Boolean = true
    override val capabilities: Set<WeatherProviderCapability> = setOf(
        WeatherProviderCapability.CURRENT,
        WeatherProviderCapability.HOURLY_FORECAST,
        WeatherProviderCapability.DAILY_FORECAST,
        WeatherProviderCapability.AIR_QUALITY,
        WeatherProviderCapability.ASTRONOMY,
        WeatherProviderCapability.CITY_SEARCH
    )

    override suspend fun fetchWeather(
        city: CityRecord,
        previousAqiFallback: com.vernierweather.app.domain.model.AirQualitySnapshot?
    ): WeatherProviderResult = coroutineScope {
        val forecastDeferred = async { api.fetchWeather(city) }
        val aqiDeferred = async { api.fetchAirQuality(city.latitude, city.longitude) }
        val freshBundle = forecastDeferred.await()
        val freshAqi = aqiDeferred.await()
            ?: previousAqiFallback?.takeIf { it.isFreshAt(freshBundle.fetchedAtEpochSeconds) }
        val bundle = freshBundle.copy(airQuality = freshAqi)
        WeatherProviderResult(
            bundle = bundle,
            provenance = WeatherDataProvenance(
                providerId = WeatherProviderId.OPEN_METEO,
                displayName = WeatherProviderId.OPEN_METEO.displayName,
                attributions = listOf("https://open-meteo.com/"),
                fetchedAtEpochSeconds = bundle.fetchedAtEpochSeconds,
                validUntilEpochSeconds = bundle.fetchedAtEpochSeconds + 15L * 60L,
                resolutionNote = "Open-Meteo numerical weather model grid"
            )
        )
    }

    override suspend fun searchCities(query: String): List<CityRecord> = api.searchCities(query)
}

/**
 * Deterministic mock provider for unit tests, provider switching, and cache isolation checks.
 */
class MockWeatherProvider(
    override val id: WeatherProviderId = WeatherProviderId.OPEN_METEO,
    override val capabilities: Set<WeatherProviderCapability> = setOf(
        WeatherProviderCapability.CURRENT,
        WeatherProviderCapability.HOURLY_FORECAST,
        WeatherProviderCapability.DAILY_FORECAST
    ),
    private val resultFactory: (CityRecord) -> WeatherProviderResult
) : WeatherProvider {
    override val isConfigured: Boolean = true

    override suspend fun fetchWeather(
        city: CityRecord,
        previousAqiFallback: com.vernierweather.app.domain.model.AirQualitySnapshot?
    ): WeatherProviderResult = resultFactory(city)

    override suspend fun searchCities(query: String): List<CityRecord> = emptyList()
}
