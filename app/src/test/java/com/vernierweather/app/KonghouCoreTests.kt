package com.vernierweather.app

import com.vernierweather.app.core.feedback.DialFeedbackEvent
import com.vernierweather.app.core.feedback.DialPhysicsController
import com.vernierweather.app.core.feedback.dialDegreesAt
import com.vernierweather.app.core.feedback.dialHourAxis
import androidx.compose.runtime.MonotonicFrameClock
import com.vernierweather.app.core.matrix.DotMatrixWeatherEngine
import com.vernierweather.app.core.matrix.WeatherVisualParams
import com.vernierweather.app.domain.model.WeatherGlyphType
import com.vernierweather.app.domain.model.WindUnit
import com.vernierweather.app.domain.model.WmoWeatherMapper
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class KonghouCoreTests {
    @Test
    fun systemMotionOffCommitsTheAnchorWithoutRequestingAFrame() {
        val c = DialPhysicsController(
            minIndex = { 0 }, maxIndex = { 48 }, nowAnchorIndex = { 6 },
            dayOffsetOf = { it / 24 }, onDetentCommit = { _, _ -> }, onFeedback = { _, _ -> }
        )
        val disabled = object : androidx.compose.ui.MotionDurationScale {
            override val scaleFactor = 0f
        }
        runBlocking(disabled) { c.animateToTarget(6, motionEnabled = true) }
        assertEquals(6, c.detent)
        assertEquals(6f, c.visualVal, 0f)
    }

    @Test
    fun rainTrailStaysParallelToVelocityOnRotationAndWindReversal() {
        for ((width, height) in listOf(390f to 844f, 1024f to 600f, 300f to 300f)) {
            for (slope in listOf(-0.23f, 0f, 0.23f)) {
                val dx = com.vernierweather.app.ui.components.rainTrailOffset(20f, slope, width, height)
                assertEquals(slope * width / height, dx / 20f, 0.00001f)
            }
        }
    }

    @Test
    fun navigationFadeIsBoundedMonotonicAndCompleteBeforeRemovingHandle() {
        val alpha = (0..1000).map { com.vernierweather.app.ui.components.navigationOptionAlpha(it / 1000f) }
        assertEquals(0f, alpha[530], 0f)
        assertEquals(1f, alpha[860], 0.00001f)
        assertTrue(alpha.all { it in 0f..1f })
        assertTrue(alpha.zipWithNext().all { (a, b) -> b >= a && b - a < 0.005f })
    }


    @Test
    fun shortSnapsPublishAtEveryDisplayPulseWithoutRoundingHoles() {
        for (hz in listOf(60, 90, 120)) {
            val controller = DialPhysicsController(
                minIndex = { 0 }, maxIndex = { 48 }, nowAnchorIndex = { 6 },
                dayOffsetOf = { it / 24 }, onDetentCommit = { _, _ -> }, onFeedback = { _, _ -> }
            )
            val positions = mutableListOf<Float>()
            var count = 0L
            val clock = object : MonotonicFrameClock {
                override suspend fun <R> withFrameNanos(onFrame: (Long) -> R): R {
                    if (count > 0) positions.add(controller.visualVal)
                    return onFrame(1_000_000_000L + count++ * 1_000_000_000L / hz)
                }
            }
            runBlocking(clock) { controller.animateToTarget(8, motionEnabled = true) }
            positions.add(controller.visualVal)
            assertEquals(8f, positions.last(), 0f)
            assertTrue("$hz Hz: $positions", positions.zipWithNext().all { (a, b) -> b > a && b <= 8f })
        }
    }

    @Test
    fun resumeAfterShowingTheStaticTargetDoesNotReturnToPreviousGlyph() {
        val engine = DotMatrixWeatherEngine()
        val sun = WeatherVisualParams(type = WeatherGlyphType.CLEAR_DAY)
        val snow = WeatherVisualParams(type = WeatherGlyphType.SNOW)
        engine.setWeatherType(sun.type, 1, false)
        engine.evaluateFrame(sun, 0f, true)
        engine.setWeatherType(snow.type, 1, true)
        engine.evaluateFrame(snow, 0.2f, false)
        engine.evaluateFrame(snow, 0.2f, true)
        val reference = DotMatrixWeatherEngine()
        reference.setWeatherType(snow.type, 1, false)
        reference.evaluateFrame(snow, 0.2f, true)
        assertTrue(reference.currentL.contentEquals(engine.currentL))
    }

    @Test
    fun criticalThermalsFreezeTheAtmosphere() {
        for (status in 4..6) {
            val budget = com.vernierweather.app.core.optics.AtmosphereScheduler.computeFrameBudget(
                com.vernierweather.app.core.optics.AtmosphereDemand.STORM, status, false, false
            )
            assertTrue(budget.isFrozen)
        }
    }

    @Test
    fun dotMatrixEngineGeneratesDistinctFieldsForAll12WeatherTypes() {
        val engine = DotMatrixWeatherEngine()
        assertTrue("Expected >800 LED dots", engine.count > 800)

        val means = mutableMapOf<WeatherGlyphType, Float>()
        for (type in WeatherGlyphType.entries) {
            engine.setWeatherType(type, flowDir = 1, animate = false)
            engine.evaluateFrame(WeatherVisualParams(type = type, windSpeedKmh = 20f), timeSec = 1.2f, motionEnabled = true)
            val sum = engine.currentL.sum()
            assertTrue("Weather $type should illuminate LEDs", sum > 5f)
            means[type] = sum / engine.count
        }
        // 校验晴间多云与阴天具有明显区分度
        assertTrue(means[WeatherGlyphType.PARTLY_CLOUDY_DAY] != means[WeatherGlyphType.OVERCAST])
    }

    @Test
    fun dialPhysicsRespectsHysteresisAndMidnightEvent() {
        val events = mutableListOf<DialFeedbackEvent>()
        val controller = DialPhysicsController(
            minIndex = { 0 },
            maxIndex = { 48 },
            nowAnchorIndex = { 6 },
            dayOffsetOf = { idx -> if (idx >= 24) 1 else 0 },
            onDetentCommit = { _, _ -> },
            onFeedback = { ev, _ -> events.add(ev) }
        )
        controller.syncTo(23)
        controller.beginPress()
        // 微抖 23.51 不应立刻误触发跨格（迟滞阈值 0.56）
        controller.updateDragRaw(23.51f, 1_000_000_000L)
        assertEquals(23, controller.detent)
        // 明确越过 23.60 触发跨午夜事件
        controller.updateDragRaw(23.65f, 1_050_000_000L)
        assertEquals(24, controller.detent)
        assertTrue(events.contains(DialFeedbackEvent.MIDNIGHT_CROSS))

        // 关闭动效时，点「此刻」仍应触发一次归位反馈。
        events.clear()
        runBlocking { controller.animateToTarget(6, motionEnabled = false) }
        assertEquals(6, controller.detent)
        assertEquals(listOf(DialFeedbackEvent.NOW_ANCHOR), events)
    }

    @Test
    fun needleKeepsItsTrackAcrossMidnightAndRepeatedLocalHour() {
        val midnight = dialHourAxis(listOf(23, 0, 1))
        assertEquals(352.5f, dialDegreesAt(midnight, 0.5f), 0.001f)
        assertEquals(360f, dialDegreesAt(midnight, 1f), 0.001f)
        assertEquals(367.5f, dialDegreesAt(midnight, 1.5f), 0.001f)
        val repeated = dialHourAxis(listOf(0, 1, 1, 2))
        assertEquals(15f, dialDegreesAt(repeated, 1.5f), 0.001f)
    }

    @Test
    fun touchDuringAnOlderSnapKeepsTheNewNeedlePosition() {
        val controller = DialPhysicsController(
            minIndex = { 0 }, maxIndex = { 48 }, nowAnchorIndex = { 6 },
            dayOffsetOf = { it / 24 }, onDetentCommit = { _, _ -> }, onFeedback = { _, _ -> },
            initialIndex = 8
        )
        assertEquals(8f, controller.visualVal, 0f)
        var frame = 0
        val clock = object : MonotonicFrameClock {
            override suspend fun <R> withFrameNanos(onFrame: (Long) -> R): R {
                frame++
                if (frame == 2) {
                    controller.beginPress()
                    controller.updateDragRaw(9.25f, 2_000_000_000L)
                }
                return onFrame(2_000_000_000L + frame * 16_666_667L)
            }
        }
        runBlocking(clock) { controller.animateToTarget(21, motionEnabled = true) }
        assertTrue(controller.isEngaged)
        assertEquals(9.25f, controller.visualVal, 0.001f)
    }

    @Test
    fun cancelledTapePressDoesNotEndANewerDrag() {
        val controller = DialPhysicsController(
            minIndex = { 0 }, maxIndex = { 48 }, nowAnchorIndex = { 6 },
            dayOffsetOf = { it / 24 }, onDetentCommit = { _, _ -> }, onFeedback = { _, _ -> },
            initialIndex = 8
        )
        val old = controller.beginPress()
        val active = controller.beginPress()
        controller.updateDragRaw(9.2f, 1_000_000_000L)
        controller.cancelPress(old)
        assertTrue(controller.isEngaged)
        assertEquals(9.2f, controller.visualVal, 0.001f)

        controller.cancelPress(active)
        assertEquals(false, controller.isEngaged)
        assertEquals(9f, controller.visualVal, 0.001f)
    }

    @Test
    fun wmoMapperFormatsChineseCopyCleanly() {
        assertEquals("晴间多云", WmoWeatherMapper.toChineseShortName(2, isDay = true))
        assertEquals("多云夜", WmoWeatherMapper.toChineseShortName(2, isDay = false))
        assertEquals("东南风 2 级", WmoWeatherMapper.formatWind(9.0, 135, WindUnit.BEAUFORT))
    }

    @Test
    fun noFalseCrosswindWhenLookingAlongNorthSouthAxis() {
        fun frame(degrees: Float): FloatArray {
            val matrix = DotMatrixWeatherEngine()
            val input = WeatherVisualParams(type = WeatherGlyphType.HEAVY_RAIN, windSpeedKmh = 40f, windDirDeg = degrees)
            matrix.setWeatherType(input.type, 1, false)
            matrix.evaluateFrame(input, 1.04f, true)
            return matrix.currentL
        }
        val north = frame(0f)
        val south = frame(180f)
        assertTrue(north.indices.all { kotlin.math.abs(north[it] - south[it]) < 1e-5 })
        assertTrue(!frame(90f).contentEquals(frame(270f)))
    }

    @Test
    fun jitterAndRetargetingCannotPoisonTheMatrix() {
        val matrix = DotMatrixWeatherEngine()
        for (kind in WeatherGlyphType.entries) {
            val input = WeatherVisualParams(kind, Float.NaN, Float.POSITIVE_INFINITY, Float.NaN, Float.NaN)
            matrix.setWeatherType(kind, 1, true)
            matrix.advance(0.05f, input, true)
            matrix.evaluateFrame(input, 0.37f, true)
            assertTrue("nonfinite LED: $kind", matrix.currentL.all { it.isFinite() && it in 0f..1f })
        }
    }

    @Test
    fun sampleRateMustNotChangeReleaseMomentum() {
        fun drag(hz: Int): Float {
            val c = DialPhysicsController({ 0 }, { 48 }, { 6 }, { it / 24 }, { _, _ -> }, { _, _ -> })
            c.beginPress()
            for (i in 0..hz/30) c.updateDragRaw(10f + 9f * i / hz, 1_000_000_000L + i * 1_000_000_000L / hz)
            return c.currentVelocity
        }
        assertEquals(drag(60), drag(120), 0.005f)
        assertEquals(drag(60), drag(90), 0.005f)
    }

    @Test
    fun incrementsAfterCancelledPressDoNotAffectPosition() {
        val c = DialPhysicsController({ 0 }, { 48 }, { 6 }, { it / 24 }, { _, _ -> }, { _, _ -> })
        val ownership = c.beginPress()
        c.updateDragRaw(9.1f, 1_000_000_000L)
        c.cancelPress(ownership)
        c.updateDragRaw(17.7f, 1_018_000_000L)
        assertEquals(9f, c.visualVal, 0f)
        assertEquals(9, c.detent)
    }

    @Test
    fun noMicroDetentReplayedOnTouchingBoundary() {
        val feedback = mutableListOf<DialFeedbackEvent>()
        val c = DialPhysicsController({ 0 }, { 48 }, { 6 }, { it / 24 }, { _, _ -> }, { e, _ -> feedback += e })
        c.beginPress()
        c.updateDragRaw(-1.5f, 1_000_000_000L)
        c.updateDragRaw(-4f, 1_034_000_000L)
        c.updateDragRaw(-1f, 1_069_000_000L)
        assertEquals(listOf(DialFeedbackEvent.PRESS_DOWN, DialFeedbackEvent.BOUNDARY_STOP), feedback)
    }
}
