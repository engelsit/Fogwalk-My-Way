package app.fogwalk

import android.Manifest
import android.app.Service
import android.os.Looper
import android.os.SystemClock
import app.fogwalk.data.Backup
import app.fogwalk.domain.Caches
import app.fogwalk.domain.ShrineDay
import app.fogwalk.explore.Bought
import app.fogwalk.explore.ExploreService
import app.fogwalk.explore.Fix
import app.fogwalk.geo.Grid
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowSystemClock
import java.time.Duration
import java.time.LocalDate

/** App code against actual Room and DataStore, simulated Android 36 and artificial GPS fixes. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], application = FogwalkApp::class)
class WalkIntegrationTest {
    @Test
    @Config(application = android.app.Application::class)
    fun bothImportersReadSameMagicBackup() {
        val db = app.fogwalk.data.FogDatabase.create(RuntimeEnvironment.getApplication())
        io {
            val dao = db.dao()
            val ids = listOf("nstkoshka","angelgoroda","engelsitus","sergino","angelgoroda","fog_horn")
            ids.forEachIndexed { i,id ->
                dao.insertFind(app.fogwalk.data.Find("c:1:$i",1700000000000L+i,0,id,i==4,15,12,51.5,46.0,true))
            }
            listOf("set:magic","star:magic:1","set:maps").forEachIndexed { i,ref ->
                dao.grant(app.fogwalk.data.Entry(ref,1700000000010L+i,100,100))
            }
            val mark = app.fogwalk.domain.Mark(125L, 51.52, 46.01, 2, "Волга | мост")
            val prefs = app.fogwalk.data.Settings(marks = listOf(mark))
            val saved = Backup.export(db, prefs)
            val kit = JSONObject(saved).getJSONObject("kit")
            val stock = app.fogwalk.data.OriginalBackup.mergeKit(app.fogwalk.data.Settings(), kit)
            assertEquals(listOf(mark), stock.marks)
            val stockKit = JSONObject(app.fogwalk.data.OriginalBackup.export(db, stock)).getJSONObject("kit")
            assertEquals(listOf(mark), Backup.mergeKit(prefs, stockKit).marks)
            assertEquals(listOf(mark), Backup.mergeKit(app.fogwalk.data.Settings(), stockKit).marks)
            val original = dao.finds()
            val ledger = dao.ledger()
            db.clearAllTables()
            app.fogwalk.data.OriginalBackup.import(db,saved)
            assertEquals(original.map { if(it.relic=="fog_horn") it else it.copy(relic="", duplicate=false) },dao.finds())
            assertEquals(listOf("set:maps"),dao.ledger().map { it.ref }.filterNot { it.startsWith("wm:") })
            assertEquals(app.fogwalk.domain.Wallet.coins(original,ledger),app.fogwalk.domain.Wallet.coins(dao.finds(),dao.ledger()))
            assertEquals(app.fogwalk.domain.Shards.of(original,ledger),app.fogwalk.domain.Shards.of(dao.finds(),dao.ledger()))
            assertFalse(dao.ledger().any { it.ref.contains("magic") })
            val plain = app.fogwalk.data.OriginalBackup.export(db)
            assertFalse(plain.contains("magic"))
            db.clearAllTables()
            Backup.import(db,plain)
            repeat(2) { Backup.import(db,saved) }
            assertEquals(original,dao.finds())
            assertEquals(ledger.toSet(),dao.ledger().toSet())
            db.clearAllTables()
            Backup.import(db,saved)
            assertEquals(original,dao.finds())
            assertEquals(ledger.toSet(),dao.ledger().toSet())
        }
        db.close()
    }
    // Keep running the main looper throughout all asynchronous operations, including preferences.
    private fun <T> io(action: suspend () -> T): T = runBlocking {
        val task = async(Dispatchers.IO) { action() }
        val deadline = System.nanoTime() + 60_000_000_000L
        while (!task.isCompleted) {
            shadowOf(Looper.getMainLooper()).idle()
            check(System.nanoTime() < deadline) { "Timed out waiting for app work" }
            Thread.sleep(3)
        }
        task.await()
    }

    /** Test fixture exported by the unmodified v1.16.0 code from the original emulator database. */
    @Test
    @Config(application = android.app.Application::class)
    fun originalReleaseBackupRoundTrip() {
        val ctx = RuntimeEnvironment.getApplication()
        val db = app.fogwalk.data.FogDatabase.create(ctx)
        val settings = app.fogwalk.data.SettingsStore(ctx)
        val json = checkNotNull(javaClass.getResourceAsStream("/fogwalk-1.16.0.json"))
            .bufferedReader().use { it.readText() }
        io {
            Backup.import(db, json, settings)
            val dao = db.dao()
            assertEquals(9, dao.cellCount())
            assertEquals(9, dao.days().single().cells)
            assertEquals(1, dao.walks().single().caches)
            val found = dao.finds().single()
            assertEquals("fog_horn", found.relic)
            assertEquals(100, found.xp)
            assertEquals(102, found.coins)
            assertTrue(settings.now().walkOnly)
            val check = Backup.export(db, settings.now())
            val expected = JSONObject(json)
            expected.getJSONObject("kit").put("marks", org.json.JSONArray())
            assertEquals(expected.toString(), JSONObject(check).toString())
            Backup.import(db, json, settings)
            assertEquals(check, Backup.export(db, settings.now()))
        }
        db.close()
    }

    @Test fun previewWalkStopRestartLegacyAndMerge() {
        val app = RuntimeEnvironment.getApplication() as FogwalkApp
        val c = app.container
        val x = c.explorer
        val dao = c.db.dao()
        shadowOf(app).grantPermissions(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION)
        io { c.initialized.await(); x.awaitReady() }
        val day = LocalDate.now().toEpochDay()
        val chest = Caches.near(51.533, 46.03, 1400.0, Caches.week(day)).first()
        val a = chest.lat
        val b = chest.lon
        var time = System.currentTimeMillis() - 150_000
        fun fix(lat: Double, speed: Float = 1.4f): Fix {
            ShadowSystemClock.advanceBy(Duration.ofSeconds(12))
            time += 12_000
            return Fix(lat, b, 3f, time, speed = speed, elapsedNanos = SystemClock.elapsedRealtimeNanos())
        }
        fun submit(point: Fix) {
            val job = x.submit(point)
            io { job.join() }
            assertFalse(job.isCancelled)
        }
        fun snapshot() = io { Backup.export(c.db, c.settings.now()) }
        val first = fix(a)
        val before = snapshot()
        val prefs = io { c.settings.now() }
        assertTrue(prefs.walkOnly)
        submit(first)
        assertEquals(a, x.live.value.fix!!.lat, 1e-8)
        submit(fix(a + 0.00015))
        assertTrue(x.live.value.fix!!.lat > a)
        assertEquals(before, snapshot())
        assertEquals(prefs, io { c.settings.now() })
        assertEquals(0, c.fog.size)
        assertNotEquals(Bought.OK, io { x.hook(chest) })
        io { c.settings.update { it.copy(shrines = ShrineDay(day)) } }
        c.feed.acquire()
        ExploreService.start(app)
        val start = shadowOf(app).nextStartedService
        assertNotNull(start)
        val controller = Robolectric.buildService(ExploreService::class.java).create()
        val service = controller.get()
        assertEquals(Service.START_STICKY, service.onStartCommand(start, 0, 1))
        assertTrue(c.mode.state.value.walking)
        val firstWindow = c.mode.window
        submit(first)
        submit(fix(a).copy(cached = true))
        submit(fix(a, 21f))
        assertEquals(0, io { dao.cellCount() })
        assertTrue(io { dao.finds().isEmpty() })
        submit(fix(a))
        assertTrue(Grid.cell(a, b) in c.fog)
        assertTrue(io { dao.finds().any { it.key == chest.key && it.xp > 0 } })
        c.feed.release() // Activity no longer holds the receiver
        submit(fix(a + 0.00016))
        submit(fix(a + 0.00032))
        val w1 = io { dao.walks().single() }
        assertTrue(w1.meters in 10.0..45.0)
        assertTrue(io { dao.waypoints(w1.id).size >= 2 })
        assertTrue(io { dao.days().single().caches > 0 })
        c.feed.acquire()
        val entered = CompletableDeferred<Unit>()
        val unblock = CompletableDeferred<Unit>()
        val busy = c.scope.async { x.reward { entered.complete(Unit); unblock.await() } }
        io { entered.await() }
        val queued = x.submit(fix(a + 0.00048))
        service.onStartCommand(ExploreService.stopIntent(app), 0, 2)
        assertFalse(c.mode.window.allowed)
        assertNull(x.live.value.walk)
        assertTrue(x.live.value.trail.isEmpty())
        controller.destroy()
        val afterStop = snapshot()
        val far = a + 0.006
        val outside = fix(far)
        val preview = x.submit(outside)
        unblock.complete(Unit)
        io { busy.await(); queued.join(); preview.join() }
        assertEquals(far, x.live.value.fix!!.lat, 1e-8)
        x.addSteps(firstWindow, 1000, time)
        io { x.walkHealth(firstWindow, day, 9000L, time) }
        assertEquals(afterStop, snapshot())
        assertFalse(Grid.cell(far, b) in c.fog)
        val restarted = Robolectric.buildService(ExploreService::class.java).create()
        restarted.get().onStartCommand(null, 0, 3)
        assertFalse(c.mode.window.allowed)
        restarted.get().onStartCommand(start, 0, 4)
        assertFalse(c.mode.window.allowed)
        restarted.destroy()
        c.setWalking(true)
        submit(outside)
        assertFalse(Grid.cell(far, b) in c.fog)
        submit(fix(far))
        val w2 = io { dao.walks().last() }
        assertNotEquals(w1.id, w2.id)
        assertEquals(0.0, w2.meters, 0.0)
        assertTrue(io { dao.waypoints(w2.id).isEmpty() })
        assertFalse(Grid.cell(a + 0.003, b) in c.fog)
        assertTrue(Grid.cell(far, b) in c.fog)
        submit(fix(far + 0.00016))
        assertTrue(io { dao.waypoints(w2.id).all { it.lat >= far - 0.00001 } })
        val second = c.mode.window
        x.healthCounts = true
        io { repeat(2) { x.walkHealth(second, day, 23, time) } }
        assertEquals(23, io { dao.days().single().steps })
        c.setWalking(false)
        submit(fix(far + 0.001))
        io { x.walkHealth(second, day, 4000, time) }
        assertEquals(23, io { dao.days().single().steps })
        val count = io { dao.cellCount() }
        c.setWalkOnly(false)
        submit(fix(far + 0.002))
        assertTrue(io { dao.cellCount() > count })
        assertFalse(c.mode.state.value.walking)
        c.setWalkOnly(true)
        submit(fix(far + 0.009))
        val kept = snapshot()
        val fixture = """{"app":"fogwalk","version":1,"cells":[${Grid.cell(52.0, 45.0)}],"days":[{"day":19000,"cells":1,"meters":42.5,"caches":1,"rare":0,"beacon":false,"night":0,"dawn":0,"steps":54}],"finds":[{"key":"legacy","at":1641600000000,"rarity":0,"relic":"","duplicate":false,"coins":13,"xp":15,"lat":52.0,"lon":45.0}],"ledger":[{"ref":"legacy-reward","at":1641600000000,"coins":15,"xp":5}],"walks":[{"start":1641600000000,"end":1641600060000,"meters":42.5,"cells":1,"caches":1,"steps":54,"lat":52.0,"lon":45.0,"route":[52.0,45.0,52.0003,45.0]}],"kit":{"gear":{"boots":2},"owned":["mist"],"luck":1}}"""
        io { x.importBackup(fixture) }
        val merged = snapshot()
        io { x.importBackup(fixture) }
        assertEquals(merged, snapshot())
        io {
            assertEquals(JSONObject(kept).getJSONArray("cells").length() + 1, dao.cellCount())
            assertTrue(dao.finds().any { it.key == chest.key })
            assertTrue(dao.finds().any { it.key == "legacy" })
            assertEquals(w1, dao.walks().first { it.id == w1.id })
            assertEquals(2, dao.waypoints(dao.walkAt(1641600000000)!!).size)
            assertEquals(2, c.settings.now().gear["boots"])
            assertTrue(c.settings.now().walkOnly)
        }
        assertNull(x.live.value.walk)
        assertEquals("fogwalk", JSONObject(merged).getString("app"))
        assertFalse(merged.contains("walkOnly"))
        c.feed.release()
    }

    @Test fun lowAccuracyChestFogAndPortrait() {
        val c = (RuntimeEnvironment.getApplication() as FogwalkApp).container
        val x = c.explorer
        val dao = c.db.dao()
        io { c.initialized.await(); x.awaitReady() }
        val initial = io { c.settings.now() }
        val day = LocalDate.now().toEpochDay()
        val week = Caches.week(day)
        val pool = app.fogwalk.domain.Relics.openOn(day, 51.5)
        val chests = Caches.near(51.533, 46.03, 24000.0, week)
        val first = chests.first {
            Caches.open(it, emptySet(), pool).relic?.id == "nstkoshka" &&
                Caches.near(it.lat, it.lon, 100.0, week).size == 1
        }
        val second = chests.first {
            Grid.distance(it.lat, it.lon, first.lat, first.lon) in 2000.0..3000.0 &&
                Caches.near(it.lat, it.lon, 100.0, week).size == 1
        }
        fun point(chest: app.fogwalk.domain.Cache = first, gps: Boolean = false, accuracy: Float = 1800f): Fix {
            ShadowSystemClock.advanceBy(Duration.ofSeconds(6))
            return Fix(chest.lat, chest.lon, accuracy, System.currentTimeMillis(), gps = gps,
                elapsedNanos = SystemClock.elapsedRealtimeNanos())
        }
        fun send(f: Fix) {
            val job = x.submit(f)
            io { job.join() }
            assertFalse(job.isCancelled)
        }
        fun snapshot() = io { Backup.export(c.db, c.settings.now()) }
        fun persisted(allow: Boolean) = io {
            kotlinx.coroutines.withTimeout(5000) {
                c.settings.settings.first { it.allowApproximate == allow }
            }
        }
        try {
            io { c.settings.update { it.copy(shrines = ShrineDay(day)) } }
            c.setWalkOnly(true)
            c.setAllowApproximate(false)
            c.setWalking(true)
            send(point())
            send(point(gps = true, accuracy = 75f))
            assertTrue(x.live.value.weak)
            assertEquals(0, io { dao.cellCount() })
            assertTrue(io { dao.finds().isEmpty() })
            val delayed = point()
            c.setAllowApproximate(true)
            persisted(true)
            assertTrue(c.mode.state.value.walking)
            send(delayed)
            send(point().copy(cached = true))
            send(point().copy(speed = 20f))
            assertTrue(x.live.value.tooFast)
            assertTrue(io { dao.finds().isEmpty() })
            assertEquals(0, io { dao.cellCount() })
            val fresh = point()
            send(fresh)
            send(fresh)
            send(point())
            assertTrue(x.live.value.weak)
            assertFalse(x.live.value.tooFast)
            assertEquals(1800f, x.live.value.fix!!.accuracy, 0f)
            assertTrue(Grid.cell(first.lat, first.lon) in c.fog)
            assertFalse(Grid.cell(first.lat + 0.003, first.lon) in c.fog)
            assertEquals("nstkoshka", io { dao.finds().single().relic })
            assertNotNull(x.landHere())
            val original = snapshot()
            val entered = CompletableDeferred<Unit>()
            val unlock = CompletableDeferred<Unit>()
            val busy = c.scope.async { x.reward { entered.complete(Unit); unlock.await() } }
            io { entered.await() }
            val queued = x.submit(point(second))
            c.setAllowApproximate(false)
            unlock.complete(Unit)
            io { busy.await(); queued.join() }
            persisted(false)
            send(point(second))
            assertNull(x.landHere())
            assertEquals(original, snapshot())
            c.setWalking(false)
            c.setAllowApproximate(true)
            persisted(true)
            val preview = point(second, true, 160f)
            send(preview)
            assertEquals(original, snapshot())
            c.setWalking(true)
            send(preview)
            assertEquals(original, snapshot())
            send(point(second, true, 160f))
            assertTrue(Grid.cell(second.lat, second.lon) in c.fog)
            assertTrue(io { dao.finds().any { it.key == second.key } })
            assertTrue(io { dao.walks().all { it.meters == 0.0 } })
            assertFalse(Grid.cell((first.lat + second.lat)/2, (first.lon + second.lon)/2) in c.fog)
            c.setWalking(false)
            val stopped = snapshot()
            send(point().copy(lat = first.lat + .01))
            assertEquals(stopped, snapshot())
        } finally {
            c.setWalking(false)
            c.setAllowApproximate(false)
            persisted(false)
            io { c.settings.update { initial } }
        }
    }

    @Test fun previewDefersGiftsAndGoldenKeyWorksOnce() {
        val c = (RuntimeEnvironment.getApplication() as FogwalkApp).container
        val x = c.explorer
        val dao = c.db.dao()
        val key = "c:100:50:50:0"
        val gift = app.fogwalk.domain.Levels.giftRef(10, app.fogwalk.domain.Levels.gift(10)!!)
        io {
            c.initialized.await()
            x.awaitReady()
            c.settings.update { it.copy(levelSeen = 10, seenBadges = emptySet(), bag = mapOf("key" to 2)) }
            dao.insertFind(app.fogwalk.data.Find(key, System.currentTimeMillis(), 0, "nstkoshka", false, 15, 12, 51.5, 46.0, false))
            assertEquals(Bought.OK, x.keyChest(key))
            assertNotEquals(Bought.OK, x.keyChest(key))
            assertFalse(dao.ledger().any { it.ref == gift })
            assertEquals(1, c.settings.now().bag["key"])
        }
        c.setWalking(true)
        io {
            x.awaitReady()
            assertNotEquals(Bought.OK, x.keyChest(key))
            assertEquals(1, c.settings.now().bag["key"])
            val find = dao.finds().single { it.key == key }
            assertEquals(30, find.coins)
            assertEquals(24, find.xp)
            assertEquals("nstkoshka", find.relic)
            assertEquals("level=${c.settings.now().levelSeen} seen=${c.settings.now().seenBadges} ledger=${dao.ledger()}", 1, dao.ledger().count { it.ref == gift })
        }
        c.setWalking(false)
        c.setWalking(true)
        io {
            x.reward { x.claimLevels(10) }
            assertEquals("level=${c.settings.now().levelSeen} seen=${c.settings.now().seenBadges} ledger=${dao.ledger()}", 1, dao.ledger().count { it.ref == gift })
        }
        c.setWalking(false)
    }
}
