package app.fogwalk
import android.os.Looper
import android.os.SystemClock
import app.fogwalk.data.*
import app.fogwalk.domain.*
import app.fogwalk.explore.*
import app.fogwalk.ui.GameData
import kotlinx.coroutines.*
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowSystemClock
import java.time.*

@RunWith(RobolectricTestRunner::class)
@Config(sdk=[36], application=FogwalkApp::class)
class PortraitAuditTest {
    private fun <T> io(action: suspend () -> T): T = runBlocking {
        val task = async(Dispatchers.IO) { action() }
        val deadline = System.nanoTime() + 60_000_000_000L
        while (!task.isCompleted) {
            shadowOf(Looper.getMainLooper()).idle()
            check(System.nanoTime() < deadline)
            Thread.sleep(3)
        }
        task.await()
    }
    private val app get() = RuntimeEnvironment.getApplication() as FogwalkApp
    private val c get() = app.container
    private val x get() = c.explorer
    private val dao get() = c.db.dao()
    private val day get() = LocalDate.now().toEpochDay()
    // The top-level preferencesDataStore delegate can survive across test cases in the same JVM.
    private lateinit var initial: Settings
    private fun ready() = io {
        c.initialized.await()
        x.awaitReady()
        initial = c.settings.now()
        c.settings.update { it.copy(shrines=ShrineDay(day)) }
    }

    @org.junit.After
    fun restoreTestPreferences() {
        if (::initial.isInitialized) io { c.settings.update { initial } }
    }

    private fun view() = io { GameData(c.settings.now(),dao.days(),dao.finds(),dao.ledger(),dao.walks(),dao.cellCount(),0.0,LongArray(0) to IntArray(0), System.currentTimeMillis()) }
    private fun visit(chest: Cache) {
        ShadowSystemClock.advanceBy(Duration.ofSeconds(2))
        val job=x.submit(Fix(chest.lat,chest.lon,4f,System.currentTimeMillis(),speed=0f,elapsedNanos=SystemClock.elapsedRealtimeNanos()))
        io { job.join() }; assertFalse(job.isCancelled)
    }
    @Test fun chestToRoomToJournalThenCraftAndTransfer() {
        ready()
        val open=Relics.openOn(day,51.5)
        val candidates=Caches.near(51.533,46.03,32000.0,Caches.week(day))
        val ids=Relics.inSet("magic").map { it.id }
        val keys=hashSetOf<String>()
        repeat(2) { pass ->
            for(id in ids) {
                val owned=view().relics
                val chosen=candidates.first { it.key !in keys && Caches.open(it,owned,open).relic?.id==id &&
                    Caches.near(it.lat,it.lon,85.0,Caches.week(day)).size==1 }
                keys.add(chosen.key)
                visit(chosen)
                assertFalse(view().finds.any { it.key==chosen.key })
                c.setWalking(true); visit(chosen); visit(chosen); c.setWalking(false)
                val journal=view()
                val f=journal.finds.single { it.key==chosen.key }
                assertEquals(id,f.relic); assertEquals(pass==1,f.duplicate)
                assertEquals(pass+1,journal.copies[id]); assertTrue(id in journal.relics)
                assertTrue(f.coins>0 && f.xp>0)
                println("Room find "+f.key+" "+f.relic+" duplicate="+f.duplicate)
            }
            assertEquals(pass,Relics.setStars("magic",view().copies))
            val award=view().ledger.single { it.ref=="set:magic" }
            assertEquals(600,award.coins); assertEquals(800,award.xp)
        }
        val journal=view()
        val star=journal.ledger.single { it.ref=="star:magic:1" }
        assertEquals(300,star.coins);assertEquals(400,star.xp);assertEquals(15,journal.shards)
        c.setWalking(true)
        assertEquals(Bought.OK,io { x.craft("key") })
        val cost=Workshop.cost(Workshop.recipe("key"),Caches.week(day)).first
        assertEquals(15-cost,view().shards)
        // Stress case: spend all earned gold using the game's ledger operation.
        assertTrue(io { x.buy("audit",viewCoins()) })
        c.setWalking(false)
        val snapshot=view()
        val saved=io { Backup.export(c.db,c.settings.now()) }
        assertEquals(0,snapshot.coins)
        io { c.db.clearAllTables(); OriginalBackup.import(c.db,saved) }
        val orig=view()
        println("Imported by original: gold="+orig.coins+" shards="+orig.shards+" xpLoss="+(snapshot.xp-orig.xp))
        assertTrue(orig.relics.isEmpty());assertEquals(8,orig.finds.size)
        fun checkBalance() {
            val state=view()
            assertEquals(snapshot.coins,state.coins)
            assertEquals(snapshot.xp,state.xp)
            assertEquals(snapshot.shards,state.shards)
        }
        checkBalance()
        val plain=io { OriginalBackup.export(c.db) }
        assertFalse(plain.contains("magic"))
        io { c.db.clearAllTables(); x.importBackup(plain) }
        checkBalance()
        assertTrue(view().relics.isEmpty())
        repeat(2) {
            io { x.importBackup(saved); x.importBackup(plain) }
            checkBalance()
            assertEquals(snapshot.copies,view().copies)
            assertEquals(snapshot.ledger.toSet(),view().ledger.toSet())
        }
        io { c.db.clearAllTables(); x.importBackup(saved) }
        checkBalance()
        assertEquals(snapshot.copies,view().copies)
        c.setWalking(true)
        assertEquals(0,io { x.openSatchel() })
        c.setWalking(false)
        checkBalance()
        assertEquals(snapshot.ledger.toSet(),view().ledger.toSet())
    }
    @Test fun previousVersionAndOriginalReexportInEitherOrder() {
        ready()
        // walk.2 exported ordinary chest rows and the portraits in a v1 extension.
        val old="""{"app":"fogwalk","version":1,"cells":[],"days":[],"finds":[
            {"key":"c:1:0:1:1","at":1700000000000,"rarity":1,"relic":"","duplicate":false,"coins":33,"xp":40,"lat":51.5,"lon":46.0},
            {"key":"c:1:2:1:1","at":1700000000001,"rarity":1,"relic":"","duplicate":false,"coins":68,"xp":40,"lat":51.5,"lon":46.0}],
            "ledger":[],"fogwalkWalkModeMagicV1":{"cards":{"c:1:0:1:1":{"id":"angelgoroda","duplicate":false},
            "c:1:2:1:1":{"id":"angelgoroda","duplicate":true}},"ledger":[{"ref":"set:magic","at":1700000000002,"coins":600,"xp":800}]}}"""
        io { x.importBackup(old) }
        val state=view()
        assertEquals(701,state.coins)
        assertEquals(880,state.xp)
        assertEquals(2,state.shards)
        assertEquals(2,state.copies["angelgoroda"])
        val updated=io { Backup.export(c.db) }
        val plain=io { c.db.clearAllTables(); OriginalBackup.import(c.db,updated); OriginalBackup.export(c.db) }
        for (files in listOf(listOf(plain,old,updated),listOf(old,updated,plain),listOf(updated,plain,old))) {
            io { c.db.clearAllTables(); files.forEach { x.importBackup(it) } }
            assertEquals(state.copies,view().copies)
            assertEquals(state.ledger,view().ledger)
            assertEquals(state.shards,view().shards)
            assertEquals(state.coins,view().coins)
        }
    }

