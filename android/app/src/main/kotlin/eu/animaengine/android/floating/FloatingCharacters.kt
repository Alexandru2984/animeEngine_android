package eu.animaengine.android.floating

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.PixelFormat
import android.hardware.display.DisplayManager
import android.hardware.input.InputManager
import android.os.Build
import android.os.SystemClock
import android.util.DisplayMetrics
import android.util.Log
import android.util.SizeF
import android.view.Display
import android.view.Gravity
import android.view.MotionEvent
import android.view.SurfaceHolder
import android.view.SurfaceView
import android.view.View
import android.view.WindowManager
import eu.animaengine.android.engine.EngineException
import eu.animaengine.android.engine.EngineRunner
import eu.animaengine.android.engine.NativeEngine

/**
 * The floating characters on screen: an engine ticking the scene on the
 * display, and a small window above other apps around each character it
 * says floats (`crates/anima-android/src/floating.rs`), drawn by it.
 *
 * The engine only shows the scene: moving a character here is play, and
 * the scene follows the app's saves. Its windows live on the engine's own
 * thread — made, moved, touched and taken away there — so a window's
 * surface reaches the engine, which belongs to that thread, directly.
 *
 * [interactive] windows take touches on and around their character, to
 * pick it up; others let every touch through to the app below — which
 * Android 12 and later allow only through windows a little see-through
 * (`InputManager.getMaximumObscuringOpacityForTouch`), so then they are.
 *
 * The hearts and speech bubbles have a window of their own over the whole
 * display, [NativeEngine.MARKS_SLOT], shown while there are some: it
 * always lets touches through, so it is always that see-through.
 */
class FloatingCharacters(context: Context, interactive: Boolean) {
    private val windowContext: Context = overlayContext(context)
    private val windowManager = windowContext.getSystemService(WindowManager::class.java)
    private val density = windowContext.resources.displayMetrics.density
    private val passiveAlpha = passiveAlpha(windowContext)
    val runner = EngineRunner(context, "floating", editable = false, floatingDensity = density)

    // Owned by the engine thread: each slot's window, and those shown, bottom first.
    private val windows = arrayOfNulls<CharacterWindow>(NativeEngine.MAX_FLOATING + 1)
    private val stack = ArrayList<CharacterWindow>(NativeEngine.MAX_FLOATING + 1)
    private var interactive = interactive

    // Set on the main thread: whether the screen is on and unlocked, and
    // whether they step aside; drawn only when shown and not aside.
    private var shown = true
    @Volatile private var aside = false

    /** Set by [release], before anything else: no window is shown again after it. */
    @Volatile private var ended = false

    /**
     * Told, on the engine thread, when a window cannot be drawn on: then
     * none can be, as on a device whose graphics cannot draw see-through
     * windows, and the windows shown would only take touches.
     */
    var onFailed: (() -> Unit)? = null

    init {
        displayChanged()
        runner.afterFrame = ::place
    }

    /** Whether a finger on a character picks it up, or goes through to the app below. */
    fun setInteractive(on: Boolean) = runner.onEngineThread {
        interactive = on
        windows.forEach { it?.applyMode() }
    }

    fun setPaused(paused: Boolean) = runner.setPaused(paused)

    /** Whether anyone can see them: with the screen off or locked, nothing is drawn. */
    fun setShown(shown: Boolean) {
        this.shown = shown
        runner.setVisible(shown && !aside)
    }

    /**
     * Step aside while the scene is being edited in the app: every window
     * taken away and nothing drawn. Coming back, the engine first takes up
     * what the editor saved, so the characters return as it left them,
     * rather than as they were, then changed a moment later.
     */
    fun setAside(aside: Boolean) {
        if (this.aside == aside) return
        this.aside = aside
        if (aside) {
            // Drawing stops first: a frame between would show the windows again.
            runner.setVisible(false)
            runner.onEngineThread { takeAwayWindows() }
        } else {
            runner.onEngineThread { handle -> NativeEngine.call(handle, FOLLOW_SAVES) }
            runner.setVisible(shown)
        }
    }

