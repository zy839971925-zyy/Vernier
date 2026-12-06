package com.vernierweather.app.core.feedback

import android.content.Context
import android.database.ContentObserver
import android.media.AudioAttributes
import android.os.Handler
import android.os.Looper
import android.os.Build
import android.os.SystemClock
import android.os.VibrationAttributes
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import android.provider.Settings
import android.view.HapticFeedbackConstants
import android.view.View
import kotlin.math.abs
import kotlin.math.roundToInt

enum class DialFeedbackEvent {
    TICK_NORMAL,
    NOW_ANCHOR,
    MIDNIGHT_CROSS,
    BOUNDARY_STOP,
    PRESS_DOWN,
    RELEASE_LOCK,
    CONTROL_TOGGLE,
    // v4.0 新增天文、气象与系统精细触觉原语
    SUN_BOUNDARY,
    WEATHER_RAIN,
    WEATHER_STORM,
    PULL_REFRESH_ARM,
    PULL_REFRESH_DONE,
    SWITCH_DETENT
}

interface DialFeedbackDispatcher {
    fun dispatch(event: DialFeedbackEvent, hostView: View? = null, velocity: Float = 0f)
}

/**
 * Android 原生分级线性马达全场景触觉引擎（v4.0）：
 * - 速度感知棘轮：慢速精调用沉稳 LOW_TICK，快速甩动切轻脆高频 TICK 并动态缩放振幅
 * - 天文与气象触觉：晨昏日界线（QUICK_RISE+TICK）、雨滴双连微点、雷阵雨低频 THUD 闷震
 * - 系统交互触觉：下拉刷新吸附、刷新完成轻确认、切城/切模式清脆机械拨档
 * - API 31+ 原语组合 / API 29-30 预定义 / API 26-28 波形平滑降级，零崩溃
 * - 遵守系统触觉总开关：全 API 级别都读 HAPTIC_FEEDBACK_ENABLED（API33 起不再绕过），
 *   API33+ 另读强度键并缩放拨盘锚点双拍/普通刻度振幅；普通刻度节流约 30Hz 上限。
 */
class KonghouHapticEngine(private val context: Context) {

