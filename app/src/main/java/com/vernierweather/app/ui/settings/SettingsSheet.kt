package com.vernierweather.app.ui.settings

import android.os.Build
import android.view.WindowManager
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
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
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.PlatformTextStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.DialogWindowProvider
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.vernierweather.app.data.local.QWeatherHostValidator
import com.vernierweather.app.data.provider.WeatherDataProvenance
import com.vernierweather.app.domain.model.ColorMode
import com.vernierweather.app.domain.model.GlassLevel
import com.vernierweather.app.domain.model.QWeatherAuthMode
import com.vernierweather.app.domain.model.TempUnit
import com.vernierweather.app.domain.model.ThemePreference
import com.vernierweather.app.domain.model.TypographyStyle
import com.vernierweather.app.domain.model.UserPreferences
import com.vernierweather.app.domain.model.WeatherDataSourceMode
import com.vernierweather.app.domain.model.WeatherRefreshPolicy
import com.vernierweather.app.domain.model.WindUnit
import com.vernierweather.app.ui.KonghouUiState
import com.vernierweather.app.ui.ProviderConnectionTestState
import com.vernierweather.app.ui.WeatherViewModel
import com.vernierweather.app.ui.theme.KonghouMatrixFontFamily
import com.vernierweather.app.ui.theme.KonghouTheme
import com.vernierweather.app.ui.theme.LocalVernierEffects
import java.time.Instant
import java.time.ZoneId
import java.util.Locale

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsSheet(
    prefs: UserPreferences,
    viewModel: WeatherViewModel,
    onDismiss: () -> Unit,
    uiState: KonghouUiState? = null
) {
    val resolvedState = uiState ?: viewModel.uiState.collectAsStateWithLifecycle().value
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

            Spacer(modifier = Modifier.height(14.dp))
            Box(modifier = Modifier.fillMaxWidth().height(0.5.dp).background(colors.hairline))
            Spacer(modifier = Modifier.height(16.dp))

            WeatherDataSourceSection(
                prefs = prefs,
                uiState = resolvedState,
                viewModel = viewModel
            )

            Spacer(modifier = Modifier.height(22.dp))
        }
    }
}

