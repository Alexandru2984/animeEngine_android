package eu.animaengine.android.engine

import android.content.Context
import android.os.Handler
import android.os.HandlerThread
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import android.view.Choreographer
import android.view.MotionEvent
import android.view.Surface
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.suspendCancellableCoroutine
import org.json.JSONObject
import java.time.LocalTime
import java.time.temporal.ChronoUnit
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/** What a runtime's engine is doing, for the UI to show. */
sealed interface EngineStatus {
    data object Starting : EngineStatus
    data class Ready(val running: Boolean) : EngineStatus
    data class Failed(val message: String) : EngineStatus
}

/**
 * One engine instance and the thread it lives and draws on.
 *
 * Every native call for the engine happens on this thread, which the engine
 * is bound to. Frames come from the thread's [Choreographer], at most
 * [frameRate] a second, and only while a surface is attached and the
 * runtime is visible and not paused: out of sight nothing ticks or draws.
 * Methods may be called from any thread.
 *
 * The app's runner is [editable]; a wallpaper's only shows the scene. The
 * floating characters' runner draws on the windows [afterFrame] places.
 *
 * The app's runner may [sleep] while nothing shows or edits its scene: the
 * engine, and the frames it decoded, go, and the next call that needs them
 * makes them again from the saved scene.
 */
