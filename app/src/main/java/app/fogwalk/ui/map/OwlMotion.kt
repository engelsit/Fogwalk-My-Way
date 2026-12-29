package app.fogwalk.ui.map

import app.fogwalk.geo.Grid
import kotlin.math.floor
import kotlin.math.max

/** A purely visual companion animation. It does not affect exploration, distance or rewards. */
internal class OwlMotion {
    data class Sample(
        val lat: Double, val lon: Double, val accuracy: Float,
        val time: Long, val elapsedNanos: Long, val bearing: Float?,
        val speed: Float?, val gps: Boolean, val cached: Boolean,
    )
    data class Pose(val row: Int, val frame: Int, val mirror: Boolean)

    private var last: Sample? = null
    private var lastObserved = 0L
    private var movingSince = 0L
    private var moving = false
    private var bearing = 180f

    fun pose(s: Sample, now: Long, mapTurn: Float): Pose {
        val previous = last
        val fresh = previous == null || s.time != previous.time || s.elapsedNanos != previous.elapsedNanos
        if (fresh) {
            val age = if (s.elapsedNanos > 0L) now - s.elapsedNanos / 1_000_000L else 0L
            val valid = s.gps && !s.cached && s.time > 0L && s.accuracy.isFinite() &&
                s.accuracy in 0f..35f && age in 0L..STALE_MS &&
                s.lat.isFinite() && s.lon.isFinite()
            val dt = if (previous == null) 0.0
                else if (s.elapsedNanos > 0L && previous.elapsedNanos > 0L)
                    (s.elapsedNanos - previous.elapsedNanos) / 1e9
                else (s.time - previous.time) / 1000.0
            val leg = if (valid && previous != null && previous.gps && !previous.cached &&
                previous.accuracy in 0f..35f && dt in 0.25..10.0)
                Grid.distance(previous.lat, previous.lon, s.lat, s.lon) else 0.0
            val threshold = max(2.0, ((previous?.accuracy ?: s.accuracy) + s.accuracy) * 0.35)
            val fromLeg = leg >= threshold && dt > 0.0 && leg / dt in 0.4..5.5
            val speed = s.speed?.takeIf { it.isFinite() && it >= 0f }
            val nextMoving = valid && if (speed != null)
                speed in (if (moving) 0.25f else 0.45f)..5.5f
            else fromLeg
            if (nextMoving) {
                val reported = s.bearing?.takeIf { it.isFinite() }
                if (reported != null) bearing = reported
                else if (fromLeg && previous != null)
                    bearing = Grid.bearing(previous.lat, previous.lon, s.lat, s.lon).toFloat()
                if (!moving) movingSince = now
            }
            moving = nextMoving
            last = s
            lastObserved = now
        }
        if (now - lastObserved > STALE_MS) moving = false
        val frame = if (moving) 1 + ((now - movingSince).coerceAtLeast(0L) / 230L % 2L).toInt() else 0
        return direction(bearing + mapTurn, frame)
    }

    companion object {
        const val STALE_MS = 5000L

        /** N, NE, E, SE, S are painted; SW/W/NW reuse their mirrored counterparts. */
        fun direction(heading: Float, frame: Int): Pose {
            val normalized = ((heading % 360f) + 360f) % 360f
            val octant = floor((normalized + 22.5f) / 45f).toInt() % 8
            return Pose(if (octant <= 4) octant else 8 - octant, frame, octant > 4)
        }
    }
}
