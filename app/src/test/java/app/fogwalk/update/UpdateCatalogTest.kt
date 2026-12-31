package app.fogwalk.update

import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class UpdateCatalogTest {
    private fun base() = JSONObject("""{"schemaVersion":1,"packageName":"app.fogwalk.walkmode","versionCode":1039,"versionName":"1.18.0-myway.10","sizeBytes":28,"sha256":"aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa","filename":"Fogwalk-1.18.0-myway.10.apk","changes":["Test"]}""")
    private fun rejected(o: JSONObject) {
        try { UpdateCatalog.parse(o.toString()); fail("Accepted unsafe catalogue") }
        catch (expected: IllegalArgumentException) {}
    }
    @Test fun newerOnly() {
        val offer = UpdateCatalog.parse(base().toString())
        assertTrue(UpdateCatalog.isNewer(offer, 1038))
        assertFalse(UpdateCatalog.isNewer(offer, 1039))
        assertFalse(UpdateCatalog.isNewer(offer, 1040))
        assertEquals(28L, offer.parts.single().size)
    }
    @Test fun invalidRejected() {
        rejected(base().put("filename", "../bad.apk"))
        rejected(base().put("versionName", "https://bad"))
        rejected(base().put("sha256", "abc"))
        rejected(base().put("packageName", "com.other"))
        rejected(base().put("sizeBytes", UpdateCatalog.MAX_APK + 1))
        rejected(base().put("versionCode", 0))
        rejected(base().put("schemaVersion", 2))
    }
    @Test fun partsMustBeOrderedAndExact() {
        val json = org.json.JSONArray().put(JSONObject().put("filename","Fogwalk-1.18.0-myway.10.apk.part001").put("sizeBytes",20))
            .put(JSONObject().put("filename","Fogwalk-1.18.0-myway.10.apk.part002").put("sizeBytes",8))
        val offer = UpdateCatalog.parse(base().put("parts",json).toString())
        assertEquals(28L, offer.parts.sumOf { it.size })
        rejected(base().put("parts",org.json.JSONArray().put(JSONObject().put("filename","../bad").put("sizeBytes",28))))
        rejected(base().put("parts",org.json.JSONArray().put(JSONObject().put("filename","Fogwalk-1.18.0-myway.10.apk.part001").put("sizeBytes",27))))
    }
}
