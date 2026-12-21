package eu.animaengine.android

import android.app.Activity
import android.app.Application
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.res.Configuration
import android.os.Build
import android.os.Bundle
import android.os.PowerManager
import android.util.SizeF
import android.view.WindowManager
import eu.animaengine.android.data.AppSettings
import eu.animaengine.android.data.Sharing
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
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/**
 * The app's composition root: the in-app engine — one, shared by the home
 * preview and the editor, so both show the same scene — and what the
 * screens need beside it. Made when first asked for.
 */
class AnimaApp : Application() {
    private val engineMade = lazy {
        EngineRunner(this, "app").also { runner ->
            runner.setStage(stage.width, stage.height)
            scope.launch { framesPerSecond.collect(runner::setFrameRate) }
        }
    }
    val engine: EngineRunner by engineMade

    /**
     * The engine's frame-rate setting, once read from its config: every
     * runtime — the app's, the wallpaper's — is paced by it.
     */
    val frameRate = MutableStateFlow<FrameRate?>(null)

    /** Whether battery saver is on, as it changes. */
    val powerSaving: StateFlow<Boolean> by lazy { watchPowerSaving() }

    /** How hot the device is, a `PowerManager.THERMAL_STATUS_*`, as it changes: none before Android 10. */
    val thermalStatus: StateFlow<Int> by lazy { watchThermalStatus() }

    /** Frames a second for every runtime: the setting, battery saver and the device's heat taken into account. */
    val framesPerSecond: Flow<Int> by lazy {
        combine(frameRate.filterNotNull(), powerSaving, thermalStatus) { rate, saving, heat ->
            FrameRate.cooled(rate.framesPerSecond(saving), heat)
        }.distinctUntilChanged()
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
    val sharing: Sharing by lazy { Sharing(this) }

    /** Whether the engine's notices about the config were asked for: once a run, as the desktop does. */
    var noticesAsked = false

    /** For work that must finish after the screen that started it closes: the editor's last save. */
    val scope = MainScope()

    /** Editors open, their last save not yet written: one, or none. */
    private val editors = MutableStateFlow(0)

    /** Whether a screen of the app is started, a rotation's restart aside. */
    private val inFront = MutableStateFlow(false)

    /** Whether a file picker the app opened is in front of it. */
    private val picking = MutableStateFlow(false)

    /**
     * Whether the floating characters step aside: while the scene is being
     * edited, with the app, or a picker it opened, in front. Over the
     * editor they walked about on their own, and each save of it — a
     * character added — appeared on them at once. Leaving the app with the
     * editor open brings them back.
     */
    val floatingAside: Flow<Boolean> by lazy {
        combine(editors, inFront, picking) { editing, front, picker -> editing > 0 && (front || picker) }
            .distinctUntilChanged()
    }

    /** The editor opened. */
    fun editorOpened() = editors.update { it + 1 }

    /** An editor closed, and its last save is written. */
    fun editorClosed() = editors.update { (it - 1).coerceAtLeast(0) }

    /** A file picker opened from the app, or answered. */
    fun setPicking(open: Boolean) {
        picking.value = open
    }

    override fun onCreate() {
        super.onCreate()
        registerActivityLifecycleCallbacks(OutOfSight())
    }

    /**
     * With no screen of the app in sight, its engine holds its scene's
     * frames for no one — and the process may live on for the wallpaper or
     * the floating characters, so Android would not reclaim them: the
     * engine lets go of them, and makes them again when next asked.
     * (Android's own signal, `onTrimMemory(TRIM_MEMORY_UI_HIDDEN)`, never
     * comes while those keep the process in the foreground.) It also says
     * whether the app is in front, for the floating characters to step
     * aside from the editor.
     */
    private inner class OutOfSight : ActivityLifecycleCallbacks {
        private var started = 0

        override fun onActivityStarted(activity: Activity) {
            started++
            inFront.value = true
        }

        override fun onActivityStopped(activity: Activity) {
            started--
            if (started == 0 && !activity.isChangingConfigurations) {
                inFront.value = false
                if (engineMade.isInitialized()) engine.sleep()
            }
        }

        override fun onActivityCreated(activity: Activity, savedInstanceState: Bundle?) = Unit
        override fun onActivityResumed(activity: Activity) = Unit
        override fun onActivityPaused(activity: Activity) = Unit
        override fun onActivitySaveInstanceState(activity: Activity, outState: Bundle) = Unit
        override fun onActivityDestroyed(activity: Activity) = Unit
    }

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

    private fun watchThermalStatus(): StateFlow<Int> {
        val status = MutableStateFlow(0)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val power = getSystemService(PowerManager::class.java)
            if (power != null) {
                status.value = power.currentThermalStatus
                power.addThermalStatusListener(mainExecutor) { status.value = it }
            }
        }
        return status.asStateFlow()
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
