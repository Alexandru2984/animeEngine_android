package eu.animaengine.android.data

import org.junit.Assert.assertEquals
import org.junit.Test

class TransfersTest {
    @Test
    fun theExtensionIsTameAndLowercase() {
        assertEquals("gif", Transfers.extensionOf("Dancing Cat.GIF"))
        assertEquals("animascene", Transfers.extensionOf("my.scene.animascene"))
        assertEquals("bin", Transfers.extensionOf("no extension"))
        assertEquals("g", Transfers.extensionOf("x.p/n../g"))
        assertEquals("bin", Transfers.extensionOf("x.\u0000"))
    }
}
