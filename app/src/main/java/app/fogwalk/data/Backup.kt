package app.fogwalk.data

import androidx.room.withTransaction
import app.fogwalk.domain.Relics
import app.fogwalk.domain.Shards
import org.json.JSONArray
import org.json.JSONObject

/** The whole explored world as one JSON file, to move to a new phone or keep safe. */
object Backup {
    private const val LEGACY = "fogwalkWalkModeMagicV1"
    private const val EXTRA = "fogwalkWalkModeMagicV2"
    private val portraits = Relics.inSet(Relics.MAGIC).associateBy { it.id }

    // Standard ledger credits keep a v1 reader's wallet intact even after spending.
    // Avoid star: references, which would open a dialog for a set it doesn't know.
    private val portable = buildMap {
        put("set:magic", "wm:award:0")
        for (i in 1..Relics.MAX_STARS) put(Relics.starRef(Relics.MAGIC, i), "wm:award:$i")
    }
    private val internal = portable.entries.associate { (ref, alias) -> alias to ref }
    private const val COPY = "wm:copy:"

    private fun entry(ref: String, at: Long, coins: Int, xp: Int) = JSONObject()
        .put("ref", ref).put("at", at).put("coins", coins).put("xp", xp)

    // Snapshot the chest, its receipts and the rest of the world together.
    suspend fun export(db: FogDatabase, s: Settings? = null): String = db.withTransaction {
        exportSnapshot(db, s)
    }

    private suspend fun exportSnapshot(db: FogDatabase, s: Settings?): String {
        val dao = db.dao()
        val o = JSONObject()
        o.put("app", "fogwalk")
        o.put("version", 1)
        // Cells are the bulk; first-seen times are dropped to keep the file small.
        o.put("cells", JSONArray().apply { dao.cellIds().forEach { put(it) } })
        o.put("days", JSONArray().apply {
            dao.days().forEach { d ->
                put(JSONObject().put("day", d.day).put("cells", d.cells).put("meters", d.meters).put("caches", d.caches)
                    .put("rare", d.rare).put("beacon", d.beacon).put("night", d.night).put("dawn", d.dawn).put("steps", d.steps))
            }
        })
        // The base v1 file keeps every opened chest, its location, coins and XP.
        // Old readers see an ordinary find with no relic and skip the extension.
        val cards = JSONObject()
        val ledger = JSONArray()
        o.put("finds", JSONArray().apply {
            dao.finds().forEach { f ->
                val portrait = portraits[f.relic]
                val magic = portrait != null
                if (portrait != null) {
                    cards.put(f.key, JSONObject().put("id", f.relic).put("duplicate", f.duplicate))
                    if (f.duplicate) {
                        val ref = Shards.tag(COPY + f.key, Shards.per(portrait.rarity))
                        ledger.put(entry(ref, f.at, 0, 0))
                    }
                }
                put(JSONObject().put("key", f.key).put("at", f.at).put("rarity", f.rarity).put("relic", if (magic) "" else f.relic)
                    .put("duplicate", !magic && f.duplicate).put("coins", f.coins).put("xp", f.xp).put("lat", f.lat).put("lon", f.lon))
            }
        })
        dao.ledger().forEach { e -> ledger.put(entry(portable[e.ref] ?: e.ref, e.at, e.coins, e.xp)) }
        o.put("ledger", ledger)
        if (cards.length() > 0) o.put(EXTRA, JSONObject().put("cards", cards))
        // Journeys with their routes as flat lat, lon pairs.
        o.put("walks", JSONArray().apply {
            dao.walks().forEach { w ->
                val route = JSONArray()
                dao.waypoints(w.id).forEach { p -> route.put(round(p.lat)).put(round(p.lon)) }
                put(JSONObject().put("start", w.start).put("end", w.end).put("meters", w.meters).put("cells", w.cells)
                    .put("caches", w.caches).put("steps", w.steps).put("lat", w.lat).put("lon", w.lon).put("route", route))
            }
        })
        // What was bought and earned to keep (#22): fog styles, gear, wards, altars and where monuments stand.
        if (s != null) o.put("kit", JSONObject()
            .put("owned", JSONArray(s.owned.toList())).put("fog", s.fog).put("fogDensity", s.fogDensity.toDouble()).put("companion", s.companion)
            .put("gear", JSONObject().apply { s.gear.forEach { (k, v) -> put(k, v) } })
            .put("bond", JSONObject().apply { s.bond.forEach { (k, v) -> put(k, v) } })
            .put("shields", s.shields).put("shielded", JSONArray(s.shielded.toList())).put("altars", s.altars)
            .put("ring", JSONArray().apply { s.ring.forEach { (la, lo) -> put(la).put(lo) } })
            .put("sites", JSONArray(s.sites.map { (k, v) -> app.fogwalk.domain.Monuments.encode(k, v) }))
            .put("looks", JSONObject().apply { s.looks.forEach { (k, v) -> put(k, v) } })
            .put("bag", JSONObject().apply { s.bag.forEach { (k, v) -> put(k, v) } })
            .put("luck", s.luck)
            .put("marks", JSONArray(s.marks.map { it.encode() })))
        return o.toString()
    }

