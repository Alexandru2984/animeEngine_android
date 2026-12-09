package eu.animaengine.android.ui

import android.app.Application
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CenterAlignedTopAppBar
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import eu.animaengine.android.AnimaApp
import eu.animaengine.android.R
import eu.animaengine.android.engine.EngineException
import eu.animaengine.android.engine.EngineStatus
import kotlinx.coroutines.launch

/** The home screen's view of the app engine: what scene it shows, and whether it is paused. */
class HomeViewModel(app: Application) : AndroidViewModel(app) {
    private val anima = app as AnimaApp
    val runner = anima.engine
    val stageAspect = anima.stageAspect
    var paused by mutableStateOf(false)
        private set
    var activeScene by mutableStateOf<String?>(null)
        private set
    var characters by mutableIntStateOf(0)
        private set
    /** What the user must be told, one at a time: a config that could not be read. */
    var notices by mutableStateOf<List<String>>(emptyList())
        private set

    fun dismissNotice() {
        notices = notices.drop(1)
    }

    fun togglePause() {
        paused = !paused
        runner.setPaused(paused)
    }

    /** What the scene is now: back from the editor or the scenes, it may have changed. */
    fun refresh() {
        viewModelScope.launch {
            try {
                val state = anima.client.state()
                activeScene = state.activeScene
                characters = state.characters.size
                anima.applyFrameRate(anima.client.settings().frameRate)
                if (!anima.noticesAsked) {
                    anima.noticesAsked = true
                    notices = anima.client.notices()
                }
            } catch (_: EngineException) {
                // The status line says why.
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HomeScreen(
    viewModel: HomeViewModel,
    onEdit: () -> Unit,
    onScenes: () -> Unit,
    onLibrary: () -> Unit,
    onWallpaper: () -> Unit,
    onFloating: () -> Unit,
    onSettings: () -> Unit,
) {
    val status by viewModel.runner.status.collectAsStateWithLifecycle()
    val ready = status is EngineStatus.Ready
    // On arrival, and each time the engine comes up.
    LaunchedEffect(ready) { if (ready) viewModel.refresh() }
    viewModel.notices.firstOrNull()?.let { notice ->
        AlertDialog(
            onDismissRequest = viewModel::dismissNotice,
            text = { Text(notice) },
            confirmButton = {
                TextButton(onClick = viewModel::dismissNotice) { Text(stringResource(R.string.action_close)) }
            },
        )
    }

    Scaffold(
        topBar = {
            CenterAlignedTopAppBar(
                title = { Text(stringResource(R.string.app_name)) },
                actions = {
                    IconButton(onClick = onSettings) {
                        AppIcon(R.drawable.ic_settings, stringResource(R.string.settings_title))
                    }
                },
            )
        },
    ) { padding ->
        BoxWithConstraints(Modifier.fillMaxSize().padding(padding)) {
            val wide = maxWidth > maxHeight && maxWidth >= 600.dp
            val preview = @Composable { modifier: Modifier ->
                Box(modifier.padding(16.dp)) {
                    ScenePreview(
                        viewModel.runner,
                        Modifier.fillMaxSize(),
                        stageAspect = viewModel.stageAspect,
                        shape = MaterialTheme.shapes.large,
                    )
                    StatusOverlay(status, viewModel.paused, Modifier.align(Alignment.TopCenter))
                    FilledTonalIconButton(
                        onClick = viewModel::togglePause,
                        enabled = ready,
                        modifier = Modifier.align(Alignment.BottomEnd).padding(12.dp),
                    ) {
                        if (viewModel.paused) {
                            AppIcon(R.drawable.ic_play, stringResource(R.string.action_resume))
                        } else {
                            AppIcon(R.drawable.ic_pause, stringResource(R.string.action_pause))
                        }
                    }
                }
            }
            val actions = @Composable { modifier: Modifier ->
                Column(
                    modifier.verticalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 8.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Text(
                        viewModel.activeScene ?: stringResource(R.string.home_unsaved_scene),
                        style = MaterialTheme.typography.titleLarge,
                    )
                    Text(
                        pluralStringResource(R.plurals.home_characters, viewModel.characters, viewModel.characters),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Button(onClick = onEdit, enabled = ready, modifier = Modifier.fillMaxWidth()) {
                        Text(stringResource(R.string.home_edit_scene))
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        OutlinedButton(onClick = onScenes, enabled = ready, modifier = Modifier.weight(1f)) {
                            Text(stringResource(R.string.scenes_title))
                        }
                        OutlinedButton(onClick = onLibrary, enabled = ready, modifier = Modifier.weight(1f)) {
                            Text(stringResource(R.string.library_title))
                        }
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        OutlinedButton(onClick = onWallpaper, enabled = ready, modifier = Modifier.weight(1f)) {
                            Text(stringResource(R.string.wallpaper_title))
                        }
                        OutlinedButton(onClick = onFloating, enabled = ready, modifier = Modifier.weight(1f)) {
                            Text(stringResource(R.string.floating_title))
                        }
                    }
                }
            }
            if (wide) {
                Row(Modifier.fillMaxSize()) {
                    preview(Modifier.weight(1f).fillMaxHeight())
                    actions(Modifier.width(320.dp).fillMaxHeight())
                }
            } else {
                Column(Modifier.fillMaxSize()) {
                    preview(Modifier.weight(1f).fillMaxWidth())
                    actions(Modifier.fillMaxWidth())
                }
            }
        }
    }
}

@Composable
private fun StatusOverlay(status: EngineStatus, paused: Boolean, modifier: Modifier = Modifier) {
    val text = when (status) {
        EngineStatus.Starting -> stringResource(R.string.engine_starting)
        is EngineStatus.Failed -> stringResource(R.string.engine_failed, status.message)
        is EngineStatus.Ready -> if (paused) stringResource(R.string.engine_paused) else null
    } ?: return
    Surface(
        modifier = modifier.padding(12.dp),
        color = if (status is EngineStatus.Failed) {
            MaterialTheme.colorScheme.errorContainer
        } else {
            MaterialTheme.colorScheme.surfaceContainerHigh
        },
        shape = MaterialTheme.shapes.medium,
        tonalElevation = 2.dp,
    ) {
        Text(text, modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp))
    }
}