    private val vibrator: Vibrator? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
        (context.getSystemService(Context.VIBRATOR_MANAGER_SERVICE) as? VibratorManager)?.defaultVibrator
    } else {
        @Suppress("DEPRECATION")
        context.getSystemService(Context.VIBRATOR_SERVICE) as? Vibrator
    }

    private val supportsTick: Boolean = Build.VERSION.SDK_INT >= Build.VERSION_CODES.R &&
        runCatching { vibrator?.areAllPrimitivesSupported(VibrationEffect.Composition.PRIMITIVE_TICK) == true }.getOrDefault(false)

    private val supportsClick: Boolean = Build.VERSION.SDK_INT >= Build.VERSION_CODES.R &&
        runCatching { vibrator?.areAllPrimitivesSupported(VibrationEffect.Composition.PRIMITIVE_CLICK) == true }.getOrDefault(false)

    private val supportsQuickRise: Boolean = Build.VERSION.SDK_INT >= Build.VERSION_CODES.R &&
        runCatching { vibrator?.areAllPrimitivesSupported(VibrationEffect.Composition.PRIMITIVE_QUICK_RISE) == true }.getOrDefault(false)

    private val supportsQuickFall: Boolean = Build.VERSION.SDK_INT >= Build.VERSION_CODES.R &&
        runCatching { vibrator?.areAllPrimitivesSupported(VibrationEffect.Composition.PRIMITIVE_QUICK_FALL) == true }.getOrDefault(false)

    private val supportsLowTick: Boolean = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
        runCatching { vibrator?.areAllPrimitivesSupported(VibrationEffect.Composition.PRIMITIVE_LOW_TICK) == true }.getOrDefault(false)

    private val supportsThud: Boolean = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
        runCatching { vibrator?.areAllPrimitivesSupported(VibrationEffect.Composition.PRIMITIVE_THUD) == true }.getOrDefault(false)

    private var lastNormalTickMs = -25L
    private var anchorProtectedUntilMs = 0L
    private var cachedSysEnabled = true
    private var cachedIntensity = 100
    @Volatile private var settingsCacheAtMs = 0L
    private val settingsObserver = object : ContentObserver(Handler(Looper.getMainLooper())) {
        override fun onChange(selfChange: Boolean) { settingsCacheAtMs = 0L }
    }
    init {
        runCatching {
            context.contentResolver.registerContentObserver(Settings.System.getUriFor(Settings.System.HAPTIC_FEEDBACK_ENABLED), false, settingsObserver)
            context.contentResolver.registerContentObserver(Settings.System.getUriFor("haptic_feedback_intensity"), false, settingsObserver)
            refreshSettingsCache(force = true)
        }
        settingsCacheAtMs = 0L
    }
    private fun refreshSettingsCache(force: Boolean = false) {
        val nowMs = SystemClock.uptimeMillis()
        if (!force && nowMs - settingsCacheAtMs < 1000L) return
        cachedSysEnabled = runCatching {
            Settings.System.getInt(context.contentResolver, Settings.System.HAPTIC_FEEDBACK_ENABLED, 1) == 1
        }.getOrDefault(true)
        cachedIntensity = runCatching {
            Settings.System.getInt(context.contentResolver, "haptic_feedback_intensity", 100)
        }.getOrDefault(100).coerceIn(0, 100)
        settingsCacheAtMs = nowMs
    }

    fun trigger(
        event: DialFeedbackEvent,
        hostView: View?,
        appHapticsEnabled: Boolean,
        velocity: Float = 0f
    ) {
        if (!appHapticsEnabled) return
        val now = SystemClock.uptimeMillis()
        val speed = abs(velocity)

        val isMultiBeat = event == DialFeedbackEvent.MIDNIGHT_CROSS ||
            event == DialFeedbackEvent.NOW_ANCHOR ||
            event == DialFeedbackEvent.BOUNDARY_STOP ||
            event == DialFeedbackEvent.SUN_BOUNDARY ||
            event == DialFeedbackEvent.WEATHER_RAIN ||
            event == DialFeedbackEvent.WEATHER_STORM ||
            event == DialFeedbackEvent.PULL_REFRESH_DONE

        if (now < anchorProtectedUntilMs && event != DialFeedbackEvent.BOUNDARY_STOP) return
        val minTickGap = 33L
        if (event == DialFeedbackEvent.TICK_NORMAL && now - lastNormalTickMs < minTickGap) return

        // 系统触觉总开关：缓存读取（ContentObserver 失效 + 1s 上限），避免每次触发 2× Binder。
        refreshSettingsCache()
        if (!cachedSysEnabled) return
        val ampScale = systemIntensityScale()
        if (ampScale <= 0f) return

        val effect = buildEffect(event, speed, ampScale)
        val motor = vibrator?.takeIf { it.hasVibrator() }
        val played = effect != null && motor != null && runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                val attrs = VibrationAttributes.Builder().setUsage(VibrationAttributes.USAGE_TOUCH).build()
                motor.vibrate(effect, attrs)
            } else {
                val attrs = AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_ASSISTANCE_SONIFICATION).build()
                @Suppress("DEPRECATION")
                motor.vibrate(effect, attrs)
            }
        }.isSuccess

        if (!played) {
            val constant = when (event) {
                DialFeedbackEvent.TICK_NORMAL, DialFeedbackEvent.RELEASE_LOCK, DialFeedbackEvent.PRESS_DOWN ->
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                        HapticFeedbackConstants.SEGMENT_FREQUENT_TICK
                    } else {
                        HapticFeedbackConstants.CLOCK_TICK
                    }
                DialFeedbackEvent.NOW_ANCHOR, DialFeedbackEvent.CONTROL_TOGGLE,
                DialFeedbackEvent.SWITCH_DETENT, DialFeedbackEvent.PULL_REFRESH_ARM ->
                    HapticFeedbackConstants.CONTEXT_CLICK
                DialFeedbackEvent.MIDNIGHT_CROSS, DialFeedbackEvent.SUN_BOUNDARY,
                DialFeedbackEvent.PULL_REFRESH_DONE, DialFeedbackEvent.WEATHER_RAIN ->
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) HapticFeedbackConstants.CONFIRM
                    else HapticFeedbackConstants.CLOCK_TICK
                DialFeedbackEvent.BOUNDARY_STOP, DialFeedbackEvent.WEATHER_STORM ->
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) HapticFeedbackConstants.REJECT
                    else HapticFeedbackConstants.LONG_PRESS
            }
            if (hostView?.performHapticFeedback(constant) != true) return
        }
        lastNormalTickMs = now
        if (isMultiBeat) anchorProtectedUntilMs = now + 95L
    }

    private fun systemIntensityScale(): Float {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return 1f
        refreshSettingsCache()
        return cachedIntensity / 100f
    }

    private fun buildEffect(event: DialFeedbackEvent, speed: Float, ampScale: Float = 1f): VibrationEffect? {
        if (event == DialFeedbackEvent.NOW_ANCHOR || event == DialFeedbackEvent.MIDNIGHT_CROSS) {
            return buildDoubleBeat(event == DialFeedbackEvent.MIDNIGHT_CROSS, ampScale)
        }
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return null
        return when (event) {
            DialFeedbackEvent.TICK_NORMAL -> when {
                // 速度感知棘轮：慢速沉稳 LOW_TICK，高速轻脆 TICK
                speed < 5f && supportsLowTick && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S -> {
                    val amp = (0.46f - speed * 0.03f).coerceIn(0.26f, 0.48f) * ampScale
                    VibrationEffect.startComposition()
                        .addPrimitive(VibrationEffect.Composition.PRIMITIVE_LOW_TICK, amp)
                        .compose()
                }
                supportsTick && Build.VERSION.SDK_INT >= Build.VERSION_CODES.R -> {
                    val amp = (if (speed >= 5f) {
                        (0.28f - (speed - 5f) * 0.006f).coerceIn(0.14f, 0.28f)
                    } else {
                        0.36f
                    }) * ampScale
                    VibrationEffect.startComposition()
                        .addPrimitive(VibrationEffect.Composition.PRIMITIVE_TICK, amp)
                        .compose()
                }
                else -> VibrationEffect.createPredefined(VibrationEffect.EFFECT_TICK)
            }

            DialFeedbackEvent.SUN_BOUNDARY -> when {
                Build.VERSION.SDK_INT >= Build.VERSION_CODES.R && supportsQuickRise && supportsTick ->
                    VibrationEffect.startComposition()
                        .addPrimitive(VibrationEffect.Composition.PRIMITIVE_QUICK_RISE, 0.42f)
                        .addPrimitive(VibrationEffect.Composition.PRIMITIVE_TICK, 0.28f, 24)
                        .compose()
                else -> buildWaveformFallback(longArrayOf(0, 14, 24, 8), intArrayOf(0, 110, 0, 72))
            }

            DialFeedbackEvent.WEATHER_RAIN -> when {
                Build.VERSION.SDK_INT >= Build.VERSION_CODES.R && supportsTick ->
                    VibrationEffect.startComposition()
                        .addPrimitive(VibrationEffect.Composition.PRIMITIVE_TICK, 0.26f)
                        .addPrimitive(VibrationEffect.Composition.PRIMITIVE_TICK, 0.18f, 38)
                        .compose()
                else -> buildWaveformFallback(longArrayOf(0, 8, 38, 6), intArrayOf(0, 76, 0, 52))
            }

            DialFeedbackEvent.WEATHER_STORM -> when {
                Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && supportsThud && supportsLowTick ->
                    VibrationEffect.startComposition()
                        .addPrimitive(VibrationEffect.Composition.PRIMITIVE_THUD, 0.56f)
                        .addPrimitive(VibrationEffect.Composition.PRIMITIVE_LOW_TICK, 0.36f, 60)
                        .compose()
                else -> buildWaveformFallback(longArrayOf(0, 22, 60, 14), intArrayOf(0, 142, 0, 92))
            }

            DialFeedbackEvent.PULL_REFRESH_ARM -> when {
                Build.VERSION.SDK_INT >= Build.VERSION_CODES.R && supportsQuickRise ->
                    VibrationEffect.startComposition()
                        .addPrimitive(VibrationEffect.Composition.PRIMITIVE_QUICK_RISE, 0.48f)
                        .compose()
                else -> VibrationEffect.createPredefined(VibrationEffect.EFFECT_CLICK)
            }

            DialFeedbackEvent.PULL_REFRESH_DONE -> when {
                Build.VERSION.SDK_INT >= Build.VERSION_CODES.R && supportsTick && supportsQuickFall ->
                    VibrationEffect.startComposition()
                        .addPrimitive(VibrationEffect.Composition.PRIMITIVE_TICK, 0.24f)
                        .addPrimitive(VibrationEffect.Composition.PRIMITIVE_QUICK_FALL, 0.28f, 28)
                        .compose()
                else -> VibrationEffect.createPredefined(VibrationEffect.EFFECT_TICK)
            }

            DialFeedbackEvent.SWITCH_DETENT -> when {
                Build.VERSION.SDK_INT >= Build.VERSION_CODES.R && supportsClick ->
                    VibrationEffect.startComposition()
                        .addPrimitive(VibrationEffect.Composition.PRIMITIVE_CLICK, 0.52f)
                        .compose()
                else -> VibrationEffect.createPredefined(VibrationEffect.EFFECT_CLICK)
            }

            DialFeedbackEvent.NOW_ANCHOR, DialFeedbackEvent.MIDNIGHT_CROSS -> null

            DialFeedbackEvent.BOUNDARY_STOP -> when {
                supportsThud && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S ->
                    VibrationEffect.startComposition()
                        .addPrimitive(VibrationEffect.Composition.PRIMITIVE_THUD, 0.55f)
                        .compose()
                supportsLowTick && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S ->
                    VibrationEffect.startComposition()
                        .addPrimitive(VibrationEffect.Composition.PRIMITIVE_LOW_TICK, 0.75f)
                        .compose()
                supportsClick && Build.VERSION.SDK_INT >= Build.VERSION_CODES.R ->
                    VibrationEffect.startComposition()
                        .addPrimitive(VibrationEffect.Composition.PRIMITIVE_CLICK, 0.80f)
                        .compose()
                else -> VibrationEffect.createPredefined(VibrationEffect.EFFECT_HEAVY_CLICK)
            }

            DialFeedbackEvent.PRESS_DOWN -> when {
                supportsLowTick && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S ->
                    VibrationEffect.startComposition()
                        .addPrimitive(VibrationEffect.Composition.PRIMITIVE_LOW_TICK, 0.30f)
                        .compose()
                supportsTick && Build.VERSION.SDK_INT >= Build.VERSION_CODES.R ->
                    VibrationEffect.startComposition()
                        .addPrimitive(VibrationEffect.Composition.PRIMITIVE_TICK, 0.28f)
                        .compose()
                else -> VibrationEffect.createPredefined(VibrationEffect.EFFECT_TICK)
            }

            DialFeedbackEvent.RELEASE_LOCK -> if (supportsTick && Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                VibrationEffect.startComposition()
                    .addPrimitive(VibrationEffect.Composition.PRIMITIVE_TICK, 0.22f)
                    .compose()
            } else {
                null
            }

            DialFeedbackEvent.CONTROL_TOGGLE -> when {
                supportsClick && Build.VERSION.SDK_INT >= Build.VERSION_CODES.R ->
                    VibrationEffect.startComposition()
                        .addPrimitive(VibrationEffect.Composition.PRIMITIVE_CLICK, 0.55f)
                        .compose()
                else -> VibrationEffect.createPredefined(VibrationEffect.EFFECT_CLICK)
            }
        }
    }

    private fun buildWaveformFallback(timings: LongArray, amplitudes: IntArray): VibrationEffect =
        if (vibrator?.hasAmplitudeControl() == true) {
            VibrationEffect.createWaveform(timings, amplitudes, -1)
        } else {
            VibrationEffect.createWaveform(timings, -1)
        }

    private fun buildDoubleBeat(midnight: Boolean, ampScale: Float = 1f): VibrationEffect {
        val gap = if (midnight) 34 else 26
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R && supportsTick && supportsClick) {
            return VibrationEffect.startComposition()
                .addPrimitive(VibrationEffect.Composition.PRIMITIVE_TICK, (if (midnight) 0.64f else 0.42f) * ampScale)
                .addPrimitive(VibrationEffect.Composition.PRIMITIVE_CLICK, (if (midnight) 0.44f else 0.72f) * ampScale, gap)
                .compose()
        }
        val timings = longArrayOf(0, 12, gap.toLong(), 16)
        val base = if (midnight) intArrayOf(0, 154, 0, 94) else intArrayOf(0, 85, 0, 165)
        return buildWaveformFallback(
            timings,
            IntArray(base.size) { i -> (base[i] * ampScale).roundToInt() }
        )
    }
}