    /** The kit of a backup laid over [mine]: more is kept, never less, on either side. */
    fun mergeKit(mine: Settings, kit: JSONObject): Settings {
        val owned = kit.optJSONArray("owned")?.let { a -> (0 until a.length()).map { a.getString(it) } }.orEmpty()
        val gear = kit.optJSONObject("gear")?.let { g -> g.keys().asSequence().associateWith { g.getInt(it) } }.orEmpty()
        val bond = kit.optJSONObject("bond")?.let { b -> b.keys().asSequence().associateWith { b.getDouble(it) } }.orEmpty()
        val shielded = kit.optJSONArray("shielded")?.let { a -> (0 until a.length()).map { a.getLong(it) } }.orEmpty()
        val ring = kit.optJSONArray("ring")?.let { a -> (0 until a.length() / 2).map { a.getDouble(it * 2) to a.getDouble(it * 2 + 1) } }.orEmpty()
        val sites = kit.optJSONArray("sites")?.let { a -> (0 until a.length()).mapNotNull { app.fogwalk.domain.Monuments.decode(a.getString(it)) } }.orEmpty().toMap()
        val looks = kit.optJSONObject("looks")?.let { l -> l.keys().asSequence().associateWith { l.getString(it) } }.orEmpty()
        val bag = kit.optJSONObject("bag")?.let { b -> b.keys().asSequence().associateWith { b.getInt(it) } }.orEmpty()
        val marks = kit.optJSONArray("marks")?.let { a -> (0 until a.length()).mapNotNull { app.fogwalk.domain.Mark.decode(a.getString(it)) } }.orEmpty()
        val fog = kit.optString("fog")
        val untouched = mine.fog == Settings().fog
        return mine.copy(
            owned = mine.owned + owned,
            fog = if (untouched && fog.isNotEmpty() && fog in mine.owned + owned) fog else mine.fog,
            fogDensity = if (untouched && kit.has("fogDensity")) kit.getDouble("fogDensity").toFloat() else mine.fogDensity,
            gear = (mine.gear.keys + gear.keys).associateWith { maxOf(mine.gear[it] ?: 0, gear[it] ?: 0) },
            bond = (mine.bond.keys + bond.keys).associateWith { maxOf(mine.bond[it] ?: 0.0, bond[it] ?: 0.0) },
            shields = maxOf(mine.shields, kit.optInt("shields")),
            shielded = mine.shielded + shielded,
            altars = maxOf(mine.altars, kit.optInt("altars")),
            ring = mine.ring.ifEmpty { ring },
            sites = sites + mine.sites,
            // Looks worn come along only where nothing was chosen here yet, and only ones owned.
            looks = looks.filterKeys { it !in mine.looks }.filter { (k, v) ->
                app.fogwalk.domain.Looks.all.any { l -> l.kind.prefix == k && l.id == v && app.fogwalk.domain.Looks.owns(l, mine.owned + owned) }
            } + mine.looks,
            bag = (mine.bag.keys + bag.keys).associateWith { maxOf(mine.bag[it] ?: 0, bag[it] ?: 0) },
            luck = maxOf(mine.luck, kit.optInt("luck")),
            marks = (mine.marks + marks).distinctBy { it.id }.sortedBy { it.id },
            companion = kit.optString("companion").takeIf { pal ->
                mine.companion == Settings().companion && pal.isNotEmpty() && app.fogwalk.domain.Companions.key(pal) in mine.owned + owned
            } ?: mine.companion,
        )
    }

    private fun round(v: Double) = Math.round(v * 1e6) / 1e6

