package app.fogwalk

import app.fogwalk.domain.*
import org.junit.Assert.*
import org.junit.Test

class MagicTest {
    @Test fun weightsForEachMonthAndHemisphere() {
        for (m in 1..12) for (lat in listOf(55.0, -55.0)) {
            val open = Relics.openOn(java.time.LocalDate.of(2026,m,1).toEpochDay(), lat)
            for (tier in Rarity.entries) {
                val groups = Relics.pool(tier,open).groupBy { it.id }
                assertEquals(1,groups.values.count { it.first().set == Relics.MAGIC })
                for (items in groups.values) {
                    val set = items.first().set
                    assertEquals(when {
                        set == Relics.MAGIC -> 33
                        Relics.isMonthly(set) -> 30
                        else -> 10
                    },items.sumOf { Relics.tickets(it) })
                }
            }
        }
    }

    @Test fun portraitsCanDropAndComplete() {
        val ids = Relics.inSet(Relics.MAGIC).map { it.id }.toSet()
        assertEquals(setOf("nstkoshka","angelgoroda","engelsitus","sergino"),ids)
        val open = setOf("winter","dec")
        val results = mutableSetOf<String>()
        for (tier in Rarity.entries) repeat(600) { i ->
            Caches.open(Cache("c:2:$i:0:1",51.5,46.0,tier),emptySet(),open).relic?.let {results.add(it.id)}
        }
        assertTrue(results.containsAll(ids))
        assertEquals(listOf(Relics.MAGIC),Relics.completeSets(ids))
        assertEquals(1,Relics.setStars(Relics.MAGIC,ids.associateWith {2}))
    }

    @Test fun allOriginalAndNewRelicsRemainObtainableWithoutChangingChestTiers() {
        val allIds = mutableSetOf<String>()
        var count = 0
        var drops = 0
        for (m in 1..12) for (lat in listOf(51.5, -51.5)) {
            val day = java.time.LocalDate.of(2026, m, 14).toEpochDay()
            val week = Caches.week(day)
            val open = Relics.openOn(day,lat)
            val active = Relics.all.filter { !Relics.isTimed(it.set) || it.set in open }
            val got = mutableSetOf<String>()
            val owned = active.map { it.id }.toSet()
            for (cache in Caches.near(lat, 46.0, 24500.0, week)) {
                count++
                val loot = Caches.open(cache, emptySet(), open)
                // Original v1.16.0 cache test up to the point where a specific relic is picked.
                val rnd = kotlin.random.Random(cache.key.hashCode().toLong() * 31 + 7)
                val event = WeekEvents.of(week)
                val base = cache.rarity.coins + rnd.nextInt(cache.rarity.coins / 2 + 1)
                val gold = if (event == WeekEvent.GOLD_RUSH) (base * WeekEvents.GOLD_FACTOR).toInt() else base
                val chance = cache.rarity.relicChance * if (event == WeekEvent.CURIOS) WeekEvents.RELIC_FACTOR else 1.0
                assertEquals(gold, loot.coins)
                assertEquals(cache.rarity.xp, loot.xp)
                assertEquals(Caches.gift(cache), loot.item)
                if (rnd.nextDouble() >= chance) {
                    assertNull(loot.relic)
                    continue
                }
                val tier = if (cache.rarity.ordinal > 0 && rnd.nextDouble() < 0.3) cache.rarity.ordinal - 1 else cache.rarity.ordinal
                val relic = checkNotNull(loot.relic)
                assertEquals(tier, relic.rarity.ordinal)
                assertFalse(loot.duplicate)
                val dupe = Caches.open(cache, owned, open)
                assertTrue(dupe.duplicate)
                assertEquals(gold + Relics.dupeCoins(checkNotNull(dupe.relic)), dupe.coins)
                got += relic.id
                drops++
            }
            assertEquals(owned, got)
            allIds += got
        }
        assertEquals(148, allIds.size)
        println("generated=" + count + " drops=" + drops + " reachable=" + allIds.size)
    }
}
