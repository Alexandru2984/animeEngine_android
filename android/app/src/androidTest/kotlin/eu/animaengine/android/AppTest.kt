package eu.animaengine.android

import android.Manifest
import android.app.ActivityManager
import android.content.ClipboardManager
import android.content.Intent
import android.content.pm.ActivityInfo
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.os.Build
import android.os.ParcelFileDescriptor
import android.provider.Settings
import android.service.quicksettings.TileService
import android.service.wallpaper.WallpaperService
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.junit4.accessibility.enableAccessibilityChecks
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.tryPerformAccessibilityChecks
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import eu.animaengine.android.Fixture.TIMEOUT_MS
import eu.animaengine.android.Fixture.anima
import eu.animaengine.android.Fixture.engine
import eu.animaengine.android.Fixture.string
import eu.animaengine.android.Fixture.waitFor
import eu.animaengine.android.engine.EngineClient
import eu.animaengine.android.engine.EngineRunner
import eu.animaengine.android.floating.FloatingService
import eu.animaengine.android.floating.FloatingState
import eu.animaengine.android.floating.FloatingTileService
import eu.animaengine.android.wallpaper.WallpaperBackdrop
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeFalse
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** The app as the user meets it: its screens, on the device, with the real engine drawing. */
@RunWith(AndroidJUnit4::class)
class AppTest {
    @get:Rule(order = 0)
    val compose = createAndroidComposeRule<MainActivity>()

    @get:Rule(order = 1)
    val screenshots = ScreenshotOnFailure()

    private val back get() = string(R.string.action_back)

    /**
     * Every tap and scroll below first checks the whole screen with
     * Google's Accessibility Test Framework: a name for each control, big
     * enough to touch, text that can be read against what is behind it.
     */
    @Before
    fun checkAccessibilityOnEveryAction() = compose.enableAccessibilityChecks()

    /** The screen shown now, through the same checks, named in what fails. */
    private fun checkAccessibility(screen: String) {
        try {
            compose.onRoot().tryPerformAccessibilityChecks()
        } catch (e: RuntimeException) {
            throw AssertionError("$screen: ${e.message}", e)
        }
    }

    /** On the home screen, with the scene drawn on its preview. */
    private fun home() {
        compose.waitForText(string(R.string.home_edit_scene))
        compose.waitForDrawing()
    }

    private fun goBack() {
        compose.onNodeWithContentDescription(back).performClick()
    }

    /** From the home screen, open the screen its button [label] names. */
    private fun open(label: Int) {
        compose.onNodeWithText(string(label)).performClick()
        compose.waitForDescription(back)
    }

    @Test
    fun launchesAndDrawsTheScene() {
        home()
        val state = engine { state() }
        assertTrue("the scene has characters", state.characters.isNotEmpty())
        val n = state.characters.size
        compose.waitForText(anima.resources.getQuantityString(R.plurals.home_characters, n, n))
        val diagnostics = anima.engine.diagnostics().orEmpty()
        assertFalse(diagnostics, diagnostics.contains("surface=none"))
    }

    @Test
    fun opensEveryScreenAndComesBack() {
        home()
        for (screen in listOf(R.string.scenes_title, R.string.library_title, R.string.wallpaper_title, R.string.floating_title)) {
            open(screen)
            compose.onNodeWithText(string(screen)).assertExists()
            if (screen == R.string.library_title) compose.waitForText(string(R.string.library_built_in))
            goBack()
            compose.waitForText(string(R.string.home_edit_scene))
        }
        compose.onNodeWithContentDescription(string(R.string.settings_title)).performClick()
        compose.waitForDescription(back)
        compose.onNodeWithText(string(R.string.licences_title)).performScrollTo().performClick()
        compose.waitForText("Third-party software in animaEngine for Android", substring = true)
        goBack()
        compose.waitForText(string(R.string.settings_about))
        goBack()
        home()
    }

    /** Each screen, and the editor with a character chosen, as a screen reader's user meets it. */
    @Test
    fun everyScreenPassesTheAccessibilityChecks() {
        home()
        checkAccessibility("home")
        for (screen in listOf(R.string.scenes_title, R.string.library_title, R.string.wallpaper_title, R.string.floating_title)) {
            open(screen)
            if (screen == R.string.library_title) compose.waitForText(string(R.string.library_built_in))
            checkAccessibility(string(screen))
            goBack()
            compose.waitForText(string(R.string.home_edit_scene))
        }
        compose.onNodeWithContentDescription(string(R.string.settings_title)).performClick()
        compose.waitForDescription(back)
        checkAccessibility(string(R.string.settings_title))
        goBack()
        home()

        val scene = engine { state() }
        val chosen = scene.characters.first { c -> scene.characters.count { it.name == c.name } == 1 }
        compose.onNodeWithText(string(R.string.home_edit_scene)).performClick()
        compose.waitForText(chosen.name)
        checkAccessibility("editor")
        compose.onAllNodesWithText(chosen.name).onFirst().performClick()
        compose.waitForDescription(string(R.string.inspector_move_right))
        checkAccessibility("editor, ${chosen.name} chosen")
        goBack()
        home()
    }

