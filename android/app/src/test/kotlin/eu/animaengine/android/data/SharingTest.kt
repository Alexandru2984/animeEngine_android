package eu.animaengine.android.data

import org.junit.Assert.assertEquals
import org.junit.Test

class SharingTest {
    @Test
    fun aFileNameIsTheNameWithoutWhatFileSystemsRefuse() {
        assertEquals("Grădina mea.animascene", Sharing.fileName("Grădina mea", "animascene", "Scene"))
        assertEquals("a_b_c_.animachar", Sharing.fileName("a/b\\c?", "animachar", "Character"))
        assertEquals("Scene.animascene", Sharing.fileName("  ...  ", "animascene", "Scene"))
        assertEquals("Character.animachar", Sharing.fileName("", "animachar", "Character"))
        assertEquals("x_y.animascene", Sharing.fileName("x\u0000y", "animascene", "Scene"))
        assertEquals("hidden.animascene", Sharing.fileName(".hidden", "animascene", "Scene"))
        val long = Sharing.fileName("n".repeat(300), "animascene", "Scene")
        assertEquals(80 + ".animascene".length, long.length)
    }
}
