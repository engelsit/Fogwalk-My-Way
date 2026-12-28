package app.fogwalk

import android.app.Application
import android.os.SystemClock
import app.fogwalk.explore.WalkMode
import kotlinx.coroutines.async
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import android.content.Context
import app.fogwalk.data.DemoSeed
import app.fogwalk.data.FogDatabase
import app.fogwalk.data.SettingsStore
import app.fogwalk.domain.FogStore
import app.fogwalk.explore.Explorer
import app.fogwalk.explore.HealthSteps
import app.fogwalk.explore.LocationFeed
import app.fogwalk.explore.StepCounter
import app.fogwalk.notify.Alarms
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import org.osmdroid.config.Configuration
import java.io.File
import java.time.LocalDate
import java.time.ZoneId

class AppContainer(context: Context) {
    val db = FogDatabase.create(context)
    val settings = SettingsStore(context)
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    val fog = FogStore()
    val mode = WalkMode()
    val explorer = Explorer(db, settings, fog, scope, mode, requestWalk = {
        scope.launch(Dispatchers.Main) {
            android.widget.Toast.makeText(context, R.string.walk_required, android.widget.Toast.LENGTH_SHORT).show()
        }
    })
    val steps = StepCounter(context.applicationContext, explorer)
    val feed = LocationFeed(context.applicationContext, explorer) { steps.setActive(it) }
    val health = HealthSteps(context.applicationContext)

    private val persistence = Mutex()
    private var resumeLegacy = false
    var pendingStart: String? = null
    val initialized = scope.async(Dispatchers.Main.immediate) {
        val s = settings.now()
        mode.initialize(s.walkOnly, s.allowApproximate)
        resumeLegacy = !s.walkOnly && s.walking
        explorer.healthCounts = s.healthFrom >= 0
    }

    fun takeResume(): Boolean = resumeLegacy.also { resumeLegacy = false }

    fun setWalkOnly(only: Boolean) = change(only, mode.state.value.walking)
    fun setWalking(walking: Boolean) = change(mode.state.value.only, walking)

    fun setAllowApproximate(allow: Boolean) = change(mode.state.value.only, mode.state.value.walking, allow)

    /** Revoke the old ticket on the main thread before any asynchronous preference writes. */
    private fun change(only: Boolean, walking: Boolean, allow: Boolean = mode.window.allowApproximate) {
        resumeLegacy = false
        val old = mode.state.value
        if (old.window.allowApproximate != allow || old.only != only || (only && old.walking != walking)) steps.finishWindow()
        mode.change(only, walking, SystemClock.elapsedRealtimeNanos(), System.currentTimeMillis(), allow)
        val next = mode.state.value
        if (next == old) return
        if (next.window !== old.window) {
            explorer.boundary(next.window)
            steps.refresh()
            if (old.window.allowApproximate != allow && android.os.Build.VERSION.SDK_INT >= 31) feed.restart()
        }
        // Never allow an older asynchronous start write to overtake a stop.
        scope.launch(Dispatchers.Main.immediate) {
            persistence.withLock {
                withContext(Dispatchers.IO) {
                    settings.update { it.copy(walkOnly = only, walking = !only && walking, allowApproximate = allow) }
                }
            }
        }
    }

    /**
     * Brings the steps over from Health Connect, when they come from there: the last days' totals and
     * the walks of those days. Health Connect keeps them itself, so reading now and then is enough.
     */
    suspend fun syncHealth() {
        initialized.await()
        val window = mode.window
        if (!window.allowed) return
        val from = settings.now().healthFrom
        if (from < 0) return
        val today = LocalDate.now()
        if (window.restricted) {
            val end = System.currentTimeMillis()
            val dayStart = today.atStartOfDay(ZoneId.systemDefault()).toInstant().toEpochMilli()
            val total = health.between(maxOf(dayStart, window.sinceMillis), end) ?: return
            explorer.walkHealth(window, today.toEpochDay(), total, end)
            return
        }
        val start = maxOf(LocalDate.ofEpochDay(from), today.minusDays(HEALTH_DAYS))
        val days = health.days(start, today) ?: return
        val since = start.atStartOfDay(ZoneId.systemDefault()).toInstant().toEpochMilli()
        val walks = mutableMapOf<Long, Long>()
        for (w in explorer.walksSince(since)) walks[w.id] = health.between(maxOf(w.start, since), w.end) ?: return
        explorer.healthSteps(window, days, walks)
    }

    private companion object {
        /** How far back Health Connect is read: a watch may hand over a few days at once. */
        const val HEALTH_DAYS = 6L
    }

    /** True while an activity is on screen; walk pings stay quiet then. */
    @Volatile
    var visible = false
}

class FogwalkApp : Application() {
    lateinit var container: AppContainer
        private set

    override fun onCreate() {
        super.onCreate()
        container = AppContainer(this)
        Alarms.ensureChannels(this)
        // Tiles come from openstreetmap.org, whose policy asks for an app-specific user agent.
        Configuration.getInstance().apply {
            userAgentValue = "Fogwalk/${BuildConfig.VERSION_NAME} (${BuildConfig.APPLICATION_ID})"
            osmdroidBasePath = File(cacheDir, "osmdroid")
            osmdroidTileCache = File(cacheDir, "osmdroid/tiles")
            tileFileSystemCacheMaxBytes = 300L * 1024 * 1024
            tileFileSystemCacheTrimBytes = 250L * 1024 * 1024
        }
        // The pedometer follows its switch in the settings.
        container.scope.launch(Dispatchers.Main) {
            container.settings.settings.map { it.steps }.distinctUntilChanged().collect { container.steps.setEnabled(it) }
        }
        container.scope.launch {
            container.settings.settings.map { it.healthFrom >= 0 }.distinctUntilChanged().collect { container.explorer.healthCounts = it }
        }
        container.scope.launch {
            container.initialized.await()
            if (BuildConfig.DEMO) DemoSeed.seedIfEmpty(this@FogwalkApp, container.db, container.settings)
            container.explorer.load()
            if (BuildConfig.DEMO) {
                // The demo's monuments go on lands charted enough, so the fog must be read in first.
                container.explorer.awaitReady()
                DemoSeed.ventures(container.db, container.settings, container.fog)
                container.explorer.refreshMonuments()
            }
            if (BuildConfig.DEMO && DemoSeed.here.first != 0.0) {
                container.explorer.submit(app.fogwalk.explore.Fix(DemoSeed.here.first, DemoSeed.here.second, 6f, System.currentTimeMillis(), bearing = 40f, simulated = true))
            }
            // Re-arm on every start: OEM task killers (HyperOS & co.) silently drop alarms.
            Alarms.reschedule(this@FogwalkApp)
        }
    }
}

val Context.container: AppContainer get() = (applicationContext as FogwalkApp).container
