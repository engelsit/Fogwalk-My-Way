package app.fogwalk

import app.fogwalk.data.Settings
import app.fogwalk.explore.Fix
import app.fogwalk.explore.Track
import app.fogwalk.explore.WalkMode
import org.junit.Assert.*
import org.junit.Test

class ApproximateTest {
    private val network = Fix(51.5, 46.0, 1500f, 100_000L, gps = false, elapsedNanos = 101L)

    @Test fun strictByDefault() {
        assertFalse(Settings().allowApproximate)
        val t = Track()
        assertNull(t.add(network))
        assertNull(t.add(network.copy(gps = true, accuracy = 35.1f)))
        assertNull(t.add(network.copy(accuracy = 5f)))
        assertNotNull(t.add(network.copy(gps = true, accuracy = 35f)))
    }

    @Test fun realUncertaintyKeptWithoutExpandingJumpTolerance() {
        for (gps in listOf(false, true)) {
            val t = Track(true)
            val f = network.copy(gps = gps)
            val step = t.add(f)!!
            assertEquals(1500f, step.accuracy, 0f)
            assertNull(step.from)
            assertNull(t.add(f.copy(time = f.time + 2000, lat = f.lat + .009)))
            val next = t.add(f.copy(time = f.time + 5000))!!
            assertEquals(0.0, next.meters, 0.0)
            assertFalse(next.fast)
        }
    }

    @Test fun preciseGpsHasPriorityOverParallelTowerReadings() {
        val track = Track(true)
        track.add(network.copy(gps = true, accuracy = 4f))
        assertNull(track.add(network.copy(time = 101000L)))
        assertNotNull(track.add(network.copy(time = 106000L)))
    }

    @Test fun coarseWalkingStillCountsRealMovement() {
        val t = Track(true)
        val distance = (0..60).sumOf { n ->
            t.add(network.copy(time = network.time + 5000L * n, lat = network.lat + .00006 * n))?.meters ?: 0.0
        }
        assertTrue("distance=$distance", distance in 290.0..415.0)
    }

    @Test fun changeRevokesOldFixButKeepsSessionAndRejectsReplayedPositions() {
        val m = WalkMode()
        m.change(true, true, 10, 1000)
        val old = m.window
        old.game.add(network.copy(gps = true, accuracy = 4f))
        m.change(true, true, 100, 1100, true)
        assertFalse(m.active(old))
        assertSame(old.session, m.window.session)
        assertEquals(old.sinceMillis, m.window.sinceMillis)
        assertFalse(m.window.accepts(network.copy(elapsedNanos = 100), 102))
        assertFalse(m.window.accepts(network.copy(cached = true), 102))
        assertFalse(m.window.accepts(network, 102 + WalkMode.MAX_AGE_NS))
        assertFalse(m.window.accepts(network, 100))
        assertTrue(m.window.accepts(network, 102))
        assertNull(m.window.game.add(network)!!.from)
        val toggled = m.window
        m.change(true, false, 120, 1300)
        assertFalse(m.window.accepts(network.copy(elapsedNanos = 121), 121))
        m.change(true, true, 130, 1400)
        assertTrue(m.window.allowApproximate)
        assertNotSame(toggled.session, m.window.session)
    }

    @Test fun legacyModeCannotPlayCachedNetworkPoints() {
        val m = WalkMode()
        m.initialize(false, true)
        assertTrue(m.window.allowed)
        assertFalse(m.window.accepts(network.copy(cached = true), 105))
        assertTrue(m.window.accepts(network, 105))
        assertFalse(m.window.accepts(network, 102 + WalkMode.MAX_AGE_NS))
    }
}
