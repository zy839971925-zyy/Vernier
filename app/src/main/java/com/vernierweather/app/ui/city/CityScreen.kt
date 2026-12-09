package com.vernierweather.app.ui.city

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.vernierweather.app.core.motion.KonghouMotionTokens
import com.vernierweather.app.core.motion.instrumentClickable
import com.vernierweather.app.domain.model.CityRecord
import com.vernierweather.app.domain.model.WmoWeatherMapper
import com.vernierweather.app.ui.KonghouUiState
import com.vernierweather.app.ui.WeatherViewModel
import com.vernierweather.app.ui.components.navigationContentClearance
import com.vernierweather.app.ui.theme.KonghouTheme
import com.vernierweather.app.ui.theme.LocalVernierEffects

@Composable
fun CityScreen(
    state: KonghouUiState,
    viewModel: WeatherViewModel,
    onRequestLocate: () -> Unit = { viewModel.locateCurrentCity() },
    modifier: Modifier = Modifier
) {
    val colors = KonghouTheme.colors
    val motion = LocalVernierEffects.current.motionEnabled
    val clearance = PaddingValues(bottom = navigationContentClearance())
    val hairline = colors.ink.copy(alpha = if (colors.isDark) 0.10f else 0.09f)
    val searchInteraction = remember { MutableInteractionSource() }
    val focused by searchInteraction.collectIsFocusedAsState()
    val searchBorder by animateColorAsState(
        if (focused) colors.signalAccent.copy(alpha = 0.62f) else colors.hairline,
        if (motion) KonghouMotionTokens.ColorEffects else snap(),
        label = "CitySearchFocus"
    )

    Column(
        modifier = modifier
            .fillMaxSize()
            .windowInsetsPadding(
                WindowInsets.statusBars.union(WindowInsets.displayCutout)
                    .only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal)
            )
            .padding(horizontal = 24.dp)
    ) {
        Spacer(modifier = Modifier.height(10.dp))

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.Bottom
        ) {
            Column {
                Text(text = "城市", fontSize = 29.sp, fontWeight = FontWeight.Bold, color = colors.ink)
                Spacer(modifier = Modifier.height(3.dp))
                Text(text = "已关注 ${state.savedCities.size} 座城市", fontSize = 13.sp, color = colors.sub)
            }

            Box(
                modifier = Modifier
                    .border(0.5.dp, colors.hairline)
                    .instrumentClickable(motion, enabled = !state.isLocating, onClick = onRequestLocate)
                    .padding(horizontal = 12.dp, vertical = 6.dp)
            ) {
                Text(
                    text = if (state.isLocating) "定位中…" else "定位",
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Medium,
                    color = if (state.isLocating) colors.signalAccent else colors.ink
                )
            }
        }

        Spacer(modifier = Modifier.height(14.dp))

        // 图 2 口径：搜索框去圆角卡，0.5dp 方角描边、无填充
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .border(0.5.dp, searchBorder)
                .height(44.dp)
                .padding(horizontal = 14.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(modifier = Modifier.weight(1f)) {
                if (state.searchQuery.isEmpty()) {
                    Text(text = "搜索城市或区县", fontSize = 14.sp, color = colors.sub)
                }
                BasicTextField(
                    value = state.searchQuery,
                    onValueChange = { viewModel.onSearchQueryChanged(it) },
                    singleLine = true,
                    interactionSource = searchInteraction,
                    textStyle = TextStyle(fontSize = 14.sp, color = colors.ink),
                    cursorBrush = SolidColor(colors.ink),
                    modifier = Modifier.fillMaxWidth()
                )
            }
            if (state.searchQuery.isNotEmpty()) {
                Text(
                    text = "×",
                    fontSize = 16.sp,
                    color = colors.sub,
                    modifier = Modifier
                        .instrumentClickable(motion) { viewModel.onSearchQueryChanged("") }
                        .padding(start = 8.dp)
                )
            }
        }

        Spacer(modifier = Modifier.height(12.dp))

        if (state.searchQuery.isNotBlank()) {
            LazyColumn(modifier = Modifier.weight(1f), contentPadding = clearance) {
                if (state.isSearching) {
                    item { Text(text = "检索中…", fontSize = 13.sp, color = colors.sub, modifier = Modifier.padding(vertical = 8.dp)) }
                } else if (state.searchResults.isEmpty()) {
                    item {
                        Text(
                            text = "未找到“${state.searchQuery}”，可换用拼音或地级市名",
                            fontSize = 13.sp,
                            color = colors.sub,
                            modifier = Modifier.padding(vertical = 8.dp)
                        )
                    }
                } else {
                    item {
                        Text(
                            text = "轻触预览天气，点 + 加入常驻",
                            fontSize = 11.sp,
                            color = colors.sub,
                            modifier = Modifier.padding(bottom = 6.dp)
                        )
                    }
                    items(state.searchResults, key = { it.id }) { city ->
                        val isSaved = state.savedCities.any { it.isSameCityAs(city) }
                        SearchResultRow(
                            city = city,
                            isSaved = isSaved,
                            onPreview = { viewModel.selectCity(city, saveToList = false) },
                            onSave = { viewModel.addCity(city) }
                        )
                        Box(modifier = Modifier.fillMaxWidth().height(0.5.dp).background(hairline))
                    }
                }
            }
        } else {
            Box(modifier = Modifier.fillMaxWidth().height(0.5.dp).background(hairline))
            LazyColumn(modifier = Modifier.weight(1f), contentPadding = clearance) {
                items(state.savedCities, key = { it.id }) { city ->
                    val summary = state.citySummaries[city.id]
                    val isSelected = city.id == state.activeCity.id
                    Column(if (motion) Modifier.animateItem() else Modifier) {
                        SavedCityHairlineRow(
                            city = city,
                            isSelected = isSelected,
                            tempText = summary?.let {
                                "${WmoWeatherMapper.formatTempNumber(it.currentTempC, state.preferences.tempUnit)}°"
                            } ?: "--°",
                            rangeText = summary?.let {
                                val hiVal = it.todayHighC
                                val loVal = it.todayLowC
                                if (hiVal != null && loVal != null) {
                                    val hi = WmoWeatherMapper.formatTempNumber(hiVal, state.preferences.tempUnit)
                                    val lo = WmoWeatherMapper.formatTempNumber(loVal, state.preferences.tempUnit)
                                    "${lo}° / ${hi}°"
                                } else {
                                    "实况"
                                }
                            } ?: "同步中",
                            condText = summary?.let {
                                WmoWeatherMapper.toChineseShortName(it.currentWeatherCode, it.currentIsDay)
                            } ?: "待同步",
                            canRemove = state.savedCities.size > 1,
                            onSelect = { viewModel.selectCity(city) },
                            onRemove = { viewModel.removeCity(city.id) }
                        )
                        Box(modifier = Modifier.fillMaxWidth().height(0.5.dp).background(hairline))
                    }
                }

                item {
                    Spacer(modifier = Modifier.height(18.dp))
                    val sourceText = when (state.preferences.dataSourceMode) {
                        com.vernierweather.app.domain.model.WeatherDataSourceMode.OPEN_METEO_ONLY ->
                            "Open-Meteo、RainViewer"
                        com.vernierweather.app.domain.model.WeatherDataSourceMode.QWEATHER_PRIMARY ->
                            state.activeProvenance?.displayName?.takeIf { it.isNotBlank() }?.let { "$it、RainViewer" }
                                ?: "和风天气、RainViewer"
                        com.vernierweather.app.domain.model.WeatherDataSourceMode.HYBRID_SUPPLEMENT ->
                            "Open-Meteo、和风天气、RainViewer"
                    }
                    Text(
                        text = "数据来源：$sourceText。极端天气请以当地气象台发布为准。",
                        fontSize = 11.sp,
                        lineHeight = 16.sp,
                        color = colors.sub.copy(alpha = 0.78f)
                    )
                    Spacer(modifier = Modifier.height(18.dp))
                }
            }
        }
    }
}

