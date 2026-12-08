package eu.animaengine.android.ui

import android.app.Application
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CenterAlignedTopAppBar
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import eu.animaengine.android.R
import eu.animaengine.android.engine.EngineRunner
import eu.animaengine.android.engine.EngineStatus

/** The in-app preview's engine: it outlives a rotation, and goes with the screen. */
class PreviewViewModel(app: Application) : AndroidViewModel(app) {
    val runner = EngineRunner(app, "preview")
    var paused by mutableStateOf(false)
        private set

    fun togglePause() {
        paused = !paused
        runner.setPaused(paused)
    }

    override fun onCleared() = runner.release()
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HomeScreen(viewModel: PreviewViewModel) {
    val status by viewModel.runner.status.collectAsStateWithLifecycle()
    var diagnostics by rememberSaveable { mutableStateOf<String?>(null) }
    var showDiagnostics by rememberSaveable { mutableStateOf(false) }

    Scaffold(
        topBar = { CenterAlignedTopAppBar(title = { Text(stringResource(R.string.app_name)) }) },
    ) { padding ->
        Column(
            modifier = Modifier.fillMaxSize().padding(padding),
        ) {
            Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
                ScenePreview(viewModel.runner, Modifier.fillMaxSize())
                StatusOverlay(status, viewModel.paused, Modifier.align(Alignment.TopCenter))
            }
            Row(
                modifier = Modifier.fillMaxWidth().padding(16.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Button(
                    onClick = viewModel::togglePause,
                    enabled = status is EngineStatus.Ready,
                    modifier = Modifier.weight(1f),
                ) {
                    Text(stringResource(if (viewModel.paused) R.string.action_resume else R.string.action_pause))
                }
                OutlinedButton(
                    onClick = {
                        diagnostics = viewModel.runner.diagnostics()
                        showDiagnostics = true
                    },
                    modifier = Modifier.weight(1f),
                ) {
                    Text(stringResource(R.string.action_diagnostics))
                }
            }
        }
    }

    if (showDiagnostics) {
        AlertDialog(
            onDismissRequest = { showDiagnostics = false },
            confirmButton = {
                TextButton(onClick = { showDiagnostics = false }) { Text(stringResource(R.string.action_close)) }
            },
            title = { Text(stringResource(R.string.diagnostics_title)) },
            text = {
                Text(
                    text = diagnostics ?: stringResource(R.string.diagnostics_unavailable),
                    fontFamily = FontFamily.Monospace,
                    style = MaterialTheme.typography.bodySmall,
                    modifier = Modifier.verticalScroll(rememberScrollState()),
                )
            },
        )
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
