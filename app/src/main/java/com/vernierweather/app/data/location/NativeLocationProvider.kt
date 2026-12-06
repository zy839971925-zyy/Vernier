package com.vernierweather.app.data.location

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.location.Address
import android.location.Geocoder
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.os.Build
import android.os.Bundle
import android.os.CancellationSignal
import android.os.Looper
import androidx.core.content.ContextCompat
import androidx.core.location.LocationManagerCompat
import com.vernierweather.app.data.local.CityCatalog
import com.vernierweather.app.domain.model.CityRecord
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import okhttp3.Call
import okhttp3.Callback
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import java.io.IOException
import java.time.ZoneId
import java.util.Locale
import kotlin.coroutines.resume

sealed interface NativeLocationResult {
    data class Success(val city: CityRecord, val provider: String) : NativeLocationResult
    data object PermissionDenied : NativeLocationResult
    data object LocationServiceDisabled : NativeLocationResult
    data object Unavailable : NativeLocationResult
}

@Serializable
private data class NominatimReverseDto(
    val address: NominatimAddressDto? = null
)

@Serializable
private data class NominatimAddressDto(
    val road: String = "",
    val pedestrian: String = "",
    val neighbourhood: String = "",
    val quarter: String = "",
    val suburb: String = "",
    @SerialName("city_district") val cityDistrict: String = "",
    val county: String = "",
    val city: String = "",
    val town: String = "",
    val state: String = "",
    val country: String = "",
    @SerialName("country_code") val countryCode: String = ""
)

@Serializable
private data class BigDataCloudReverseDto(
    val city: String = "",
    val locality: String = "",
    val principalSubdivision: String = "",
    val countryName: String = "",
    val countryCode: String = ""
)

private data class ResolvedGeoPlace(
    val city: String,
    val district: String,
    val street: String,
    val admin1: String,
    val country: String
)

/**
 * 零 GMS 依赖的街道/区县级原生定位与四级逆地理编码引擎（Vernier v4.0）：
 * - 定位：优先等待高精度 FUSED/GPS（≤100m，6s 超时），超 200m 时仅落库区县、屏蔽街道防漂移误标
 * - 四级逆地理编码链：
 *   1. Android 原生 Geocoder（提取 市 + 区 + 路名，过滤纯门牌号）
 *   2. OpenStreetMap Nominatim zoom=18（补全精确区县与道路名，直辖市精确区分市/区）
 *   3. BigDataCloud 免 Key API（补全区/市）
 *   4. CityCatalog 最近城市 / 经纬度兜底
 * - 原始 WGS-84 GPS 坐标直传 Open-Meteo 与 Nominatim，无偏移误差
 */
