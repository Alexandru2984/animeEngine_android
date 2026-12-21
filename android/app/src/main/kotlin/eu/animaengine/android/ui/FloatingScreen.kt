package eu.animaengine.android.ui

import android.Manifest
import android.app.Application
import android.app.StatusBarManager
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.RequiresApi
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import androidx.core.net.toUri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import eu.animaengine.android.AnimaApp
import eu.animaengine.android.R
import eu.animaengine.android.engine.NativeEngine
import eu.animaengine.android.floating.FloatingService
import eu.animaengine.android.floating.FloatingState
import eu.animaengine.android.floating.FloatingTileService
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.launch

/**
 * The floating characters: whether Android lets the app draw over other
 * apps, and starting, pausing and stopping them ([FloatingService]).
 */
class FloatingViewModel(app: Application) : AndroidViewModel(app) {
    private val anima = app as AnimaApp
    val state = FloatingService.state
    val touches = anima.settings.floatingTouches
    var canDraw by mutableStateOf(Settings.canDrawOverlays(app))
        private set
    var notifications by mutableStateOf(true)
        private set
    val messages = MutableSharedFlow<String>(extraBufferCapacity = 4)

    /** What the user may have changed in Android's settings, back from them. */
    fun refresh() {
        canDraw = Settings.canDrawOverlays(getApplication())
        notifications = NotificationManagerCompat.from(getApplication()).areNotificationsEnabled()
    }

    fun start() {
        refresh()
        if (canDraw) FloatingService.start(getApplication())
    }

    fun stop() = FloatingService.stop(getApplication())

    fun setPaused(paused: Boolean) = FloatingService.setPaused(getApplication(), paused)

    fun setTouches(on: Boolean) = viewModelScope.launch { anima.settings.setFloatingTouches(on) }

    /** Ask Android to add their Quick Settings tile; Android asks the user. */
    @RequiresApi(Build.VERSION_CODES.TIRAMISU)
    fun addTile() {
        val app = getApplication<Application>()
        app.getSystemService(StatusBarManager::class.java).requestAddTileService(
            FloatingTileService.component(app),
            app.getString(R.string.floating_title),
            FloatingTileService.icon(app),
            app.mainExecutor,
        ) { result ->
            val said = when (result) {
                StatusBarManager.TILE_ADD_REQUEST_RESULT_TILE_ADDED -> R.string.tile_added
                StatusBarManager.TILE_ADD_REQUEST_RESULT_TILE_ALREADY_ADDED -> R.string.tile_already_added
                else -> null
            }
            said?.let { messages.tryEmit(app.getString(it)) }
        }
    }

    fun noOverlaySettings() {
        messages.tryEmit(getApplication<Application>().getString(R.string.floating_no_permission_screen))
    }
}

/**
 * Android's page where the user lets this app draw over others. Opened only
 * when the user asks for it here; false when the device has no such page.
 */
private fun openOverlaySettings(context: Context): Boolean = try {
    context.startActivity(
        Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, "package:${context.packageName}".toUri()),
    )
    true
} catch (_: ActivityNotFoundException) {
    false
}

@Composable
fun FloatingScreen(viewModel: FloatingViewModel, onBack: () -> Unit) {
    val context = LocalContext.current
    val snackbar = remember { SnackbarHostState() }
    ShowMessages(viewModel.messages, snackbar)
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { viewModel.refresh() }
    val state by viewModel.state.collectAsStateWithLifecycle()
    val touches by viewModel.touches.collectAsStateWithLifecycle(initialValue = true)
    // The notification is how they are paused and stopped from anywhere: ask
    // for it on the way; they float whatever the answer.
    val askNotifications = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
        viewModel.start()
    }
    val start = {
        val ask = Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) !=
            PackageManager.PERMISSION_GRANTED
        if (ask) askNotifications.launch(Manifest.permission.POST_NOTIFICATIONS) else viewModel.start()
    }

    Scaffold(
        topBar = { BackTopBar(stringResource(R.string.floating_title), onBack) },
        snackbarHost = { MessageHost(snackbar) },
    ) { padding ->
        Column(Modifier.fillMaxSize().padding(padding).verticalScroll(rememberScrollState())) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    stringResource(
                        when (state) {
                            FloatingState.STOPPED -> R.string.floating_stopped
                            FloatingState.RUNNING -> R.string.floating_running
                            FloatingState.PAUSED -> R.string.floating_paused
                        },
                    ),
                    style = MaterialTheme.typography.titleMedium,
                )
                when {
                    state != FloatingState.STOPPED -> Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        val paused = state == FloatingState.PAUSED
                        OutlinedButton(onClick = { viewModel.setPaused(!paused) }, modifier = Modifier.weight(1f)) {
                            Text(stringResource(if (paused) R.string.action_resume else R.string.action_pause))
                        }
                        Button(onClick = viewModel::stop, modifier = Modifier.weight(1f)) {
                            Text(stringResource(R.string.action_stop))
                        }
                    }
                    viewModel.canDraw -> Button(onClick = start, modifier = Modifier.fillMaxWidth()) {
                        Text(stringResource(R.string.floating_start))
                    }
                    else -> {
                        Hint(stringResource(R.string.floating_permission_hint))
                        Button(
                            onClick = { if (!openOverlaySettings(context)) viewModel.noOverlaySettings() },
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Text(stringResource(R.string.floating_permission_open))
                        }
                    }
                }
                // Starting asks for notifications; once floating, say how to stop them without.
                val withoutNotifications = state != FloatingState.STOPPED && !viewModel.notifications
                Hint(
                    stringResource(
                        if (withoutNotifications) R.string.floating_no_notifications_hint else R.string.floating_notification_hint,
                    ),
                )
            }

            Section(stringResource(R.string.floating_tile_section))
            Column(Modifier.padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    Hint(stringResource(R.string.floating_tile_hint))
                    OutlinedButton(onClick = viewModel::addTile, modifier = Modifier.fillMaxWidth()) {
                        Text(stringResource(R.string.floating_add_tile))
                    }
                } else {
                    Hint(stringResource(R.string.floating_tile_hint_edit))
                }
            }

            Section(stringResource(R.string.wallpaper_touch_section))
            Column(Modifier.padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                ToggleRow(stringResource(R.string.floating_touch), touches, viewModel::setTouches)
                Hint(stringResource(if (touches) R.string.floating_touch_on_hint else R.string.floating_touch_off_hint))
            }

            Section(stringResource(R.string.floating_notes))
            Column(
                Modifier.padding(horizontal = 16.dp).padding(bottom = 16.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Hint(pluralStringResource(R.plurals.floating_note_limit, NativeEngine.MAX_FLOATING, NativeEngine.MAX_FLOATING))
                Hint(stringResource(R.string.floating_note_scene))
                Hint(stringResource(R.string.floating_note_hidden))
            }
        }
    }
}