    /** Merges a backup into what is already there; nothing is lost on either side. */
    suspend fun import(db: FogDatabase, text: String, settings: SettingsStore? = null) {
        val o = JSONObject(text)
        require(o.optString("app") == "fogwalk")
        // Backups before 1.9 carry no kit.
        o.optJSONObject("kit")?.let { kit -> settings?.update { mergeKit(it, kit) } }
        val dao = db.dao()
        db.withTransaction {
            val cells = o.getJSONArray("cells")
            val now = System.currentTimeMillis()
            (0 until cells.length()).chunked(5000).forEach { chunk -> dao.insertCells(chunk.map { Cell(cells.getLong(it), now) }) }
            val days = o.getJSONArray("days")
            for (i in 0 until days.length()) {
                val d = days.getJSONObject(i)
                val mine = dao.day(d.getLong("day"))
                val theirs = Day(
                    d.getLong("day"), d.getInt("cells"), d.getDouble("meters"), d.getInt("caches"),
                    d.getInt("rare"), d.getBoolean("beacon"), d.getInt("night"), d.getInt("dawn"), d.optInt("steps"),
                )
                dao.upsertDay(
                    if (mine == null) theirs else Day(
                        theirs.day, maxOf(mine.cells, theirs.cells), maxOf(mine.meters, theirs.meters), maxOf(mine.caches, theirs.caches),
                        maxOf(mine.rare, theirs.rare), mine.beacon || theirs.beacon, maxOf(mine.night, theirs.night), maxOf(mine.dawn, theirs.dawn),
                        maxOf(mine.steps, theirs.steps),
                    )
                )
            }
            val extra = o.optJSONObject(EXTRA) ?: o.optJSONObject(LEGACY)
            val cards = extra?.optJSONObject("cards")
            val finds = o.getJSONArray("finds")
            for (i in 0 until finds.length()) {
                val f = finds.getJSONObject(i)
                val key = f.getString("key")
                val card = cards?.optJSONObject(key)
                val id = card?.optString("id")?.takeIf { it in portraits && f.getString("relic").isEmpty() }
                val duplicate = if (id != null) card.optBoolean("duplicate") else f.getBoolean("duplicate")
                val inserted = dao.insertFind(
                    Find(
                        f.getString("key"), f.getLong("at"), f.getInt("rarity"), id ?: f.getString("relic"), duplicate,
                        f.getInt("coins"), f.getInt("xp"), f.getDouble("lat"), f.getDouble("lon"), seen = true,
                    )
                )
                if (inserted == -1L && id != null) dao.restorePortrait(key, f.getLong("at"), id, duplicate)
            }
            val ledger = o.getJSONArray("ledger")
            extra?.optJSONArray("ledger")?.let { bonuses ->
                for (j in 0 until bonuses.length()) {
                    val bonus = bonuses.getJSONObject(j)
                    if (bonus.optString("ref") in portable) ledger.put(bonus)
                }
            }
            for (i in 0 until ledger.length()) {
                val e = ledger.getJSONObject(i)
                val ref = e.getString("ref")
                dao.grant(Entry(internal[ref] ?: ref, e.getLong("at"), e.getInt("coins"), e.getInt("xp")))
            }
            // A plain re-export has no cards, so the credit must remain with its
            // placeholder. When a full backup restores that card, it supplies the
            // shards itself. Never count the same copy in both places.
            dao.dropRedundantCopyCredits()
            // Backups from 1.0 have no journeys.
            val walks = o.optJSONArray("walks") ?: JSONArray()
            for (i in 0 until walks.length()) {
                val w = walks.getJSONObject(i)
                val start = w.getLong("start")
                if (dao.walkAt(start) != null) continue
                val end = w.getLong("end")
                val id = dao.insertWalk(
                    Walk(
                        start = start, end = end, meters = w.getDouble("meters"), cells = w.getInt("cells"),
                        caches = w.getInt("caches"), steps = w.optInt("steps"), lat = w.getDouble("lat"), lon = w.getDouble("lon"),
                    )
                )
                val route = w.optJSONArray("route") ?: continue
                val n = route.length() / 2
                dao.insertWaypoints(List(n) { j ->
                    Waypoint(walk = id, at = start + (end - start) * j / maxOf(1, n - 1), lat = route.getDouble(j * 2), lon = route.getDouble(j * 2 + 1))
                })
            }
        }
    }
}
