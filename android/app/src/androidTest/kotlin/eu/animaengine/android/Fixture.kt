package eu.animaengine.android

import androidx.annotation.StringRes
import androidx.compose.ui.test.junit4.ComposeTestRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.test.core.app.ApplicationProvider
import androidx.test.platform.app.InstrumentationRegistry
import eu.animaengine.android.engine.EngineClient
import eu.animaengine.android.engine.EngineStatus
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.rules.TestWatcher
import org.junit.runner.Description
import java.io.File

/** What the instrumented tests share: the app under test, its engine, and waits. */
object Fixture {
    /** Long enough for a software-rendered emulator on a shared CI runner. */
    const val TIMEOUT_MS = 30_000L

    val anima: AnimaApp get() = ApplicationProvider.getApplicationContext()

    fun string(@StringRes id: Int, vararg args: Any): String = anima.getString(id, *args)

    /** Ask the app's engine, as the screens do, and wait for the answer. */
    fun <T> engine(block: suspend EngineClient.() -> T): T =
        runBlocking { withTimeout(TIMEOUT_MS) { anima.client.block() } }

    /** Poll [condition] off the main thread until it holds, or fail saying [what]. */
    fun waitFor(what: String, timeoutMs: Long = TIMEOUT_MS, condition: () -> Boolean) {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (!condition()) {
            if (System.currentTimeMillis() > deadline) throw AssertionError("Timed out waiting for $what")
            Thread.sleep(100)
        }
    }
}

/** Wait until the app's engine draws on a surface — or say why it failed. */
fun ComposeTestRule.waitForDrawing() {
    waitUntil(Fixture.TIMEOUT_MS) {
        when (val status = Fixture.anima.engine.status.value) {
            is EngineStatus.Ready -> status.running
            is EngineStatus.Failed -> throw AssertionError("The engine failed: ${status.message}")
            EngineStatus.Starting -> false
        }
    }
}

fun ComposeTestRule.waitForText(text: String, substring: Boolean = false, unmerged: Boolean = false) {
    waitUntil(Fixture.TIMEOUT_MS) {
        onAllNodesWithText(text, substring, useUnmergedTree = unmerged).fetchSemanticsNodes().isNotEmpty()
    }
}

fun ComposeTestRule.waitForDescription(description: String) {
    waitUntil(Fixture.TIMEOUT_MS) {
        onAllNodesWithContentDescription(description).fetchSemanticsNodes().isNotEmpty()
    }
}

/**
 * A screenshot of the device as a test fails, in the app's external files
 * (`test-screenshots/Class.test.png`), for the emulator workflow to keep.
 * Inside the Compose rule, so the screen is taken before its activity ends.
 */
class ScreenshotOnFailure : TestWatcher() {
    override fun failed(e: Throwable?, description: Description) {
        val dir = Fixture.anima.getExternalFilesDir("test-screenshots") ?: return
        val shot = InstrumentationRegistry.getInstrumentation().uiAutomation.takeScreenshot() ?: return
        File(dir, "${description.testClass.simpleName}.${description.methodName}.png").outputStream().use {
            shot.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it)
        }
    }
}