    private suspend fun viewCoins()=Wallet.coins(dao.finds(),dao.ledger())
    @Test fun satchelInPreviewAndWhileWalking() {
        ready()
        for (rarity in listOf(Rarity.COMMON,Rarity.RARE)) {
            val owned=view().relics
            val km=(1..100000).first { k ->
                val f=Wayside.at(k)
                f.kind==Wayside.Kind.RELIC && f.rarity==rarity &&
                (k-9 until k).none { it>0 && Wayside.at(it).kind==Wayside.Kind.RELIC } &&
                pickRelic(rarity,owned,k*7919L+3,Relics.openOn(day,0.0)).first.set=="magic" }
            io { dao.upsertDay(Day(day,meters=km*1000.0)) }
            val waiting=view().satchel
            assertTrue(waiting.any { it.km==km })
            val walking = rarity == Rarity.RARE
            c.setWalking(walking)
            assertEquals(walking, c.mode.window.allowed)
            assertEquals(waiting.size,io { x.openSatchel() })
            assertEquals(0,io { x.openSatchel() })
            c.setWalking(false)
            val card=view().finds.single { it.key==Wayside.ref(km) }
            println("satchel at "+km+" km "+card.relic)
            assertEquals(Relics.inSet("magic").single { it.rarity==rarity }.id,card.relic)
            assertTrue(view().satchel.isEmpty())
        }
        val json=io { Backup.export(c.db) }
        val before=view()
        io { c.db.clearAllTables(); x.importBackup(json);x.importBackup(json) }
        val after=view()
        assertEquals(before.copies,after.copies);assertEquals(before.coins,after.coins);assertEquals(before.xp,after.xp);assertTrue(after.satchel.isEmpty())
    }

    @Test fun menuClaimsWithoutLocationAndAfterStop() {
        ready()
        c.setWalkOnly(true)
        c.setWalking(false)
        val week = Caches.week(day)
        val oath = Oath(week, OathGoal.METERS, 0, 3000, 100, day, 0.0)
        val earned = Day(day, cells=1500, meters=4200.0, caches=250, rare=100, beacon=true, night=900, dawn=900)
        io {
            c.settings.update { it.copy(oath=oath) }
            assertFalse(x.keepOath())
            assertEquals(0, x.claimStations())
            dao.upsertDay(earned)
        }
        val q = view().let { d -> d.quests.first { d.claimable(it) } }
        val stationCount = view().newStations.size
        assertTrue(stationCount > 0)
        val waiting = view().satchel.size
        assertTrue(waiting > 0)
        io {
            repeat(2) { x.reward { dao.grant(Entry(q.ref, System.currentTimeMillis(), q.coins, q.xp)) } }
            assertEquals(1,dao.ledger().count { it.ref == q.ref })
            assertTrue(x.keepOath())
            assertFalse(x.keepOath())
            assertEquals(1,dao.finds().count { it.key == "o:$week" })
            assertEquals(stationCount,x.claimStations())
            assertEquals(0,x.claimStations())
            assertEquals(waiting,x.openSatchel())
            assertEquals(0,x.openSatchel())
        }
        assertFalse(view().claimable(q))
        assertTrue(view().satchel.isEmpty())
        assertFalse(c.mode.window.allowed)
        c.setWalking(true)
        c.setWalking(false)
        val cache=Caches.near(51.533,46.03,1400.0,week).first()
        visit(cache)
        io {
            val gift = Bonds.giftRef(day,"cat")
            x.reward { dao.grant(Entry(gift,System.currentTimeMillis(),20,5)) }
            assertTrue(dao.ledger().any { it.ref == gift })
            assertNotEquals(Bought.OK,x.hook(cache))
            assertEquals(listOf(earned),dao.days())
            assertEquals(0,dao.cellCount())
            assertTrue(dao.walks().isEmpty())
            assertFalse(dao.finds().any { it.key == cache.key })
        }
        assertFalse(c.mode.state.value.walking)
    }
}