    /** The display turned or changed size: the characters walk on it as it now is. */
    fun displayChanged() {
        val size = displaySize()
        runner.setStage(size.width, size.height)
    }

    /**
     * Take every window away, then end the engine.
     *
     * The windows go first, ahead of whatever waits on the engine's thread.
     * And no frame may show them again: a window taken away is one the
     * engine asks back at its next frame (as after stepping aside), and a
     * frame that ran between the two would have put windows back on screen
     * that nothing then took away, frozen there until the app was stopped
     * by force.
     */
    fun release() {
        ended = true
        val asked = SystemClock.elapsedRealtime()
        runner.onEngineThreadFirst {
            val shown = stack.size
            takeAwayWindows()
            Log.i(TAG, "$shown floating window(s) taken away ${SystemClock.elapsedRealtime() - asked} ms after stopping")
        }
        runner.release()
    }

    /** Every window off screen: each one, whatever taking another away did. */
    private fun takeAwayWindows() {
        for (window in stack) {
            try {
                window.hide()
            } catch (e: RuntimeException) {
                Log.w(TAG, "A floating window could not be taken away: ${e.message}")
            }
        }
        stack.clear()
        windows.fill(null)
    }

    /**
     * After a frame: show, move and take away windows as the engine says,
     * stacked as the scene draws them. Windows of one kind stack in the
     * order they are shown, so those above the first out of place are
     * shown again, in order — only when the scene's order changes.
     */
    private fun place(handle: Long) {
        if (aside || ended) return
        val rects = NativeEngine.floatingWindows(handle) ?: return
        val layers = IntArray(windows.size)
        for (slot in windows.indices) {
            val at = slot * WINDOW_INTS
            val width = rects[at + 2]
            val window = windows[slot]
            layers[slot] = rects[at + 4]
            when {
                width <= 0 -> if (window != null) {
                    window.hide()
                    stack.remove(window)
                    windows[slot] = null
                }
                window == null -> windows[slot] = CharacterWindow(slot, handle, rects[at], rects[at + 1], width, rects[at + 3])
                else -> window.moveTo(rects[at], rects[at + 1], width, rects[at + 3])
            }
        }
        val wanted = windows.filterNotNull().sortedBy { layers[it.slot] }
        var kept = 0
        while (kept < stack.size && kept < wanted.size && stack[kept] === wanted[kept]) kept++
        while (stack.size > kept) stack.removeAt(stack.lastIndex).hide()
        for (window in wanted.drop(kept)) {
            if (window.show()) {
                stack += window
            } else {
                windows[window.slot] = null
            }
        }
    }

