package com.vernierweather.app.widget

import android.content.Context
import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.glance.GlanceId
import androidx.glance.GlanceModifier
import androidx.glance.Image
import androidx.glance.ImageProvider
import androidx.glance.action.actionStartActivity
import androidx.glance.action.clickable
import androidx.glance.appwidget.GlanceAppWidget
import androidx.glance.appwidget.GlanceAppWidgetReceiver
import androidx.glance.appwidget.SizeMode
import androidx.glance.appwidget.appWidgetBackground
import androidx.glance.appwidget.cornerRadius
import androidx.glance.appwidget.provideContent
import androidx.glance.appwidget.updateAll
import androidx.glance.background
import androidx.glance.color.ColorProvider
import androidx.glance.layout.Alignment
import androidx.glance.layout.Box
import androidx.glance.layout.Column
import androidx.glance.layout.ContentScale
import androidx.glance.layout.Row
import androidx.glance.layout.Spacer
import androidx.glance.layout.fillMaxHeight
import androidx.glance.layout.fillMaxSize
import androidx.glance.layout.fillMaxWidth
import androidx.glance.layout.height
import androidx.glance.layout.padding
import androidx.glance.layout.width
import androidx.glance.text.FontFamily
import androidx.glance.text.FontWeight
import androidx.glance.text.Text
import androidx.glance.text.TextAlign
import androidx.glance.text.TextStyle
import com.vernierweather.app.MainActivity
import com.vernierweather.app.R
import com.vernierweather.app.domain.model.WeatherGlyphType
import com.vernierweather.app.data.local.PreferencesStore
import com.vernierweather.app.data.local.WeatherCacheStore
import com.vernierweather.app.data.provider.WeatherProviderId
import com.vernierweather.app.domain.model.WeatherDataSourceMode
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import com.vernierweather.app.domain.model.TempUnit
import com.vernierweather.app.domain.model.TypographyStyle
import com.vernierweather.app.domain.model.WeatherBundle
import com.vernierweather.app.domain.model.WmoWeatherMapper

private object WidgetPalette {
    val Surface = ColorProvider(day = Color(0xFFF8F8F8), night = Color(0xFF0B0B0B))
    val SurfaceInset = ColorProvider(day = Color(0xFFEDEDED), night = Color(0xFF161616))
    val InkPrimary = ColorProvider(day = Color(0xFF1D1D1D), night = Color(0xFFE8E8E8))
    val InkSecondary = ColorProvider(day = Color(0xFF525252), night = Color(0xFFAAAAAA))
    val InkMuted = ColorProvider(day = Color(0xFF888888), night = Color(0xFF666666))
    val Hairline = ColorProvider(day = Color(0xFFDCDCDC), night = Color(0xFF262626))
}

// 用持久化的当前城市和温标恢复微件，支持应用进程被系统回收。
private suspend fun loadWidgetState(context: Context): Triple<WeatherBundle?, TempUnit, TypographyStyle> =
    withContext(Dispatchers.IO) {
        val prefs = PreferencesStore(context).preferencesFlow.first()
        val providerId = if (prefs.dataSourceMode == WeatherDataSourceMode.QWEATHER_PRIMARY) {
            WeatherProviderId.QWEATHER
        } else {
            WeatherProviderId.OPEN_METEO
        }
        val bundle = WeatherCacheStore(context).loadBundle(prefs.activeCityId, providerId, prefs.dataSourceMode)
        Triple(bundle, prefs.tempUnit, prefs.typographyStyle)
    }

class KonghouMatrixWidget : GlanceAppWidget() {
    override val sizeMode: SizeMode = SizeMode.Exact

    override suspend fun provideGlance(context: Context, id: GlanceId) {
        val (bundle, tempUnit, typoStyle) = loadWidgetState(context)
        val isNight = (context.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) ==
            Configuration.UI_MODE_NIGHT_YES
        val tempText = bundle?.let { "${WmoWeatherMapper.formatTempNumber(it.currentTempC, tempUnit)}°" } ?: "--°"
        val bmp = WidgetDotMatrixRenderer.render(
            text = tempText,
            activeArgb = if (isNight) 0xFFE8E8E8.toInt() else 0xFF1D1D1D.toInt(),
            inactiveArgb = if (isNight) 0xFF242424.toInt() else 0xFFE2E2E2.toInt()
        )

        provideContent {
            KonghouMatrixWidgetContent(bundle = bundle, tempBitmap = bmp, tempUnit = tempUnit, typographyStyle = typoStyle)
        }
    }
}

