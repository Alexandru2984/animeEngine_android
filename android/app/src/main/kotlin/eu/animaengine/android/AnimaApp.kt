package eu.animaengine.android

import android.app.Application
import android.os.Build
import android.os.PowerManager
import android.util.SizeF
import android.view.WindowManager
import eu.animaengine.android.data.AppSettings
import eu.animaengine.android.data.Transfers
import eu.animaengine.android.engine.EngineClient
import eu.animaengine.android.engine.EngineRunner
import eu.animaengine.android.engine.FrameRate
import kotlinx.coroutines.MainScope

/**
 * The app's composition root: the in-app engine — one, shared by the home
 * preview and the editor, so both show the same scene — and what the
 * screens need beside it. Made when first asked for.
 */
class AnimaApp : Application() {
    val engine: EngineRunner by lazy {
        EngineRunner(this, "app").also { it.setStage(stage.width, stage.height) }
    }

    /**
     * The space the app's scene is laid out in: the screen, in dp, upright —
     * so turning the phone shows the same scene, and the wallpaper and the
     * floating characters show it as the editor did.
     */
    val stage: SizeF by lazy { screenStage() }

    /** The stage's width over its height, for previews of it. */
    val stageAspect: Float get() = stage.width / stage.height
    val client: EngineClient by lazy { EngineClient(engine) }
    val settings: AppSettings by lazy { AppSettings(this) }
    val transfers: Transfers by lazy { Transfers(this) }

    /** For work that must finish after the screen that started it closes: the editor's last save. */
    val scope = MainScope()

    private fun screenStage(): SizeF {
        val density = resources.displayMetrics.density
        val (w, h) = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val bounds = getSystemService(WindowManager::class.java).maximumWindowMetrics.bounds
            bounds.width() to bounds.height()
        } else {
            resources.displayMetrics.widthPixels to resources.displayMetrics.heightPixels
        }
        return SizeF(minOf(w, h) / density, maxOf(w, h) / density)
    }

    /** Pace the engine as its frame-rate setting says, battery saver taken into account. */
    fun applyFrameRate(rate: FrameRate) {
        val power = getSystemService(PowerManager::class.java)
        engine.setFrameRate(rate.framesPerSecond(power?.isPowerSaveMode == true))
    }
}