    @Test
    fun diagnosticsNameTheDeviceAndAreCopied() {
        home()
        compose.onNodeWithContentDescription(string(R.string.settings_title)).performClick()
        compose.waitForDescription(back)
        compose.onNodeWithText(string(R.string.action_diagnostics)).performScrollTo().performClick()
        compose.waitForText("device=${Build.MANUFACTURER} ${Build.MODEL}", substring = true)
        compose.onNodeWithText(string(R.string.action_copy)).performClick()
        var copied = ""
        waitFor("the diagnostics on the clipboard") {
            compose.runOnUiThread {
                val clipboard = anima.getSystemService(ClipboardManager::class.java)
                copied = clipboard.primaryClip?.getItemAt(0)?.text?.toString().orEmpty()
            }
            copied.contains("engine_version=")
        }
        assertTrue(copied, copied.contains("android=${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT})"))
        // The GPU: the surface's, or, with none on this screen, the last one drawn on.
        assertTrue(copied, copied.contains("backend=") || copied.contains("last_gpu="))
        compose.onNodeWithText(string(R.string.action_close)).performClick()
        compose.waitForText(string(R.string.settings_about))
    }

    @Test
    fun savesTheSceneUnderANameThatOutlivesTheEngine() {
        home()
        val name = "Test ${System.currentTimeMillis()}"
        open(R.string.scenes_title)
        // The button's label is only in the unmerged tree.
        compose.waitForText(string(R.string.scenes_save_current), unmerged = true)
        compose.onNodeWithText(string(R.string.scenes_save_current), useUnmergedTree = true).performClick()
        compose.waitForText(string(R.string.scenes_name))
        compose.onNode(hasSetTextAction()).performTextReplacement(name)
        compose.onNodeWithText(string(R.string.action_save)).performClick()
        compose.waitForText(name)
        compose.waitForText(string(R.string.scenes_active))

        // On disk: an engine made now, from the app's files, finds it.
        val fresh = EngineRunner(anima, "test")
        try {
            val shelf = runBlocking { withTimeout(TIMEOUT_MS) { EngineClient(fresh).scenes() } }
            val saved = shelf.scenes.single { it.name == name }
            assertEquals(name, shelf.activeScene)
            engine { deleteScene(saved.path) }
        } finally {
            fresh.release()
        }
    }

    @Test
    fun movesACharacterAndUndoesIt() {
        home()
        val scene = engine { state() }
        // One the list names alone, so its button is the one tapped.
        val before = scene.characters.first { c -> scene.characters.count { it.name == c.name } == 1 }
        fun x() = engine { state() }.characters.single { it.id == before.id }.x

        compose.onNodeWithText(string(R.string.home_edit_scene)).performClick()
        compose.waitForText(before.name)
        compose.onAllNodesWithText(before.name).onFirst().performClick()
        val left = string(R.string.inspector_move_left)
        val right = string(R.string.inspector_move_right)
        compose.waitForDescription(right)
        compose.onNodeWithContentDescription(if (before.x > 0) left else right).performScrollTo().performClick()
        waitFor("the character to move") { x() != before.x }

        compose.onNodeWithContentDescription(string(R.string.action_undo)).performClick()
        waitFor("the move to be undone") { x() == before.x }
        goBack()
        home()
    }

    @Test
    fun keepsTheSceneThroughRecreationAndRotation() {
        home()
        val before = engine { state() }
        compose.activityRule.scenario.recreate()
        home()
        try {
            compose.activityRule.scenario.onActivity {
                it.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE
            }
            waitFor("landscape") {
                var landscape = false
                compose.activityRule.scenario.onActivity {
                    landscape = it.resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE
                }
                landscape
            }
            home()
            val after = engine { state() }
            assertEquals(before.characters.map { it.id }, after.characters.map { it.id })
            assertEquals(before.activeScene, after.activeScene)
        } finally {
            compose.activityRule.scenario.onActivity {
                it.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
            }
        }
    }

