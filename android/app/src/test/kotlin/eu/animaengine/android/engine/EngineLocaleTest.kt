package eu.animaengine.android.engine

import java.util.Locale
import org.junit.Assert.assertEquals
import org.junit.Test

class EngineLocaleTest {
    @Test
    fun theEngineGetsTheLanguageOrBrazilianPortuguese() {
        assertEquals("ro", NativeEngine.engineLocale(Locale.forLanguageTag("ro-RO")))
        assertEquals("en", NativeEngine.engineLocale(Locale.forLanguageTag("en-GB")))
        assertEquals("pt-BR", NativeEngine.engineLocale(Locale.forLanguageTag("pt-BR")))
        assertEquals("pt", NativeEngine.engineLocale(Locale.forLanguageTag("pt-PT")))
    }
}
