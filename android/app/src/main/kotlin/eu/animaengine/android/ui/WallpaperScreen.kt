package eu.animaengine.android.ui

import android.app.Application
import android.app.WallpaperManager
import android.content.ActivityNotFoundException
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.viewModelScope
import eu.animaengine.android.AnimaApp
import eu.animaengine.android.R
import eu.animaengine.android.data.Transfers
import eu.animaengine.android.engine.EngineException
import eu.animaengine.android.engine.NativeEngine
import eu.animaengine.android.wallpaper.AnimaWallpaperService
import eu.animaengine.android.wallpaper.Backdrops
import eu.animaengine.android.wallpaper.WallpaperBackdrop
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.IOException

/**
 * The live wallpaper's settings: what is behind the characters, whether a
 * finger moves them, and the way to the system's own preview to set it.
 * While it is open the app's preview shows the backdrop too.
 */
class WallpaperViewModel(app: Application) : AndroidViewModel(app) {
    private val anima = app as AnimaApp
    private val res = app.resources
    val runner = anima.engine
    val stageAspect = anima.stageAspect
    val backdrop = anima.settings.backdrop
    val pictureChosen = anima.settings.pictureChosen
    val touches = anima.settings.wallpaperTouches
    val pictureFile = WallpaperBackdrop.pictureFile(app)
    var current by mutableStateOf(false)
        private set
    var busy by mutableStateOf(false)
        private set
    val messages = MutableSharedFlow<String>(extraBufferCapacity = 4)

    init {
        // The preview as the wallpaper will be.
        viewModelScope.launch {
            backdrop.collect { show(it.toJson()) }
        }
    }

    /** Whether the wallpaper set now is this app's: back from the picker, it may be. */
    fun refresh() {
        current = isOurWallpaper(getApplication())
    }

    fun choose(backdrop: WallpaperBackdrop) = viewModelScope.launch { anima.settings.setBackdrop(backdrop) }

    fun setTouches(on: Boolean) = viewModelScope.launch { anima.settings.setWallpaperTouches(on) }

    fun importPicture(uri: Uri) = viewModelScope.launch {
        busy = true
        var incoming: Transfers.Incoming? = null
        try {
            val received = anima.transfers.receive(uri, "picture.png", Transfers.MAX_ASSET_BYTES)
            incoming = received
            withContext(Dispatchers.IO) {
                NativeEngine.ensureInitialized(getApplication())
                NativeEngine.importBackdrop(received.file.path)
            }
            anima.settings.setBackdrop(WallpaperBackdrop.Picture(System.currentTimeMillis()))
        } catch (e: EngineException) {
            messages.emit(e.message ?: "")
        } catch (e: Transfers.TooBig) {
            messages.emit(res.getString(R.string.error_file_too_big, e.maxBytes / (1024 * 1024)))
        } catch (e: IOException) {
            messages.emit(res.getString(R.string.error_file, e.message ?: ""))
        } finally {
            withContext(Dispatchers.IO) { incoming?.file?.delete() }
            busy = false
        }
    }

    fun noPicker() {
        messages.tryEmit(res.getString(R.string.wallpaper_no_picker))
    }

    override fun onCleared() {
        // The home preview shows the scene alone again.
        anima.scope.launch { show(JSONObject().put("kind", "none")) }
    }

    private suspend fun show(backdrop: JSONObject) {
        try {
            anima.client.setBackdrop(backdrop)
        } catch (_: EngineException) {
            // The preview's status line says why.
        }
    }
}

/** Whether this app's wallpaper is the one set on the home screen. */
fun isOurWallpaper(context: Context): Boolean =
    WallpaperManager.getInstance(context).wallpaperInfo?.component == wallpaperComponent(context)

private fun wallpaperComponent(context: Context) = ComponentName(context, AnimaWallpaperService::class.java)

/**
 * Open the system's preview of this wallpaper, where the user sets it — or
 * its list of live wallpapers, where there is no direct way. False when
 * there is neither.
 */
private fun openWallpaperPicker(context: Context): Boolean {
    val direct = Intent(WallpaperManager.ACTION_CHANGE_LIVE_WALLPAPER)
        .putExtra(WallpaperManager.EXTRA_LIVE_WALLPAPER_COMPONENT, wallpaperComponent(context))
    for (intent in listOf(direct, Intent(WallpaperManager.ACTION_LIVE_WALLPAPER_CHOOSER))) {
        try {
            context.startActivity(intent)
            return true
        } catch (_: ActivityNotFoundException) {
            // The next way, if any.
        }
    }
    return false
}

