package eu.animaengine.android

import android.graphics.Bitmap
import android.graphics.Color
import androidx.test.ext.junit.runners.AndroidJUnit4
import eu.animaengine.android.Fixture.TIMEOUT_MS
import eu.animaengine.android.Fixture.anima
import eu.animaengine.android.Fixture.engine
import eu.animaengine.android.engine.EngineClient
import eu.animaengine.android.engine.EngineDirectories
import eu.animaengine.android.engine.EngineException
import eu.animaengine.android.engine.EngineRunner
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.util.UUID
import kotlin.random.Random

/**
 * The app's engine on the device, asked as the screens ask it: the native
 * library, its files and its limits, below the system's file picker (which
 * a test cannot drive) and above nothing faked.
 */
@RunWith(AndroidJUnit4::class)
class EngineTest {
    @get:Rule
    val screenshots = ScreenshotOnFailure()

    /** Where a picked document lands before the engine takes it (`Transfers`). */
    private val incoming = File(EngineDirectories.of(anima).cache, "transfer").apply { mkdirs() }

    private fun picture(): File = File(incoming, "${UUID.randomUUID()}.png").also { file ->
        val bitmap = Bitmap.createBitmap(64, 64, Bitmap.Config.ARGB_8888)
        bitmap.eraseColor(Color.rgb(230, 120, 40))
        file.outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    /** A second engine, made now from the app's files, as after a restart. */
    private fun <T> freshEngine(block: suspend EngineClient.() -> T): T {
        val runner = EngineRunner(anima, "test")
        try {
            return runBlocking { withTimeout(TIMEOUT_MS) { EngineClient(runner).block() } }
        } finally {
            runner.release()
        }
    }

    @Test
    fun importsAPictureUsesItAndLetsItGo() {
        val before = engine { state() }
        val path = engine { importAsset(picture().path, "Test dot") }
        val asset = engine { library() }.single { it.path == path }
        assertFalse(asset.builtIn)
        assertFalse(asset.inUse)

        val added = engine { add(path) }
        assertEquals(before.characters.size + 1, added.characters.size)
        val character = added.characters.single { c -> before.characters.none { it.id == c.id } }
        assertTrue(engine { library() }.single { it.path == path }.inUse)

        engine { remove(character.id) }
        val left = engine { deleteAsset(path) }
        assertTrue(left.none { it.path == path })
        assertFalse(File(path).exists())
        assertEquals(before.characters.map { it.id }, engine { state() }.characters.map { it.id })
    }

    @Test
    fun refusesWhatIsNotAPictureOrAScene() {
        val notAPicture = File(incoming, "${UUID.randomUUID()}.png").apply { writeText("not a picture") }
        val notAScene = File(incoming, "${UUID.randomUUID()}.animascene").apply { writeBytes(Random.nextBytes(4096)) }
        try {
            val picture = assertThrows(EngineException::class.java) {
                engine { importAsset(notAPicture.path, "Not a picture") }
            }
            assertFalse(picture.message.isNullOrBlank())
            val scene = assertThrows(EngineException::class.java) { engine { importScene(notAScene.path) } }
            assertFalse(scene.message.isNullOrBlank())
        } finally {
            notAPicture.delete()
            notAScene.delete()
        }
        // Still answering, the scene as it was.
        assertTrue(engine { state() }.characters.isNotEmpty())
    }

    @Test
    fun refusesAFileOutsideItsOwnFolders() {
        val outside = File(anima.filesDir, "${UUID.randomUUID()}.png")
        picture().copyTo(outside)
        try {
            assertThrows(EngineException::class.java) { engine { importAsset(outside.path, "Outside") } }
        } finally {
            outside.delete()
        }
    }

    @Test
    fun anEditOutlivesTheEngine() {
        val character = engine { state() }.characters.first()
        val name = "Renamed ${System.currentTimeMillis()}"
        try {
            engine {
                edit(character.id, JSONObject().put("name", name))
                setEditing(false) // The edit settles and is saved, as when the editor closes.
            }
            val saved = freshEngine { state() }
            assertEquals(name, saved.characters.single { it.id == character.id }.name)
        } finally {
            engine {
                edit(character.id, JSONObject().put("name", character.name))
                setEditing(false)
            }
        }
    }

    @Test
    fun aSleepingEngineWakesWithTheSameScene() {
        val character = engine { state() }.characters.first()
        val name = "Slept ${System.currentTimeMillis()}"
        try {
            val edited = engine {
                edit(character.id, JSONObject().put("name", name))
                setEditing(false)
            }
            assertTrue(edited.canUndo)
            anima.engine.sleep()
            val woken = engine { state() }
            // Made again from what was saved: the scene, not the undo history.
            assertFalse(woken.canUndo)
            assertEquals(edited.characters.map { it.id }, woken.characters.map { it.id })
            assertEquals(name, woken.characters.single { it.id == character.id }.name)
            assertEquals(edited.activeScene, woken.activeScene)
        } finally {
            engine {
                edit(character.id, JSONObject().put("name", character.name))
                setEditing(false)
            }
        }
    }
}