@Composable
private fun WeatherDataSourceSection(
    prefs: UserPreferences,
    uiState: KonghouUiState,
    viewModel: WeatherViewModel
) {
    val colors = KonghouTheme.colors
    val motion = LocalVernierEffects.current.motionEnabled
    val view = LocalView.current

    var draftMode by remember(prefs.dataSourceMode) { mutableStateOf(prefs.dataSourceMode) }
    var draftHost by remember(prefs.qweatherHost) { mutableStateOf(prefs.qweatherHost) }
    var draftAuthMode by remember(prefs.qweatherAuthMode) { mutableStateOf(prefs.qweatherAuthMode) }
    var draftRefreshPolicy by remember(prefs.refreshPolicy) { mutableStateOf(prefs.refreshPolicy) }

    // Draft credential inputs always start blank; saved secrets are never read back into UI state.
    var apiKeyInput by remember { mutableStateOf("") }
    var jwtKeyIdInput by remember { mutableStateOf("") }
    var jwtProjectIdInput by remember { mutableStateOf("") }
    var jwtPrivateKeyPemInput by remember { mutableStateOf("") }

    val qweatherExpanded = draftMode == WeatherDataSourceMode.QWEATHER_PRIMARY ||
        draftMode == WeatherDataSourceMode.HYBRID_SUPPLEMENT
    val hostValidation = remember(draftHost) {
        if (draftHost.isBlank()) null else QWeatherHostValidator.validateAndNormalize(draftHost)
    }
    val hasStoredCredsForAuth = when (draftAuthMode) {
        QWeatherAuthMode.API_KEY -> uiState.hasQWeatherApiKey
        QWeatherAuthMode.JWT_ED25519 -> uiState.hasQWeatherJwtCredentials
    }
    val hasAnyStoredCreds = uiState.hasQWeatherApiKey || uiState.hasQWeatherJwtCredentials
    val hasUnsavedChanges = draftMode != prefs.dataSourceMode ||
        draftHost.trim() != prefs.qweatherHost ||
        draftAuthMode != prefs.qweatherAuthMode ||
        draftRefreshPolicy != prefs.refreshPolicy ||
        apiKeyInput.isNotBlank() ||
        jwtKeyIdInput.isNotBlank() ||
        jwtProjectIdInput.isNotBlank() ||
        jwtPrivateKeyPemInput.isNotBlank()

    val fieldColors = OutlinedTextFieldDefaults.colors(
        focusedTextColor = colors.ink,
        unfocusedTextColor = colors.ink,
        focusedBorderColor = colors.ink.copy(alpha = 0.72f),
        unfocusedBorderColor = colors.hairline,
        errorBorderColor = colors.signalAccent,
        cursorColor = colors.ink,
        focusedLabelColor = colors.ink,
        unfocusedLabelColor = colors.sub,
        focusedContainerColor = Color.Transparent,
        unfocusedContainerColor = Color.Transparent
    )

    Column(modifier = Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = "气象数据源",
                fontSize = 15.sp,
                fontWeight = FontWeight.SemiBold,
                color = colors.ink
            )
            Text(
                text = when (prefs.dataSourceMode) {
                    WeatherDataSourceMode.OPEN_METEO_ONLY -> "Open-Meteo"
                    WeatherDataSourceMode.QWEATHER_PRIMARY -> "和风优先"
                    WeatherDataSourceMode.HYBRID_SUPPLEMENT -> "混合补充"
                },
                style = TextStyle(
                    fontFamily = FontFamily.Monospace,
                    fontSize = 10.5.sp,
                    color = colors.sub
                )
            )
        }
        Spacer(modifier = Modifier.height(4.dp))
        Text(
            text = "默认零配置使用 Open-Meteo；可接入自有和风天气开发者凭据（BYOK），雷达底图仍由 RainViewer 独立驱动",
            fontSize = 11.sp,
            color = colors.sub,
            lineHeight = 16.sp
        )

        Spacer(modifier = Modifier.height(12.dp))

        SegmentedChipStrip(
            options = listOf(
                WeatherDataSourceMode.OPEN_METEO_ONLY to "Open-Meteo",
                WeatherDataSourceMode.QWEATHER_PRIMARY to "和风优先",
                WeatherDataSourceMode.HYBRID_SUPPLEMENT to "混合补充"
            ),
            selected = draftMode,
            onSelect = { nextMode ->
                draftMode = nextMode
                viewModel.resetConnectionTestState()
                if (nextMode == WeatherDataSourceMode.OPEN_METEO_ONLY &&
                    prefs.dataSourceMode != WeatherDataSourceMode.OPEN_METEO_ONLY
                ) {
                    viewModel.updateDataSourceConfig(
                        mode = WeatherDataSourceMode.OPEN_METEO_ONLY,
                        host = draftHost,
                        authMode = draftAuthMode,
                        refreshPolicy = draftRefreshPolicy,
                        hostView = view
                    )
                }
            },
            modifier = Modifier.fillMaxWidth()
        )

        Spacer(modifier = Modifier.height(12.dp))

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(text = "刷新频率", fontSize = 13.sp, fontWeight = FontWeight.Medium, color = colors.ink)
            SegmentedChipStrip(
                options = listOf(
                    WeatherRefreshPolicy.MINUTES_15 to "15分钟",
                    WeatherRefreshPolicy.MINUTES_30 to "30分钟",
                    WeatherRefreshPolicy.MINUTES_60 to "60分钟",
                    WeatherRefreshPolicy.MANUAL_ONLY to "仅手动"
                ),
                selected = draftRefreshPolicy,
                onSelect = { policy ->
                    draftRefreshPolicy = policy
                    if (draftMode == WeatherDataSourceMode.OPEN_METEO_ONLY &&
                        prefs.dataSourceMode == WeatherDataSourceMode.OPEN_METEO_ONLY
                    ) {
                        viewModel.updateDataSourceConfig(
                            mode = WeatherDataSourceMode.OPEN_METEO_ONLY,
                            host = draftHost,
                            authMode = draftAuthMode,
                            refreshPolicy = policy,
                            hostView = view
                        )
                    }
                }
            )
        }

        AnimatedVisibility(
            visible = qweatherExpanded,
            enter = if (motion) expandVertically() + fadeIn() else fadeIn(snap()),
            exit = if (motion) shrinkVertically() + fadeOut() else fadeOut(snap())
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 14.dp)
                    .border(0.5.dp, colors.hairline, RectangleShape)
                    .padding(horizontal = 12.dp, vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Text(
                    text = if (draftMode == WeatherDataSourceMode.QWEATHER_PRIMARY) {
                        "主预报与实况由和风天气提供，异常时自动回退至 Open-Meteo"
                    } else {
                        "Open-Meteo 主预报 + 和风天气空气质量 / 官方预警 / 2小时分钟级降水 / 生活指数增强"
                    },
                    fontSize = 11.sp,
                    color = colors.sub,
                    lineHeight = 15.sp
                )

                OutlinedTextField(
                    value = draftHost,
                    onValueChange = {
                        draftHost = it
                        viewModel.resetConnectionTestState()
                    },
                    label = { Text("自定义 API Host", fontSize = 12.sp) },
                    placeholder = { Text("例如 abc123.qweatherapi.com", fontSize = 12.sp, color = colors.sub.copy(alpha = 0.65f)) },
                    singleLine = true,
                    isError = hostValidation?.isFailure == true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
                    textStyle = TextStyle(fontFamily = FontFamily.Monospace, fontSize = 12.5.sp, color = colors.ink),
                    colors = fieldColors,
                    modifier = Modifier.fillMaxWidth()
                )

                val hostStatusText = when {
                    draftHost.isBlank() -> "请填写和风天气控制台分配的 .qweatherapi.com 专属域名（仅 HTTPS）"
                    hostValidation?.isSuccess == true -> "✓ 有效域名: https://${hostValidation.getOrThrow()}"
                    else -> hostValidation?.exceptionOrNull()?.message ?: "API Host 格式无效"
                }
                val hostStatusColor = when {
                    draftHost.isBlank() -> colors.sub
                    hostValidation?.isSuccess == true -> colors.ink.copy(alpha = 0.84f)
                    else -> colors.signalAccent
                }
                Text(
                    text = hostStatusText,
                    fontSize = 11.sp,
                    color = hostStatusColor
                )

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(text = "认证方式", fontSize = 13.sp, fontWeight = FontWeight.Medium, color = colors.ink)
                    SegmentedChipStrip(
                        options = listOf(
                            QWeatherAuthMode.API_KEY to "API Key",
                            QWeatherAuthMode.JWT_ED25519 to "JWT (Ed25519)"
                        ),
                        selected = draftAuthMode,
                        onSelect = {
                            draftAuthMode = it
                            viewModel.resetConnectionTestState()
                        }
                    )
                }

                // Credential storage status + Clear button (never reveals plaintext secrets)
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(colors.stripWell.copy(alpha = 0.55f))
                        .padding(horizontal = 10.dp, vertical = 7.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = if (hasStoredCredsForAuth) {
                            "✓ 已加密存储 (AndroidKeyStore)"
                        } else {
                            "未检测到当前认证方式凭据"
                        },
                        fontSize = 11.sp,
                        fontWeight = if (hasStoredCredsForAuth) FontWeight.Medium else FontWeight.Normal,
                        color = if (hasStoredCredsForAuth) colors.ink else colors.sub,
                        modifier = Modifier.weight(1f)
                    )
                    if (hasAnyStoredCreds) {
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(6.dp))
                                .border(0.5.dp, colors.hairline, RoundedCornerShape(6.dp))
                                .clickable {
                                    apiKeyInput = ""
                                    jwtKeyIdInput = ""
                                    jwtProjectIdInput = ""
                                    jwtPrivateKeyPemInput = ""
                                    viewModel.clearQWeatherCredentials(view)
                                }
                                .padding(horizontal = 8.dp, vertical = 4.dp)
                        ) {
                            Text(
                                text = "清除凭据",
                                fontSize = 11.sp,
                                fontWeight = FontWeight.Medium,
                                color = colors.signalAccent
                            )
                        }
                    }
                }

                if (draftAuthMode == QWeatherAuthMode.API_KEY) {
                    OutlinedTextField(
                        value = apiKeyInput,
                        onValueChange = { apiKeyInput = it },
                        label = { Text("API Key (X-QW-Api-Key)", fontSize = 12.sp) },
                        placeholder = {
                            Text(
                                text = if (uiState.hasQWeatherApiKey) "已加密存储，留空保持不变；输入新值覆盖" else "输入和风天气 API Key",
                                fontSize = 11.5.sp,
                                color = colors.sub.copy(alpha = 0.65f)
                            )
                        },
                        singleLine = true,
                        visualTransformation = PasswordVisualTransformation(),
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                        textStyle = TextStyle(fontFamily = FontFamily.Monospace, fontSize = 12.5.sp, color = colors.ink),
                        colors = fieldColors,
                        modifier = Modifier.fillMaxWidth()
                    )
                } else {
                    OutlinedTextField(
                        value = jwtKeyIdInput,
                        onValueChange = { jwtKeyIdInput = it },
                        label = { Text("JWT Key ID (kid)", fontSize = 12.sp) },
                        placeholder = {
                            Text(
                                text = if (uiState.hasQWeatherJwtCredentials) "已加密存储，留空保持不变" else "输入凭据 ID (kid)",
                                fontSize = 11.5.sp,
                                color = colors.sub.copy(alpha = 0.65f)
                            )
                        },
                        singleLine = true,
                        visualTransformation = PasswordVisualTransformation(),
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                        textStyle = TextStyle(fontFamily = FontFamily.Monospace, fontSize = 12.5.sp, color = colors.ink),
                        colors = fieldColors,
                        modifier = Modifier.fillMaxWidth()
                    )
                    OutlinedTextField(
                        value = jwtProjectIdInput,
                        onValueChange = { jwtProjectIdInput = it },
                        label = { Text("JWT Project ID (sub)", fontSize = 12.sp) },
                        placeholder = {
                            Text(
                                text = if (uiState.hasQWeatherJwtCredentials) "已加密存储，留空保持不变" else "输入项目 ID (sub)",
                                fontSize = 11.5.sp,
                                color = colors.sub.copy(alpha = 0.65f)
                            )
                        },
                        singleLine = true,
                        visualTransformation = PasswordVisualTransformation(),
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                        textStyle = TextStyle(fontFamily = FontFamily.Monospace, fontSize = 12.5.sp, color = colors.ink),
                        colors = fieldColors,
                        modifier = Modifier.fillMaxWidth()
                    )
                    OutlinedTextField(
                        value = jwtPrivateKeyPemInput,
                        onValueChange = { jwtPrivateKeyPemInput = it },
                        label = { Text("Ed25519 Private Key (PEM)", fontSize = 12.sp) },
                        placeholder = {
                            Text(
                                text = if (uiState.hasQWeatherJwtCredentials) "已加密存储，留空保持不变" else "粘贴 PKCS#8 PEM 格式 Ed25519 私钥",
                                fontSize = 11.5.sp,
                                color = colors.sub.copy(alpha = 0.65f)
                            )
                        },
                        maxLines = 4,
                        visualTransformation = PasswordVisualTransformation(),
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                        textStyle = TextStyle(fontFamily = FontFamily.Monospace, fontSize = 12.sp, color = colors.ink),
                        colors = fieldColors,
                        modifier = Modifier.fillMaxWidth()
                    )
                }

                // Action row: Save Config + Test Connection
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    val saveEnabled = hostValidation?.isSuccess == true
                    InstrumentActionButton(
                        label = "保存配置",
                        emphasized = true,
                        enabled = saveEnabled,
                        onClick = {
                            viewModel.updateDataSourceConfig(
                                mode = draftMode,
                                host = draftHost,
                                authMode = draftAuthMode,
                                refreshPolicy = draftRefreshPolicy,
                                apiKey = apiKeyInput.takeIf { it.isNotBlank() },
                                jwtKeyId = jwtKeyIdInput.takeIf { it.isNotBlank() },
                                jwtProjectId = jwtProjectIdInput.takeIf { it.isNotBlank() },
                                jwtPrivateKeyPem = jwtPrivateKeyPemInput.takeIf { it.isNotBlank() },
                                hostView = view
                            )
                            apiKeyInput = ""
                            jwtKeyIdInput = ""
                            jwtProjectIdInput = ""
                            jwtPrivateKeyPemInput = ""
                        },
                        modifier = Modifier.weight(1f)
                    )
                    val isTesting = uiState.connectionTestState is ProviderConnectionTestState.Testing
                    InstrumentActionButton(
                        label = if (isTesting) "测试中…" else "测试连接",
                        emphasized = false,
                        enabled = !isTesting,
                        onClick = { viewModel.testQWeatherConnection(view) },
                        modifier = Modifier.weight(1f)
                    )
                }

                if (hasUnsavedChanges) {
                    Text(
                        text = "存在未保存的修改；测试连接前请先点击「保存配置」",
                        fontSize = 10.5.sp,
                        color = colors.sub
                    )
                }

                when (val testState = uiState.connectionTestState) {
                    ProviderConnectionTestState.Idle -> Unit
                    ProviderConnectionTestState.Testing -> {
                        Text(
                            text = "正在验证 API Host 与凭据连通性…",
                            fontSize = 11.sp,
                            color = colors.sub
                        )
                    }
                    is ProviderConnectionTestState.Completed -> {
                        val res = testState.result
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .background(colors.stripWell.copy(alpha = 0.55f))
                                .padding(horizontal = 10.dp, vertical = 8.dp),
                            verticalArrangement = Arrangement.spacedBy(3.dp)
                        ) {
                            val statusPrefix = if (res.ok) "✓" else "✕"
                            val latencySuffix = if (res.latencyMs > 0L) " · ${res.latencyMs}ms" else ""
                            val httpSuffix = res.httpStatus?.let { " (HTTP $it)" } ?: ""
                            Text(
                                text = "$statusPrefix ${res.message}$httpSuffix$latencySuffix",
                                fontSize = 11.5.sp,
                                fontWeight = FontWeight.Medium,
                                color = if (res.ok) colors.ink else colors.signalAccent
                            )
                            if (res.capabilities.isNotEmpty()) {
                                Text(
                                    text = "可用能力: ${res.capabilities.joinToString(" · ")}",
                                    style = TextStyle(
                                        fontFamily = FontFamily.Monospace,
                                        fontSize = 10.sp,
                                        color = colors.sub
                                    )
                                )
                            }
                        }
                    }
                }
            }
        }

        val provenance = uiState.activeProvenance ?: uiState.weatherBundle?.provenance
        if (provenance != null) {
            Spacer(modifier = Modifier.height(12.dp))
            ActiveProvenanceSummary(
                provenance = provenance,
                timezoneId = uiState.weatherBundle?.timezoneId ?: uiState.activeCity.timezone
            )
        }
    }
}

