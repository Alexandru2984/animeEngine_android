package eu.animaengine.android

import android.content.Intent
import android.net.Uri
import android.provider.OpenableColumns
import androidx.compose.ui.test.junit4.accessibility.enableAccessibilityChecks
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.core.content.IntentCompat
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import eu.animaengine.android.Fixture.TIMEOUT_MS
import eu.animaengine.android.Fixture.anima
import eu.animaengine.android.Fixture.engine
import eu.animaengine.android.Fixture.string
import eu.animaengine.android.data.Sharing
import eu.animaengine.android.engine.EngineDirectories
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.util.UUID

/** Scenes going out to other apps through the share sheet, and files other apps hand in. */
@RunWith(AndroidJUnit4::class)
class SharingTest {
    @get:Rule(order = 0)
    val compose = createEmptyComposeRule()

    @get:Rule(order = 1)
    val screenshots = ScreenshotOnFailure()

    /** As in [AppTest]: each tap first checks the screen's accessibility. */
    @Before
    fun checkAccessibilityOnEveryAction() = compose.enableAccessibilityChecks()

    @After
    fun forgetTheSentFiles() {
        File(EngineDirectories.of(anima).cache, Sharing.FOLDER).deleteRecursively()
    }

    /** Send the scene on screen as [name]: the file the share sheet offers. */
    private fun send(name: String): Uri = runBlocking {
        withTimeout(TIMEOUT_MS) {
            val fileName = Sharing.fileName(name, Sharing.SCENE_EXTENSION, "Scene")
            val chooser = anima.sharing.send(fileName, "Send") { anima.client.exportScene(it.path, name) }
            assertEquals(Intent.ACTION_CHOOSER, chooser.action)
            val send = IntentCompat.getParcelableExtra(chooser, Intent.EXTRA_INTENT, Intent::class.java)!!
            assertEquals(Intent.ACTION_SEND, send.action)
            assertEquals(Sharing.MIME_TYPE, send.type)
            assertNotEquals(0, send.flags and Intent.FLAG_GRANT_READ_URI_PERMISSION)
            IntentCompat.getParcelableExtra(send, Intent.EXTRA_STREAM, Uri::class.java)!!
        }
    }

    @Test
    fun aSceneSentIsAFileUnderItsNameThroughTheAppsProvider() {
        val name = "Sent ${UUID.randomUUID().toString().take(8)}"
        val uri = send(name)
        assertEquals("content", uri.scheme)
        assertEquals(Sharing.authority(anima), uri.authority)
        val shown = anima.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)!!
            .use { cursor ->
                cursor.moveToFirst()
                cursor.getString(0)
            }
        assertEquals("$name.animascene", shown)
        val head = ByteArray(2)
        anima.contentResolver.openInputStream(uri)!!.use { it.read(head) }
        assertEquals("PK", String(head, Charsets.US_ASCII))
    }

    @Test
    fun aSceneFileOpenedWithTheAppJoinsItsScenes() {
        val name = "Received ${UUID.randomUUID().toString().take(8)}"
        val uri = send(name)
        // Where an import keeps its pictures: the test's own go after it.
        val imports = File(EngineDirectories.of(anima).data, "imported-scenes")
        val before = imports.list().orEmpty().toSet()
        val open = Intent(Intent.ACTION_VIEW)
            .setDataAndType(uri, Sharing.MIME_TYPE)
            .setClass(anima, MainActivity::class.java)
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        ActivityScenario.launch<MainActivity>(open).use {
            compose.waitForText(string(R.string.scenes_imported, name))
            compose.waitForText(name)
        }
        val scene = engine { scenes() }.scenes.single { it.name == name }
        engine { deleteScene(scene.path) }
        imports.listFiles().orEmpty().filter { it.name !in before }.forEach { it.deleteRecursively() }
    }

    @Test
    fun onlyADocumentFromAProviderIsTakenIn() {
        val document = Uri.parse("content://com.example.documents/document/1")
        assertEquals(document, Sharing.received(Intent(Intent.ACTION_VIEW, document)))
        assertEquals(
            document,
            Sharing.received(Intent(Intent.ACTION_SEND).setType(Sharing.MIME_TYPE).putExtra(Intent.EXTRA_STREAM, document)),
        )
        val own = Uri.fromFile(File(anima.filesDir, "config/config.toml"))
        assertNull(Sharing.received(Intent(Intent.ACTION_VIEW, own)))
        assertNull(Sharing.received(Intent(Intent.ACTION_SEND).putExtra(Intent.EXTRA_TEXT, "hello")))
        assertNull(Sharing.received(Intent(Intent.ACTION_MAIN)))
        assertNull(Sharing.received(null))
    }
}
