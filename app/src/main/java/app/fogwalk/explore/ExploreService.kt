package app.fogwalk.explore

import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import app.fogwalk.BuildConfig
import app.fogwalk.container
import app.fogwalk.notify.Alarms
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import java.util.UUID

/** An explicit request and a successfully promoted service open a restricted session. */
class ExploreService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var holding = false
    private var latest = 0

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        latest = startId
        val c = container
        if (intent?.action == ACTION_STOP || !c.feed.permitted()) {
            stop(this)
            return START_NOT_STICKY
        }
        try {
            ServiceCompat.startForeground(
                this, Alarms.ID_WALK, Alarms.walkNotification(this, c.explorer.live.value),
                if (Build.VERSION.SDK_INT >= 29) ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION else 0,
            )
        } catch (_: Exception) {
            stop(this)
            return START_NOT_STICKY
        }
        scope.launch {
            c.initialized.await()
            if (latest != startId) return@launch
            val token = intent?.getStringExtra(REQUEST)
            val start = if (intent == null) c.takeResume() else token != null && token == c.pendingStart
            if (!start) {
                if (!holding && c.pendingStart == null) stopSelf(startId)
                return@launch
            }
            c.pendingStart = null
            c.setWalking(true)
            if (holding) return@launch
            holding = true
            c.feed.acquire()
            launch {
                while (true) {
                    delay(10_000)
                    if (c.mode.state.value.walking) {
                        Alarms.updateWalk(this@ExploreService, c.explorer.live.value)
                        if (c.mode.window.restricted && c.explorer.healthCounts) c.syncHealth()
                    }
                }
            }
            // The torch burning out on the way (#75). Checked by the clock: a long delay stands still while the phone sleeps.
            launch {
                c.settings.settings.map { it.lanternUntil }.distinctUntilChanged().collectLatest { until ->
                    if (Alarms.awaitTorch(until) && c.mode.state.value.walking) Alarms.torchOut(this@ExploreService)
                }
            }
            launch {
                c.explorer.events.collect { e ->
                    if (c.mode.state.value.walking) Alarms.onEvent(this@ExploreService, e)
                }
            }
        }
        return START_STICKY
    }

    override fun onDestroy() {
        latest = -1
        scope.cancel()
        if (holding) {
            container.setWalking(false)
            container.feed.release()
        }
        holding = false
        super.onDestroy()
    }

    companion object {
        private val ACTION_STOP = BuildConfig.APPLICATION_ID + ".STOP_WALK"
        private const val REQUEST = "request"

        fun start(context: Context) {
            val c = context.container
            if (!c.feed.permitted() || c.pendingStart != null || c.mode.state.value.walking) return
            val token = UUID.randomUUID().toString()
            c.pendingStart = token
            try {
                ContextCompat.startForegroundService(context, Intent(context, ExploreService::class.java).putExtra(REQUEST, token))
            } catch (_: RuntimeException) {
                c.pendingStart = null
                c.setWalking(false)
            }
        }

        fun stopIntent(context: Context): Intent = Intent(context, ExploreService::class.java).setAction(ACTION_STOP)

        fun stop(context: Context) {
            val c = context.container
            c.pendingStart = null
            c.setWalking(false)
            context.stopService(Intent(context, ExploreService::class.java))
        }
    }
}
