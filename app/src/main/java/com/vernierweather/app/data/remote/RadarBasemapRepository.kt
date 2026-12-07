package com.vernierweather.app.data.remote

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.Paint
import android.graphics.Rect
import android.util.LruCache
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.FileOutputStream
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import kotlin.math.PI
import kotlin.math.asinh
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.roundToInt
import kotlin.math.tan

/**
 * 极简纸感黑白地理底图仓库（v3.1 图底退让与并发去重版）：
 * - 主源：Esri ArcGIS World_Light_Gray_Base / World_Dark_Gray_Base（免 Key、{z}/{y}/{x}）
 * - 备源：OpenStreetMap Standard（{z}/{x}/{y}，自动灰度低反差压缩）
 * - 适度柔和底图反差（日 0.88/+26，夜 0.82/-14），确保底图退居二线、绝不与降水回波撞灰
 * - in-flight 并发请求去重 + 8 槽 LRU 内存缓存 + 7 天磁盘缓存
 */
class RadarBasemapRepository(
    context: Context,
    private val client: OkHttpClient
) {
    private val cacheDir = File(context.cacheDir, "radar_basemap_v2").apply { mkdirs() }
    private val memCache = object : LruCache<String, Bitmap>(8) {}
    private val inFlight = ConcurrentHashMap<String, CompletableDeferred<Bitmap?>>()

    suspend fun getBasemap(lat: Double, lon: Double, isDark: Boolean): Bitmap? = withContext(Dispatchers.IO) {
        val key = buildCacheKey(lat, lon, isDark)
        memCache.get(key)?.takeIf { !it.isRecycled }?.let { return@withContext it }

        val diskFile = File(cacheDir, "$key.png")
        val maxAgeMs = 7L * 24L * 3600L * 1000L
        if (diskFile.exists() && (System.currentTimeMillis() - diskFile.lastModified()) < maxAgeMs) {
            val decoded = runCatching { BitmapFactory.decodeFile(diskFile.absolutePath) }.getOrNull()
            if (decoded != null && !decoded.isRecycled) {
                memCache.put(key, decoded)
                return@withContext decoded
            }
        }

        val mine = CompletableDeferred<Bitmap?>()
        val existing = inFlight.putIfAbsent(key, mine)
        if (existing != null) {
            return@withContext existing.await()
        }

        try {
            val fetched = runCatching { fetchStitchedBasemap(lat, lon, isDark) }.getOrNull()
            if (fetched != null) {
                memCache.put(key, fetched)
                runCatching {
                    val tmp = File(cacheDir, "$key.png.tmp")
                    FileOutputStream(tmp).use { out -> fetched.compress(Bitmap.CompressFormat.PNG, 92, out) }
                    if (!tmp.renameTo(diskFile)) {
                        tmp.copyTo(diskFile, overwrite = true)
                        tmp.delete()
                    }
                }
            }
            mine.complete(fetched)
            fetched
        } catch (e: CancellationException) {
            mine.cancel(e)
            throw e
        } catch (t: Throwable) {
            mine.complete(null)
            null
        } finally {
            inFlight.remove(key, mine)
        }
    }

    private suspend fun fetchStitchedBasemap(lat: Double, lon: Double, isDark: Boolean): Bitmap? = coroutineScope {
        val zoom = 7
        val n = 128.0
        val latClamped = lat.coerceIn(-85.0, 85.0)
        val latRad = Math.toRadians(latClamped)
        val xf = ((lon + 180.0) / 360.0) * n
        val yf = (1.0 - asinh(tan(latRad)) / PI) * 0.5 * n

        val x0 = floor(xf - 0.5).toInt()
        val y0 = floor(yf - 0.5).toInt()
        val cropX = ((xf - 0.5 - x0) * 256.0).roundToInt().coerceIn(0, 256)
        val cropY = ((yf - 0.5 - y0) * 256.0).roundToInt().coerceIn(0, 256)

        val coords = listOf(0 to 0, 1 to 0, 0 to 1, 1 to 1)
        val tiles = coords.map { (dx, dy) ->
            async(Dispatchers.IO) {
                val tx = ((x0 + dx) % 128 + 128) % 128
                val ty = (y0 + dy).coerceIn(0, 127)
                fetchSingleTile(zoom, tx, ty, isDark)
            }
        }.awaitAll()

        if (tiles.all { it == null }) return@coroutineScope null

        val stitched = Bitmap.createBitmap(512, 512, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(stitched)
        canvas.drawColor(if (isDark) 0xFF151515.toInt() else 0xFFEAEAEA.toInt())

        val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
        tiles.forEachIndexed { idx, tile ->
            if (tile != null) {
                val dx = idx % 2
                val dy = idx / 2
                val dst = Rect(dx * 256, dy * 256, (dx + 1) * 256, (dy + 1) * 256)
                canvas.drawBitmap(tile, null, dst, paint)
                if (!tile.isRecycled) tile.recycle()
            }
        }

        val cropped = Bitmap.createBitmap(stitched, cropX, cropY, 256, 256)
        stitched.recycle()
        cropped
    }

    private suspend fun fetchSingleTile(z: Int, x: Int, y: Int, isDark: Boolean): Bitmap? {
        val esriStyle = if (isDark) "World_Dark_Gray_Base" else "World_Light_Gray_Base"
        val esriUrl = "https://server.arcgisonline.com/ArcGIS/rest/services/Canvas/$esriStyle/MapServer/tile/$z/$y/$x"
        downloadBitmap(esriUrl)?.let { bmp ->
            return stylizeMonochrome(bmp, isDark, isFallbackOsm = false)
        }

        val osmUrl = "https://tile.openstreetmap.org/$z/$x/$y.png"
        downloadBitmap(osmUrl)?.let { bmp ->
            return stylizeMonochrome(bmp, isDark, isFallbackOsm = true)
        }
        return null
    }

    private suspend fun downloadBitmap(url: String): Bitmap? = try {
        currentCoroutineContext().ensureActive()
        val req = Request.Builder()
            .url(url)
            .header("User-Agent", "VernierWeather/3.1 (Android; com.vernierweather.app)")
            .build()
        val downloadClient = client.newBuilder().callTimeout(8, TimeUnit.SECONDS).build()
        downloadClient.newCall(req).execute().use { resp ->
            currentCoroutineContext().ensureActive()
            if (!resp.isSuccessful) return null
            val bytes = resp.body?.bytes() ?: return null
            currentCoroutineContext().ensureActive()
            if (bytes.size < 400) return null
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
        }
    } catch (e: CancellationException) {
        throw e
    } catch (_: Throwable) {
        null
    }

    private fun stylizeMonochrome(src: Bitmap, isDark: Boolean, isFallbackOsm: Boolean): Bitmap {
        val out = Bitmap.createBitmap(256, 256, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(out)
        val cm = ColorMatrix().apply { setSaturation(0f) }

        if (isFallbackOsm) {
            val scale = if (isDark) -0.48f else 0.58f
            val offset = if (isDark) 152f else 98f
            val tone = ColorMatrix(
                floatArrayOf(
                    scale, 0f, 0f, 0f, offset,
                    0f, scale, 0f, 0f, offset,
                    0f, 0f, scale, 0f, offset,
                    0f, 0f, 0f, 1f, 0f
                )
            )
            cm.postConcat(tone)
        } else {
            // 柔和底图反差：让海岸线与江河清晰可见但绝不与回波灰阶撞色
            val contrast = if (isDark) 0.84f else 0.88f
            val translate = if (isDark) -12f else 24f
            val tone = ColorMatrix(
                floatArrayOf(
                    contrast, 0f, 0f, 0f, translate,
                    0f, contrast, 0f, 0f, translate,
                    0f, 0f, contrast, 0f, translate,
                    0f, 0f, 0f, 1f, 0f
                )
            )
            cm.postConcat(tone)
        }

        val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG).apply {
            colorFilter = ColorMatrixColorFilter(cm)
        }
        canvas.drawBitmap(src, null, Rect(0, 0, 256, 256), paint)
        if (!src.isRecycled) src.recycle()
        return out
    }

    private fun buildCacheKey(lat: Double, lon: Double, isDark: Boolean): String {
        val latBucket = "%.2f".format(Locale.US, lat).replace('-', 'S').replace('.', '_')
        val lonBucket = "%.2f".format(Locale.US, lon).replace('-', 'W').replace('.', '_')
        val theme = if (isDark) "dark" else "light"
        return "z7_${theme}_${latBucket}_${lonBucket}"
    }

    companion object {
        fun maxRadiusKmForLat(lat: Double): Float {
            val cosLat = cos(Math.toRadians(lat.coerceIn(-80.0, 80.0))).coerceAtLeast(0.2)
            return (156.543 * cosLat * 0.90).toFloat().coerceIn(45f, 155f)
        }
    }
}
