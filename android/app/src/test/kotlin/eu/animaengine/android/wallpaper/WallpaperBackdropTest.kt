package eu.animaengine.android.wallpaper

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class WallpaperBackdropTest {
    @Test
    fun coloursGoToTheEngineAsHexWithoutAlpha() {
        assertEquals("#0a0b0c", WallpaperBackdrop.hex(0xFF0A0B0C.toInt()))
        assertEquals("#ffffff", WallpaperBackdrop.hex(0x80FFFFFF.toInt()))
    }

    @Test
    fun eachKindHasTheEnginesShape() {
        val solid = WallpaperBackdrop.Solid(0xFF102030.toInt()).toJson()
        assertEquals("solid", solid.getString("kind"))
        assertEquals("#102030", solid.getString("color"))
        val gradient = WallpaperBackdrop.Gradient(0xFF000000.toInt(), 0xFFFFFFFF.toInt()).toJson()
        assertEquals("#000000", gradient.getString("top"))
        assertEquals("#ffffff", gradient.getString("bottom"))
        assertEquals("picture", WallpaperBackdrop.Picture(42).toJson().getString("kind"))
    }

    @Test
    fun aPictureHasNoColoursOfItsOwnToGive() {
        assertNull(WallpaperBackdrop.Picture(1).colors())
        assertEquals(1 to 2, WallpaperBackdrop.Gradient(1, 2).colors())
    }
}
