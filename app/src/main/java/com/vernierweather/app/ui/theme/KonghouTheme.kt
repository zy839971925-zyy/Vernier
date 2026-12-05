package com.vernierweather.app.ui.theme

import androidx.compose.foundation.IndicationNodeFactory
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.interaction.InteractionSource
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Stable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.vernierweather.app.core.optics.AtmosphericOpticsEngine
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.ContentDrawScope
import androidx.compose.ui.node.DelegatableNode
import androidx.compose.ui.node.DrawModifierNode
import androidx.compose.ui.text.PlatformTextStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import com.vernierweather.app.R
import com.vernierweather.app.domain.model.ColorMode
import com.vernierweather.app.domain.model.TypographyStyle

val KonghouMatrixFontFamily = FontFamily(
    Font(R.font.konghou_matrix_regular, FontWeight.Normal),
    Font(R.font.konghou_matrix_bold, FontWeight.Bold)
)

@Immutable
data class KonghouColors(
    val isDark: Boolean,
    val isPhysicalSky: Boolean = false,
    val surface: Color,
    val stripWell: Color,
    val tabWellActive: Color,
    val dialFaceHigh: Color,
    val dialFaceMid: Color,
    val dialFaceLow: Color,
    val ink: Color,
    val sub: Color,
    val rim: Color,
    val hairline: Color,
    val dotBase: Color,
    val signalAccent: Color
)

@Immutable
data class KonghouTypography(
    val styleMode: TypographyStyle,
    val heroTempStyle: TextStyle,
    val radarClockStyle: TextStyle,
    val sensorValueStyle: TextStyle,
    val cityTempStyle: TextStyle,
    val tabularNumberStyle: TextStyle
)

private val MatrixKonghouTypography = KonghouTypography(
    styleMode = TypographyStyle.MATRIX,
    heroTempStyle = TextStyle(
        fontFamily = KonghouMatrixFontFamily,
        fontWeight = FontWeight.Bold,
        fontSize = 84.sp,
        lineHeight = 94.sp,
        letterSpacing = (-2).sp,
        platformStyle = PlatformTextStyle(includeFontPadding = false)
    ),
    radarClockStyle = TextStyle(
        fontFamily = KonghouMatrixFontFamily,
        fontWeight = FontWeight.Bold,
        fontSize = 50.sp,
        lineHeight = 56.sp,
        platformStyle = PlatformTextStyle(includeFontPadding = false)
    ),
    sensorValueStyle = TextStyle(
        fontFamily = KonghouMatrixFontFamily,
        fontWeight = FontWeight.Bold,
        fontSize = 28.sp,
        lineHeight = 31.sp,
        platformStyle = PlatformTextStyle(includeFontPadding = false)
    ),
    cityTempStyle = TextStyle(
        fontFamily = KonghouMatrixFontFamily,
        fontWeight = FontWeight.Bold,
        fontSize = 24.sp,
        lineHeight = 27.sp,
        platformStyle = PlatformTextStyle(includeFontPadding = false)
    ),
    tabularNumberStyle = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontFeatureSettings = "tnum, lnum"
    )
)

private val StandardKonghouTypography = KonghouTypography(
    styleMode = TypographyStyle.STANDARD,
    heroTempStyle = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Light,
        fontSize = 78.sp,
        lineHeight = 88.sp,
        letterSpacing = (-3).sp,
        fontFeatureSettings = "tnum, lnum",
        platformStyle = PlatformTextStyle(includeFontPadding = false)
    ),
    radarClockStyle = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.SemiBold,
        fontSize = 46.sp,
        lineHeight = 52.sp,
        letterSpacing = (-1.5).sp,
        fontFeatureSettings = "tnum, lnum",
        platformStyle = PlatformTextStyle(includeFontPadding = false)
    ),
    sensorValueStyle = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.SemiBold,
        fontSize = 26.sp,
        lineHeight = 30.sp,
        letterSpacing = (-0.5).sp,
        fontFeatureSettings = "tnum, lnum",
        platformStyle = PlatformTextStyle(includeFontPadding = false)
    ),
    cityTempStyle = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.SemiBold,
        fontSize = 24.sp,
        lineHeight = 28.sp,
        fontFeatureSettings = "tnum, lnum",
        platformStyle = PlatformTextStyle(includeFontPadding = false)
    ),
    tabularNumberStyle = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontFeatureSettings = "tnum, lnum"
    )
)