class EngineRunner(
    context: Context,
    private val name: String,
    private val editable: Boolean = true,
    /** Pixels a dp, for an engine showing floating characters rather than one surface (`crates/anima-android/src/floating.rs`). */
    private val floatingDensity: Float? = null,
) {
    private val appContext = context.applicationContext
    private val thread = HandlerThread("anima-$name").apply { start() }
    private val handler = Handler(thread.looper)

    private val _status = MutableStateFlow<EngineStatus>(EngineStatus.Starting)
    val status: StateFlow<EngineStatus> = _status.asStateFlow()

    // Owned by the engine thread.
    private var handle = 0L
    private var choreographer: Choreographer? = null
    private var attached = false
    /** The surface drawn on: only its own callbacks may resize or detach it. */
    private var surface: Surface? = null
    private var visible = true
    private var paused = false
    private var editing = false
    private var frameScheduled = false
    private var lastFrameNanos = 0L
    private var frameIntervalNanos = intervalFor(DEFAULT_FRAME_RATE)
    private val pointers = PointerQueue(MAX_QUEUED_POINTERS)
    /** Let go of by [sleep], to be made again when next needed. */
    private var asleep = false
    /** What [setStage] last said, for an engine made again. */
    private var stage: Pair<Float, Float>? = null
    /** Requests made again, in order, for an engine made again: by op, the last of each. */
    private val kept = LinkedHashMap<String, String>()

    /**
     * Run on the engine thread after each frame, with the engine's handle:
     * for the floating characters, placing their windows.
     */
    @Volatile
    var afterFrame: ((Long) -> Unit)? = null

    /** Something to draw: a surface, or the floating characters' windows. */
    private val presenting get() = attached || floatingDensity != null

    private val frameCallback = Choreographer.FrameCallback { now ->
        frameScheduled = false
        onFrame(now)
    }

    init {
        handler.post {
            try {
                NativeEngine.ensureInitialized(appContext)
                handle = NativeEngine.create(editable)
                floatingDensity?.let { NativeEngine.startFloating(handle, it) }
                choreographer = Choreographer.getInstance()
                publish()
            } catch (e: EngineException) {
                fail(e)
            }
        }
    }

    /** Draw on [surface], [width]×[height] pixels at [density] pixels a dp. */
    fun attachSurface(surface: Surface, width: Int, height: Int, density: Float) = handler.post {
        if (!awake()) return@post
        try {
            NativeEngine.attachSurface(handle, surface, width, height, density)
            this.surface = surface
            attached = true
            publish()
            scheduleFrame()
        } catch (e: EngineException) {
            attached = false
            fail(e)
        }
    }

    fun resize(surface: Surface, width: Int, height: Int) = handler.post {
        if (handle != 0L && attached && surface == this.surface) {
            call { NativeEngine.resize(handle, width, height) }
        }
    }

    /**
     * Stop drawing on [surface], and return only once the engine has let
     * go of it: a surface must not be touched after its destruction
     * callback returns. Another screen's surface, attached since, stays.
     */
    fun detachSurfaceBlocking(surface: Surface) = runAndWait {
        if (surface != this.surface) return@runAndWait
        if (handle != 0L && attached) {
            call { NativeEngine.detachSurface(handle) }
        }
        this.surface = null
        attached = false
        publish()
    }

    /** The runtime is in sight (or not): out of sight nothing ticks or draws. */
    fun setVisible(visible: Boolean) = handler.post {
        this.visible = visible
        applyRunning()
    }

    /** The user's pause, independent of visibility. */
    fun setPaused(paused: Boolean) = handler.post {
        this.paused = paused
        applyRunning()
    }

    /**
     * Lay the scene out on a [width]×[height] stage, in dp — the phone's
     * screen — and show it scaled on whatever surface it gets: a preview
     * then shows the scene as the screen will, and never moves anyone.
     */
    fun setStage(width: Float, height: Float) = handler.post {
        stage = width to height
        if (handle != 0L) call { NativeEngine.setStage(handle, width, height) }
    }

    /** The editor is open: it draws, paused or not, and marks the selection. */
    fun setEditing(editing: Boolean) = handler.post {
        this.editing = editing
        applyRunning()
    }

    /**
     * Ask the engine [request] (`crates/anima-android/src/commands.rs`) and
     * get its answer. A refusal — a bad name, a file the engine does not
     * take — comes back as an [EngineException], and leaves the runtime
     * running.
     *
     * A request to [keep] sets what the engine does not save — what a preview
     * shows behind the scene — and is made again for an engine made again
     * after [sleep].
     */
    suspend fun request(request: JSONObject, keep: Boolean = false): JSONObject = suspendCancellableCoroutine { cont ->
        val text = request.toString()
        val posted = handler.post {
            if (!awake()) {
                cont.resumeWithException(EngineException("The engine is not running"))
                return@post
            }
            // Touches first: a request after a tap sees what the tap did.
            drainPointers()
            try {
                val answer = JSONObject(NativeEngine.call(handle, text))
                if (keep) {
                    val op = request.optString("op")
                    kept.remove(op)
                    kept[op] = text
                }
                scheduleFrame()
                cont.resume(answer)
            } catch (e: EngineException) {
                cont.resumeWithException(e)
            }
        }
        if (!posted) cont.resumeWithException(EngineException("The engine has stopped"))
    }

    /** Run [block] on the engine thread with the engine's handle, if it has one. */
    fun onEngineThread(block: (Long) -> Unit) = handler.post { runWithHandle(block) }

    /**
     * As [onEngineThread], but ahead of everything already waiting there:
     * frames, touches and requests. For what cannot wait, such as taking
     * the floating characters' windows away when the user stops them.
     */
    fun onEngineThreadFirst(block: (Long) -> Unit) = handler.postAtFrontOfQueue { runWithHandle(block) }

    private fun runWithHandle(block: (Long) -> Unit) {
        if (awake()) {
            try {
                block(handle)
            } catch (e: EngineException) {
                fail(e)
            }
        }
    }

    /** Draw a frame soon: something changed that the next one shows. */
    fun frameSoon() = handler.post { scheduleFrame() }

    fun setFrameRate(framesPerSecond: Int) = handler.post {
        frameIntervalNanos = intervalFor(framesPerSecond)
    }

    /** A touch on the surface, in pixels; moves between frames are merged. */
    fun pointer(event: MotionEvent) {
        val action = event.actionMasked
        if (action != MotionEvent.ACTION_DOWN && action != MotionEvent.ACTION_MOVE &&
            action != MotionEvent.ACTION_UP && action != MotionEvent.ACTION_CANCEL
        ) return
        if (pointers.offer(PointerEvent(action, event.x, event.y))) {
            handler.post { drainPointers() }
        }
    }

    /** The engine's diagnostics, or null when it has none (failed, released). */
    fun diagnostics(): String? {
        var text: String? = null
        runAndWait { if (awake()) text = call { NativeEngine.diagnostics(handle) } }
        return text
    }

    /**
     * Let go of the engine, and the frames it decoded, if nothing shows or
     * edits its scene: no surface, not the editor's, not the floating
     * characters'. What it holds is saved first; the next call that needs
     * the engine makes it again from the saved scene, and only the undo
     * history is gone.
     */
    fun sleep() = handler.post {
        if (handle == 0L || attached || editing || floatingDensity != null) return@post
        choreographer?.removeFrameCallback(frameCallback)
        frameScheduled = false
        NativeEngine.destroy(handle)
        handle = 0L
        asleep = true
        Log.i(TAG, "Engine let go of while nothing shows it")
    }

    /** Destroy the engine and end its thread. The runner is unusable after. */
    fun release() {
        handler.post {
            choreographer?.removeFrameCallback(frameCallback)
            if (handle != 0L) {
                call { NativeEngine.detachSurface(handle) }
                NativeEngine.destroy(handle)
                handle = 0L
            }
            attached = false
            asleep = false
            // Ended from here, not at once: what was posted before — windows
            // taken away, and Android's own tidying up after them — still runs.
            thread.quitSafely()
        }
    }

    /**
     * Whether there is an engine to call, made again first if [sleep] let
     * go of it: with the stage, the pause and the kept requests it had.
     * On the engine thread.
     */
    private fun awake(): Boolean {
        if (handle != 0L) return true
        if (!asleep) return false
        asleep = false
        val since = SystemClock.elapsedRealtime()
        handle = try {
            NativeEngine.create(editable)
        } catch (e: EngineException) {
            fail(e)
            return false
        }
        stage?.let { (w, h) -> call { NativeEngine.setStage(handle, w, h) } }
        for (request in kept.values) {
            // Refused now (a picture since deleted), it was not when made:
            // the scene shows without it, as it would after a restart.
            try {
                NativeEngine.call(handle, request)
            } catch (e: EngineException) {
                Log.w(TAG, "A kept request was refused: ${e.message}")
            }
        }
        call { NativeEngine.setRunning(handle, visible && (!paused || editing)) }
        Log.i(TAG, "Engine made again in ${SystemClock.elapsedRealtime() - since} ms")
        return true
    }

    private fun applyRunning() {
        if (handle == 0L) return
        val running = visible && (!paused || editing)
        call { NativeEngine.setRunning(handle, running) }
        publish()
        if (running) scheduleFrame()
    }

    private fun scheduleFrame() {
        if (frameScheduled || !presenting || !visible || (paused && !editing) || handle == 0L) return
        frameScheduled = true
        choreographer?.postFrameCallback(frameCallback)
    }

    private fun onFrame(nowNanos: Long) {
        if (!presenting || !visible || (paused && !editing) || handle == 0L) return
        if (nowNanos - lastFrameNanos >= frameIntervalNanos - FRAME_SLACK_NANOS) {
            lastFrameNanos = nowNanos
            drainPointers()
            val going = try {
                NativeEngine.frame(handle)
            } catch (e: EngineException) {
                attached = false
                fail(e)
                return
            }
            try {
                afterFrame?.invoke(handle)
            } catch (e: EngineException) {
                fail(e)
                return
            }
            if (!going) return
        }
        scheduleFrame()
    }

    private fun drainPointers() {
        if (handle == 0L) {
            pointers.clear()
            return
        }
        while (true) {
            val p = pointers.poll() ?: break
            call { NativeEngine.pointer(handle, p.action, p.x, p.y) }
        }
    }

    private fun publish() {
        if (_status.value !is EngineStatus.Failed) {
            _status.value = EngineStatus.Ready(running = presenting && visible && (!paused || editing))
        }
    }

    private fun fail(e: EngineException) {
        val message = e.message ?: "unknown engine error"
        Log.w(TAG, "Engine failed: $message")
        record(name, message)
        _status.value = EngineStatus.Failed(message)
    }

    private inline fun <T> call(block: () -> T): T? = try {
        block()
    } catch (e: EngineException) {
        fail(e)
        null
    }

    private fun runAndWait(block: () -> Unit) {
        if (Looper.myLooper() == thread.looper) {
            block()
            return
        }
        val done = CountDownLatch(1)
        val posted = handler.post {
            try {
                block()
            } finally {
                done.countDown()
            }
        }
        if (posted && !done.await(WAIT_SECONDS, TimeUnit.SECONDS)) {
            Log.w(TAG, "Engine thread did not answer within ${WAIT_SECONDS}s")
        }
    }

    companion object {
        private const val TAG = "animaEngine"
        const val DEFAULT_FRAME_RATE = 30
        private const val MAX_QUEUED_POINTERS = 32
        private const val WAIT_SECONDS = 5L
        /** A frame due within this much is drawn now rather than a whole vsync late. */
        private const val FRAME_SLACK_NANOS = 2_000_000L

        fun intervalFor(framesPerSecond: Int): Long =
            1_000_000_000L / framesPerSecond.coerceIn(1, 120)

        private const val MAX_FAILURES = 8
        private val failures = mutableListOf<String>()

        /**
         * The last few failures of every runner in this process, oldest
         * first, for the diagnostics a person may copy: the wallpaper's and
         * the floating characters' too, which no screen of the app shows.
         * Kept in memory only, and gone with the process.
         */
        fun recentFailures(): List<String> = synchronized(failures) { failures.toList() }

        private fun record(name: String, message: String) = synchronized(failures) {
            if (failures.size == MAX_FAILURES) failures.removeAt(0)
            failures.add("${LocalTime.now().truncatedTo(ChronoUnit.SECONDS)} $name: $message")
        }
    }
}