@Composable
private fun KonghouMatrixWidgetContent(bundle: WeatherBundle?, tempBitmap: Bitmap, tempUnit: TempUnit, typographyStyle: TypographyStyle = TypographyStyle.MATRIX) {
    val city = bundle?.city?.name ?: "Vernier"
    val cond = bundle?.let { WmoWeatherMapper.toChineseShortName(it.currentWeatherCode, it.currentIsDay) } ?: "待同步"
    val hi = bundle?.todayHighC?.let { "${WmoWeatherMapper.formatTempNumber(it, tempUnit)}°" } ?: "--"
    val lo = bundle?.todayLowC?.let { "${WmoWeatherMapper.formatTempNumber(it, tempUnit)}°" } ?: "--"

    Column(
        modifier = GlanceModifier
            .fillMaxSize()
            .appWidgetBackground()
            .background(WidgetPalette.Surface)
            .cornerRadius(20.dp)
            .clickable(actionStartActivity<MainActivity>())
            .padding(14.dp)
    ) {
        Row(modifier = GlanceModifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(
                text = city,
                maxLines = 1,
                style = TextStyle(color = WidgetPalette.InkPrimary, fontSize = 13.sp, fontWeight = FontWeight.Bold)
            )
            Spacer(modifier = GlanceModifier.defaultWeight())
            bundle?.let {
                Image(
                    provider = ImageProvider(weatherIconResource(it)),
                    contentDescription = null,
                    modifier = GlanceModifier.width(16.dp).height(16.dp)
                )
                Spacer(modifier = GlanceModifier.width(4.dp))
            }
            Text(
                text = cond,
                maxLines = 1,
                style = TextStyle(color = WidgetPalette.InkSecondary, fontSize = 11.sp)
            )
        }
        Spacer(modifier = GlanceModifier.defaultWeight())
        val tempStr = bundle?.let { "${WmoWeatherMapper.formatTempNumber(it.currentTempC, tempUnit)}°" } ?: "--°"
        Box(modifier = GlanceModifier.fillMaxWidth().height(50.dp), contentAlignment = Alignment.CenterStart) {
            if (typographyStyle == TypographyStyle.STANDARD) {
                Text(
                    text = tempStr,
                    maxLines = 1,
                    style = TextStyle(color = WidgetPalette.InkPrimary, fontSize = 38.sp, fontWeight = FontWeight.Bold)
                )
            } else {
                Image(
                    provider = ImageProvider(tempBitmap),
                    contentDescription = "当前温度",
                    contentScale = ContentScale.Fit,
                    modifier = GlanceModifier.fillMaxSize()
                )
            }
        }
        Spacer(modifier = GlanceModifier.defaultWeight())
        Box(modifier = GlanceModifier.fillMaxWidth().height(1.dp).background(WidgetPalette.Hairline)) {}
        Spacer(modifier = GlanceModifier.height(6.dp))
        Row(modifier = GlanceModifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(
                text = "高 $hi  低 $lo",
                maxLines = 1,
                style = TextStyle(color = WidgetPalette.InkSecondary, fontSize = 11.sp, fontFamily = if (typographyStyle == TypographyStyle.STANDARD) FontFamily.SansSerif else FontFamily.Monospace)
            )
            Spacer(modifier = GlanceModifier.defaultWeight())
            Text(
                text = "VERNIER",
                maxLines = 1,
                style = TextStyle(color = WidgetPalette.InkMuted, fontSize = 9.sp, fontFamily = if (typographyStyle == TypographyStyle.STANDARD) FontFamily.SansSerif else FontFamily.Monospace)
            )
        }
    }
}

class KonghouMatrixWidgetReceiver : GlanceAppWidgetReceiver() {
    override val glanceAppWidget: GlanceAppWidget = KonghouMatrixWidget()
}

