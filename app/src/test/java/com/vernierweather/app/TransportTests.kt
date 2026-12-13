package com.vernierweather.app

import com.vernierweather.app.core.feedback.DialPhysicsController
import com.vernierweather.app.core.optics.DisplayCadence
import com.vernierweather.app.core.optics.WeatherForcing
import com.vernierweather.app.core.optics.WeatherPrecipitationKind as Kind
import com.vernierweather.app.core.optics.WeatherTransport
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

class TransportTests {
    private val initial = WeatherForcing.of(1.0, Kind.HEAVY_RAIN, 0.95)
    private val reversed = WeatherForcing.of(-1.0, Kind.SNOW, 0.41)

    @Test fun integratedDisplacementNeverReprojectsElapsedTime() {
        val held = WeatherTransport(initial).step(3600.0, initial)
        assertEquals(3600.0, held.east, 1e-8)
        assertEquals(held, held.step(0.0, reversed))
        val next = held.step(1.0 / 60, reversed)
        assertTrue(next.east > held.east && next.east <= held.east + 1.0 / 60)
        assertTrue(next.down > held.down && next.down < held.down + 0.03)
        assertTrue(next.flow.wind < 1.0 && next.flow.wind > 0)
        assertTrue(next.flow.rain > 0 && next.flow.snow > 0)
        assertEquals(1.0, next.flow.snow + next.flow.rain, 1e-10)
        assertTrue(next.step(0.55, reversed).flow.wind < -0.8)
    }

    @Test fun transportIsInvariantToFramePartitionAndReversesFromItsCurrentPose() {
        val a = WeatherTransport(initial).step(0.6, reversed).step(0.4, initial)
        for (fps in listOf(20, 30, 60, 90, 120)) {
            var b = WeatherTransport(initial)
            repeat(fps * 3 / 5) { b = b.step(1.0 / fps, reversed) }
            repeat(fps * 2 / 5) { b = b.step(1.0 / fps, initial) }
            assertEquals(a.east, b.east, 1e-9)
            assertEquals(a.down, b.down, 1e-9)
            assertEquals(a.flow.wind, b.flow.wind, 1e-9)
            assertEquals(a.flow.snow, b.flow.snow, 1e-9)
        }
    }

    @Test fun sleetIsMixedCalmIsStillAndNoDataCannotContaminateTheClock() {
        val mixed = WeatherForcing.of(Double.NaN, Kind.SLEET, Double.POSITIVE_INFINITY)
        assertEquals(0.0, mixed.wind, 0.0)
        assertTrue(mixed.rain > 0 && mixed.snow > 0)
        assertEquals(1.0, mixed.rain + mixed.snow, 1e-9)
        val a = WeatherTransport(mixed)
        assertEquals(a, a.step(Double.NaN, initial))
        assertEquals(a, a.step(-1.0, reversed))
        val dry = WeatherForcing.of(0.0, Kind.NONE, 1.0)
        val still = a.step(12.0, dry)
        assertEquals(0.0, still.east, 0.0)
        assertTrue(still.flow.rain + still.flow.snow < 1e-6)
        assertTrue(WeatherForcing.of(0.5, Kind.DRIZZLE, 0.28).speed < initial.speed)
    }

    @Test fun cadenceKeepsFractionalVsyncRemaindersAndNeverCatchesUpWithABurst() {
        for (hz in listOf(60, 90, 120, 144)) for (target in listOf(20, 30, 60)) {
            val gate = DisplayCadence(1_000_000_000L / target)
            val updates = (0..2*hz).count { gate.elapsed(1_000_000_000L + it * 1_000_000_000L / hz) > 0 }
            assertEquals("$hz to $target", 2 * target, updates)
            assertTrue(gate.elapsed(33_000_000_000L) <= 0.0501)
            assertEquals(0.0, gate.elapsed(33_001_000_000L), 0.0)
        }
    }

    @Test fun boundedFlickCannotJumpTwoHoursAndStoppingCancelsMomentum() {
        val c = DialPhysicsController({ 0 }, { 48 }, { 6 }, { it / 24 }, { _, _ -> }, { _, _ -> })
        val owner = c.beginPress()
        c.updateDragRaw(23.0f, 1_000_000_000L, owner)
        c.updateDragRaw(23.38f, 1_016_000_000L, owner)
        assertEquals(24, c.releaseTarget(1_020_000_000L))
        assertEquals(23, c.releaseTarget(1_180_000_000L))
        c.beginPress()
        c.updateDragRaw(0.0f, 1_200_000_000L, owner)
        assertEquals(23.38f, c.visualVal, 0.0001f)
    }
}
