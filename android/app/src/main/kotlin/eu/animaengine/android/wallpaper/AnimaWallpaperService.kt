package eu.animaengine.android.wallpaper

import android.app.WallpaperColors
import android.graphics.BitmapFactory
import android.graphics.Color
import android.os.Build
import android.service.wallpaper.WallpaperService
import android.util.Log
import android.view.MotionEvent
import android.view.SurfaceHolder
import androidx.annotation.RequiresApi
import eu.animaengine.android.AnimaApp
import eu.animaengine.android.engine.EngineClient
import eu.animaengine.android.engine.EngineException
import eu.animaengine.android.engine.EngineRunner
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * animaEngine as the system's live wallpaper: the scene the app saved,
 * drawn by the engine behind the user's apps.
 *
 * Android makes an [Engine] for each place it shows the wallpaper — the
 * one set, the picker's preview before the user confirms, a lock screen's
 * — and several may live at once. Each has a runner of its own: its own
 * thread, its own engine instance, its own surface. The instance is a
 * viewer: it never writes the scene, and takes it up again when the app
 * saves it. Out of sight nothing ticks or draws, and coming back the
 * scene goes on from where it was, not fast-forwarded. The wallpaper's
 * own lifecycle is all the execution it needs: no foreground service.
 */
class AnimaWallpaperService : WallpaperService() {
    override fun onCreateEngine(): Engine = SceneWallpaper()

    private inner class SceneWallpaper : Engine() {
        private val anima = application as AnimaApp
        private val scope = MainScope()
        private var runner: EngineRunner? = null
        private var attached = false

        /** The backdrop's colours for the system's, worked out off the main thread. */
        private var colors: WallpaperColors? = null

        override fun onCreate(surfaceHolder: SurfaceHolder) {
            super.onCreate(surfaceHolder)
            val runner = EngineRunner(applicationContext, if (isPreview) "wallpaper-preview" else "wallpaper", editable = false)
            this.runner = runner
            // Held until Android says it is in sight.
            runner.setVisible(false)
            runner.setStage(anima.stage.width, anima.stage.height)
            val client = EngineClient(runner)
            scope.launch {
                anima.settings.backdrop.collect { backdrop ->
                    try {
                        client.setBackdrop(backdrop.toJson())
                    } catch (e: EngineException) {
                        Log.w(TAG, "The backdrop could not be drawn: ${e.message}")
                    }
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1) {
                        colors = withContext(Dispatchers.IO) { colorsOf(backdrop) }
                        notifyColorsChanged()
                    }
                }
            }
            scope.launch { anima.settings.wallpaperTouches.collect { setTouchEventsEnabled(it) } }
            scope.launch { anima.framesPerSecond.collect(runner::setFrameRate) }
            if (anima.frameRate.value == null) {
                // The app has not read the setting in this process yet.
                scope.launch {
                    try {
                        anima.frameRate.compareAndSet(null, client.settings().frameRate)
                    } catch (e: EngineException) {
                        Log.w(TAG, "The frame rate could not be read: ${e.message}")
                    }
                }
            }
        }

        override fun onSurfaceChanged(holder: SurfaceHolder, format: Int, width: Int, height: Int) {
            super.onSurfaceChanged(holder, format, width, height)
            val runner = runner ?: return
            if (attached) {
                runner.resize(holder.surface, width, height)
            } else {
                runner.attachSurface(holder.surface, width, height, resources.displayMetrics.density)
                attached = true
            }
        }

        override fun onSurfaceDestroyed(holder: SurfaceHolder) {
            // The engine lets go of the surface before this returns.
            runner?.detachSurfaceBlocking(holder.surface)
            attached = false
            super.onSurfaceDestroyed(holder)
        }

        override fun onVisibilityChanged(visible: Boolean) {
            runner?.setVisible(visible)
        }

        /** Only delivered while the user lets touches move the characters (`setTouchEventsEnabled`). */
        override fun onTouchEvent(event: MotionEvent) {
            runner?.pointer(event)
        }

        @RequiresApi(Build.VERSION_CODES.O_MR1)
        override fun onComputeColors(): WallpaperColors? = colors

        override fun onDestroy() {
            scope.cancel()
            runner?.release()
            runner = null
            attached = false
            super.onDestroy()
        }

        @RequiresApi(Build.VERSION_CODES.O_MR1)
        private fun colorsOf(backdrop: WallpaperBackdrop): WallpaperColors? {
            backdrop.colors()?.let { (main, second) ->
                return WallpaperColors(Color.valueOf(main), Color.valueOf(second), null)
            }
            val file = WallpaperBackdrop.pictureFile(applicationContext)
            val options = BitmapFactory.Options().apply { inSampleSize = PICTURE_SAMPLE }
            val bitmap = BitmapFactory.decodeFile(file.path, options) ?: return null
            return try {
                WallpaperColors.fromBitmap(bitmap)
            } finally {
                bitmap.recycle()
            }
        }
    }

    private companion object {
        const val TAG = "animaEngine"

        /** The picture read at an eighth a side: plenty for its colours. */
        const val PICTURE_SAMPLE = 8
    }
}
