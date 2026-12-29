package app.fogwalk

import app.fogwalk.geo.Grid
import app.fogwalk.ui.map.OwlMotion
import org.junit.Assert.*
import org.junit.Test

class OwlMotionTest {
    private fun sample(now: Long, speed: Float? = null, bearing: Float? = null,
                       lat: Double = 52.0, lon: Double = 45.0, gps: Boolean = true,
                       cached: Boolean = false, accuracy: Float = 5f) =
        OwlMotion.Sample(lat, lon, accuracy, now, now * 1_000_000, bearing, speed, gps, cached)

    @Test fun eightDirectionsMirrorThree() {
        val rows = listOf(0,1,2,3,4,3,2,1)
        for (i in 0..7) {
            val p = OwlMotion.direction(i * 45f, 2)
            assertEquals(rows[i], p.row); assertEquals(i > 4, p.mirror); assertEquals(2, p.frame)
        }
        assertEquals(0, OwlMotion.direction(359f, 0).row)
        assertEquals(1, OwlMotion.direction(22.5f, 0).row)
        assertTrue(OwlMotion.direction(-90f, 0).mirror)
    }

    @Test fun walkingFramesStopAndExpire() {
        val m = OwlMotion()
        val f = sample(1000, 1.2f, 0f)
        assertEquals(1, m.pose(f, 1000, 0f).frame)
        assertEquals(2, m.pose(f, 1230, 0f).frame)
        assertEquals(1, m.pose(f, 1460, 0f).frame)
        val rotated = m.pose(f, 1500, 90f)
        assertEquals(2, rotated.row); assertFalse(rotated.mirror)
        val stopped = sample(2000, 0f, 270f)
        assertEquals(OwlMotion.Pose(0, 0, false), m.pose(stopped, 2000, 0f))
        val restarting = sample(3000, 0.8f, 180f)
        assertEquals(1, m.pose(restarting, 3000, 0f).frame)
        assertEquals(0, m.pose(restarting, 8001, 0f).frame)
    }

    @Test fun cachedNetworkInaccurateOrVehicleAreIdle() {
        for (f in listOf(sample(1000, 1f, 90f, cached=true),
            sample(1000, 1f, 90f, gps=false),
            sample(1000, 1f, 90f, accuracy=50f),
            sample(1000, 13f, 90f))) {
            assertEquals(0, OwlMotion().pose(f, 1000, 0f).frame)
        }
        assertEquals(0, OwlMotion().pose(sample(1000, 1f, 90f), 6001, 0f).frame)
    }

    @Test fun missingSpeedUsesMovementBeyondNoise() {
        val m = OwlMotion()
        val f = sample(1000)
        assertEquals(0, m.pose(f, 1000, 0f).frame)
        val jitter = Grid.offset(f.lat, f.lon, 1.0, 90.0)
        assertEquals(0, m.pose(sample(2000, lat=jitter.first, lon=jitter.second), 2000, 0f).frame)
        val moved = Grid.offset(jitter.first, jitter.second, 5.0, 270.0)
        val p = m.pose(sample(5000, lat=moved.first, lon=moved.second), 5000, 0f)
        assertTrue(p.mirror); assertEquals(2, p.row); assertEquals(1, p.frame)
    }
}