@Composable
private fun ActiveProvenanceSummary(
    provenance: WeatherDataProvenance,
    timezoneId: String
) {
    val colors = KonghouTheme.colors
    val uriHandler = LocalUriHandler.current
    val timeStr = remember(provenance.fetchedAtEpochSeconds, timezoneId) {
        if (provenance.fetchedAtEpochSeconds <= 0L) {
            "待同步"
        } else {
            val zone = runCatching { ZoneId.of(timezoneId) }.getOrDefault(ZoneId.systemDefault())
            val zdt = Instant.ofEpochSecond(provenance.fetchedAtEpochSeconds).atZone(zone)
            "%02d:%02d:%02d".format(Locale.US, zdt.hour, zdt.minute, zdt.second)
        }
    }
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .border(0.5.dp, colors.hairline, RectangleShape)
            .padding(horizontal = 10.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(3.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = "当前溯源: ${provenance.displayName}",
                fontSize = 11.sp,
                fontWeight = FontWeight.Medium,
                color = colors.ink,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f).padding(end = 8.dp)
            )
            Text(
                text = "更新 $timeStr",
                style = KonghouTheme.tabularNumberStyle.copy(fontSize = 10.5.sp, color = colors.sub)
            )
        }
        val fallbackReason = provenance.fieldProvenance?.fallbackReason
        if (!fallbackReason.isNullOrBlank()) {
            Text(
                text = "回退说明: $fallbackReason",
                fontSize = 10.5.sp,
                color = colors.signalAccent
            )
        }
        if (!provenance.resolutionNote.isNullOrBlank()) {
            Text(
                text = provenance.resolutionNote,
                fontSize = 10.sp,
                color = colors.sub,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
        }
        provenance.attributions.forEach { url ->
            Text(
                text = url,
                style = TextStyle(
                    fontFamily = FontFamily.Monospace,
                    fontSize = 10.sp,
                    color = colors.sub.copy(alpha = 0.9f)
                ),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier
                    .clickable(enabled = url.startsWith("https://")) {
                        runCatching { uriHandler.openUri(url) }
                    }
                    .padding(vertical = 1.dp)
            )
        }
    }
}

