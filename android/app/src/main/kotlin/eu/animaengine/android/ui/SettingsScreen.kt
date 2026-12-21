package eu.animaengine.android.ui

import android.app.Application
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import eu.animaengine.android.AnimaApp
import eu.animaengine.android.BuildConfig
import eu.animaengine.android.R
import eu.animaengine.android.data.ThemeMode
import eu.animaengine.android.data.Transfers
import eu.animaengine.android.engine.EngineDirectories
import eu.animaengine.android.engine.EngineException
import eu.animaengine.android.engine.EngineRunner
import eu.animaengine.android.engine.EngineSettings
import eu.animaengine.android.engine.FrameRate
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException

class SettingsViewModel(app: Application) : AndroidViewModel(app) {
    private val anima = app as AnimaApp
    private val client = anima.client
    private val transfers = anima.transfers
    private val res = app.resources

    val themeMode = anima.settings.themeMode
    var engine by mutableStateOf<EngineSettings?>(null)
        private set
    var cacheBytes by mutableLongStateOf(0L)
        private set
    var busy by mutableStateOf(false)
        private set
    val messages = MutableSharedFlow<String>(extraBufferCapacity = 4)

    init {
        run { engine = client.settings() }
        measureCache()
    }

    fun setTheme(mode: ThemeMode) = viewModelScope.launch { anima.settings.setThemeMode(mode) }

    fun changeEngine(settings: EngineSettings) = run {
        engine = client.setSettings(settings)
        anima.applyFrameRate(settings.frameRate)
    }

    fun backup(uri: Uri) = run {
        val count = transfers.deliver(uri, "animabackup") { file -> client.backup(file.path) }
        messages.emit(res.getQuantityString(R.plurals.settings_backed_up, count, count))
    }

    fun restore(uri: Uri) = run {
        val incoming = transfers.receive(uri, "backup.animabackup", Transfers.MAX_SCENE_FILE_BYTES)
        val count = try {
            client.restore(incoming.file.path)
        } finally {
            incoming.file.delete()
        }
        engine = client.settings()
        messages.emit(res.getQuantityString(R.plurals.settings_restored, count, count))
    }

    /** Empty the app's cache: thumbnails and decoded frames the engine makes again when it needs them. */
    fun clearCache() = run {
        withContext(Dispatchers.IO) {
            val app = getApplication<Application>()
            app.cacheDir.listFiles()?.forEach { it.deleteRecursively() }
            // The engine's own cache folder, as it was set up at start.
            EngineDirectories.of(app).cache.mkdirs()
        }
        measureCache()
        messages.emit(res.getString(R.string.settings_cache_cleared))
    }

    /**
     * What to send with a problem: the app, the device and the engine, and
     * the last failures of any engine in this process. Shown, and copied
     * only when the person asks.
     */
    suspend fun diagnostics(): String = withContext(Dispatchers.IO) {
        buildString {
            appendLine("app=${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE}) ${BuildConfig.BUILD_TYPE}")
            appendLine("android=${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT})")
            appendLine("device=${Build.MANUFACTURER} ${Build.MODEL}")
            appendLine("abis=${Build.SUPPORTED_ABIS.joinToString(",")}")
            appendLine("status=${anima.engine.status.value}")
            anima.engine.diagnostics()?.let(::appendLine)
            EngineRunner.recentFailures().forEach { appendLine("failure=$it") }
        }.trimEnd()
    }

    private fun measureCache() = viewModelScope.launch {
        cacheBytes = withContext(Dispatchers.IO) { sizeOf(getApplication<Application>().cacheDir) }
    }

    private fun run(block: suspend () -> Unit) {
        viewModelScope.launch {
            busy = true
            try {
                block()
            } catch (e: EngineException) {
                messages.emit(e.message ?: "")
            } catch (e: Transfers.TooBig) {
                messages.emit(res.getString(R.string.error_file_too_big, e.maxBytes / (1024 * 1024)))
            } catch (e: IOException) {
                messages.emit(res.getString(R.string.error_file, e.message ?: ""))
            } finally {
                busy = false
            }
        }
    }

    private fun sizeOf(file: File): Long =
        if (file.isDirectory) file.listFiles()?.sumOf(::sizeOf) ?: 0L else file.length()
}

