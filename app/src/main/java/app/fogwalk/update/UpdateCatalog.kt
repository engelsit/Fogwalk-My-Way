package app.fogwalk.update

import org.json.JSONObject

/** Only our fork's public, immutable-by-version update artifacts are accepted. */
data class UpdatePart(val filename: String, val size: Long)
data class UpdateOffer(val code: Int, val name: String, val size: Long, val sha256: String,
                       val filename: String, val parts: List<UpdatePart>, val changes: List<String>)

object UpdateCatalog {
    const val BASE = "https://raw.githubusercontent.com/engelsit/Fogwalk-My-Way/my-way-updates/"
    const val MAX_APK = 128L * 1024 * 1024
    const val MAX_CATALOG = 64 * 1024
    private val versionPattern = Regex("[0-9A-Za-z][0-9A-Za-z._-]{0,63}")
    private val hashPattern = Regex("[a-fA-F0-9]{64}")

    fun parse(json: String): UpdateOffer {
        require(json.toByteArray(Charsets.UTF_8).size <= MAX_CATALOG)
        val o = JSONObject(json)
        require(o.getInt("schemaVersion") == 1)
        require(o.getString("packageName") == "app.fogwalk.walkmode")
        val code = o.getLong("versionCode").also { require(it in 1..Int.MAX_VALUE.toLong()) }.toInt()
        val name = o.getString("versionName").also { require(versionPattern.matches(it)) }
        val size = o.getLong("sizeBytes").also { require(it in 1..MAX_APK) }
        val sha = o.getString("sha256").also { require(hashPattern.matches(it)) }.lowercase()
        val filename = "Fogwalk-$name.apk"
        require(o.getString("filename") == filename)
        val parts = mutableListOf<UpdatePart>()
        val p = o.optJSONArray("parts")
        if (p != null) {
            require(p.length() in 1..128)
            var sum = 0L
            for (i in 0 until p.length()) {
                val item = p.getJSONObject(i)
                val partName = "$filename.part" + (i + 1).toString().padStart(3, '0')
                require(item.getString("filename") == partName)
                val length = item.getLong("sizeBytes").also { require(it in 1..MAX_APK) }
                sum += length
                require(sum <= size)
                parts.add(UpdatePart(partName, length))
            }
            require(sum == size)
        }
        val notes = o.getJSONArray("changes")
        require(notes.length() <= 30)
        val changes = (0 until notes.length()).map { notes.getString(it).also { s -> require(s.length <= 1000) } }
        return UpdateOffer(code, name, size, sha, filename,
            parts.ifEmpty { listOf(UpdatePart(filename, size)) }, changes)
    }

    fun isNewer(offer: UpdateOffer, installed: Int) = offer.code > installed
}
