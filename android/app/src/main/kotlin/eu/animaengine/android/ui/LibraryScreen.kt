package eu.animaengine.android.ui

import android.app.Application
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import eu.animaengine.android.AnimaApp
import eu.animaengine.android.R
import eu.animaengine.android.data.Transfers
import eu.animaengine.android.engine.EngineException
import eu.animaengine.android.engine.LibraryAsset
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.launch
import java.io.IOException

/** The pictures and animations characters can show: the built-in ones and those imported. */
class LibraryViewModel(app: Application) : AndroidViewModel(app) {
    private val anima = app as AnimaApp
    private val client = anima.client
    private val transfers = anima.transfers
    private val res = app.resources

    var assets by mutableStateOf<List<LibraryAsset>?>(null)
        private set
    var busy by mutableStateOf(false)
        private set
    val messages = MutableSharedFlow<String>(extraBufferCapacity = 4)

    init {
        run { assets = client.library() }
    }

    /** Put [asset] in the scene, then [then]. */
    fun add(asset: LibraryAsset, then: () -> Unit) = run {
        client.add(asset.path)
        messages.emit(res.getString(R.string.library_added, asset.name))
        then()
    }

    fun delete(asset: LibraryAsset) = run { assets = client.deleteAsset(asset.path) }

    /** The system's file picker is open, or answered: the app is still in use behind it. */
    fun setPicking(open: Boolean) = anima.setPicking(open)

    /** Copy the picture or animation [uri] into the library. */
    fun import(uri: Uri) = run {
        val incoming = transfers.receive(uri, "picture.png", Transfers.MAX_ASSET_BYTES)
        try {
            client.importAsset(incoming.file.path, incoming.name)
        } finally {
            incoming.file.delete()
        }
        assets = client.library()
        messages.emit(res.getString(R.string.library_imported, incoming.name))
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

/** The kinds of file the engine takes as a character: `drop_validate::DROP_EXTENSIONS`. */
private val IMPORT_TYPES = arrayOf(
    "image/png",
    "image/gif",
    "image/webp",
    "image/jpeg",
    "video/mp4",
    "video/x-m4v",
    "video/quicktime",
)

@Composable
fun LibraryScreen(viewModel: LibraryViewModel, onBack: () -> Unit, onAdded: () -> Unit) {
    val snackbar = remember { SnackbarHostState() }
    ShowMessages(viewModel.messages, snackbar)
    var query by rememberSaveable { mutableStateOf("") }
    var deleting by remember { mutableStateOf<LibraryAsset?>(null) }
    val focus = LocalFocusManager.current
    val importer = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        viewModel.setPicking(false)
        if (uri != null) viewModel.import(uri)
    }

    Scaffold(
        topBar = { BackTopBar(stringResource(R.string.library_title), onBack) },
        floatingActionButton = {
            ExtendedFloatingActionButton(
                onClick = {
                    if (!viewModel.busy) {
                        // From the editor, the floating characters stay aside meanwhile.
                        viewModel.setPicking(true)
                        importer.launch(IMPORT_TYPES)
                    }
                },
                icon = { AppIcon(R.drawable.ic_add, null) },
                text = { Text(stringResource(R.string.library_import)) },
            )
        },
        snackbarHost = { MessageHost(snackbar) },
    ) { padding ->
        val all = viewModel.assets ?: return@Scaffold
        val shown = if (query.isBlank()) all else all.filter { it.name.contains(query.trim(), ignoreCase = true) }
        LazyVerticalGrid(
            columns = GridCells.Adaptive(minSize = 140.dp),
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 96.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
            modifier = Modifier.fillMaxSize().padding(padding),
        ) {
            if (all.size > SEARCH_FROM) {
                item(span = { GridItemSpan(maxLineSpan) }) {
                    OutlinedTextField(
                        value = query,
                        onValueChange = { query = it },
                        label = { Text(stringResource(R.string.library_search)) },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                        keyboardActions = KeyboardActions(onSearch = { focus.clearFocus() }),
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            }
            items(shown, key = { it.id }) { asset ->
                AssetCard(
                    asset,
                    onAdd = {
                        focus.clearFocus()
                        viewModel.add(asset, onAdded)
                    },
                    onDelete = { deleting = asset },
                )
            }
            if (all.isEmpty()) {
                item(span = { GridItemSpan(maxLineSpan) }) {
                    Text(stringResource(R.string.library_empty), color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
    }

    deleting?.let { asset ->
        AlertDialog(
            onDismissRequest = { deleting = null },
            title = { Text(stringResource(R.string.library_delete_title, asset.name)) },
            text = { Text(stringResource(R.string.library_delete_text)) },
            confirmButton = {
                TextButton(onClick = {
                    deleting = null
                    viewModel.delete(asset)
                }) { Text(stringResource(R.string.action_delete), color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = { TextButton(onClick = { deleting = null }) { Text(stringResource(R.string.action_cancel)) } },
        )
    }
}

/** Past this many assets, a search field. */
private const val SEARCH_FROM = 8

@Composable
private fun AssetCard(asset: LibraryAsset, onAdd: () -> Unit, onDelete: () -> Unit) {
    // Like the desktop, a video has no thumbnail: one would decode it all.
    val video = asset.thumbnail == null && asset.isVideo
    val status = stringResource(
        when {
            asset.builtIn -> R.string.library_built_in
            asset.inUse -> R.string.library_in_use
            else -> R.string.library_imported_label
        },
    )
    // Named whole, so that a card cut off at the screen's edge, its name
    // below it, still says what it adds.
    val label = listOfNotNull(asset.name, stringResource(R.string.library_video).takeIf { video }, status)
        .joinToString(", ")
    Card(onClick = onAdd, modifier = Modifier.semantics { contentDescription = label }) {
        Column {
            val tile = Modifier.fillMaxWidth().aspectRatio(1f).padding(12.dp)
            if (video) {
                Box(tile, contentAlignment = Alignment.Center) {
                    AppIcon(
                        R.drawable.ic_movie,
                        stringResource(R.string.library_video),
                        Modifier.size(56.dp),
                    )
                }
            } else {
                FileImage(asset.thumbnail, description = null, modifier = tile)
            }
            Box(Modifier.fillMaxWidth().padding(start = 12.dp, bottom = 4.dp)) {
                Column(Modifier.align(Alignment.CenterStart).padding(end = 48.dp)) {
                    Text(asset.name, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.titleSmall)
                    Text(
                        status,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                // Built-in characters stay; one a scene shows is kept until it no longer does.
                if (!asset.builtIn && !asset.inUse) {
                    IconButton(onClick = onDelete, modifier = Modifier.align(Alignment.CenterEnd)) {
                        AppIcon(R.drawable.ic_delete, stringResource(R.string.library_delete_action, asset.name))
                    }
                }
            }
        }
    }
}