@Composable
private fun <T> SegmentedChipStrip(
    options: List<Pair<T, String>>,
    selected: T,
    onSelect: (T) -> Unit,
    modifier: Modifier = Modifier
) {
    val colors = KonghouTheme.colors
    val motion = LocalVernierEffects.current.motionEnabled
    Row(
        modifier = modifier
            .clip(RoundedCornerShape(10.dp))
            .background(colors.stripWell)
            .padding(3.dp)
            .selectableGroup(),
        horizontalArrangement = Arrangement.spacedBy(2.dp)
    ) {
        options.forEach { (value, label) ->
            val isSel = value == selected
            val fill by animateColorAsState(
                if (isSel) colors.surface else Color.Transparent,
                if (motion) tween(160) else snap(),
                label = "SegmentFill"
            )
            Box(
                modifier = Modifier
                    .clip(RoundedCornerShape(8.dp))
                    .background(fill)
                    .selectable(selected = isSel, role = Role.RadioButton, onClick = { onSelect(value) })
                    .padding(horizontal = 9.dp, vertical = 5.dp),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = label,
                    fontSize = 11.5.sp,
                    fontWeight = if (isSel) FontWeight.SemiBold else FontWeight.Normal,
                    color = if (isSel) colors.ink else colors.sub,
                    maxLines = 1,
                    softWrap = false
                )
            }
        }
    }
}

@Composable
private fun InstrumentActionButton(
    label: String,
    emphasized: Boolean,
    enabled: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val colors = KonghouTheme.colors
    val bg = when {
        !enabled -> colors.stripWell.copy(alpha = 0.55f)
        emphasized -> colors.ink
        else -> colors.stripWell
    }
    val fg = when {
        !enabled -> colors.sub.copy(alpha = 0.55f)
        emphasized -> colors.surface
        else -> colors.ink
    }
    Box(
        modifier = modifier
            .heightIn(min = 40.dp)
            .clip(RoundedCornerShape(8.dp))
            .background(bg)
            .border(0.5.dp, if (emphasized && enabled) colors.ink else colors.hairline, RoundedCornerShape(8.dp))
            .clickable(enabled = enabled, onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 9.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = label,
            fontSize = 12.5.sp,
            fontWeight = FontWeight.Medium,
            color = fg,
            maxLines = 1,
            softWrap = false
        )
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