    private fun displaySize(): SizeF {
        val (width, height) = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val bounds = windowManager.currentWindowMetrics.bounds
            bounds.width() to bounds.height()
        } else {
            val metrics = DisplayMetrics()
            @Suppress("DEPRECATION")
            windowManager.defaultDisplay.getRealMetrics(metrics)
            metrics.widthPixels to metrics.heightPixels
        }
        return SizeF(width / density, height / density)
    }

    /**
     * One character's window: a surface for the engine, touches for the
     * character. Or, in [NativeEngine.MARKS_SLOT], the hearts' and speech
     * bubbles' window, which takes no touch and is not read out.
     */
    @SuppressLint("ClickableViewAccessibility") // A drag of the character; no click action to offer.
    private inner class CharacterWindow(
        val slot: Int,
        private val handle: Long,
        x: Int,
        y: Int,
        width: Int,
        height: Int,
    ) : SurfaceHolder.Callback {
        private var attached = false
        private val marks = slot == NativeEngine.MARKS_SLOT
        private val view = SurfaceView(windowContext).apply {
            setZOrderOnTop(true)
            holder.setFormat(PixelFormat.TRANSLUCENT)
            holder.addCallback(this@CharacterWindow)
            if (marks) {
                importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
            } else {
                contentDescription = NativeEngine.floatingName(handle, slot)
                setOnTouchListener { _, event ->
                    NativeEngine.floatingPointer(handle, event.actionMasked, event.rawX, event.rawY)
                    runner.frameSoon()
                    true
                }
            }
        }
        private val params = WindowManager.LayoutParams(
            width,
            height,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            0,
            PixelFormat.TRANSLUCENT,
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            this.x = x
            this.y = y
            // Placed on the whole display, as the engine lays the scene out.
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                fitInsetsTypes = 0
                layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
            } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
            }
            title = if (marks) "animaEngine marks" else "animaEngine character"
        }

        private var shown = false

        init {
            setMode()
        }

        /** On screen, above the windows shown before; false when Android refuses it. */
        fun show(): Boolean = try {
            windowManager.addView(view, params)
            shown = true
            true
        } catch (e: RuntimeException) {
            // The permission gone, which the service hears of, or a screen
            // that hides overlays.
            Log.w(TAG, "A floating window could not be shown: ${e.message}")
            false
        }

        fun applyMode() {
            setMode()
            if (shown) windowManager.updateViewLayout(view, params)
        }

        fun moveTo(x: Int, y: Int, width: Int, height: Int) {
            if (params.x == x && params.y == y && params.width == width && params.height == height) return
            params.x = x
            params.y = y
            params.width = width
            params.height = height
            if (shown) windowManager.updateViewLayout(view, params)
        }

        /** Off screen, its surface let go of first (`surfaceDestroyed`, run by the removal). */
        fun hide() {
            if (!shown) return
            shown = false
            windowManager.removeViewImmediate(view)
        }

        private fun setMode() {
            val base = WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS or
                WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED
            if (interactive && !marks) {
                params.flags = base or WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL
                params.alpha = 1f
            } else {
                params.flags = base or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
                params.alpha = passiveAlpha
            }
        }

        override fun surfaceCreated(holder: SurfaceHolder) = Unit

        override fun surfaceChanged(holder: SurfaceHolder, format: Int, width: Int, height: Int) {
            try {
                if (attached) {
                    NativeEngine.resizeWindow(handle, slot, width, height)
                } else {
                    NativeEngine.attachWindow(handle, slot, holder.surface, width, height)
                    attached = true
                }
            } catch (e: EngineException) {
                Log.w(TAG, "A floating window has no surface: ${e.message}")
                onFailed?.invoke()
            }
            runner.frameSoon()
        }

        override fun surfaceDestroyed(holder: SurfaceHolder) {
            attached = false
            // Thrown from here, it would cut the window's removal short.
            try {
                NativeEngine.detachWindow(handle, slot)
            } catch (e: EngineException) {
                Log.w(TAG, "A floating window's surface was let go of badly: ${e.message}")
            }
        }
    }

    private companion object {
        const val TAG = "animaEngine"

        /** `NativeEngine.floatingWindows` gives this many numbers a slot. */
        const val WINDOW_INTS = 5

        /** Take up the app's last save now (`crates/anima-android/src/commands.rs`). */
        const val FOLLOW_SAVES = "{\"op\":\"follow_saves\"}"

        /** A context for windows above other apps on the main display. */
        fun overlayContext(context: Context): Context {
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return context
            val display = context.getSystemService(DisplayManager::class.java).getDisplay(Display.DEFAULT_DISPLAY)
            return context.createDisplayContext(display)
                .createWindowContext(WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY, null)
        }

        /** As opaque as a window may be and still let touches through to the app below. */
        fun passiveAlpha(context: Context): Float =
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                context.getSystemService(InputManager::class.java).maximumObscuringOpacityForTouch.coerceIn(0f, 1f)
            } else {
                1f
            }
    }
}
