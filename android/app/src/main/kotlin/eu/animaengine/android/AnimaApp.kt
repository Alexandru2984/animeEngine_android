package eu.animaengine.android

import android.app.Application
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.res.Configuration
import android.os.Build
import android.os.PowerManager
import android.util.SizeF
import android.view.WindowManager
import eu.animaengine.android.data.AppSettings
import eu.animaengine.android.data.Transfers
import eu.animaengine.android.engine.EngineClient
import eu.animaengine.android.engine.EngineRunner
import eu.animaengine.android.engine.FrameRate
import eu.animaengine.android.engine.NativeEngine
import androidx.core.content.ContextCompat
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.launch

/**
 * The app's composition root: the in-app engine — one, shared by the home
 * preview and the editor, so both show the same scene — and what the
 * screens need beside it. Made when first asked for.
 */
class AnimaApp : Application() {
    val engine: EngineRunner by lazy {
        EngineRunner(this, "app").also { runner ->
            runner.setStage(stage.width, stage.height)
            scope.launch { framesPerSecond.collect(runner::setFrameRate) }
        }
    }

    /**
     * The engine's frame-rate setting, once read from its config: every
     * runtime — the app's, the wallpaper's — is paced by it.
     */
    val frameRate = MutableStateFlow<FrameRate?>(null)

    /** Whether battery saver is on, as it changes. */
    val powerSaving: StateFlow<Boolean> by lazy { watchPowerSaving() }

    /** Frames a second for every runtime: the setting, battery saver taken into account. */
    val framesPerSecond: Flow<Int> by lazy {
        combine(frameRate.filterNotNull(), powerSaving) { rate, saving -> rate.framesPerSecond(saving) }
            .distinctUntilChanged()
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

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        // The screens take the new language up as they are made again; the
        // engine's messages, from the process's start, are told.
        NativeEngine.followLanguage(this)
    }

    /** Pace every runtime as the engine's frame-rate setting says, now [rate]. */
    fun applyFrameRate(rate: FrameRate) {
        frameRate.value = rate
    }

    private fun watchPowerSaving(): StateFlow<Boolean> {
        val power = getSystemService(PowerManager::class.java)
        val saving = MutableStateFlow(power?.isPowerSaveMode == true)
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) {
                saving.value = power?.isPowerSaveMode == true
            }
        }
        ContextCompat.registerReceiver(
            this,
            receiver,
            IntentFilter(PowerManager.ACTION_POWER_SAVE_MODE_CHANGED),
            ContextCompat.RECEIVER_NOT_EXPORTED,
        )
        return saving.asStateFlow()
    }
}
