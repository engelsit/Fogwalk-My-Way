package app.fogwalk

import app.fogwalk.data.Settings
import app.fogwalk.explore.Fix
import app.fogwalk.explore.WalkMode
import org.junit.Assert.*
import org.junit.Test

class WalkModeTest {
    private val gate = WalkMode()
    private val fix = Fix(51.5, 46.0, 4f, 9000L, elapsedNanos = 100L)

    @Test fun startupDoesNotResurrectOldWalk() {
        assertTrue(Settings().walkOnly)
        gate.initialize(Settings(walking = true).walkOnly)
        assertFalse(gate.state.value.walking)
        assertFalse(gate.window.accepts(fix, 100))
    }

    @Test fun cachedDelayedFutureAndOldSamplesDoNotScore() {
        gate.change(true, true, 100, 9000)
        val window = gate.window
        assertFalse(window.accepts(fix, 101))
        assertTrue(window.accepts(fix.copy(elapsedNanos = 101), 101))
        assertFalse(window.accepts(fix.copy(elapsedNanos = 101, cached = true), 101))
        assertFalse(window.accepts(fix.copy(elapsedNanos = 99), 101))
        assertFalse(window.accepts(fix.copy(elapsedNanos = 102), 101))
        assertFalse(window.accepts(fix.copy(elapsedNanos = 101), 102 + WalkMode.MAX_AGE_NS))
    }

    @Test fun queuedInputDoesNotSurviveStopFollowedByStart() {
        val preview = gate.window
        gate.change(true, true, 100, 9000)
        val first = gate.window
        gate.change(true, false, 150, 9050)
        gate.change(true, true, 200, 9100)
        assertFalse(gate.active(preview))
        assertFalse(gate.active(first))
        assertFalse(gate.window.accepts(fix, 201))
        assertTrue(gate.window.accepts(fix.copy(elapsedNanos = 201), 201))
    }

    @Test fun nextWalkHasNoAnchorOrKalmanHistory() {
        gate.change(true, true, 100, 9000)
        gate.window.game.add(fix)
        gate.window.game.add(fix.copy(lat = 51.5002, time = 25000))
        gate.change(true, false, 200, 26000)
        gate.window.display.add(fix.copy(lat = 51.6, time = 27000))
        gate.change(true, true, 300, 29000)
        val step = gate.window.game.add(fix.copy(lat = 51.7, time = 30000))!!
        assertEquals(51.7, step.lat, 0.0000001)
        assertNull(step.from)
        assertEquals(0.0, step.meters, 0.0)
    }

    @Test fun legacyBootAndServicePreserveContinuousTracking() {
        gate.initialize(false)
        val window = gate.window
        assertTrue(window.accepts(fix.copy(cached = true), 100))
        gate.change(false, true, 110, 9010)
        gate.change(false, false, 120, 9020)
        assertSame(window, gate.window)
        gate.change(true, false, 130, 9030)
        assertFalse(gate.active(window))
        gate.change(false, false, 140, 9040)
        assertFalse(gate.window.accepts(fix, 145))
        assertTrue(gate.window.accepts(fix.copy(elapsedNanos = 143), 145))
    }

    @Test fun changingPreferenceDuringWalkInvalidatesPendingInput() {
        gate.change(true, true, 100, 9000)
        val walk = gate.window
        gate.change(false, true, 110, 9010)
        val legacy = gate.window
        assertFalse(gate.active(walk))
        gate.change(true, true, 120, 9020)
        assertFalse(gate.active(legacy))
        assertTrue(gate.state.value.walking)
        assertTrue(gate.window.allowed)
        assertFalse(gate.window.accepts(fix.copy(elapsedNanos = 120), 121))
    }
}