private val LightKonghouColors = KonghouColors(
    isDark = false,
    isPhysicalSky = false,
    surface = Color(0xFFF8F8F8),
    stripWell = Color(0xFFEEEEEE),
    tabWellActive = Color(0xFFE2E2E2),
    dialFaceHigh = Color(0xFFF4F4F4),
    dialFaceMid = Color(0xFFE9E9E9),
    dialFaceLow = Color(0xFFE1E1E1),
    ink = Color(0xFF1D1D1D),
    sub = Color(0xFF525252),
    rim = Color(0xFF454545),
    hairline = Color(0x26222222),
    dotBase = Color(0xFF1E1E1E),
    signalAccent = Color(0xFFD9462F)
)

private val DarkKonghouColors = KonghouColors(
    isDark = true,
    isPhysicalSky = false,
    surface = Color(0xFF0B0B0B),
    stripWell = Color(0xFF181818),
    tabWellActive = Color(0xFF262626),
    dialFaceHigh = Color(0xFF222222),
    dialFaceMid = Color(0xFF171717),
    dialFaceLow = Color(0xFF111111),
    ink = Color(0xFFE8E8E8),
    sub = Color(0xFFAAAAAA),
    rim = Color(0xFFA0A0A0),
    hairline = Color(0x26FFFFFF),
    dotBase = Color(0xFFF2F2F2),
    signalAccent = Color(0xFFFF5A36)
)

private object NoIndicationNode : Modifier.Node(), DrawModifierNode {
    override fun ContentDrawScope.draw() = drawContent()
}

object NoIndication : IndicationNodeFactory {
    override fun create(interactionSource: InteractionSource): DelegatableNode = NoIndicationNode
    override fun equals(other: Any?): Boolean = other === this
    override fun hashCode(): Int = System.identityHashCode(this)
}

val LocalKonghouColors = compositionLocalOf { LightKonghouColors }
val LocalKonghouTypography = staticCompositionLocalOf { MatrixKonghouTypography }

object KonghouTheme {
    val colors: KonghouColors
        @Composable get() = LocalKonghouColors.current

    val typography: KonghouTypography
        @Composable get() = LocalKonghouTypography.current

    val tabularNumberStyle = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontFeatureSettings = "tnum, lnum"
    )

    val matrixHeroTempStyle: TextStyle
        @Composable get() = LocalKonghouTypography.current.heroTempStyle

    val matrixRadarClockStyle: TextStyle
        @Composable get() = LocalKonghouTypography.current.radarClockStyle
}

@Composable
fun KonghouTheme(
    darkTheme: Boolean,
    typographyStyle: TypographyStyle = TypographyStyle.MATRIX,
    colorMode: ColorMode = ColorMode.PHYSICAL_SKY,
    content: @Composable () -> Unit
) {
    val base = if (darkTheme) DarkKonghouColors else LightKonghouColors
    val palette = if (colorMode == ColorMode.PHYSICAL_SKY) {
        base.copy(isPhysicalSky = true)
    } else {
        base
    }
    val typo = when (typographyStyle) {
        TypographyStyle.MATRIX -> MatrixKonghouTypography
        TypographyStyle.STANDARD -> StandardKonghouTypography
    }
    val m3Scheme = if (darkTheme) {
        darkColorScheme(
            background = palette.surface,
            surface = palette.surface,
            surfaceVariant = palette.stripWell,
            onBackground = palette.ink,
            onSurface = palette.ink,
            onSurfaceVariant = palette.sub,
            primary = palette.ink,
            onPrimary = palette.surface
        )
    } else {
        lightColorScheme(
            background = palette.surface,
            surface = palette.surface,
            surfaceVariant = palette.stripWell,
            onBackground = palette.ink,
            onSurface = palette.ink,
            onSurfaceVariant = palette.sub,
            primary = palette.ink,
            onPrimary = palette.surface
        )
    }

    CompositionLocalProvider(
        LocalKonghouColors provides palette,
        LocalKonghouTypography provides typo,
        LocalIndication provides NoIndication
    ) {
        MaterialTheme(
            colorScheme = m3Scheme,
            content = content
        )
    }
}


