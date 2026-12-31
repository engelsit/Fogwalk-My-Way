package app.fogwalk

import app.fogwalk.ui.map.Sprites
import app.fogwalk.ui.map.OwlMotion
import org.junit.Assert.*
import org.junit.Test

class CompanionFrameTest {
    @Test fun atlasSelection() {
        val names = listOf("owl", "fox", "cat")
        assertEquals(3, names.map { Sprites.ids.getValue("companion_${it}_atlas") }.distinct().size)
        for (id in names) {
            assertTrue(Sprites.animated(id))
            assertTrue(Sprites.ids.containsKey("companion_$id"))
        }
        for (id in listOf("hedgehog","granny","elder","token")) assertFalse(Sprites.animated(id))
    }
    @Test fun allPosesFitAtlas() {
        for (step in 0..2) {
            val views = (0..7).map { OwlMotion.direction(it*45f,step) }
            assertEquals(8, views.distinct().size)
            assertTrue(views.all { it.frame==step && it.row in 0..4 })
        }
    }
}