class NativeLocationProvider(
    private val context: Context,
    private val okHttpClient: OkHttpClient
) {
    private val json = Json { ignoreUnknownKeys = true; isLenient = true }

    companion object {
        private const val ACTIVE_LOCATION_TIMEOUT_MS = 8_000L
        private const val GEOCODER_TIMEOUT_MS = 3_500L
        private const val REMOTE_GEOCODE_TIMEOUT_MS = 4_000L
        private const val FRESH_CACHE_MAX_AGE_MS = 90_000L
        private const val FALLBACK_CACHE_MAX_AGE_MS = 10 * 60 * 1_000L
        private const val FRESH_CACHE_MAX_ACCURACY_M = 120f
        private const val STREET_TRUST_MAX_ACCURACY_M = 200f

        val REQUIRED_PERMISSIONS: Array<String> = arrayOf(
            Manifest.permission.ACCESS_COARSE_LOCATION,
            Manifest.permission.ACCESS_FINE_LOCATION
        )

        fun hasAnyLocationPermission(context: Context): Boolean {
            val fine = ContextCompat.checkSelfPermission(
                context, Manifest.permission.ACCESS_FINE_LOCATION
            ) == PackageManager.PERMISSION_GRANTED
            val coarse = ContextCompat.checkSelfPermission(
                context, Manifest.permission.ACCESS_COARSE_LOCATION
            ) == PackageManager.PERMISSION_GRANTED
            return fine || coarse
        }

        fun hasFineLocationPermission(context: Context): Boolean =
            ContextCompat.checkSelfPermission(
                context, Manifest.permission.ACCESS_FINE_LOCATION
            ) == PackageManager.PERMISSION_GRANTED
    }

    suspend fun locateCurrentCity(): NativeLocationResult {
        if (!hasAnyLocationPermission(context)) {
            return NativeLocationResult.PermissionDenied
        }

        val lm = context.getSystemService(Context.LOCATION_SERVICE) as? LocationManager
            ?: return NativeLocationResult.Unavailable

        if (!LocationManagerCompat.isLocationEnabled(lm)) {
            return NativeLocationResult.LocationServiceDisabled
        }

        val now = System.currentTimeMillis()
        val cachedBest = findBestLastKnownLocation(lm)
        val location = if (
            cachedBest != null &&
            (now - cachedBest.time) in 0..FRESH_CACHE_MAX_AGE_MS &&
            cachedBest.hasAccuracy() &&
            cachedBest.accuracy <= FRESH_CACHE_MAX_ACCURACY_M
        ) {
            cachedBest
        } else {
            requestCurrentLocationWithTimeout(lm)
                ?: cachedBest?.takeIf { (now - it.time) in 0..FALLBACK_CACHE_MAX_AGE_MS }
        } ?: return NativeLocationResult.Unavailable

        // Only a fresh fix (<= FRESH_CACHE_MAX_AGE_MS old) with known, tight
        // accuracy may contribute district/street labels; a stale or coarse
        // fallback must not produce a wrong district (e.g. last-known Yangpu
        // while the user is now in Jing'an). Weather still resolves from the
        // coordinates either way.
        val trustGeo = location.hasAccuracy() &&
            location.accuracy <= STREET_TRUST_MAX_ACCURACY_M &&
            kotlin.math.abs(now - location.time) <= FRESH_CACHE_MAX_AGE_MS
        val city = resolveCityFromCoordinates(location.latitude, location.longitude, trustGeo)
        return NativeLocationResult.Success(
            city = city,
            provider = location.provider ?: "native"
        )
    }

    @SuppressLint("MissingPermission")
    private suspend fun requestCurrentLocationWithTimeout(lm: LocationManager): Location? {
        val enabledProviders = buildEnabledProviders(lm)
        if (enabledProviders.isEmpty()) return null

        return withTimeoutOrNull(ACTIVE_LOCATION_TIMEOUT_MS) {
            coroutineScope {
                val winner = CompletableDeferred<Location?>()
                val jobs = enabledProviders.map { provider ->
                    launch {
                        val fix = fetchSingleProviderLocation(lm, provider)
                        if (fix != null) winner.complete(fix)
                    }
                }
                val watcher = launch {
                    jobs.forEach { it.join() }
                    winner.complete(null)
                }
                try {
                    winner.await()
                } finally {
                    watcher.cancel()
                    jobs.forEach { it.cancel() }
                }
            }
        }
    }

    private fun buildEnabledProviders(lm: LocationManager): List<String> {
        val result = mutableListOf<String>()
        val allProviders = runCatching { lm.allProviders }.getOrDefault(emptyList())

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
            allProviders.contains(LocationManager.FUSED_PROVIDER) &&
            runCatching { lm.isProviderEnabled(LocationManager.FUSED_PROVIDER) }.getOrDefault(false)
        ) {
            result += LocationManager.FUSED_PROVIDER
        }
        if (hasFineLocationPermission(context) &&
            allProviders.contains(LocationManager.GPS_PROVIDER) &&
            runCatching { lm.isProviderEnabled(LocationManager.GPS_PROVIDER) }.getOrDefault(false)
        ) {
            result += LocationManager.GPS_PROVIDER
        }
        if (allProviders.contains(LocationManager.NETWORK_PROVIDER) &&
            runCatching { lm.isProviderEnabled(LocationManager.NETWORK_PROVIDER) }.getOrDefault(false)
        ) {
            result += LocationManager.NETWORK_PROVIDER
        }
        return result
    }

    @SuppressLint("MissingPermission")
    private suspend fun fetchSingleProviderLocation(
        lm: LocationManager,
        provider: String
    ): Location? = suspendCancellableCoroutine { cont ->
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val signal = CancellationSignal()
            cont.invokeOnCancellation { signal.cancel() }
            try {
                lm.getCurrentLocation(
                    provider,
                    signal,
                    ContextCompat.getMainExecutor(context)
                ) { location ->
                    if (cont.isActive) cont.resume(location)
                }
            } catch (_: Throwable) {
                if (cont.isActive) cont.resume(null)
            }
        } else {
            val listener = object : LocationListener {
                override fun onLocationChanged(location: Location) {
                    runCatching { lm.removeUpdates(this) }
                    if (cont.isActive) cont.resume(location)
                }

                @Deprecated("Deprecated in Java")
                override fun onStatusChanged(provider: String?, status: Int, extras: Bundle?) = Unit
                override fun onProviderEnabled(provider: String) = Unit
                override fun onProviderDisabled(provider: String) {
                    runCatching { lm.removeUpdates(this) }
                    if (cont.isActive) cont.resume(null)
                }
            }
            cont.invokeOnCancellation { runCatching { lm.removeUpdates(listener) } }
            try {
                lm.requestLocationUpdates(provider, 0L, 0f, listener, Looper.getMainLooper())
            } catch (_: Throwable) {
                if (cont.isActive) cont.resume(null)
            }
        }
    }

    @SuppressLint("MissingPermission")
    private fun findBestLastKnownLocation(lm: LocationManager): Location? {
        val candidates = mutableListOf<String>()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            candidates += LocationManager.FUSED_PROVIDER
        }
        candidates += listOf(
            LocationManager.GPS_PROVIDER,
            LocationManager.NETWORK_PROVIDER,
            LocationManager.PASSIVE_PROVIDER
        )
        return candidates
            .mapNotNull { provider -> runCatching { lm.getLastKnownLocation(provider) }.getOrNull() }
            .maxByOrNull { it.time }
    }

    private suspend fun resolveCityFromCoordinates(
        lat: Double,
        lon: Double,
        trustGeo: Boolean
    ): CityRecord = withContext(Dispatchers.IO) {
        val systemTz = runCatching { ZoneId.systemDefault().id }.getOrDefault("Asia/Shanghai")

        // 1. Android 原生 Geocoder（提取市 + 区 + 街道/路名）
        val androidGeo = reverseGeocodeWithAndroid(lat, lon)
        if (androidGeo != null && androidGeo.district.isNotBlank() && (!trustGeo || androidGeo.street.isNotBlank())) {
            return@withContext buildCityRecord(androidGeo, lat, lon, systemTz, trustGeo)
        }

        // 2. OSM Nominatim zoom=18（精准补全区县 + 道路名，直辖市精确分离市/区）
        val nominatimGeo = reverseGeocodeWithNominatim(lat, lon)
        if (nominatimGeo != null) {
            val merged = ResolvedGeoPlace(
                city = androidGeo?.city?.takeIf { it.isNotBlank() } ?: nominatimGeo.city,
                district = nominatimGeo.district.ifBlank { androidGeo?.district.orEmpty() },
                street = nominatimGeo.street.ifBlank { androidGeo?.street.orEmpty() },
                admin1 = nominatimGeo.admin1.ifBlank { androidGeo?.admin1.orEmpty() },
                country = nominatimGeo.country.ifBlank { androidGeo?.country ?: "中国" }
            )
            return@withContext buildCityRecord(merged, lat, lon, systemTz, trustGeo)
        }

        if (androidGeo != null) {
            return@withContext buildCityRecord(androidGeo, lat, lon, systemTz, trustGeo)
        }

        // 3. BigDataCloud 免 Key 备源（市 + 区）
        val remoteGeo = reverseGeocodeWithBigDataCloud(lat, lon)
        if (remoteGeo != null) {
            return@withContext buildCityRecord(remoteGeo, lat, lon, systemTz, trustGeo)
        }

        // 4. CityCatalog / 经纬度兜底
        val nearest = CityCatalog.nearestCity(lat, lon)
        if (nearest != null) {
            return@withContext buildCityRecord(
                ResolvedGeoPlace(nearest.name, "", "", nearest.admin1, nearest.country),
                lat, lon, nearest.timezone, trustGeo = false
            )
        }

        val latLabel = if (lat >= 0) "%.2f°N".format(Locale.US, lat) else "%.2f°S".format(Locale.US, -lat)
        val lonLabel = if (lon >= 0) "%.2f°E".format(Locale.US, lon) else "%.2f°W".format(Locale.US, -lon)
        buildCityRecord(
            ResolvedGeoPlace("当前位置", "", "", "$latLabel, $lonLabel", ""),
            lat, lon, systemTz, trustGeo = false
        )
    }

    private suspend fun reverseGeocodeWithAndroid(lat: Double, lon: Double): ResolvedGeoPlace? {
        if (!Geocoder.isPresent()) return null
        return withTimeoutOrNull(GEOCODER_TIMEOUT_MS) {
            val geocoder = Geocoder(context, Locale.SIMPLIFIED_CHINESE)
            val address: Address? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                suspendCancellableCoroutine { cont ->
                    try {
                        geocoder.getFromLocation(lat, lon, 1, object : Geocoder.GeocodeListener {
                            override fun onGeocode(addresses: MutableList<Address>) {
                                if (cont.isActive) cont.resume(addresses.firstOrNull())
                            }

                            override fun onError(errorMessage: String?) {
                                if (cont.isActive) cont.resume(null)
                            }
                        })
                    } catch (_: Throwable) {
                        if (cont.isActive) cont.resume(null)
                    }
                }
            } else {
                @Suppress("DEPRECATION")
                runCatching { geocoder.getFromLocation(lat, lon, 1)?.firstOrNull() }.getOrNull()
            }

            if (address == null) return@withTimeoutOrNull null
            val rawCity = address.locality?.takeIf { it.isNotBlank() }
                ?: address.adminArea?.takeIf { it.isNotBlank() }
                ?: return@withTimeoutOrNull null

            val cleanCity = normalizeCityName(rawCity)
            val district = address.subLocality?.takeIf { it.isNotBlank() && it != rawCity }
                ?: address.subAdminArea?.takeIf { it.isNotBlank() && it != rawCity }
                ?: ""
            val rawStreet = address.thoroughfare?.takeIf { it.isNotBlank() }
                ?: address.featureName?.takeIf {
                    it.isNotBlank() &&
                        it != rawCity &&
                        it != district &&
                        !it.all { ch -> ch.isDigit() || ch == '号' || ch == '-' }
                }
                ?: ""
            val admin = address.adminArea?.takeIf { it.isNotBlank() && it != rawCity }.orEmpty()
            val country = address.countryName?.takeIf { it.isNotBlank() } ?: "中国"
            ResolvedGeoPlace(cleanCity, district, cleanStreetName(rawStreet), admin, country)
        }
    }

    private suspend fun reverseGeocodeWithNominatim(lat: Double, lon: Double): ResolvedGeoPlace? =
        withTimeoutOrNull(REMOTE_GEOCODE_TIMEOUT_MS) {
            val url = "https://nominatim.openstreetmap.org/reverse?format=jsonv2" +
                "&lat=${String.format(Locale.US, "%.5f", lat)}" +
                "&lon=${String.format(Locale.US, "%.5f", lon)}" +
                "&zoom=18&addressdetails=1&accept-language=zh-CN"
            val request = Request.Builder()
                .url(url)
                .header("Accept", "application/json")
                .header("User-Agent", "VernierWeather/4.0 (Android; com.vernierweather.app)")
                .build()

            val bodyText = executeCancellable(request) ?: return@withTimeoutOrNull null
            val addr = runCatching { json.decodeFromString<NominatimReverseDto>(bodyText) }
                .getOrNull()?.address ?: return@withTimeoutOrNull null

            // 中国直辖市处理：Nominatim 中 state="上海市", city="徐汇区"
            val isMunicipality = addr.state.endsWith("市") &&
                (addr.city.endsWith("区") || addr.city.endsWith("县") || addr.city.isBlank())
            val rawCity = when {
                isMunicipality -> addr.state
                addr.city.isNotBlank() -> addr.city
                addr.town.isNotBlank() -> addr.town
                addr.state.isNotBlank() -> addr.state
                else -> return@withTimeoutOrNull null
            }
            val cleanCity = normalizeCityName(rawCity)
            val district = when {
                addr.cityDistrict.isNotBlank() -> addr.cityDistrict
                isMunicipality && addr.city.isNotBlank() -> addr.city
                addr.county.isNotBlank() && addr.county != rawCity -> addr.county
                addr.suburb.endsWith("区") || addr.suburb.endsWith("县") -> addr.suburb
                else -> ""
            }
            val street = listOf(addr.road, addr.pedestrian, addr.neighbourhood, addr.quarter, addr.suburb)
                .firstOrNull { it.isNotBlank() && it != district && it != rawCity }
                .orEmpty()
            val country = if (addr.countryCode.equals("cn", ignoreCase = true)) "中国" else addr.country
            ResolvedGeoPlace(cleanCity, district, cleanStreetName(street), addr.state, country)
        }

    private suspend fun reverseGeocodeWithBigDataCloud(lat: Double, lon: Double): ResolvedGeoPlace? =
        withTimeoutOrNull(REMOTE_GEOCODE_TIMEOUT_MS) {
            val url = "https://api.bigdatacloud.net/data/reverse-geocode-client" +
                "?latitude=${String.format(Locale.US, "%.5f", lat)}" +
                "&longitude=${String.format(Locale.US, "%.5f", lon)}" +
                "&localityLanguage=zh-Hans"
            val request = Request.Builder()
                .url(url)
                .header("Accept", "application/json")
                .build()

            val bodyText = executeCancellable(request) ?: return@withTimeoutOrNull null
            val dto = runCatching { json.decodeFromString<BigDataCloudReverseDto>(bodyText) }.getOrNull()
                ?: return@withTimeoutOrNull null

            val primary = dto.city.takeIf { it.isNotBlank() }
                ?: dto.locality.takeIf { it.isNotBlank() }
                ?: dto.principalSubdivision.takeIf { it.isNotBlank() }
                ?: return@withTimeoutOrNull null

            val cleanCity = normalizeCityName(primary)
            val district = if (dto.locality.isNotBlank() && dto.locality != primary) dto.locality else ""
            val country = if (dto.countryCode.equals("CN", ignoreCase = true)) "中国" else dto.countryName
            ResolvedGeoPlace(cleanCity, district, "", dto.principalSubdivision, country)
        }

    private suspend fun executeCancellable(request: Request): String? =
        suspendCancellableCoroutine { cont ->
            val call = okHttpClient.newCall(request)
            cont.invokeOnCancellation { call.cancel() }
            call.enqueue(object : Callback {
                override fun onFailure(call: Call, e: IOException) {
                    if (cont.isActive) cont.resume(null)
                }

                override fun onResponse(call: Call, response: Response) {
                    response.use { res ->
                        val text = if (res.isSuccessful) res.body?.string() else null
                        if (cont.isActive) cont.resume(text)
                    }
                }
            })
        }

    private fun normalizeCityName(raw: String): String {
        val trimmed = raw.trim()
        return if (trimmed.length > 2 && trimmed.endsWith("市")) {
            trimmed.removeSuffix("市")
        } else {
            trimmed
        }
    }

    private fun cleanStreetName(raw: String): String =
        raw.trim().removeSuffix("辅路").trim()

    private fun buildCityRecord(
        place: ResolvedGeoPlace,
        lat: Double,
        lon: Double,
        timezone: String,
        trustGeo: Boolean
    ): CityRecord = CityRecord(
        id = "current_loc",
        name = place.city,
        admin1 = place.admin1,
        country = place.country,
        latitude = lat,
        longitude = lon,
        timezone = timezone,
        isCurrentLocation = true,
        district = if (trustGeo) place.district else "",
        street = if (trustGeo) place.street else ""
    )
}
