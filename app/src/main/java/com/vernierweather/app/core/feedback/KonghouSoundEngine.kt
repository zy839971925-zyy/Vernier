package com.vernierweather.app.core.feedback

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioManager
import android.media.SoundPool
import android.os.SystemClock
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.EnumMap
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.random.Random

private class Mulberry32(seed: Int) {
    private var a = seed
    fun nextDouble(): Double {
        a += 0x6D2B79F5
        var t = (a xor (a ushr 15)) * (1 or a)
        t = (t + ((t xor (t ushr 7)) * (61 or t))) xor t
        return ((t xor (t ushr 14)).toLong() and 0xFFFFFFFFL) / 4294967296.0
    }
}

/**
 * 声学母带精修版程序化机械与气象微音合成引擎（v4.0，48kHz / 16-bit Mono PCM -> SoundPool）：
 * - Half-Hann C1 起止淡入淡出 + 窗加权去直流（0 DC Pop）
 * - 速度调制精密擒纵棘轮（角速度驱动 playbackRate 0.92..1.18 与动态增益）
 * - 新增 4 种情境声学微音：晨昏玻璃五度泛音 / 陶瓷雨滴上滑微鸣 / 低气压雷声脉冲 / 刷新完成机械复位音
 * - 受静音与音量键约束：非 NORMAL 铃声模式（含勿扰）或系统流音量为 0 时不发声；
 *   普通刻度节流约 30Hz 上限；release() 释放 SoundPool 杜绝声音泄漏。
 */
class KonghouSoundEngine(private val context: Context) {

