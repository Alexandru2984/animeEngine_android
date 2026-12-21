package eu.animaengine.android.ui

import android.app.Application
import android.content.Intent
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import eu.animaengine.android.AnimaApp
import eu.animaengine.android.R
import eu.animaengine.android.data.Sharing
import eu.animaengine.android.data.Transfers
import eu.animaengine.android.engine.EngineException
import eu.animaengine.android.engine.SavedScene
import eu.animaengine.android.engine.SceneShelf
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.launch
import java.io.IOException

/** The saved scenes, and the scene files coming in and going out. */
class ScenesViewModel(app: Application) : AndroidViewModel(app) {
    private val anima = app as AnimaApp
    private val client = anima.client
    private val transfers = anima.transfers
    private val sharing = anima.sharing
    private val res = app.resources

    var shelf by mutableStateOf(SceneShelf(emptyList(), null))
        private set
    var busy by mutableStateOf(false)
        private set
    val messages = MutableSharedFlow<String>(extraBufferCapacity = 4)

    /** The share sheet for a scene, for the screen to open. */
    val sending = MutableSharedFlow<Intent>(extraBufferCapacity = 1)

    init {
        run { shelf = client.scenes() }
    }

    fun save(name: String) = run { shelf = client.saveScene(name) }
    fun open(scene: SavedScene, then: () -> Unit) = run {
        client.openScene(scene.path)
        shelf = client.scenes()
        then()
    }
    fun rename(scene: SavedScene, name: String) = run { shelf = client.renameScene(scene.path, name) }
    fun duplicate(scene: SavedScene) = run { shelf = client.duplicateScene(scene.path) }
    fun delete(scene: SavedScene) = run { shelf = client.deleteScene(scene.path) }

    /** Write the scene on screen to the document [uri]. */
    fun export(uri: Uri, name: String) = run {
        transfers.deliver(uri, "animascene") { file -> client.exportScene(file.path, name) }
        messages.emit(res.getString(R.string.scenes_exported))
    }

    /** Send the scene on screen, as [name], to another app. */
    fun send(name: String) = run {
        sending.emit(
            sharing.send(fileName(name), res.getString(R.string.share_scene)) { file ->
                client.exportScene(file.path, name)
            },
        )
    }

    /** Send the saved [scene] to another app. */
    fun send(scene: SavedScene) = run {
        sending.emit(
            sharing.send(fileName(scene.name), res.getString(R.string.share_scene)) { file ->
                client.exportSavedScene(scene.path, file.path)
            },
        )
    }

    private fun fileName(name: String) =
        Sharing.fileName(name, Sharing.SCENE_EXTENSION, res.getString(R.string.scenes_default_name))