@Composable
fun SettingsScreen(viewModel: SettingsViewModel, onBack: () -> Unit, onLicences: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val snackbar = remember { SnackbarHostState() }
    ShowMessages(viewModel.messages, snackbar)
    val theme by viewModel.themeMode.collectAsState(initial = ThemeMode.SYSTEM)
    var diagnostics by remember { mutableStateOf<String?>(null) }

    val backup = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/octet-stream")) {
        if (it != null) viewModel.backup(it)
    }
    val restore = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) {
        if (it != null) viewModel.restore(it)
    }

    Scaffold(
        topBar = { BackTopBar(stringResource(R.string.settings_title), onBack) },
        snackbarHost = { MessageHost(snackbar) },
    ) { padding ->
        Column(Modifier.fillMaxSize().padding(padding).verticalScroll(rememberScrollState())) {
            Section(stringResource(R.string.settings_appearance))
            Choice(
                options = ThemeMode.entries,
                selected = theme,
                label = {
                    stringResource(
                        when (it) {
                            ThemeMode.SYSTEM -> R.string.theme_system
                            ThemeMode.LIGHT -> R.string.theme_light
                            ThemeMode.DARK -> R.string.theme_dark
                        },
                    )
                },
                onSelect = viewModel::setTheme,
            )
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                ListItem(
                    headlineContent = { Text(stringResource(R.string.settings_language)) },
                    supportingContent = { Text(stringResource(R.string.settings_language_hint)) },
                    modifier = Modifier.clickable {
                        context.startActivity(
                            Intent(Settings.ACTION_APP_LOCALE_SETTINGS, Uri.fromParts("package", context.packageName, null)),
                        )
                    },
                )
            }

            val engine = viewModel.engine
            if (engine != null) {
                Section(stringResource(R.string.settings_scene))
                Column(Modifier.padding(horizontal = 16.dp)) {
                    ToggleRow(stringResource(R.string.settings_playback), engine.playback) {
                        viewModel.changeEngine(engine.copy(playback = it))
                    }
                    ToggleRow(stringResource(R.string.settings_reduced_motion), engine.reducedMotion) {
                        viewModel.changeEngine(engine.copy(reducedMotion = it))
                    }
                    ToggleRow(stringResource(R.string.settings_bump), engine.bump) {
                        viewModel.changeEngine(engine.copy(bump = it))
                    }
                    ToggleRow(stringResource(R.string.settings_effects), engine.effects) {
                        viewModel.changeEngine(engine.copy(effects = it))
                    }
                    ToggleRow(stringResource(R.string.settings_greet), engine.greet) {
                        viewModel.changeEngine(engine.copy(greet = it))
                    }
                    ToggleRow(stringResource(R.string.settings_large_bubbles), engine.largeBubbles) {
                        viewModel.changeEngine(engine.copy(largeBubbles = it))
                    }
                }
                Section(stringResource(R.string.settings_frame_rate))
                Choice(
                    options = FrameRate.entries,
                    selected = engine.frameRate,
                    label = {
                        stringResource(
                            when (it) {
                                FrameRate.SMOOTH -> R.string.frame_rate_smooth
                                FrameRate.LIGHT -> R.string.frame_rate_light
                                FrameRate.LIGHT_ON_BATTERY -> R.string.frame_rate_light_on_battery
                            },
                        )
                    },
                    onSelect = { viewModel.changeEngine(engine.copy(frameRate = it)) },
                )
            }

            Section(stringResource(R.string.settings_data))
            ListItem(
                headlineContent = { Text(stringResource(R.string.settings_backup)) },
                supportingContent = { Text(stringResource(R.string.settings_backup_hint)) },
                modifier = Modifier.clickable(enabled = !viewModel.busy) { backup.launch("animaEngine.animabackup") },
            )
            ListItem(
                headlineContent = { Text(stringResource(R.string.settings_restore)) },
                supportingContent = { Text(stringResource(R.string.settings_restore_hint)) },
                modifier = Modifier.clickable(enabled = !viewModel.busy) { restore.launch(arrayOf("*/*")) },
            )
            ListItem(
                headlineContent = { Text(stringResource(R.string.settings_clear_cache)) },
                supportingContent = {
                    Text(stringResource(R.string.settings_cache_size, viewModel.cacheBytes / 1024.0 / 1024.0))
                },
                modifier = Modifier.clickable(enabled = !viewModel.busy) { viewModel.clearCache() },
            )

            Section(stringResource(R.string.settings_about))
            ListItem(
                headlineContent = { Text(stringResource(R.string.app_name)) },
                supportingContent = { Text(stringResource(R.string.settings_version, BuildConfig.VERSION_NAME)) },
            )
            ListItem(
                headlineContent = { Text(stringResource(R.string.settings_privacy)) },
                supportingContent = { Text(stringResource(R.string.settings_privacy_text)) },
            )
            ListItem(
                headlineContent = { Text(stringResource(R.string.licences_title)) },
                supportingContent = { Text(stringResource(R.string.settings_licences_hint)) },
                modifier = Modifier.clickable(onClick = onLicences),
            )
            ListItem(
                headlineContent = { Text(stringResource(R.string.action_diagnostics)) },
                supportingContent = { Text(stringResource(R.string.diagnostics_hint)) },
                modifier = Modifier.clickable {
                    scope.launch { diagnostics = viewModel.diagnostics() }
                },
            )
        }
    }

    diagnostics?.let { text ->
        AlertDialog(
            onDismissRequest = { diagnostics = null },
            confirmButton = {
                TextButton(onClick = { diagnostics = null }) { Text(stringResource(R.string.action_close)) }
            },
            dismissButton = {
                TextButton(onClick = { copy(context, text) }) { Text(stringResource(R.string.action_copy)) }
            },
            title = { Text(stringResource(R.string.action_diagnostics)) },
            text = {
                Text(
                    text = text,
                    fontFamily = FontFamily.Monospace,
                    style = MaterialTheme.typography.bodySmall,
                    modifier = Modifier.verticalScroll(rememberScrollState()),
                )
            },
        )
    }
}

/** Put [text] on the clipboard; Android 13 and later say so themselves. */
private fun copy(context: Context, text: String) {
    val label = context.getString(R.string.action_diagnostics)
    context.getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText(label, text))
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) {
        Toast.makeText(context, R.string.diagnostics_copied, Toast.LENGTH_SHORT).show()
    }
}

@Composable
private fun <T> Choice(options: List<T>, selected: T, label: @Composable (T) -> String, onSelect: (T) -> Unit) {
    Column(Modifier.selectableGroup()) {
        options.forEach { option ->
            Row(
                Modifier
                    .fillMaxWidth()
                    .selectable(selected = option == selected, onClick = { onSelect(option) }, role = Role.RadioButton)
                    .padding(horizontal = 16.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                RadioButton(selected = option == selected, onClick = null)
                Text(label(option), style = MaterialTheme.typography.bodyLarge)
            }
        }
    }
}