@Composable
fun WallpaperScreen(viewModel: WallpaperViewModel, onBack: () -> Unit) {
    val context = LocalContext.current
    val snackbar = remember { SnackbarHostState() }
    ShowMessages(viewModel.messages, snackbar)
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { viewModel.refresh() }
    val backdrop by viewModel.backdrop.collectAsState(initial = null)
    val picture by viewModel.pictureChosen.collectAsState(initial = null)
    val touches by viewModel.touches.collectAsState(initial = false)
    val pickPicture = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) {
        if (it != null) viewModel.importPicture(it)
    }

    Scaffold(
        topBar = { BackTopBar(stringResource(R.string.wallpaper_title), onBack) },
        snackbarHost = { SnackbarHost(snackbar) },
    ) { padding ->
        Column(Modifier.fillMaxSize().padding(padding).verticalScroll(rememberScrollState())) {
            ScenePreview(
                viewModel.runner,
                Modifier.fillMaxWidth().height(PREVIEW_HEIGHT).padding(horizontal = 16.dp),
                stageAspect = viewModel.stageAspect,
                shape = MaterialTheme.shapes.large,
            )
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    stringResource(if (viewModel.current) R.string.wallpaper_is_current else R.string.wallpaper_not_current),
                    style = MaterialTheme.typography.titleMedium,
                )
                Button(
                    onClick = { if (!openWallpaperPicker(context)) viewModel.noPicker() },
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(stringResource(R.string.wallpaper_set))
                }
                Hint(stringResource(R.string.wallpaper_confirm_hint))
                Hint(stringResource(R.string.wallpaper_scene_hint))
            }

            Section(stringResource(R.string.wallpaper_backdrop))
            Column(Modifier.padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Hint(stringResource(R.string.wallpaper_backdrop_hint))
                Label(stringResource(R.string.wallpaper_colors))
                Swatches {
                    Backdrops.colors.forEach { named ->
                        val choice = WallpaperBackdrop.Solid(named.color)
                        Swatch(
                            name = stringResource(named.name),
                            selected = backdrop == choice,
                            onClick = { viewModel.choose(choice) },
                            modifier = Modifier.background(Color(named.color)),
                        )
                    }
                }
                Label(stringResource(R.string.wallpaper_gradients))
                Swatches {
                    Backdrops.gradients.forEach { named ->
                        val choice = WallpaperBackdrop.Gradient(named.top, named.bottom)
                        Swatch(
                            name = stringResource(named.name),
                            selected = backdrop == choice,
                            onClick = { viewModel.choose(choice) },
                            modifier = Modifier.background(Brush.verticalGradient(listOf(Color(named.top), Color(named.bottom)))),
                        )
                    }
                }
                Label(stringResource(R.string.wallpaper_picture))
                Swatches {
                    val version = picture
                    if (version != null) {
                        val choice = WallpaperBackdrop.Picture(version)
                        Swatch(
                            name = stringResource(R.string.wallpaper_picture_current),
                            selected = backdrop == choice,
                            onClick = { viewModel.choose(choice) },
                        ) {
                            FileImage(
                                viewModel.pictureFile.path,
                                description = null,
                                modifier = Modifier.fillMaxSize(),
                                maxSide = SWATCH_PIXELS,
                                version = version,
                                scale = ContentScale.Crop,
                            )
                        }
                    }
                }
                OutlinedButton(
                    onClick = {
                        pickPicture.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
                    },
                    enabled = !viewModel.busy,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(stringResource(R.string.wallpaper_choose_picture))
                }
            }

            Section(stringResource(R.string.wallpaper_touch_section))
            Column(Modifier.padding(horizontal = 16.dp).padding(bottom = 16.dp)) {
                ToggleRow(stringResource(R.string.wallpaper_touch), touches, viewModel::setTouches)
                Hint(stringResource(R.string.wallpaper_touch_hint))
            }
        }
    }
}

@Composable
private fun Hint(text: String) {
    Text(text, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
}

@Composable
private fun Label(text: String) {
    Text(text, style = MaterialTheme.typography.labelLarge, modifier = Modifier.padding(top = 8.dp))
}

/** Backdrops to pick one of, as many a row as fit. */
@Composable
private fun Swatches(content: @Composable () -> Unit) {
    FlowRow(
        Modifier.fillMaxWidth().selectableGroup(),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) { content() }
}

/** One backdrop to pick, by its [name] for screen readers; ringed when it is the one shown. */
@Composable
private fun Swatch(
    name: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit = {},
) {
    val shape = RoundedCornerShape(12.dp)
    val ring = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant
    Box(
        Modifier
            .size(SWATCH_SIZE)
            .border(if (selected) 3.dp else 1.dp, ring, shape)
            .padding(if (selected) 5.dp else 3.dp)
            .clip(shape)
            .then(modifier)
            .selectable(selected = selected, onClick = onClick, role = Role.RadioButton)
            .semantics { contentDescription = name },
    ) { content() }
}

private val PREVIEW_HEIGHT = 280.dp
private val SWATCH_SIZE = 56.dp
private const val SWATCH_PIXELS = 160