/**
 * 跨层同步的物理天光状态桥（NowScreen -> MainActivity 系统栏 & 悬浮底栏），零重组开销
 */
@Stable
internal data class SkyBlend(
    val from: AtmosphericOpticsEngine.SkyOpticalFrame,
    val to: AtmosphericOpticsEngine.SkyOpticalFrame,
    val fraction: Float
)

class SkyOverlayChromeState {
    internal var previewSky by mutableStateOf<(() -> SkyBlend)?>(null)
    var activeFrame by mutableStateOf<AtmosphericOpticsEngine.SkyOpticalFrame?>(null)
    var isDarkSky by mutableStateOf(false)
    var isDarkTop by mutableStateOf(false)
    var isDarkBottom by mutableStateOf(false)
    var liveFloorColor by mutableStateOf(Color.Transparent)
}

/**
 * 物理天光全屏自适应磨砂玻璃极性色板（Vernier v5.1）：
 * - 物理天光模式下，彻底消除实心纯白/纯黑卡片与表盘，全部转为半透明光学磨砂玻璃层
 * - 根据实时天光亮度 isDarkSky 平滑翻转全屏文字、刻度、点阵像素与边框极性，杜绝白底割裂
 * - 纯粹单色模式（MONOCHROME）100% 保持原版工业纸白/碳黑质感
 */
fun atmosphericKonghouColors(
    base: KonghouColors,
    skyFrame: AtmosphericOpticsEngine.SkyOpticalFrame?,
    isDarkSky: Boolean
): KonghouColors {
    if (!base.isPhysicalSky || skyFrame == null) return base

    val targetSurface = skyFrame.extendedFloorColor
    val targetStripWell = if (isDarkSky) Color(0xFF0C121E).copy(alpha = 0.34f) else Color.White.copy(alpha = 0.32f)
    val targetTabWellActive = if (isDarkSky) Color.White.copy(alpha = 0.14f) else Color.White.copy(alpha = 0.38f)
    val targetDialHigh = if (isDarkSky) Color(0xFF1A2436) else Color.White
    val targetDialMid = if (isDarkSky) Color(0xFF121A28) else Color(0xFFEAF0F7)
    val targetDialLow = if (isDarkSky) Color(0xFF0B111C) else Color(0xFFD9E3EE)
    val targetInk = if (isDarkSky) Color(0xFFF6F8FC) else Color(0xFF141B26)
    val targetSub = if (isDarkSky) Color(0xFFE0E9F6) else Color(0xFF263449)
    val targetRim = if (isDarkSky) Color(0xE6EEF4FC) else Color(0xCC1E293B)
    val targetHairline = if (isDarkSky) Color.White.copy(alpha = 0.21f) else Color(0x33141B26)
    val targetDotBase = if (isDarkSky) Color(0xFFF4F7FC) else Color(0xFF141B26)
    val targetAccent = skyFrame.accentColor


    return KonghouColors(
        isDark = isDarkSky,
        isPhysicalSky = true,
        surface = targetSurface,
        stripWell = targetStripWell,
        tabWellActive = targetTabWellActive,
        dialFaceHigh = targetDialHigh,
        dialFaceMid = targetDialMid,
        dialFaceLow = targetDialLow,
        ink = targetInk,
        sub = targetSub,
        rim = targetRim,
        hairline = targetHairline,
        dotBase = targetDotBase,
        signalAccent = targetAccent
    )
}