class KonghouHourlyBarWidget : GlanceAppWidget() {
    override val sizeMode: SizeMode = SizeMode.Exact

    override suspend fun provideGlance(context: Context, id: GlanceId) {
        val (bundle, tempUnit, typoStyle) = loadWidgetState(context)
        provideContent {
            KonghouHourlyBarContent(bundle = bundle, tempUnit = tempUnit, typographyStyle = typoStyle)
        }
    }
}

@Composable
private fun KonghouHourlyBarContent(bundle: WeatherBundle?, tempUnit: TempUnit, typographyStyle: TypographyStyle = TypographyStyle.MATRIX) {
    val city = bundle?.city?.name ?: "Vernier"
    val cond = bundle?.let { WmoWeatherMapper.toChineseShortName(it.currentWeatherCode, it.currentIsDay) } ?: "待同步"
    val temp = bundle?.let { "${WmoWeatherMapper.formatTempNumber(it.currentTempC, tempUnit)}°" } ?: "--°"
    val next4 = bundle?.hourlySlots?.drop(bundle.nowSlotIndex + 1)?.take(4).orEmpty()

    Row(
        modifier = GlanceModifier
            .fillMaxSize()
            .appWidgetBackground()
            .background(WidgetPalette.Surface)
            .cornerRadius(18.dp)
            .clickable(actionStartActivity<MainActivity>())
            .padding(horizontal = 14.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(modifier = GlanceModifier.width(92.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(
                text = "$city · $cond",
                maxLines = 1,
                style = TextStyle(color = WidgetPalette.InkSecondary, fontSize = 10.sp)
            )
            Spacer(modifier = GlanceModifier.height(2.dp))
            Text(
                text = temp,
                maxLines = 1,
                style = TextStyle(color = WidgetPalette.InkPrimary, fontSize = 24.sp, fontWeight = FontWeight.Bold, fontFamily = if (typographyStyle == TypographyStyle.STANDARD) FontFamily.SansSerif else FontFamily.Monospace)
            )
        }
        Box(modifier = GlanceModifier.width(1.dp).fillMaxHeight().background(WidgetPalette.Hairline)) {}
        Spacer(modifier = GlanceModifier.width(10.dp))
        Row(modifier = GlanceModifier.defaultWeight(), verticalAlignment = Alignment.CenterVertically) {
            for (i in 0 until 4) {
                val slot = next4.getOrNull(i)
                Column(
                    modifier = GlanceModifier
                        .defaultWeight()
                        .padding(horizontal = 2.dp, vertical = 4.dp)
                        .background(WidgetPalette.SurfaceInset)
                        .cornerRadius(8.dp),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    Text(
                        text = slot?.displayTime ?: "--:--",
                        maxLines = 1,
                        style = TextStyle(color = WidgetPalette.InkMuted, fontSize = 9.sp, fontFamily = if (typographyStyle == TypographyStyle.STANDARD) FontFamily.SansSerif else FontFamily.Monospace, textAlign = TextAlign.Center)
                    )
                    Text(
                        text = slot?.let { "${WmoWeatherMapper.formatTempNumber(it.tempC, tempUnit)}°" } ?: "--",
                        maxLines = 1,
                        style = TextStyle(color = WidgetPalette.InkPrimary, fontSize = 13.sp, fontWeight = FontWeight.Bold, fontFamily = if (typographyStyle == TypographyStyle.STANDARD) FontFamily.SansSerif else FontFamily.Monospace, textAlign = TextAlign.Center)
                    )
                    Text(
                        text = slot?.let { WmoWeatherMapper.toChineseShortName(it.weatherCode, it.isDay).take(2) } ?: "--",
                        maxLines = 1,
                        style = TextStyle(color = WidgetPalette.InkSecondary, fontSize = 9.sp, textAlign = TextAlign.Center)
                    )
                }
            }
        }
    }
}

class KonghouHourlyBarWidgetReceiver : GlanceAppWidgetReceiver() {
    override val glanceAppWidget: GlanceAppWidget = KonghouHourlyBarWidget()
}

object KonghouWidgetUpdater {
    suspend fun refreshAll(context: Context) {
        runCatching {
            KonghouMatrixWidget().updateAll(context)
            KonghouHourlyBarWidget().updateAll(context)
        }
    }
}

private object WidgetDotMatrixRenderer {
    private const val CELL_PX = 10
    private const val DOT_RADIUS = 3.6f
    private val glyphs: Map<Char, List<String>> = mapOf(
        '0' to listOf("01110", "10001", "10011", "10101", "11001", "10001", "01110"),
        '1' to listOf("00100", "01100", "00100", "00100", "00100", "00100", "01110"),
        '2' to listOf("01110", "10001", "00001", "00110", "01000", "10000", "11111"),
        '3' to listOf("11110", "00001", "00001", "01110", "00001", "00001", "11110"),
        '4' to listOf("00010", "00110", "01010", "10010", "11111", "00010", "00010"),
        '5' to listOf("11111", "10000", "11110", "00001", "00001", "10001", "01110"),
        '6' to listOf("01110", "10000", "11110", "10001", "10001", "10001", "01110"),
        '7' to listOf("11111", "00001", "00010", "00100", "01000", "01000", "01000"),
        '8' to listOf("01110", "10001", "10001", "01110", "10001", "10001", "01110"),
        '9' to listOf("01110", "10001", "10001", "01111", "00001", "00001", "01110"),
        '-' to listOf("00000", "00000", "00000", "11111", "00000", "00000", "00000"),
        '°' to listOf("01100", "10010", "01100", "00000", "00000", "00000", "00000")
    )

    fun render(text: String, activeArgb: Int, inactiveArgb: Int): Bitmap {
        val matrices = text.map { glyphs[it] ?: glyphs['-']!! }
        val totalCols = matrices.sumOf { it.first().length } + (matrices.size - 1).coerceAtLeast(0)
        val bitmap = Bitmap.createBitmap((totalCols * CELL_PX).coerceAtLeast(CELL_PX), 7 * CELL_PX, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        val activePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = activeArgb }
        val inactivePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = inactiveArgb }
        var colOffset = 0
        matrices.forEach { glyph ->
            for (r in 0 until 7) {
                for (c in glyph[r].indices) {
                    val cx = (colOffset + c) * CELL_PX + CELL_PX * 0.5f
                    val cy = r * CELL_PX + CELL_PX * 0.5f
                    canvas.drawCircle(cx, cy, DOT_RADIUS, if (glyph[r][c] == '1') activePaint else inactivePaint)
                }
            }
            colOffset += glyph.first().length + 1
        }
        return bitmap
    }
}


private fun weatherIconResource(bundle: WeatherBundle): Int = when (
    WmoWeatherMapper.toGlyphType(
        bundle.currentWeatherCode, bundle.currentIsDay, bundle.currentWindKmh ?: 0.0, bundle.currentPrecipMm ?: 0.0
    )
) {
    WeatherGlyphType.CLEAR_DAY -> R.drawable.ic_vernier_clear_day
    WeatherGlyphType.PARTLY_CLOUDY_DAY -> R.drawable.ic_vernier_partly_cloudy_day
    WeatherGlyphType.OVERCAST -> R.drawable.ic_vernier_overcast
    WeatherGlyphType.FOG_HAZE -> R.drawable.ic_vernier_fog_haze
    WeatherGlyphType.LIGHT_RAIN -> R.drawable.ic_vernier_light_rain
    WeatherGlyphType.HEAVY_RAIN -> R.drawable.ic_vernier_heavy_rain
    WeatherGlyphType.THUNDERSTORM -> R.drawable.ic_vernier_thunderstorm
    WeatherGlyphType.SNOW -> R.drawable.ic_vernier_snow
    WeatherGlyphType.SLEET -> R.drawable.ic_vernier_sleet
    WeatherGlyphType.WINDY_DUST -> R.drawable.ic_vernier_windy_dust
    WeatherGlyphType.CLEAR_NIGHT -> R.drawable.ic_vernier_clear_night
    WeatherGlyphType.CLOUDY_NIGHT -> R.drawable.ic_vernier_cloudy_night
}
