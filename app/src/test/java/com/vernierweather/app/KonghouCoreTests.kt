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
}
