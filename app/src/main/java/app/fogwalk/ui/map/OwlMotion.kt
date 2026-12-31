package app.fogwalk.ui.map

import app.fogwalk.geo.Grid
import kotlin.math.atan2
import kotlin.math.floor
import kotlin.math.roundToLong

/** Visual-only motion between the positions already admitted by the map. */
internal class OwlMotion {
    data class Pose(val row: Int, val frame: Int, val mirror: Boolean)
    data class Frame(val lat: Double, val lon: Double, val pose: Pose, val moving: Boolean)
    private data class Point(val lat: Double, val lon: Double)

    private var origin: Point? = null
    private var target: Point? = null
    private var start = 0L
    private var duration = 0L
    private var walkingSince = 0L
    private var heading = 180f

    fun reset() {
        origin = null
        target = null
        duration = 0
        heading = 180f
    }

    private fun deltaLon(a: Double, b: Double): Double = ((b - a + 540.0) % 360.0) - 180.0

    private fun position(now: Long): Point {
        val to = checkNotNull(target)
        val from = origin ?: return to
        if (duration <= 0 || now - start >= duration) return to
        val t = ((now - start).coerceAtLeast(0L).toDouble() / duration).coerceIn(0.0, 1.0)
        if (t == 0.0) return from
        // The map is in Web Mercator; interpolate its projected latitude and
        // choose the shorter longitudinal path at the date line.
        val y = Grid.my(from.lat) + (Grid.my(to.lat) - Grid.my(from.lat)) * t
        val lon = (from.lon + deltaLon(from.lon, to.lon) * t + 540.0) % 360.0 - 180.0
        return Point(Grid.lat(y), lon)
    }

    fun frame(lat: Double, lon: Double, now: Long, mapTurn: Float): Frame {
        if (lat.isFinite() && lon.isFinite() && lat in -90.0..90.0 && lon in -180.0..180.0) {
            val next = Point(lat, lon)
            if (target == null) {
                origin = next
                target = next
            } else if (next != target) {
                val wasMoving = duration > 0 && now - start < duration
                val here = position(now)
                origin = here
                target = next
                start = now
                val dx = deltaLon(here.lon, next.lon) / 360.0
                val dy = Grid.my(next.lat) - Grid.my(here.lat)
                // A screen-space compass heading, not a phone orientation
                // or GPS bearing; agrees with the path being drawn.
                val dist = Grid.distance(here.lat, here.lon, next.lat, next.lon)
                duration = if (dist < 0.001) 0 else
                    (dist * 500).roundToLong().coerceIn(MIN_MS, MAX_MS)
                if (duration > 0) {
                    heading = Math.toDegrees(atan2(dx, -dy)).toFloat()
                    if (!wasMoving) walkingSince = now
                }
            }
        }
        // Invalid inputs must not disturb an existing path.
        val p = if (target != null) position(now) else Point(0.0, 0.0)
        val walking = target != null && duration > 0 && now - start < duration
        val step = if (walking) 1 + ((now - walkingSince).coerceAtLeast(0L) / 230L % 2L).toInt() else 0
        return Frame(p.lat, p.lon, direction(heading + mapTurn, step), walking)
    }

    companion object {
        const val MIN_MS = 350L
        const val MAX_MS = 3000L

        /** N, NE, E, SE, S are painted; SW/W/NW reuse their mirrored counterparts. */
        fun direction(heading: Float, frame: Int): Pose {
            val normalized = ((heading % 360f) + 360f) % 360f
            val octant = floor((normalized + 22.5f) / 45f).toInt() % 8
            return Pose(if (octant <= 4) octant else 8 - octant, frame, octant > 4)
        }
    }
}
