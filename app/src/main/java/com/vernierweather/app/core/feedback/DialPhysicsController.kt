package com.vernierweather.app.core.feedback

import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.MotionDurationScale
import kotlin.coroutines.coroutineContext
import kotlinx.coroutines.CancellationException
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.floor
import kotlin.math.roundToInt

/**
 * 精密外圈拨盘与时间带共用物理引擎：
 * - 单一事实源：visualVal 驱动屏幕同步的渲染层（DrawScope 读取，零重组）
 * - 迟滞防抖：±0.44 施密特触发门限，杜绝整点中缝颤抖连击
 * - 真实有界多日轴：支持从今日跨午夜平滑进入明日，并在端点施加机械橡胶带阻尼（c = 0.32）
 * - 临界阻尼无过冲吸附：f(t) = 1 - (1 + (6.6 - v)t) * exp(-6.6t)，任意时刻可打断重接
 * - 触觉/声音反馈带真实角速度：onFeedback 以格/秒携带 EMA 速度，引擎据此做快慢棘轮；
 *   每 5° 微棘轮（1/3 格）补一次轻触，整点/午夜/此刻仍由 detent 主事件发出；
 *   反馈节流上限约 30Hz，不叠音不卡帧。
 */
@Stable
class DialPhysicsController(
    private val minIndex: () -> Int,
    private val maxIndex: () -> Int,
    private val nowAnchorIndex: () -> Int,
    private val dayOffsetOf: (Int) -> Int,
    private val onDetentCommit: (index: Int, flowDir: Int) -> Unit,
    private val onFeedback: (DialFeedbackEvent, Float) -> Unit,
    initialIndex: Int = 0
) {
    var visualVal by mutableFloatStateOf(0f)
        private set

    var detent by mutableIntStateOf(0)
        private set

    var isEngaged by mutableStateOf(false)
        private set

    var midnightPulse by mutableFloatStateOf(0f)
        private set

    var nowAnchorPulse by mutableFloatStateOf(0f)
        private set

    val hasActivePulse: Boolean
        get() = midnightPulse > 0f || nowAnchorPulse > 0f

    /** Current anchor for TalkBack "back to now" navigation. */
    val nowIndex: Int
        get() = nowAnchorIndex()

    /** 最近一次拖动 EMA 角速度（格/秒）；反馈回调携带的即此值。 */
    val currentVelocity: Float
        get() = velocity

    private var velocity = 0f
    private var lastStrokeNanos = 0L
    private var lastDayOffset = 0
    private var hitBoundaryOnce = false
    private var animationRevision = 0
    private var lastMicroIndex = 0
    private var lastMicroFeedbackNanos = 0L

    init {
        syncTo(initialIndex)
    }

    // A press, a sync or a newer target invalidates writes from every older caller.
    // The timeline and dial each have their own coroutine scopes.

    fun syncTo(index: Int) {
        animationRevision++
        val clamped = index.coerceIn(minIndex(), maxIndex())
        isEngaged = false
        velocity = 0f
        lastStrokeNanos = 0L
        visualVal = clamped.toFloat()
        detent = clamped
        lastDayOffset = dayOffsetOf(clamped)
        hitBoundaryOnce = false
        lastMicroIndex = microIndexOf(visualVal)
        lastMicroFeedbackNanos = 0L
    }

    fun beginPress(): Int {
        animationRevision++
        isEngaged = true
        velocity = 0f
        lastStrokeNanos = 0L
        hitBoundaryOnce = false
        lastMicroIndex = microIndexOf(visualVal)
        lastMicroFeedbackNanos = 0L
        onFeedback(DialFeedbackEvent.PRESS_DOWN, 0f)
        return animationRevision
    }

    fun cancelPress(revision: Int) {
        if (isEngaged && revision == animationRevision) syncTo(detent)
    }

    fun updateDragRaw(rawValue: Float, nowNanos: Long, owner: Int = animationRevision) {
        if (!isEngaged || owner != animationRevision || !rawValue.isFinite()) return
        val minF = minIndex().toFloat()
        val maxF = maxIndex().toFloat()

        // 橡胶带机械限位挡块（c = 0.32，最大可视越界 0.45 格）
        val bounded = when {
            rawValue < minF -> {
                if (!hitBoundaryOnce) {
                    hitBoundaryOnce = true
                    onFeedback(DialFeedbackEvent.BOUNDARY_STOP, velocity)
                }
                val over = minF - rawValue
                minF - (1f - 1f / (over * 0.32f / 0.45f + 1f)) * 0.45f
            }
            rawValue > maxF -> {
                if (!hitBoundaryOnce) {
                    hitBoundaryOnce = true
                    onFeedback(DialFeedbackEvent.BOUNDARY_STOP, velocity)
                }
                val over = rawValue - maxF
                maxF + (1f - 1f / (over * 0.32f / 0.45f + 1f)) * 0.45f
            }
            else -> {
                hitBoundaryOnce = false
                rawValue
            }
        }

        if (lastStrokeNanos != 0L && nowNanos > lastStrokeNanos) {
            // A time constant, not a fixed blend per input event. 60/90/120 Hz touch
            // sampling must not change the kinetic energy of the same stroke.
            val dt = ((nowNanos - lastStrokeNanos) / 1_000_000_000f).coerceAtLeast(0.001f)
            val v = ((bounded - visualVal) / dt).coerceIn(-28f, 28f)
            val k = 1f - exp(-dt / 0.024f)
            velocity += (v - velocity) * k
        }
        lastStrokeNanos = nowNanos
        // R09-03: threshhold publication so sub-perceptual drag movement does not
        // schedule another recomposition. Detent and velocity still use raw value.
        if (abs(bounded - visualVal) >= 0.001f) visualVal = bounded
        val detentChanged = commitDetentWithHysteresis(bounded, force = false)
        // 5° 微棘轮：每过 1/3 格补一次轻触；整点/午夜/此刻由 detent 主事件发，不重复。
        val micro = microIndexOf(bounded)
        val crossedMicro = micro != lastMicroIndex
        lastMicroIndex = micro
        if (crossedMicro && !detentChanged && !hitBoundaryOnce) {
            val gapOk = lastMicroFeedbackNanos == 0L ||
                nowNanos - lastMicroFeedbackNanos >= DIAL_FEEDBACK_MIN_GAP_NS
            if (gapOk) {
                lastMicroFeedbackNanos = nowNanos
                onFeedback(DialFeedbackEvent.TICK_NORMAL, velocity)
            }
        }
    }

    private fun microIndexOf(v: Float): Int =
        floor(v.coerceIn(minIndex().toFloat(), maxIndex().toFloat()) / DIAL_MICRO_DETENT_STEP).toInt()

    /** Only a deliberate recent flick can advance one extra detent. A hold cancels the coast. */
    internal fun releaseTarget(nowNanos: Long): Int {
        val age = nowNanos - lastStrokeNanos
        if (age !in 0L..85_000_000L || abs(velocity) <= 3f) return detent
        val lead = ((abs(velocity) - 3f) * 0.034f).coerceAtMost(0.31f) * (1f - age / 85_000_000f)
        val projected = visualVal + if (velocity > 0f) lead else -lead
        val step = when {
            velocity > 0 && projected >= detent + 0.56f -> 1
            velocity < 0 && projected <= detent - 0.56f -> -1
            else -> 0
        }
        return (detent + step).coerceIn(minIndex(), maxIndex())
    }

    suspend fun release(owner: Int, nowNanos: Long, motionEnabled: Boolean, allowCoast: Boolean) {
        if (!isEngaged || owner != animationRevision) return
        val enabled = motionEnabled && (coroutineContext[MotionDurationScale]?.scaleFactor ?: 1f) > 0f
        if (nowNanos - lastStrokeNanos !in 0L..85_000_000L) velocity = 0f
        val target = if (enabled && allowCoast) releaseTarget(nowNanos) else detent
        // Crossing an anchor during coast deserves its own hour feedback, never a second click.
        val crossing = target != detent
        animateToTarget(target, enabled, carryReleaseVelocity = true, coastCrossing = crossing)
    }

    private fun commitDetentWithHysteresis(v: Float, force: Boolean): Boolean {
        val clampedForRound = v.coerceIn(minIndex().toFloat(), maxIndex().toFloat())
        var candidate = clampedForRound.roundToInt()
        if (!force) {
            if (candidate > detent && clampedForRound < candidate - 0.44f) candidate--
            else if (candidate < detent && clampedForRound > candidate + 0.44f) candidate++
        }
        candidate = candidate.coerceIn(minIndex(), maxIndex())
        if (candidate == detent) return false

        val dir = if (candidate > detent) 1 else -1
        detent = candidate
        onDetentCommit(candidate, dir)

        dispatchDetentFeedback(candidate)
        return true
    }

    // 帧内连续位置与业务选中的小时分开更新。反馈跟随离散小时。
    private fun dispatchDetentFeedback(candidate: Int) {
        val newDay = dayOffsetOf(candidate)
        val crossedMidnight = newDay != lastDayOffset
        lastDayOffset = newDay
        when {
            candidate == nowAnchorIndex() -> {
                nowAnchorPulse = 1f
                onFeedback(DialFeedbackEvent.NOW_ANCHOR, velocity)
            }
            crossedMidnight -> {
                midnightPulse = 1f
                onFeedback(DialFeedbackEvent.MIDNIGHT_CROSS, velocity)
            }
            else -> {
                onFeedback(DialFeedbackEvent.TICK_NORMAL, velocity)
            }
        }
    }

    suspend fun animateToTarget(
        targetIndex: Int,
        motionEnabled: Boolean,
        carryReleaseVelocity: Boolean = false,
        coastCrossing: Boolean = false
    ) {
        val revision = ++animationRevision
        val clampedTarget = targetIndex.coerceIn(minIndex(), maxIndex())
        isEngaged = false
        if (clampedTarget != detent) {
            val dir = if (clampedTarget > detent) 1 else -1
            detent = clampedTarget
            onDetentCommit(clampedTarget, dir)
            if (carryReleaseVelocity && !coastCrossing) {
                lastDayOffset = dayOffsetOf(clampedTarget)
            } else {
                dispatchDetentFeedback(clampedTarget)
            }
        }

        val from = visualVal
        val to = clampedTarget.toFloat()
        val dist = abs(to - from)
        val systemScale = coroutineContext[MotionDurationScale]
        if (!motionEnabled || (systemScale?.scaleFactor ?: 1f) <= 0f || dist <= 0.002f) {
            if (to != visualVal) visualVal = to
            lastMicroIndex = microIndexOf(visualVal)
            if (carryReleaseVelocity && !coastCrossing) onFeedback(DialFeedbackEvent.RELEASE_LOCK, velocity)
            return
        }

        val releaseV = if (carryReleaseVelocity) velocity else 0f
        val durationSec = when {
            dist < 0.52f -> 0.18f
            dist < 1.5f -> 0.205f
            else -> 0.255f
        }
        val delta = to - from
        val vNorm = if (abs(delta) > 1e-4f) {
            (releaseV * durationSec / delta).coerceIn(0f, 4.8f)
        } else 0f
        val normDenom = 1f - (1f + (6.6f - vNorm)) * exp(-6.6f)

        try {
            val startNanos = withFrameNanos { it }
            while (true) {
                val nowNanos = withFrameNanos { it }
                if (revision != animationRevision) return
                val t = if ((systemScale?.scaleFactor ?: 1f) <= 0f) 1f
                    else ((nowNanos - startNanos) / 1_000_000_000f / durationSec).coerceIn(0f, 1f)
                // This one-shot 180–255 ms snap already receives display pulses.
                // A second rounded gate loses frames even at 60 Hz (16,666,666 ns).
                val u = (1f - (1f + (6.6f - vNorm) * t) * exp(-6.6f * t)) / normDenom
                val candidateVisualVal = if (t >= 1f) to else from + delta * u.coerceIn(0f, 1f)
                if (t >= 1f || abs(candidateVisualVal - visualVal) >= 0.001f) {
                    visualVal = candidateVisualVal
                }
                if (t >= 1f) break
            }
            lastMicroIndex = microIndexOf(visualVal)
            if (carryReleaseVelocity && !coastCrossing) {
                onFeedback(DialFeedbackEvent.RELEASE_LOCK, velocity)
            }
        } catch (e: CancellationException) {
            // 新触摸随时无缝打断，保留当前屏上视觉角度
            throw e
        }
    }

    fun decayMidnightPulse(dtSec: Float) {
        decayPulses(dtSec)
    }

    fun decayPulses(dtSec: Float) {
        if (midnightPulse > 0f) {
            midnightPulse = (midnightPulse - dtSec / 0.26f).coerceAtLeast(0f)
        }
        if (nowAnchorPulse > 0f) {
            nowAnchorPulse = (nowAnchorPulse - dtSec / 0.28f).coerceAtLeast(0f)
        }
    }
}

