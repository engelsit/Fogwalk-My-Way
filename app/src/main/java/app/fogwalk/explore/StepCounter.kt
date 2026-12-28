package app.fogwalk.explore

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import androidx.core.content.ContextCompat

/** Every registration starts with its own sensor baseline. Late callbacks keep their old ticket. */
class StepCounter(private val context: Context, private val explorer: Explorer) {
    private val sm = context.getSystemService(SensorManager::class.java)
    private val sensor = sm?.getDefaultSensor(Sensor.TYPE_STEP_COUNTER)
    private var active = false
    private var enabled = false
    private var listener: Reading? = null
    private val main = Handler(Looper.getMainLooper())

    private inner class Reading(val window: WalkMode.Window) : SensorEventListener {
        private var last = -1L
        private var stamp = 0L
        private var pending = 0
        private val late = Runnable { flush() }

        override fun onSensorChanged(e: SensorEvent) {
            if (listener !== this || !explorer.mode.active(window)) return
            if (window.sinceNanos > 0 && (e.timestamp <= window.sinceNanos ||
                    e.timestamp <= stamp || e.timestamp > SystemClock.elapsedRealtimeNanos())) return
            stamp = e.timestamp
            val total = e.values[0].toLong()
            if (last >= 0 && total > last) {
                window.game.stepped(System.currentTimeMillis())
                if (pending == 0) main.postDelayed(late, FLUSH_MS)
                pending += (total - last).toInt()
            }
            last = total
            if (pending >= FLUSH_STEPS) flush()
        }

        override fun onAccuracyChanged(s: Sensor?, accuracy: Int) {}

        fun flush() {
            main.removeCallbacks(late)
            if (pending > 0) explorer.addSteps(window, pending, System.currentTimeMillis())
            pending = 0
        }
    }
    val available: Boolean get() = sensor != null
    fun permitted(): Boolean = Build.VERSION.SDK_INT < 29 ||
        ContextCompat.checkSelfPermission(context, Manifest.permission.ACTIVITY_RECOGNITION) == PackageManager.PERMISSION_GRANTED
    fun setActive(on: Boolean) { active = on; refresh() }
    fun setEnabled(on: Boolean) { enabled = on; refresh() }
    fun finishWindow() = listener?.flush()

    fun refresh() {
        val window = explorer.mode.window
        val want = active && enabled && window.allowed && sensor != null && permitted()
        val old = listener
        if (old != null && want && old.window === window) return
        if (old != null) {
            listener = null
            sm?.unregisterListener(old)
            old.flush()
            old.window.game.pedometerRestarted()
        }
        if (want) {
            window.game.pedometerRestarted()
            val next = Reading(window)
            if (sm?.registerListener(next, sensor, SensorManager.SENSOR_DELAY_NORMAL, main) == true) listener = next
        }
    }
    private companion object {
        const val FLUSH_STEPS = 20
        const val FLUSH_MS = 10_000L
    }
}