/** A touch for the engine: a masked `MotionEvent` action and its position. */
data class PointerEvent(val action: Int, val x: Float, val y: Float)

/**
 * Touches waiting for the engine thread, bounded. A move replaces a move
 * still waiting behind it; a full queue drops the newest move but never a
 * finger going down or up, which displaces the oldest move instead.
 */
class PointerQueue(private val capacity: Int) {
    private val events = ArrayDeque<PointerEvent>()

    /** Queue [event]; true when the queue was empty (the consumer must be woken). */
    @Synchronized
    fun offer(event: PointerEvent): Boolean {
        val wasEmpty = events.isEmpty()
        val last = events.lastOrNull()
        if (event.action == MotionEvent.ACTION_MOVE && last?.action == MotionEvent.ACTION_MOVE) {
            events[events.lastIndex] = event
            return false
        }
        if (events.size >= capacity) {
            val oldestMove = events.indexOfFirst { it.action == MotionEvent.ACTION_MOVE }
            when {
                event.action == MotionEvent.ACTION_MOVE -> return false
                oldestMove >= 0 -> events.removeAt(oldestMove)
                else -> events.removeFirst()
            }
        }
        events.addLast(event)
        return wasEmpty
    }

    @Synchronized
    fun poll(): PointerEvent? = events.removeFirstOrNull()

    @Synchronized
    fun clear() = events.clear()

    @Synchronized
    fun size(): Int = events.size
}