    private val audioManager = context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
    private val soundPool = SoundPool.Builder()
        .setMaxStreams(6)
        .setAudioAttributes(
            AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_ASSISTANCE_SONIFICATION)
                .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                .build()
        )
        .build()

    private val soundIds = EnumMap<DialFeedbackEvent, Int>(DialFeedbackEvent::class.java)
    private var lastTickSoundMs = 0L

    @Volatile
    private var isReady = false

    suspend fun warmUp() = withContext(Dispatchers.IO) {
        if (isReady || released) return@withContext
        runCatching {
            val dir = File(context.cacheDir, "konghou_sfx_v4").apply { mkdirs() }
            val tickFile = ensureWav(dir, "tick.wav") { synthesizeTickRatchet() }
            val midnightFile = ensureWav(dir, "midnight.wav") { synthesizeMidnightThud() }
            val nowFile = ensureWav(dir, "now.wav") { synthesizeNowAnchor() }
            val pressFile = ensureWav(dir, "press.wav") { synthesizePressSoft() }
            val toggleFile = ensureWav(dir, "toggle.wav") { synthesizeControlToggle() }
            val sunFile = ensureWav(dir, "sun_horizon.wav") { synthesizeSunHorizonChime() }
            val rainFile = ensureWav(dir, "rain_drop.wav") { synthesizeRainDropPing() }
            val thunderFile = ensureWav(dir, "thunder_soft.wav") { synthesizeThunderPulse() }
            val refreshFile = ensureWav(dir, "refresh_done.wav") { synthesizeRefreshComplete() }

            soundIds[DialFeedbackEvent.TICK_NORMAL] = soundPool.load(tickFile.absolutePath, 1)
            val midId = soundPool.load(midnightFile.absolutePath, 1)
            soundIds[DialFeedbackEvent.MIDNIGHT_CROSS] = midId
            soundIds[DialFeedbackEvent.BOUNDARY_STOP] = midId
            soundIds[DialFeedbackEvent.NOW_ANCHOR] = soundPool.load(nowFile.absolutePath, 1)
            soundIds[DialFeedbackEvent.PRESS_DOWN] = soundPool.load(pressFile.absolutePath, 1)
            val toggleId = soundPool.load(toggleFile.absolutePath, 1)
            soundIds[DialFeedbackEvent.CONTROL_TOGGLE] = toggleId
            soundIds[DialFeedbackEvent.SWITCH_DETENT] = toggleId
            soundIds[DialFeedbackEvent.PULL_REFRESH_ARM] = soundIds[DialFeedbackEvent.PRESS_DOWN]!!
            soundIds[DialFeedbackEvent.SUN_BOUNDARY] = soundPool.load(sunFile.absolutePath, 1)
            soundIds[DialFeedbackEvent.WEATHER_RAIN] = soundPool.load(rainFile.absolutePath, 1)
            soundIds[DialFeedbackEvent.WEATHER_STORM] = soundPool.load(thunderFile.absolutePath, 1)
            soundIds[DialFeedbackEvent.PULL_REFRESH_DONE] = soundPool.load(refreshFile.absolutePath, 1)
            isReady = true
        }
    }

    @Volatile
    private var released = false

    fun release() {
        released = true
        isReady = false
        runCatching {
            soundIds.clear()
            soundPool.release()
        }
    }

    fun play(event: DialFeedbackEvent, appSoundEnabled: Boolean, velocity: Float = 0f) {
        if (released || !isReady || !appSoundEnabled || event == DialFeedbackEvent.RELEASE_LOCK) return
        val am = audioManager ?: return
        if (am.ringerMode != AudioManager.RINGER_MODE_NORMAL) return
        if (am.getStreamVolume(AudioManager.STREAM_SYSTEM) <= 0) return

        val vNorm = (abs(velocity) / 14f).coerceIn(0f, 1f)
        val now = SystemClock.uptimeMillis()
        if (event == DialFeedbackEvent.TICK_NORMAL) {
            if (now - lastTickSoundMs < 33L) return
            lastTickSoundMs = now
        }

        val id = soundIds[event] ?: return
        val baseVol = when (event) {
            DialFeedbackEvent.TICK_NORMAL -> (0.28f + 0.16f * vNorm) * (0.96f + Random.nextFloat() * 0.08f)
            DialFeedbackEvent.MIDNIGHT_CROSS, DialFeedbackEvent.BOUNDARY_STOP -> 0.58f
            DialFeedbackEvent.NOW_ANCHOR -> 0.48f
            DialFeedbackEvent.PRESS_DOWN, DialFeedbackEvent.PULL_REFRESH_ARM -> 0.26f
            DialFeedbackEvent.CONTROL_TOGGLE, DialFeedbackEvent.SWITCH_DETENT -> 0.36f
            DialFeedbackEvent.SUN_BOUNDARY -> 0.34f
            DialFeedbackEvent.WEATHER_RAIN -> 0.30f
            DialFeedbackEvent.WEATHER_STORM -> 0.42f
            DialFeedbackEvent.PULL_REFRESH_DONE -> 0.32f
            DialFeedbackEvent.RELEASE_LOCK -> 0f
        }
        val rate = if (event == DialFeedbackEvent.TICK_NORMAL) {
            (0.92f + 0.24f * vNorm + (Random.nextFloat() - 0.5f) * 0.03f).coerceIn(0.88f, 1.20f)
        } else {
            1.0f
        }
        soundPool.play(id, baseVol, baseVol, 1, 0, rate)
    }

    private fun ensureWav(dir: File, name: String, generator: () -> ShortArray): File {
        val file = File(dir, name)
        if (!file.exists() || file.length() < 64L) {
            file.writeBytes(wrapWavHeader(generator(), SAMPLE_RATE))
        }
        return file
    }

    private fun masterPcm(
        raw: DoubleArray,
        durSec: Double,
        fadeInSec: Double,
        fadeOutSec: Double,
        targetPeak: Double
    ): ShortArray {
        val n = raw.size
        val win = DoubleArray(n)
        val y = DoubleArray(n)
        var wSum = 0.0
        var ySum = 0.0

        for (i in 0 until n) {
            val t = i.toDouble() / SAMPLE_RATE
            var w = 1.0
            if (fadeInSec > 0.0 && t < fadeInSec) {
                w *= 0.5 * (1.0 - cos(PI * t / fadeInSec))
            }
            val rem = durSec - t
            if (fadeOutSec > 0.0 && rem < fadeOutSec) {
                w *= 0.5 * (1.0 - cos(PI * max(0.0, rem) / fadeOutSec))
            }
            if (i == 0 || i == n - 1) w = 0.0
            win[i] = w
            y[i] = raw[i] * w
            wSum += w
            ySum += y[i]
        }

        val dc = if (wSum > 1e-9) ySum / wSum else 0.0
        var peak = 0.0
        for (i in 0 until n) {
            y[i] -= dc * win[i]
            val a = abs(y[i])
            if (a > peak) peak = a
        }

        val gain = if (peak > 1e-9) targetPeak / peak else 1.0
        return ShortArray(n) { i ->
            (y[i] * gain).coerceIn(-1.0, 1.0).times(Short.MAX_VALUE).roundToInt().toShort()
        }
    }

    private fun synthesizeTickRatchet(): ShortArray {
        val dur = 0.016
        val n = (SAMPLE_RATE * dur).roundToInt()
        val raw = DoubleArray(n)
        val rng = Mulberry32(4201)
        var prev = 0.0
        for (i in 0 until n) {
            val t = i.toDouble() / SAMPLE_RATE
            val white = rng.nextDouble() * 2.0 - 1.0
            val hp = 0.5 * (white - prev); prev = white
            raw[i] = 0.50 * exp(-t / 0.0022) * sin(2.0 * PI * 2950.0 * t) +
                0.24 * exp(-t / 0.0010) * sin(2.0 * PI * 5800.0 * t) +
                0.28 * exp(-t / 0.00055) * hp
        }
        return masterPcm(raw, dur, 0.00035, 0.0030, 0.60)
    }

    private fun synthesizeMidnightThud(): ShortArray {
        val dur = 0.042
        val n = (SAMPLE_RATE * dur).roundToInt()
        val raw = DoubleArray(n)
        val tauP = 0.0045
        for (i in 0 until n) {
            val t = i.toDouble() / SAMPLE_RATE
            val phase = 2.0 * PI * (155.0 * t + 185.0 * tauP * (1.0 - exp(-t / tauP)))
            raw[i] = 0.68 * exp(-t / 0.0095) * sin(phase) +
                0.24 * exp(-t / 0.0052) * sin(2.0 * PI * 310.0 * t) +
                0.16 * exp(-t / 0.0032) * sin(2.0 * PI * 465.0 * t)
        }
        return masterPcm(raw, dur, 0.0005, 0.0070, 0.89)
    }

    private fun synthesizeNowAnchor(): ShortArray {
        val dur = 0.032
        val n = (SAMPLE_RATE * dur).roundToInt()
        val raw = DoubleArray(n)
        for (i in 0 until n) {
            val t = i.toDouble() / SAMPLE_RATE
            val t2 = t - 0.0018
            val fifth = if (t2 >= 0.0) exp(-t2 / 0.0050) * sin(2.0 * PI * 1108.73 * t2) else 0.0
            raw[i] = 0.56 * exp(-t / 0.0068) * sin(2.0 * PI * 740.0 * t) +
                0.22 * exp(-t / 0.0030) * sin(2.0 * PI * 1480.0 * t) +
                0.16 * fifth
        }
        return masterPcm(raw, dur, 0.0005, 0.0055, 0.75)
    }

    private fun synthesizePressSoft(): ShortArray {
        val dur = 0.014
        val n = (SAMPLE_RATE * dur).roundToInt()
        val raw = DoubleArray(n)
        for (i in 0 until n) {
            val t = i.toDouble() / SAMPLE_RATE
            raw[i] = 0.52 * exp(-t / 0.0026) * sin(2.0 * PI * 380.0 * t) +
                0.16 * exp(-t / 0.0013) * sin(2.0 * PI * 860.0 * t)
        }
        return masterPcm(raw, dur, 0.0004, 0.0032, 0.50)
    }

    private fun synthesizeControlToggle(): ShortArray {
        val dur = 0.018
        val n = (SAMPLE_RATE * dur).roundToInt()
        val raw = DoubleArray(n)
        val rng = Mulberry32(7309)
        var prev = 0.0
        for (i in 0 until n) {
            val t = i.toDouble() / SAMPLE_RATE
            val white = rng.nextDouble() * 2.0 - 1.0
            val hp = 0.5 * (white - prev); prev = white
            val stage1 = 0.46 * exp(-t / 0.0014) * sin(2.0 * PI * 2200.0 * t) +
                0.24 * exp(-t / 0.0008) * sin(2.0 * PI * 4400.0 * t) +
                0.22 * exp(-t / 0.00045) * hp +
                0.18 * exp(-t / 0.0026) * sin(2.0 * PI * 680.0 * t)
            val t2 = t - 0.0032
            val stage2 = if (t2 >= 0.0) 0.28 * exp(-t2 / 0.0010) * sin(2.0 * PI * 3600.0 * t2) else 0.0
            raw[i] = stage1 + stage2
        }
        return masterPcm(raw, dur, 0.00025, 0.0035, 0.67)
    }

    /** 晨昏黄金/蓝调交界：清澈微弱的玻璃五度泛音双音（880Hz + 1318.5Hz，55ms 空灵衰减） */
    private fun synthesizeSunHorizonChime(): ShortArray {
        val dur = 0.055
        val n = (SAMPLE_RATE * dur).roundToInt()
        val raw = DoubleArray(n)
        for (i in 0 until n) {
            val t = i.toDouble() / SAMPLE_RATE
            val t2 = t - 0.0022
            val f1 = 0.62 * exp(-t / 0.014) * sin(2.0 * PI * 880.0 * t)
            val f2 = if (t2 >= 0.0) 0.46 * exp(-t2 / 0.011) * sin(2.0 * PI * 1318.51 * t2) else 0.0
            val air = 0.14 * exp(-t / 0.006) * sin(2.0 * PI * 2637.0 * t)
            raw[i] = f1 + f2 + air
        }
        return masterPcm(raw, dur, 0.0012, 0.014, 0.44)
    }

    /** 雨雪时段：陶瓷水滴高频指数上滑微鸣（1400 -> 2600Hz，22ms） */
    private fun synthesizeRainDropPing(): ShortArray {
        val dur = 0.022
        val n = (SAMPLE_RATE * dur).roundToInt()
        val raw = DoubleArray(n)
        val f0 = 1400.0
        val f1 = 2600.0
        val k = ln(f1 / f0) / dur
        for (i in 0 until n) {
            val t = i.toDouble() / SAMPLE_RATE
            val phase = 2.0 * PI * f0 * (exp(k * t) - 1.0) / k
            raw[i] = exp(-t / 0.0048) * sin(phase)
        }
        return masterPcm(raw, dur, 0.0006, 0.005, 0.48)
    }

    /** 雷阵雨：75Hz 低频柔和气压脉冲 + 180Hz 窄带低通噪声（90ms，不炸耳） */
    private fun synthesizeThunderPulse(): ShortArray {
        val dur = 0.090
        val n = (SAMPLE_RATE * dur).roundToInt()
        val raw = DoubleArray(n)
        val rng = Mulberry32(9917)
        var lp = 0.0
        val alpha = 2.0 * PI * 180.0 / SAMPLE_RATE
        for (i in 0 until n) {
            val t = i.toDouble() / SAMPLE_RATE
            val white = rng.nextDouble() * 2.0 - 1.0
            lp += alpha * (white - lp)
            val sub = 0.72 * exp(-t / 0.028) * sin(2.0 * PI * 75.0 * t)
            val rumble = 0.42 * exp(-t / 0.032) * lp
            raw[i] = sub + rumble
        }
        return masterPcm(raw, dur, 0.006, 0.024, 0.55)
    }

    /** 刷新完成：极轻两音上行机械复位确认音（1046.5Hz -> 1568Hz，40ms） */
    private fun synthesizeRefreshComplete(): ShortArray {
        val dur = 0.040
        val n = (SAMPLE_RATE * dur).roundToInt()
        val raw = DoubleArray(n)
        for (i in 0 until n) {
            val t = i.toDouble() / SAMPLE_RATE
            val s1 = 0.55 * exp(-t / 0.006) * sin(2.0 * PI * 1046.5 * t)
            val t2 = t - 0.016
            val s2 = if (t2 >= 0.0) 0.62 * exp(-t2 / 0.0065) * sin(2.0 * PI * 1567.98 * t2) else 0.0
            raw[i] = s1 + s2
        }
        return masterPcm(raw, dur, 0.0005, 0.008, 0.46)
    }

    private fun wrapWavHeader(pcm: ShortArray, sampleRate: Int): ByteArray {
        val dataSize = pcm.size * 2
        val byteRate = sampleRate * 2
        val header = ByteBuffer.allocate(44).order(ByteOrder.LITTLE_ENDIAN).apply {
            put("RIFF".toByteArray(Charsets.US_ASCII))
            putInt(36 + dataSize)
            put("WAVE".toByteArray(Charsets.US_ASCII))
            put("fmt ".toByteArray(Charsets.US_ASCII))
            putInt(16)
            putShort(1)
            putShort(1)
            putInt(sampleRate)
            putInt(byteRate)
            putShort(2)
            putShort(16)
            put("data".toByteArray(Charsets.US_ASCII))
            putInt(dataSize)
        }.array()

        val pcmBytes = ByteBuffer.allocate(dataSize).order(ByteOrder.LITTLE_ENDIAN).apply {
            for (s in pcm) putShort(s)
        }.array()

        return ByteArrayOutputStream(44 + dataSize).apply {
            write(header)
            write(pcmBytes)
        }.toByteArray()
    }

    companion object {
        private const val SAMPLE_RATE = 48_000
    }
}