    @Test
    fun choosesTheWallpapersBackdrop() {
        home()
        val previous = runBlocking { anima.settings.backdrop.first() }
        open(R.string.wallpaper_title)
        compose.waitForText(string(R.string.wallpaper_set))
        try {
            compose.onNodeWithContentDescription(string(R.string.backdrop_ocean)).performScrollTo().performClick()
            waitFor("the backdrop to be saved") {
                runBlocking { anima.settings.backdrop.first() } == WallpaperBackdrop.Solid(0xFF0E4C6E.toInt())
            }
        } finally {
            runBlocking { anima.settings.setBackdrop(previous) }
        }

        // The wallpaper is there for Android's picker, and only Android may bind it.
        val services = anima.packageManager.queryIntentServices(
            Intent(WallpaperService.SERVICE_INTERFACE).setPackage(anima.packageName),
            PackageManager.GET_META_DATA,
        )
        val service = services.single().serviceInfo
        assertEquals(Manifest.permission.BIND_WALLPAPER, service.permission)
        assertTrue(service.metaData.getInt(WallpaperService.SERVICE_META_DATA) != 0)
    }

    @Test
    fun withoutTheOverlayPermissionNothingFloats() {
        assumeFalse("the app may already draw over others here", Settings.canDrawOverlays(anima))
        home()
        open(R.string.floating_title)
        compose.waitForText(string(R.string.floating_permission_open))
        compose.onNodeWithText(string(R.string.floating_start)).assertDoesNotExist()

        // Started anyway, the service stops at once and shows nothing.
        FloatingService.start(anima)
        Thread.sleep(SETTLE_MS)
        assertFalse(floatingServiceRunning())
        assertEquals(FloatingState.STOPPED, FloatingService.state.value)
    }

    @Test
    fun floatsWhenAllowedAndStops() {
        assumeTrue("the overlay permission is the user's to give", Settings.canDrawOverlays(anima))
        home()
        assumeFalse("OpenGL ES here: floatingStopsWhereItCannotBeSeeThrough", drawsWithOpenGl())
        FloatingService.start(anima)
        waitFor("the characters to float") { FloatingService.state.value == FloatingState.RUNNING }
        // Still floating once their windows are drawn on.
        Thread.sleep(SETTLE_MS)
        assertEquals(FloatingState.RUNNING, FloatingService.state.value)
        FloatingService.setPaused(anima, true)
        waitFor("the characters to pause") { FloatingService.state.value == FloatingState.PAUSED }
        FloatingService.stop(anima)
        waitFor("the service to stop") { !floatingServiceRunning() }
        assertEquals(FloatingState.STOPPED, FloatingService.state.value)
    }

    /** While the scene is edited, they are out of its way; after, they come back. */
    @Test
    fun floatingCharactersStepAsideFromTheEditor() {
        assumeTrue("the overlay permission is the user's to give", Settings.canDrawOverlays(anima))
        home()
        assumeFalse("OpenGL ES here: floatingStopsWhereItCannotBeSeeThrough", drawsWithOpenGl())
        FloatingService.start(anima)
        try {
            waitFor("the characters to float") { characterWindows() > 0 }
            compose.onNodeWithText(string(R.string.home_edit_scene)).performClick()
            compose.waitForDescription(back)
            waitFor("the characters to step aside from the editor") { characterWindows() == 0 }
            // Still running, only out of the way.
            assertEquals(FloatingState.RUNNING, FloatingService.state.value)
            goBack()
            home()
            waitFor("the characters to come back") { characterWindows() > 0 }
        } finally {
            FloatingService.stop(anima)
            waitFor("the service to stop") { !floatingServiceRunning() }
        }
    }

    /**
     * Stopped, every window goes at once and none comes back, round after
     * round. A frame between taking the windows away and ending the engine
     * could put some back, frozen on screen until the app was stopped by force.
     */
    @Test
    fun stoppingTakesEveryWindowAwayForGood() {
        assumeTrue("the overlay permission is the user's to give", Settings.canDrawOverlays(anima))
        home()
        assumeFalse("OpenGL ES here: floatingStopsWhereItCannotBeSeeThrough", drawsWithOpenGl())
        repeat(STOP_ROUNDS) { round ->
            FloatingService.start(anima)
            waitFor("the characters to float, round ${round + 1}") { characterWindows() > 0 }
            FloatingService.stop(anima)
            waitFor("every window to go, round ${round + 1}", STOPPED_WITHIN_MS) { floatingWindows() == 0 }
            Thread.sleep(QUIET_MS)
            assertEquals("windows back after stopping, round ${round + 1}", 0, floatingWindows())
        }
        waitFor("the service to stop") { !floatingServiceRunning() }
    }

