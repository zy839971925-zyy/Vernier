package com.vernierweather.app.ui.settings

import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.core.snap
import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.selection.toggleable
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.IntOffset
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import android.os.Build
import android.view.WindowManager
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.ui.window.DialogWindowProvider
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.PlatformTextStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.vernierweather.app.domain.model.ColorMode
import com.vernierweather.app.domain.model.GlassLevel
import com.vernierweather.app.ui.theme.LocalVernierEffects
import com.vernierweather.app.domain.model.TempUnit
import com.vernierweather.app.domain.model.ThemePreference
import com.vernierweather.app.domain.model.TypographyStyle
import com.vernierweather.app.domain.model.UserPreferences
import com.vernierweather.app.domain.model.WindUnit
import com.vernierweather.app.ui.WeatherViewModel
import com.vernierweather.app.ui.theme.KonghouMatrixFontFamily
import com.vernierweather.app.ui.theme.KonghouTheme

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsSheet(
    prefs: UserPreferences,
    viewModel: WeatherViewModel,
    onDismiss: () -> Unit
) {
    val colors = KonghouTheme.colors
    val effects = LocalVernierEffects.current
    val view = LocalView.current
    val useGlassSheet = prefs.colorMode == ColorMode.PHYSICAL_SKY && effects.glassLevel != GlassLevel.SOLID
    val sheetContainerColor = if (useGlassSheet) {
        val alpha = when (effects.glassLevel) {
            GlassLevel.CLEAR -> if (colors.isDark) 0.72f else 0.80f
            GlassLevel.SOFT -> if (colors.isDark) 0.84f else 0.88f
            GlassLevel.SOLID -> 1f
        }
        colors.surface.copy(alpha = alpha)
    } else {
        colors.surface
    }
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        containerColor = sheetContainerColor,
        contentColor = colors.ink
    ) {
        val sheetView = LocalView.current
        SideEffect {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                runCatching {
                    val window = (sheetView.parent as? DialogWindowProvider)?.window
                    if (window != null) {
                        if (useGlassSheet) {
                            window.addFlags(WindowManager.LayoutParams.FLAG_BLUR_BEHIND)
                            window.setBackgroundBlurRadius(if (effects.glassLevel == GlassLevel.CLEAR) 56 else 36)
                        } else {
                            window.setBackgroundBlurRadius(0)
                            window.clearFlags(WindowManager.LayoutParams.FLAG_BLUR_BEHIND)
                        }
                    }
                }
            }
        }
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .navigationBarsPadding()
                .padding(horizontal = 24.dp, vertical = 8.dp)
        ) {
            Text(text = "仪器偏好", fontSize = 18.sp, fontWeight = FontWeight.Bold, color = colors.ink)
            Spacer(modifier = Modifier.height(16.dp))

            // 排版风格切换（带 24° 实时样式预览；仅切换文字/数字字体，保留全部点阵天气屏与图标）
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
                    Text(text = "数字排版", fontSize = 14.sp, fontWeight = FontWeight.Medium, color = colors.ink)
                    Text(
                        text = if (prefs.typographyStyle == TypographyStyle.MATRIX) "点阵像素数字" else "标准清晰无衬线（保留点阵气象屏）",
                        fontSize = 11.sp,
                        color = colors.sub
                    )
                }

                Row(
                    modifier = Modifier
                        .clip(RoundedCornerShape(10.dp))
                        .background(colors.stripWell)
                        .padding(3.dp),
                    horizontalArrangement = Arrangement.spacedBy(2.dp)
                ) {
                    TypographyPreviewChip(
                        label = "点阵",
                        sampleStyle = TextStyle(
                            fontFamily = KonghouMatrixFontFamily,
                            fontWeight = FontWeight.Bold,
                            fontSize = 13.sp
                        ),
                        selected = prefs.typographyStyle == TypographyStyle.MATRIX,
                        onClick = { viewModel.updateTypographyStyle(TypographyStyle.MATRIX, view) }
                    )
                    TypographyPreviewChip(
                        label = "标准",
                        sampleStyle = TextStyle(
                            fontFamily = FontFamily.SansSerif,
                            fontWeight = FontWeight.SemiBold,
                            fontSize = 12.5.sp,
                            fontFeatureSettings = "tnum, lnum"
                        ),
                        selected = prefs.typographyStyle == TypographyStyle.STANDARD,
                        onClick = { viewModel.updateTypographyStyle(TypographyStyle.STANDARD, view) }
                    )
                }
            }

            Spacer(modifier = Modifier.height(12.dp))

            OptionRow(
                title = "磨砂玻璃",
                options = listOf(GlassLevel.SOLID to "实底", GlassLevel.SOFT to "轻透", GlassLevel.CLEAR to "通透"),
                selected = prefs.glassLevel,
                onSelect = { viewModel.updateGlassLevel(it, view) }
            )
            Spacer(modifier = Modifier.height(12.dp))

            OptionRow(
                title = "色彩模式",
                options = listOf(
                    ColorMode.PHYSICAL_SKY to "物理天光",
                    ColorMode.MONOCHROME to "纯粹单色"
                ),
                selected = prefs.colorMode,
                onSelect = { viewModel.updateColorMode(it, view) }
            )

            Spacer(modifier = Modifier.height(12.dp))

            OptionRow(
                title = "外观",
                options = listOf(
                    ThemePreference.SYSTEM to "跟随系统",
                    ThemePreference.LIGHT to "纸白",
                    ThemePreference.DARK to "深黑"
                ),
                selected = prefs.theme,
                onSelect = { viewModel.updateTheme(it, view) }
            )

            Spacer(modifier = Modifier.height(12.dp))

            OptionRow(
                title = "温度单位",
                options = listOf(
                    TempUnit.CELSIUS to "°C",
                    TempUnit.FAHRENHEIT to "°F"
                ),
                selected = prefs.tempUnit,
                onSelect = { viewModel.updateTempUnit(it, view) }
            )

            Spacer(modifier = Modifier.height(12.dp))

            OptionRow(
                title = "风速单位",
                options = listOf(
                    WindUnit.BEAUFORT to "风级",
                    WindUnit.KMH to "km/h",
                    WindUnit.MS to "m/s"
                ),
                selected = prefs.windUnit,
                onSelect = { viewModel.updateWindUnit(it, view) }
            )

            Spacer(modifier = Modifier.height(16.dp))
            Box(modifier = Modifier.fillMaxWidth().height(0.5.dp).background(colors.hairline))
            Spacer(modifier = Modifier.height(10.dp))

            ToggleRow(
                title = "刻度触感",
                subtitle = "拨盘过整点与跨午夜时轻震提示",
                checked = prefs.hapticsEnabled,
                onCheckedChange = { viewModel.updateHaptics(it, view) }
            )
            ToggleRow(
                title = "机械微音",
                subtitle = "刻度棘轮与归位轻音，系统静音时自动关闭",
                checked = prefs.soundEnabled,
                onCheckedChange = { viewModel.updateSound(it, view) }
            )
            ToggleRow(
                title = "界面动效",
                subtitle = "控制转场、回弹和点阵动态，关闭后仍可拖动表盘",
                checked = prefs.motionEnabled,
                onCheckedChange = { viewModel.updateMotion(it, view) }
            )

            ToggleRow(
                title = "天气背景动效",
                subtitle = "控制雨雪、云雾等背景粒子，独立于表盘和按钮动画",
                checked = prefs.ambientMotionEnabled,
                onCheckedChange = { viewModel.updateAmbientMotion(it, view) }
            )

            ToggleRow(
                title = "雷暴云内闪光",
                subtitle = "低频克制云内照明（关闭动效时自动禁用）",
                checked = prefs.thunderFlashEnabled,
                onCheckedChange = { viewModel.updateThunderFlash(it, view) }
            )

            Spacer(modifier = Modifier.height(18.dp))
        }
    }
}

