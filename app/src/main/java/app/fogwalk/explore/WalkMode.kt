package app.fogwalk.explore

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/** An immutable ticket per session. A Stop followed by a Start invalidates all queued work. */
class WalkMode {
    class Window(
        val restricted: Boolean, val allowed: Boolean, val sinceNanos: Long, val sinceMillis: Long,
        val allowApproximate: Boolean = false, val session: Any = Any(),
    ) {
        // A displayed point must never seed the next game's smoothing filter or route.
        val display = Track()
        val game = Track(allowApproximate)
        fun accepts(fix: Fix, nowNanos: Long): Boolean {
            if (!allowed) return false
            if (fix.simulated) return true // Only the project's demo/debug input.
            if (sinceNanos == 0L && !restricted && !allowApproximate) return true
            if (fix.elapsedNanos <= sinceNanos || fix.elapsedNanos > nowNanos) return false
            return (!restricted && !allowApproximate) || (!fix.cached && nowNanos - fix.elapsedNanos <= MAX_AGE_NS)
        }
    }

    data class State(val only: Boolean, val walking: Boolean, val window: Window)
    private val current = MutableStateFlow(State(true, false, Window(true, false, 0, 0)))
    val state: StateFlow<State> = current
    val window: Window get() = current.value.window

    fun initialize(only: Boolean, allowApproximate: Boolean = false) {
        current.value = State(only, false, Window(only, !only, 0, 0, allowApproximate))
    }

    /** Main thread. In legacy mode the service only changes background reception. */
    fun change(only: Boolean, walking: Boolean, nanos: Long, millis: Long, allowApproximate: Boolean = window.allowApproximate) {
        val old = current.value
        if (old.only == only && old.walking == walking && old.window.allowApproximate == allowApproximate) return
        val sameSession = old.only == only && (!only || old.walking == walking)
        // Changing accuracy invalidates queued fixes and filter history, but keeps this walk's
        // Health Connect interval and race. A stop/start always gets a different session.
        val next = when {
            !sameSession -> Window(only, !only || walking, nanos, millis, allowApproximate)
            old.window.allowApproximate == allowApproximate -> old.window
            else -> Window(only, !only || walking, nanos, old.window.sinceMillis, allowApproximate, old.window.session)
        }
        current.value = State(only, walking, next)
    }

    fun active(ticket: Window) = ticket === window && ticket.allowed

    companion object { const val MAX_AGE_NS = 30_000_000_000L }
}
