package com.vernierweather.app

import android.app.Application
import com.vernierweather.app.core.feedback.KonghouHapticEngine
import com.vernierweather.app.core.feedback.KonghouSoundEngine
import com.vernierweather.app.data.local.PreferencesStore
import com.vernierweather.app.data.local.SecureCredentialStore
import com.vernierweather.app.data.local.WeatherCacheStore
import com.vernierweather.app.data.location.NativeLocationProvider
import com.vernierweather.app.data.remote.OpenMeteoApi
import com.vernierweather.app.data.remote.RadarBasemapRepository
import com.vernierweather.app.data.remote.RainViewerApi
import com.vernierweather.app.data.repository.WeatherRepository
import okhttp3.OkHttpClient
import java.util.concurrent.TimeUnit

class KonghouApp : Application() {

    lateinit var repository: WeatherRepository
        private set
    lateinit var preferencesStore: PreferencesStore
        private set
    lateinit var credentialStore: SecureCredentialStore
        private set
    lateinit var locationProvider: NativeLocationProvider
        private set
    lateinit var hapticEngine: KonghouHapticEngine
        private set
    lateinit var soundEngine: KonghouSoundEngine
        private set

    override fun onCreate() {
        super.onCreate()
        val okHttp = OkHttpClient.Builder()
            .connectTimeout(10, TimeUnit.SECONDS)
            .readTimeout(15, TimeUnit.SECONDS)
            .writeTimeout(10, TimeUnit.SECONDS)
            .callTimeout(20, TimeUnit.SECONDS)
            .retryOnConnectionFailure(true)
            .addInterceptor { chain ->
                val req = chain.request().newBuilder()
                    .header("User-Agent", "VernierWeather/${BuildConfig.VERSION_NAME} (Android)")
                    .build()
                chain.proceed(req)
            }
            .build()

        preferencesStore = PreferencesStore(this)
        credentialStore = SecureCredentialStore(this)
        locationProvider = NativeLocationProvider(this, okHttp)
        val cacheStore = WeatherCacheStore(this)
        repository = WeatherRepository(
            openMeteoApi = OpenMeteoApi(okHttp),
            rainViewerApi = RainViewerApi(okHttp),
            radarBasemapRepository = RadarBasemapRepository(this, okHttp),
            cacheStore = cacheStore,
            okHttpClient = okHttp,
            credentialStore = credentialStore
        )
        hapticEngine = KonghouHapticEngine(this)
        soundEngine = KonghouSoundEngine(this)
    }
}