@Composable
private fun TypographyPreviewChip(
    label: String,
    sampleStyle: TextStyle,
    selected: Boolean,
    onClick: () -> Unit
) {
    val colors = KonghouTheme.colors
    Row(
        modifier = Modifier
            .clip(RoundedCornerShape(8.dp))
            .background(if (selected) colors.surface else Color.Transparent)
            .clickable(onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 5.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(5.dp)
    ) {
        Text(
            text = "24°",
            style = sampleStyle.copy(color = if (selected) colors.ink else colors.sub, platformStyle = PlatformTextStyle(includeFontPadding = false))
        )
        Text(
            text = label,
            fontSize = 11.5.sp,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
            color = if (selected) colors.ink else colors.sub
        )
    }
}

@Composable
private fun <T> OptionRow(
    title: String,
    options: List<Pair<T, String>>,
    selected: T,
    onSelect: (T) -> Unit
) {
    val colors = KonghouTheme.colors
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(text = title, fontSize = 14.sp, fontWeight = FontWeight.Medium, color = colors.ink)
        Row(
            modifier = Modifier
                .clip(RoundedCornerShape(10.dp))
                .background(colors.stripWell)
                .padding(3.dp)
                .selectableGroup(),
            horizontalArrangement = Arrangement.spacedBy(2.dp)
        ) {
            options.forEach { (value, label) ->
                val isSel = value == selected
                val motion = LocalVernierEffects.current.motionEnabled
                val fill by animateColorAsState(
                    if (isSel) colors.surface else Color.Transparent,
                    if (motion) tween(160) else snap(),
                    label = "OptionFill"
                )
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(8.dp))
                        .background(fill)
                        .selectable(selected = isSel, role = Role.RadioButton, onClick = { onSelect(value) })
                        .padding(horizontal = 10.dp, vertical = 5.dp)
                ) {
                    Text(
                        text = label,
                        fontSize = 12.sp,
                        fontWeight = if (isSel) FontWeight.SemiBold else FontWeight.Normal,
                        color = if (isSel) colors.ink else colors.sub
                    )
                }
            }
        }
    }
}

