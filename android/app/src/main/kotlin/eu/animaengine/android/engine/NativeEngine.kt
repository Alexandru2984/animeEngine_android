package eu.animaengine.android.engine

import android.content.Context
import android.view.Surface
import eu.animaengine.android.BuildConfig
import eu.animaengine.android.R
import java.io.File

/** A failure the native engine reports: a bad handle, a renderer that cannot start, an internal error. */
class EngineException(message: String) : RuntimeException(message)

/**
 * The JNI surface of `libanima_android` (crates/anima-android).
 *
 * Engines are named by handle. Each engine belongs to the thread that called
 * [create] — its runtime's [EngineRunner] thread — and every other call for
 * it must come from that thread; the native side refuses any other with an
 * [EngineException], as it does a handle that was never created or is
 * already destroyed.
 */
object NativeEngine {
    @Volatile
    private var ready = false

    /**
     * Load the native library and set the engine up for this process: the
     * app's private directories, the language, the first run's demo
     * characters. Safe to call from any thread, any number of times.
     */
    @Synchronized
    fun ensureInitialized(context: Context) {
        if (ready) return
        try {
            System.loadLibrary("anima_android")
        } catch (e: UnsatisfiedLinkError) {
            throw EngineException("The engine's native library could not be loaded: ${e.message}")
        }
        val dirs = EngineDirectories.of(context)
        init(
            dirs.config.path,
            dirs.data.path,
            dirs.cache.path,
            language(context),
            BuildConfig.DEBUG,
        )
        ready = true
    }

    /** Speak the app's language again, as [context] has it now: it changed. */
    @Synchronized
    fun followLanguage(context: Context) {
        if (ready) setLocale(language(context))
    }

    /**
     * The language the app's screens are in — the engine's messages are to
     * match them, not the device, whose language may be one the screens
     * are not translated into.
     */
    private fun language(context: Context): String = context.getString(R.string.engine_language)

    @JvmStatic
    private external fun setLocale(locale: String)

    @JvmStatic
    private external fun init(
        configDir: String,
        dataDir: String,
        cacheDir: String,
        locale: String?,
        verbose: Boolean,
    )

    /**
     * A new engine with the saved scene, on the calling thread. Never 0.
     * Not [editable], it only shows the scene — a wallpaper's — and takes
     * it up again whenever the app saves it.
     */
    @JvmStatic
    external fun create(editable: Boolean): Long

    /** Drop the engine; false when there was none (already destroyed). */
    @JvmStatic
    external fun destroy(handle: Long): Boolean

    @JvmStatic
    external fun attachSurface(handle: Long, surface: Surface, width: Int, height: Int, density: Float)

    @JvmStatic
    external fun detachSurface(handle: Long)

    @JvmStatic
    external fun resize(handle: Long, width: Int, height: Int)

    @JvmStatic
    external fun setRunning(handle: Long, running: Boolean)

    /** Step and draw one frame; false when there is nothing to go on drawing. */
    @JvmStatic
    external fun frame(handle: Long): Boolean

    /** A finger on the surface: a `MotionEvent` action and position in pixels. */
    @JvmStatic
    external fun pointer(handle: Long, action: Int, x: Float, y: Float)

    /** `key=value` lines describing the engine and its renderer. */
    @JvmStatic
    external fun diagnostics(handle: Long): String

    /** Lay the scene out on a [width]×[height] stage, in dp, shown scaled in the view. */
    @JvmStatic
    external fun setStage(handle: Long, width: Float, height: Float)

    /** Answer a JSON request (`crates/anima-android/src/commands.rs`) with JSON. */
    @JvmStatic
    external fun call(handle: Long, request: String): String

    /**
     * Take the picture at [from], a file in the engine's cache, as the
     * wallpaper's: where the engine kept its copy. No engine is needed;
     * call it off the main thread, after [ensureInitialized].
     */
    @JvmStatic
    external fun importBackdrop(from: String): String

    /** Show the scene as floating characters, at [density] pixels a dp; the stage is the display. */
    @JvmStatic
    external fun startFloating(handle: Long, density: Float)

    /**
     * Where the floating characters' windows go, if that changed since last
     * asked: `[x, y, width, height, layer]` a slot, in display pixels, a
     * width of 0 for no window, a layer of 0 for the one farthest back.
     * Null when nothing changed.
     */
    @JvmStatic
    external fun floatingWindows(handle: Long): IntArray?

    /** The name of the character in the floating window [slot], for screen readers. */
    @JvmStatic
    external fun floatingName(handle: Long, slot: Int): String?

    @JvmStatic
    external fun attachWindow(handle: Long, slot: Int, surface: Surface, width: Int, height: Int)

    @JvmStatic
    external fun resizeWindow(handle: Long, slot: Int, width: Int, height: Int)

    /** Let go of the floating window [slot]'s surface: before it is destroyed. */
    @JvmStatic
    external fun detachWindow(handle: Long, slot: Int)

    /** A finger on a floating window: a `MotionEvent` action, at display pixels. */
    @JvmStatic
    external fun floatingPointer(handle: Long, action: Int, x: Float, y: Float)

    /** As many characters as float at once (`floating::MAX_FLOATING`). */
    const val MAX_FLOATING = 8

    /** The slot of the floating hearts' and speech bubbles' window, after the characters' (`floating::MARKS`). */
    const val MARKS_SLOT = MAX_FLOATING
}

/** Where the engine keeps its files: all inside the app's private storage. */
data class EngineDirectories(val config: File, val data: File, val cache: File) {
    companion object {
        fun of(context: Context): EngineDirectories {
            val app = context.applicationContext
            return EngineDirectories(
                config = File(app.filesDir, "config"),
                data = File(app.filesDir, "data"),
                cache = File(app.cacheDir, "engine"),
            )
        }
    }
}
