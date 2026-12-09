package eu.animaengine.android.engine

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class EngineLocaleTest {
    private val res = File("src/main/res")

    private fun engineLanguage(dir: String): String? =
        Regex("""<string name="engine_language">([^<]+)</string>""")
            .find(File(res, "$dir/strings.xml").readText())
            ?.groupValues
            ?.get(1)

    @Test
    fun everyTranslationTellsTheEngineItsOwnLanguage() {
        assertEquals("en", engineLanguage("values"))
        val translations = res.listFiles { f -> f.name.startsWith("values-") && File(f, "strings.xml").isFile }!!
        assertTrue(translations.isNotEmpty())
        for (dir in translations) {
            // values-ro → ro; values-b+pt+BR → pt-BR, as the engine names it.
            val language = dir.name.removePrefix("values-").removePrefix("b+").replace('+', '-').replace("-r", "-")
            assertEquals(dir.name, language, engineLanguage(dir.name))
        }
    }
}