@Composable
private fun ToggleRow(
    title: String,
    subtitle: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit
) {
    val colors = KonghouTheme.colors
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .toggleable(checked, role = Role.Switch, onValueChange = onCheckedChange)
            .padding(vertical = 8.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
            Text(text = title, fontSize = 14.sp, fontWeight = FontWeight.Medium, color = colors.ink)
            Text(text = subtitle, fontSize = 11.sp, color = colors.sub)
        }
        InstrumentToggleSwitch(checked = checked)
    }
}

@Composable
private fun InstrumentToggleSwitch(checked: Boolean) {
    val colors = KonghouTheme.colors
    val motion = LocalVernierEffects.current.motionEnabled
    val track by animateColorAsState(
        if (checked) colors.ink else colors.stripWell,
        if (motion) tween(140) else snap(), label = "SwitchTrack"
    )
    val thumbOffset by animateDpAsState(
        targetValue = if (checked) 18.dp else 2.dp,
        animationSpec = if (motion) tween(durationMillis = 140) else snap(),
        label = "SwitchThumb"
    )
    Box(
        modifier = Modifier
            .width(40.dp)
            .height(24.dp)
            .clip(CircleShape)
            .background(track)
            .border(1.dp, if (checked) colors.ink else colors.hairline, CircleShape)
,
        contentAlignment = Alignment.CenterStart
    ) {
        Box(
            modifier = Modifier
                .offset { IntOffset(thumbOffset.roundToPx(), 0) }
                .size(18.dp)
                .clip(CircleShape)
                .background(if (checked) colors.surface else colors.sub.copy(alpha = 0.7f))
        )
    }
}