internal const val DIAL_MICRO_DETENT_STEP = 1f / 3f
internal const val DIAL_FEEDBACK_MIN_GAP_NS = 33_000_000L

fun shortestDelta(delta: Float, period: Float): Float {
    val wrapped = ((delta + period * 0.5f) % period + period) % period
    return wrapped - period * 0.5f
}

/** A civil-clock axis with no 23:00 → 00:00 discontinuity, including repeated DST hours. */
internal fun dialHourAxis(hours: List<Int>): FloatArray =
    FloatArray(hours.size).apply {
        if (isNotEmpty()) this[0] = hours[0].toFloat()
        for (index in 1 until size) {
            val advance = shortestDelta((hours[index] - hours[index - 1]).toFloat(), 24f)
            this[index] = this[index - 1] + advance
        }
    }

internal fun dialDegreesAt(axis: FloatArray, position: Float): Float {
    if (axis.isEmpty()) return 0f
    val i = position.toInt().coerceIn(0, axis.lastIndex)
    val next = (i + 1).coerceAtMost(axis.lastIndex)
    val fraction = position - i
    val hours = when {
        position < 0f || position > axis.lastIndex -> axis[i] + fraction
        else -> axis[i] + (axis[next] - axis[i]) * fraction
    }
    return hours * 15f
}
