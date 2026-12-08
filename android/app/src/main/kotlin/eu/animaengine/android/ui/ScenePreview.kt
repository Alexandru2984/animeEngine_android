package eu.animaengine.android.ui

import android.annotation.SuppressLint
import android.view.MotionEvent
import android.view.SurfaceHolder
import android.view.SurfaceView
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import eu.animaengine.android.R
import eu.animaengine.android.engine.EngineRunner

/**
 * The engine drawing a scene into a [SurfaceView]: the surface's lifecycle
 * goes to [runner], and the scene holds still while the screen is out of
 * sight (stopped activity).
 */
@Composable
fun ScenePreview(
    runner: EngineRunner,
    modifier: Modifier = Modifier,
    stageAspect: Float? = null,
    shape: Shape = RectangleShape,
    onTouchEnd: () -> Unit = {},
) {
    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner, runner) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_START -> runner.setVisible(true)
                Lifecycle.Event.ON_STOP -> runner.setVisible(false)
                else -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }
    val description = stringResource(R.string.preview_description)
    val touchEnd = rememberUpdatedState(onTouchEnd)
    // The stage whole, as the screen shows it, in the middle of the space.
    Box(modifier, contentAlignment = Alignment.Center) {
        val shaped = if (stageAspect != null) Modifier.aspectRatio(stageAspect) else Modifier.fillMaxSize()
        AndroidView(
            factory = { context -> engineSurface(context, runner) { touchEnd.value() } },
            modifier = shaped.clip(shape).semantics { contentDescription = description },
        )
    }
}

@SuppressLint("ClickableViewAccessibility") // Touches feed the engine; the preview has no click action.
private fun engineSurface(
    context: android.content.Context,
    runner: EngineRunner,
    onTouchEnd: () -> Unit,
): SurfaceView =
    SurfaceView(context).apply {
        holder.addCallback(SurfaceBinding(runner, resources.displayMetrics.density))
        setOnTouchListener { _, event: MotionEvent ->
            runner.pointer(event)
            val action = event.actionMasked
            if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL) onTouchEnd()
            true
        }
    }

/** Hands a [SurfaceHolder]'s surface to the engine and takes it back before it is destroyed. */
class SurfaceBinding(private val runner: EngineRunner, private val density: Float) : SurfaceHolder.Callback {
    private var attached = false

    override fun surfaceCreated(holder: SurfaceHolder) = Unit

    override fun surfaceChanged(holder: SurfaceHolder, format: Int, width: Int, height: Int) {
        if (attached) {
            runner.resize(holder.surface, width, height)
        } else {
            runner.attachSurface(holder.surface, width, height, density)
            attached = true
        }
    }

    override fun surfaceDestroyed(holder: SurfaceHolder) {
        runner.detachSurfaceBlocking(holder.surface)
        attached = false
    }
}