@Composable
private fun SearchResultRow(
    city: CityRecord,
    isSaved: Boolean,
    onPreview: () -> Unit,
    onSave: () -> Unit
) {
    val colors = KonghouTheme.colors
    val motion = LocalVernierEffects.current.motionEnabled
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .instrumentClickable(motion, onClick = onPreview)
            .padding(vertical = 13.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(text = city.name, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, color = colors.ink)
            val meta = listOf(city.admin1, city.country).filter { it.isNotBlank() }.joinToString(" · ")
            if (meta.isNotEmpty()) {
                Text(text = meta, fontSize = 12.sp, color = colors.sub)
            }
        }
        Box(
            modifier = Modifier
                .border(0.5.dp, colors.hairline)
                .instrumentClickable(motion, enabled = !isSaved, onClick = onSave)
                .padding(horizontal = 10.dp, vertical = 4.dp)
        ) {
            Text(text = if (isSaved) "已关注" else "+ 关注", fontSize = 12.sp, color = if (isSaved) colors.sub else colors.ink)
        }
    }
}

@Composable
private fun SavedCityHairlineRow(
    city: CityRecord,
    isSelected: Boolean,
    tempText: String,
    rangeText: String,
    condText: String,
    canRemove: Boolean,
    onSelect: () -> Unit,
    onRemove: () -> Unit
) {
    val colors = KonghouTheme.colors
    val motion = LocalVernierEffects.current.motionEnabled
    val selection = animateFloatAsState(
        if (isSelected) 1f else 0f,
        if (motion) KonghouMotionTokens.DefaultEffects else snap(),
        label = "CitySelection"
    )
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .instrumentClickable(motion, onClick = onSelect)
            .padding(vertical = 14.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Row(
            modifier = Modifier.weight(1f),
            verticalAlignment = Alignment.CenterVertically
        ) {
            // 选中城市左侧 2dp 博朗信号橙垂直定位条（去卡片化统一视觉语言）
            Box(
                modifier = Modifier
                    .width(2.5.dp)
                    .height(30.dp)
                    .graphicsLayer {
                        alpha = selection.value
                        scaleY = 0.6f + 0.4f * selection.value
                    }
                    .background(colors.signalAccent)
            )
            Spacer(modifier = Modifier.width(10.dp))
            Column {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Text(
                        text = city.name,
                        fontSize = 16.5.sp,
                        fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium,
                        color = colors.ink,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    if (city.isCurrentLocation) {
                        Box(
                            modifier = Modifier
                                .border(0.5.dp, colors.hairline)
                                .padding(horizontal = 5.dp, vertical = 1.dp)
                        ) {
                            Text(
                                text = "GPS",
                                style = TextStyle(
                                    fontFamily = FontFamily.Monospace,
                                    fontSize = 9.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    color = colors.sub
                                )
                            )
                        }
                    }
                }
                Spacer(modifier = Modifier.height(2.dp))
                val subMeta = if (city.fineLocationLabel.isNotBlank()) "${city.fineLocationLabel} · $condText" else condText
                Text(text = subMeta, fontSize = 12.sp, color = colors.sub, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }

        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
            Column(horizontalAlignment = Alignment.End) {
                Text(
                    text = tempText,
                    style = KonghouTheme.typography.cityTempStyle.copy(color = colors.ink)
                )
                Text(
                    text = rangeText,
                    style = KonghouTheme.tabularNumberStyle.copy(fontSize = 11.sp, color = colors.sub)
                )
            }
            if (canRemove) {
                Text(
                    text = "−",
                    fontSize = 16.sp,
                    color = colors.sub.copy(alpha = 0.72f),
                    modifier = Modifier
                        .instrumentClickable(motion, onClick = onRemove)
                        .padding(horizontal = 8.dp, vertical = 4.dp)
                )
            }
        }
    }
}