    /** Where they would stand in black boxes over the apps below, they stop by themselves. */
    @Test
    fun floatingStopsWhereItCannotBeSeeThrough() {
        assumeTrue("the overlay permission is the user's to give", Settings.canDrawOverlays(anima))
        home()
        assumeTrue("Vulkan here: floatsWhenAllowedAndStops", drawsWithOpenGl())
        FloatingService.start(anima)
        Thread.sleep(SETTLE_MS)
        assertFalse(floatingServiceRunning())
        assertEquals(FloatingState.STOPPED, FloatingService.state.value)
    }

    /** Their Quick Settings tile is offered to the system alone; a long press opens their screen. */
    @Test
    fun floatingCharactersHaveAQuickSettingsTile() {
        val packages = anima.packageManager
        val tile = packages.queryIntentServices(
            Intent(TileService.ACTION_QS_TILE).setPackage(anima.packageName),
            PackageManager.GET_META_DATA,
        ).single().serviceInfo
        assertEquals(FloatingTileService::class.java.name, tile.name)
        assertEquals(Manifest.permission.BIND_QUICK_SETTINGS_TILE, tile.permission)
        assertTrue(tile.metaData.getBoolean(TileService.META_DATA_TOGGLEABLE_TILE))

        val longPress = packages.queryIntentActivities(
            Intent(TileService.ACTION_QS_TILE_PREFERENCES).setPackage(anima.packageName),
            0,
        ).single().activityInfo
        assertEquals("eu.animaengine.android.FloatingTileSettings", longPress.name)
        // As the system opens it: the activity it found, by name.
        home()
        compose.activityRule.scenario.onActivity {
            it.startActivity(
                Intent(TileService.ACTION_QS_TILE_PREFERENCES).setClassName(longPress.packageName, longPress.name),
            )
        }
        compose.waitForText(string(R.string.floating_tile_section))
    }

    @Test
    fun aPauseLeftInANotificationStopsAServiceThatIsNotRunning() {
        assumeFalse("the characters are floating", floatingServiceRunning())
        home()
        FloatingService.setPaused(anima, true)
        Thread.sleep(SETTLE_MS)
        assertFalse(floatingServiceRunning())
        assertEquals(FloatingState.STOPPED, FloatingService.state.value)
    }

    /** Whether the app's engine draws through OpenGL ES, as a device without Vulkan does. */
    private fun drawsWithOpenGl(): Boolean = anima.engine.diagnostics().orEmpty().contains("backend=Gl")

    /** The floating characters' windows on screen, as the window manager lists them. */
    private fun characterWindows(): Int {
        val dump = InstrumentationRegistry.getInstrumentation().uiAutomation.executeShellCommand("dumpsys window windows")
        val text = ParcelFileDescriptor.AutoCloseInputStream(dump).bufferedReader().use { it.readText() }
        return CHARACTER_WINDOW.findAll(text).count()
    }

    /** Every window of theirs on screen: the characters' and the marks'. */
    private fun floatingWindows(): Int {
        val dump = InstrumentationRegistry.getInstrumentation().uiAutomation.executeShellCommand("dumpsys window windows")
        val text = ParcelFileDescriptor.AutoCloseInputStream(dump).bufferedReader().use { it.readText() }
        return FLOATING_WINDOW.findAll(text).count()
    }

    @Suppress("DEPRECATION") // Still answers with the caller's own services.
    private fun floatingServiceRunning(): Boolean =
        anima.getSystemService(ActivityManager::class.java)
            .getRunningServices(Int.MAX_VALUE)
            .any { it.service.className == FloatingService::class.java.name }

    private companion object {
        /** Long enough for a service to start and stop on a slow emulator. */
        const val SETTLE_MS = 3_000L

        /** A floating character's window in `dumpsys window windows`: its title, once each. */
        val CHARACTER_WINDOW = Regex("""^\s*Window #\d+ Window\{\S+ u\d+ animaEngine character\}""", RegexOption.MULTILINE)

        /** Any window of theirs: a character's or the marks'. */
        val FLOATING_WINDOW = Regex("""^\s*Window #\d+ Window\{\S+ u\d+ animaEngine (character|marks)\}""", RegexOption.MULTILINE)

        const val STOP_ROUNDS = 5

        /** Stopping is the user's tap: the windows go well within this, `dumpsys` included. */
        const val STOPPED_WITHIN_MS = 2_000L

        /** How long no window may come back after the last one went. */
        const val QUIET_MS = 1_500L
    }
}