    /** Take in the scene or character file [uri]. */
    fun import(uri: Uri) = run {
        val incoming = transfers.receive(uri, "scene.animascene", Transfers.MAX_SCENE_FILE_BYTES)
        val name = try {
            client.importScene(incoming.file.path)
        } finally {
            incoming.file.delete()
        }
        shelf = client.scenes()
        messages.emit(
            if (name == null) {
                res.getString(R.string.scenes_imported_characters)
            } else {
                res.getString(R.string.scenes_imported, name)
            },
        )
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
}

private sealed interface SceneDialog {
    data object SaveAs : SceneDialog
    data class Rename(val scene: SavedScene) : SceneDialog
    data class Delete(val scene: SavedScene) : SceneDialog
}

/**
 * The saved scenes. [received] is a file another app handed in, to take in
 * at once; [onReceivedTaken] says it was.
 */
@Composable
fun ScenesScreen(
    viewModel: ScenesViewModel,
    onBack: () -> Unit,
    onOpened: () -> Unit,
    received: Uri? = null,
    onReceivedTaken: () -> Unit = {},
) {
    val snackbar = remember { SnackbarHostState() }
    ShowMessages(viewModel.messages, snackbar)
    ShareSheets(viewModel.sending, snackbar)
    LaunchedEffect(received) {
        if (received != null) {
            onReceivedTaken()
            viewModel.import(received)
        }
    }
    var dialog by remember { mutableStateOf<SceneDialog?>(null) }
    var menuOpen by remember { mutableStateOf(false) }
    val exportName = viewModel.shelf.activeScene ?: stringResource(R.string.scenes_default_name)

    val importer = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) viewModel.import(uri)
    }
    val exporter = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("application/octet-stream"),
    ) { uri -> if (uri != null) viewModel.export(uri, exportName) }

    Scaffold(
        topBar = { Column {
            BackTopBar(stringResource(R.string.scenes_title), onBack) {
                IconButton(onClick = { menuOpen = true }) {
                    AppIcon(R.drawable.ic_more_vert, stringResource(R.string.action_more))
                }
                DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                    DropdownMenuItem(
                        text = { Text(stringResource(R.string.scenes_import)) },
                        onClick = {
                            menuOpen = false
                            importer.launch(arrayOf("*/*"))
                        },
                    )
                    DropdownMenuItem(
                        text = { Text(stringResource(R.string.scenes_export_current)) },
                        onClick = {
                            menuOpen = false
                            exporter.launch("$exportName.animascene")
                        },
                    )
                    DropdownMenuItem(
                        text = { Text(stringResource(R.string.scenes_send_current)) },
                        enabled = !viewModel.busy,
                        onClick = {
                            menuOpen = false
                            viewModel.send(exportName)
                        },
                    )
                }
            }
            // A large scene takes a while to write or read.
            if (viewModel.busy) LinearProgressIndicator(Modifier.fillMaxWidth())
        } },
        floatingActionButton = {
            ExtendedFloatingActionButton(
                onClick = { dialog = SceneDialog.SaveAs },
                icon = { AppIcon(R.drawable.ic_add, null) },
                text = { Text(stringResource(R.string.scenes_save_current)) },
            )
        },
        snackbarHost = { MessageHost(snackbar) },
    ) { padding ->
        val scenes = viewModel.shelf.scenes
        if (scenes.isEmpty()) {
            Box(Modifier.fillMaxSize().padding(padding).padding(24.dp), contentAlignment = Alignment.Center) {
                Text(
                    stringResource(R.string.scenes_empty),
                    style = MaterialTheme.typography.bodyLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        } else {
            LazyColumn(Modifier.fillMaxSize().padding(padding)) {
                items(scenes, key = { it.path }) { scene ->
                    SceneRow(
                        scene = scene,
                        active = scene.name == viewModel.shelf.activeScene,
                        onOpen = { viewModel.open(scene, onOpened) },
                        onRename = { dialog = SceneDialog.Rename(scene) },
                        onDuplicate = { viewModel.duplicate(scene) },
                        onSend = { viewModel.send(scene) },
                        onDelete = { dialog = SceneDialog.Delete(scene) },
                    )
                }
            }
        }
    }

    when (val d = dialog) {
        SceneDialog.SaveAs -> NameDialog(
            title = stringResource(R.string.scenes_save_current),
            initial = viewModel.shelf.activeScene.orEmpty(),
            onDismiss = { dialog = null },
            onConfirm = {
                dialog = null
                viewModel.save(it)
            },
        )
        is SceneDialog.Rename -> NameDialog(
            title = stringResource(R.string.action_rename),
            initial = d.scene.name,
            onDismiss = { dialog = null },
            onConfirm = {
                dialog = null
                viewModel.rename(d.scene, it)
            },
        )
        is SceneDialog.Delete -> AlertDialog(
            onDismissRequest = { dialog = null },
            title = { Text(stringResource(R.string.scenes_delete_title, d.scene.name)) },
            text = { Text(stringResource(R.string.scenes_delete_text)) },
            confirmButton = {
                TextButton(onClick = {
                    dialog = null
                    viewModel.delete(d.scene)
                }) { Text(stringResource(R.string.action_delete), color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = { TextButton(onClick = { dialog = null }) { Text(stringResource(R.string.action_cancel)) } },
        )
        null -> Unit
    }
}

@Composable
private fun SceneRow(
    scene: SavedScene,
    active: Boolean,
    onOpen: () -> Unit,
    onRename: () -> Unit,
    onDuplicate: () -> Unit,
    onSend: () -> Unit,
    onDelete: () -> Unit,
) {
    var menu by remember { mutableStateOf(false) }
    ListItem(
        headlineContent = { Text(scene.name) },
        supportingContent = if (active) {
            { Text(stringResource(R.string.scenes_active)) }
        } else {
            null
        },
        leadingContent = {
            FileImage(
                scene.thumbnail,
                description = null,
                modifier = Modifier.size(56.dp).clip(MaterialTheme.shapes.small),
            )
        },
        trailingContent = {
            Box {
                IconButton(onClick = { menu = true }) {
                    AppIcon(R.drawable.ic_more_vert, stringResource(R.string.scenes_actions_for, scene.name))
                }
                DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                    DropdownMenuItem(text = { Text(stringResource(R.string.action_open)) }, onClick = {
                        menu = false
                        onOpen()
                    })
                    DropdownMenuItem(text = { Text(stringResource(R.string.action_rename)) }, onClick = {
                        menu = false
                        onRename()
                    })
                    DropdownMenuItem(text = { Text(stringResource(R.string.action_duplicate)) }, onClick = {
                        menu = false
                        onDuplicate()
                    })
                    DropdownMenuItem(
                        text = { Text(stringResource(R.string.action_send)) },
                        onClick = {
                            menu = false
                            onSend()
                        },
                    )
                    DropdownMenuItem(text = { Text(stringResource(R.string.action_delete)) }, onClick = {
                        menu = false
                        onDelete()
                    })
                }
            }
        },
        modifier = Modifier.clickable(onClick = onOpen),
    )
}

/** Ask for a name: a scene's. */
@Composable
fun NameDialog(title: String, initial: String, onDismiss: () -> Unit, onConfirm: (String) -> Unit) {
    var text by rememberSaveable { mutableStateOf(initial) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            OutlinedTextField(
                value = text,
                onValueChange = { text = it.take(80) },
                label = { Text(stringResource(R.string.scenes_name)) },
                singleLine = true,
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
            )
        },
        confirmButton = {
            TextButton(onClick = { onConfirm(text.trim()) }, enabled = text.isNotBlank()) {
                Text(stringResource(R.string.action_save))
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.action_cancel)) } },
    )
}
