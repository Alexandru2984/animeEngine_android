package eu.animaengine.android.floating

import android.annotation.SuppressLint
import android.app.PendingIntent
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.drawable.Icon
import android.os.Build
import android.provider.Settings
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import android.util.Log
import eu.animaengine.android.MainActivity
import eu.animaengine.android.R
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

/**
 * The floating characters' Quick Settings tile: on while they float (paused
 * or not), and a tap starts or stops them.
 *
 * Starting needs the permission to draw over other apps, which only the
 * app's screen asks for; without it, a tap opens that screen. Android may
 * also refuse a foreground service started from the background
 * (`ForegroundServiceStartNotAllowedException`); then too the tap opens the
 * screen, where the user starts them. A long press opens it as well
 * (`.FloatingTileSettings`, `ACTION_QS_TILE_PREFERENCES`).
 */
class FloatingTileService : TileService() {
    private var listening: CoroutineScope? = null

    override fun onStartListening() {
        super.onStartListening()
        val scope = MainScope().also { listening = it }
        scope.launch { FloatingService.state.collect(::show) }
    }

    override fun onStopListening() {
        listening?.cancel()
        listening = null
        super.onStopListening()
    }

    override fun onClick() {
        super.onClick()
        when {
            FloatingService.state.value != FloatingState.STOPPED -> FloatingService.stop(this)
            !Settings.canDrawOverlays(this) -> openScreen()
            else -> try {
                FloatingService.start(this)
            } catch (e: IllegalStateException) {
                // ForegroundServiceStartNotAllowedException, from Android 12.
                Log.i(TAG, "Not started from the tile: ${e.message}")
                openScreen()
            }
        }
    }

    private fun show(state: FloatingState) {
        val tile = qsTile ?: return
        tile.state = if (state == FloatingState.STOPPED) Tile.STATE_INACTIVE else Tile.STATE_ACTIVE
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            tile.subtitle = if (state == FloatingState.PAUSED) getString(R.string.tile_paused) else null
        }
        tile.updateTile()
    }

    /** The app, on the floating characters' screen, with Quick Settings folded away. */
    @SuppressLint("StartActivityAndCollapseDeprecated")
    private fun openScreen() {
        val intent = Intent(this, MainActivity::class.java)
            .putExtra(MainActivity.EXTRA_OPEN, MainActivity.OPEN_FLOATING)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            startActivityAndCollapse(
                PendingIntent.getActivity(this, 0, intent, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT),
            )
        } else {
            @Suppress("DEPRECATION")
            startActivityAndCollapse(intent)
        }
    }

    companion object {
        private const val TAG = "animaEngine"

        fun component(context: Context) = ComponentName(context, FloatingTileService::class.java)

        fun icon(context: Context): Icon = Icon.createWithResource(context, R.drawable.ic_floating)
    }
}
