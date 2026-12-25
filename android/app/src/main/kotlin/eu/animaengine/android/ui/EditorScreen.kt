package eu.animaengine.android.ui

import android.app.Application
import android.content.Intent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Slider
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import eu.animaengine.android.AnimaApp
import eu.animaengine.android.R
import eu.animaengine.android.data.Sharing
import eu.animaengine.android.engine.Behavior
import eu.animaengine.android.engine.Character
import eu.animaengine.android.engine.EngineException
import eu.animaengine.android.engine.SceneState
import eu.animaengine.android.engine.Talk
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.launch
import org.json.JSONObject
import java.io.IOException

/** The editor's view of the engine's scene. The scene itself stays in the engine. */
class EditorViewModel(app: Application) : AndroidViewModel(app) {
    private val anima = app as AnimaApp
    val runner = anima.engine
    val stageAspect = anima.stageAspect
    private val client = anima.client

    var state by mutableStateOf(SceneState.EMPTY)
        private set
    val messages = MutableSharedFlow<String>(extraBufferCapacity = 4)

    /** The share sheet for a character, for the screen to open. */
    val sending = MutableSharedFlow<Intent>(extraBufferCapacity = 1)

    /** Whether a character is being written to send. */
    var sendingNow by mutableStateOf(false)
        private set

    init {
        // The floating characters step aside until the editor has closed.
        anima.editorOpened()
        runner.setEditing(true)
        apply { client.setEditing(true) }
    }

    fun refresh() = apply { client.state() }

    /**
     * After a touch: what it did now, and again once the engine has closed
     * the gesture (`UndoHistory::settle`) — a tap that moved nothing is no
     * step to undo.
     */
    fun touched() {
        refresh()
        viewModelScope.launch {
            delay(GESTURE_SETTLE_MS)
            state = try {
                client.state()
            } catch (_: EngineException) {
                return@launch
            }
        }
    }
    fun select(id: String?) = apply { client.select(id) }
    fun edit(id: String, patch: JSONObject) = apply { client.edit(id, patch) }
    fun remove(id: String) = apply { client.remove(id) }
    fun duplicate(id: String) = apply { client.duplicate(id) }
    fun toFront(id: String) = apply { client.toFront(id) }
    fun toBack(id: String) = apply { client.toBack(id) }
    fun undo() = apply { client.undo() }

    /** Send the character [c] to another app. */
    fun send(c: Character) {
        if (sendingNow) return
        val res = getApplication<Application>().resources
        viewModelScope.launch {
            sendingNow = true
            try {
                val name = Sharing.fileName(c.name, Sharing.CHARACTER_EXTENSION, res.getString(R.string.share_character_file))
                sending.emit(
                    anima.sharing.send(name, res.getString(R.string.share_character)) { file ->
                        client.exportCharacter(c.id, file.path)
                    },
                )
            } catch (e: EngineException) {
                messages.emit(e.message ?: "")
            } catch (e: IOException) {
                messages.emit(res.getString(R.string.error_file, e.message ?: ""))
            } finally {
                sendingNow = false
            }
        }
    }
    fun redo() = apply { client.redo() }

    private fun apply(request: suspend () -> SceneState) {
        viewModelScope.launch {
            try {
                state = request()
            } catch (e: EngineException) {
                messages.emit(e.message ?: "")
            }
        }
    }

    override fun onCleared() {
        runner.setEditing(false)
        // The editor's last edit is saved as it closes; the app outlives it.
        // The floating characters come back once it is, and show it.
        anima.scope.launch {
            try {
                client.setEditing(false)
            } catch (_: EngineException) {
            } finally {
                anima.editorClosed()
            }
        }
    }
}

@Composable
fun EditorScreen(viewModel: EditorViewModel, onBack: () -> Unit, onAddCharacter: () -> Unit) {
    val state = viewModel.state
    val snackbar = remember { SnackbarHostState() }
    ShowMessages(viewModel.messages, snackbar)
    ShareSheets(viewModel.sending, snackbar)
    // Back from the library with a character added: show it.
    DisposableEffect(Unit) {
        viewModel.refresh()
        onDispose { }
    }
    val full = state.maxCharacters > 0 && state.characters.size >= state.maxCharacters

    Scaffold(
        topBar = {
            BackTopBar(
                title = state.activeScene ?: stringResource(R.string.editor_title),
                onBack = onBack,
            ) {
                IconButton(onClick = viewModel::undo, enabled = state.canUndo) {
                    AppIcon(R.drawable.ic_undo, stringResource(R.string.action_undo))
                }
                IconButton(onClick = viewModel::redo, enabled = state.canRedo) {
                    AppIcon(R.drawable.ic_redo, stringResource(R.string.action_redo))
                }
                IconButton(onClick = onAddCharacter, enabled = !full) {
                    AppIcon(R.drawable.ic_add, stringResource(R.string.action_add_character))
                }
            }
        },
        snackbarHost = { MessageHost(snackbar) },
    ) { padding ->
        BoxWithConstraints(Modifier.fillMaxSize().padding(padding)) {
            val wide = maxWidth > maxHeight && maxWidth >= 600.dp
            val preview = @Composable { modifier: Modifier ->
                ScenePreview(
                    viewModel.runner,
                    modifier,
                    stageAspect = viewModel.stageAspect,
                    onTouchEnd = viewModel::touched,
                )
            }
            val panel = @Composable { modifier: Modifier ->
                EditorPanel(state, viewModel, modifier)
            }
            val panelMax = maxHeight * 0.5f
            if (wide) {
                Row(Modifier.fillMaxSize()) {
                    preview(Modifier.weight(1f).fillMaxHeight())
                    panel(Modifier.width(360.dp).fillMaxHeight())
                }
            } else {
                Column(Modifier.fillMaxSize()) {
                    preview(Modifier.weight(1f).fillMaxWidth())
                    panel(Modifier.fillMaxWidth().heightIn(max = panelMax))
                }
            }
        }
    }
}

/** Who is in the scene — a way to select without touching the scene — and the selected one's settings. */
@Composable
private fun EditorPanel(state: SceneState, viewModel: EditorViewModel, modifier: Modifier) {
    Surface(modifier, tonalElevation = 1.dp) {
        Column(Modifier.verticalScroll(rememberScrollState()).padding(bottom = 16.dp)) {
            LazyRow(
                contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 16.dp, vertical = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                items(state.characters, key = { it.id }) { c ->
                    FilterChip(
                        selected = c.id == state.selected,
                        onClick = { viewModel.select(if (c.id == state.selected) null else c.id) },
                        label = { Text(c.name, maxLines = 1) },
                    )
                }
            }
            HorizontalDivider()
            val selected = state.selectedCharacter
            if (selected == null) {
                Text(
                    stringResource(
                        if (state.characters.isEmpty()) R.string.editor_empty else R.string.editor_hint,
                    ),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(16.dp),
                )
            } else {
                Inspector(selected, viewModel)
            }
        }
    }
}

@Composable
private fun Inspector(c: Character, viewModel: EditorViewModel) {
    val patch = { key: String, value: Any -> viewModel.edit(c.id, JSONObject().put(key, value)) }
    val locale = LocalConfiguration.current.locales[0]
    Column(Modifier.padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        NameField(c, onCommit = { patch("name", it) })

        LabeledSlider(
            label = stringResource(R.string.inspector_scale),
            value = c.scale.toFloat(),
            range = 0.1f..5f,
            shown = { String.format(locale, "%.2f×", it) },
            onChange = { patch("scale", hundredths(it)) },
        )
        LabeledSlider(
            label = stringResource(R.string.inspector_opacity),
            value = c.opacity.toFloat(),
            range = 0f..1f,
            shown = { "${(it * 100).toInt()} %" },
            onChange = { patch("opacity", hundredths(it)) },
        )
        LabeledSlider(
            label = stringResource(R.string.inspector_speed),
            value = c.fps.toFloat().coerceIn(1f, 60f),
            range = 1f..60f,
            shown = { pluralStringResource(R.plurals.inspector_fps, it.toInt(), it.toInt()) },
            onChange = { patch("fps", it.toInt().toDouble()) },
        )

        Text(stringResource(R.string.inspector_position), style = MaterialTheme.typography.labelLarge)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            val step = NUDGE_UNITS
            NudgeButton("←", stringResource(R.string.inspector_move_left)) { patch("x", c.x - step) }
            NudgeButton("↑", stringResource(R.string.inspector_move_up)) { patch("y", c.y - step) }
            NudgeButton("↓", stringResource(R.string.inspector_move_down)) { patch("y", c.y + step) }
            NudgeButton("→", stringResource(R.string.inspector_move_right)) { patch("x", c.x + step) }
        }

        ToggleRow(stringResource(R.string.inspector_visible), c.visible) { patch("visible", it) }
        ToggleRow(stringResource(R.string.inspector_playing), c.playing) { patch("playing", it) }
        ToggleRow(stringResource(R.string.inspector_physics), c.physics) { patch("physics_enabled", it) }

        Text(stringResource(R.string.inspector_behavior), style = MaterialTheme.typography.labelLarge)
        if (c.behavior.editable) {
            BehaviorPicker(c.behavior.type) { type -> patch("behavior", Behavior.of(type)) }
            val speed = c.behavior.speed
            if (c.behavior.type in Behavior.HAS_SPEED && speed != null) {
                LabeledSlider(
                    label = stringResource(R.string.inspector_move_speed),
                    value = speed.toFloat().coerceIn(10f, 600f),
                    range = 10f..600f,
                    shown = { it.toInt().toString() },
                    onChange = { patch("behavior", c.behavior.withSpeed(it.toInt().toDouble())) },
                )
            }
        } else {
            Text(
                stringResource(R.string.inspector_behavior_other, c.behavior.type),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }

        Text(stringResource(R.string.inspector_lines), style = MaterialTheme.typography.labelLarge)
        LinesEditor(c) { patch("talk", it) }

        Text(stringResource(R.string.inspector_layer), style = MaterialTheme.typography.labelLarge)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(onClick = { viewModel.toFront(c.id) }) { Text(stringResource(R.string.action_to_front)) }
            OutlinedButton(onClick = { viewModel.toBack(c.id) }) { Text(stringResource(R.string.action_to_back)) }
        }
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            OutlinedButton(onClick = { viewModel.duplicate(c.id) }) { Text(stringResource(R.string.action_duplicate)) }
            val sendLabel = stringResource(R.string.share_character_named, c.name)
            OutlinedButton(
                onClick = { viewModel.send(c) },
                enabled = !viewModel.sendingNow,
                contentPadding = ButtonDefaults.ButtonWithIconContentPadding,
                modifier = Modifier.semantics { contentDescription = sendLabel },
            ) {
                AppIcon(R.drawable.ic_share, null, Modifier.size(ButtonDefaults.IconSize))
                Spacer(Modifier.width(ButtonDefaults.IconSpacing))
                Text(stringResource(R.string.action_send))
            }
            TextButton(onClick = { viewModel.remove(c.id) }) {
                Text(stringResource(R.string.action_remove), color = MaterialTheme.colorScheme.error)
            }
        }
    }
}

/**
 * A character's lines, each with a button to take it away; a field to add
 * one; and how often it speaks up on its own.
 */
@Composable
private fun LinesEditor(c: Character, onChange: (JSONObject) -> Unit) {
    val talk = c.talk
    Text(
        stringResource(if (talk.phrases.isEmpty()) R.string.inspector_lines_none else R.string.inspector_lines_hint),
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
    talk.phrases.forEachIndexed { i, line ->
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(line, Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge)
            val named = stringResource(R.string.inspector_line_remove_named, line)
            TextButton(
                onClick = { onChange(talk.with(phrases = talk.phrases.filterIndexed { j, _ -> j != i })) },
                modifier = Modifier.semantics { contentDescription = named },
            ) { Text(stringResource(R.string.inspector_line_remove)) }
        }
    }
    if (talk.phrases.size < Talk.MAX_LINES) {
        var text by remember(c.id) { mutableStateOf("") }
        val add = {
            val line = text.trim()
            if (line.isNotEmpty()) {
                onChange(talk.with(phrases = talk.phrases + line))
                text = ""
            }
        }
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedTextField(
                value = text,
                onValueChange = { text = it.take(Talk.MAX_CHARS) },
                label = { Text(stringResource(R.string.inspector_line_new)) },
                singleLine = true,
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                keyboardActions = KeyboardActions(onDone = { add() }),
                modifier = Modifier.weight(1f),
            )
            OutlinedButton(onClick = add, enabled = text.isNotBlank()) {
                Text(stringResource(R.string.inspector_line_add))
            }
        }
    }
    Text(stringResource(R.string.inspector_speaks_up), style = MaterialTheme.typography.labelLarge)
    SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
        Talk.EVERY.forEachIndexed { i, minutes ->
            // Short on the button, whole for a screen reader.
            val (shown, said) = when (minutes) {
                0 -> stringResource(R.string.speaks_up_off) to stringResource(R.string.speaks_up_never)
                60 -> stringResource(R.string.speaks_up_hour) to stringResource(R.string.speaks_up_every_hour)
                else -> stringResource(R.string.speaks_up_minutes, minutes) to
                    pluralStringResource(R.plurals.speaks_up_every, minutes, minutes)
            }
            SegmentedButton(
                selected = minutes == talk.everyMinutes,
                onClick = { if (minutes != talk.everyMinutes) onChange(talk.with(everyMinutes = minutes)) },
                shape = SegmentedButtonDefaults.itemShape(i, Talk.EVERY.size),
                modifier = Modifier.semantics { contentDescription = said },
                label = { Text(shown, maxLines = 1) },
            )
        }
    }
}

/** [value] to two decimals: what the slider can show, and all a config file needs. */
private fun hundredths(value: Float): Double = kotlin.math.round(value * 100.0) / 100.0

/** A little past the engine's `undo::SETTLE`, 350 ms. */
private const val GESTURE_SETTLE_MS = 450L

/** How far an arrow button moves a character, in scene units. */
private const val NUDGE_UNITS = 8.0

/** A step of the position, named for a screen reader: the arrow alone reads as a symbol. */
@Composable
private fun NudgeButton(arrow: String, description: String, onClick: () -> Unit) {
    OutlinedButton(onClick = onClick, modifier = Modifier.semantics { contentDescription = description }) {
        Text(arrow, modifier = Modifier.clearAndSetSemantics {})
    }
}

@Composable
private fun NameField(c: Character, onCommit: (String) -> Unit) {
    var text by remember(c.id, c.name) { mutableStateOf(c.name) }
    val commit = {
        val name = text.trim()
        if (name.isNotEmpty() && name != c.name) onCommit(name)
    }
    OutlinedTextField(
        value = text,
        onValueChange = { text = it.take(MAX_NAME_CHARS) },
        label = { Text(stringResource(R.string.inspector_name)) },
        singleLine = true,
        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
        keyboardActions = KeyboardActions(onDone = { commit() }),
        modifier = Modifier.fillMaxWidth().onFocusChanged { if (!it.isFocused) commit() },
    )
}

private const val MAX_NAME_CHARS = 80

@Composable
private fun BehaviorPicker(type: String, onPick: (String) -> Unit) {
    val labels = mapOf(
        Behavior.IDLE to stringResource(R.string.behavior_idle),
        Behavior.WALK_AROUND to stringResource(R.string.behavior_walk),
        Behavior.FOLLOW_CURSOR to stringResource(R.string.behavior_follow),
        Behavior.BOUNCE to stringResource(R.string.behavior_bounce),
    )
    SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
        Behavior.EDITABLE.forEachIndexed { i, kind ->
            SegmentedButton(
                selected = kind == type,
                onClick = { if (kind != type) onPick(kind) },
                shape = SegmentedButtonDefaults.itemShape(i, Behavior.EDITABLE.size),
                label = { Text(labels.getValue(kind), maxLines = 1) },
            )
        }
    }
}

/**
 * A slider that follows the finger while it moves, sending each value on,
 * and shows the engine's value — sanitized — once it is let go.
 */
@Composable
fun LabeledSlider(
    label: String,
    value: Float,
    range: ClosedFloatingPointRange<Float>,
    shown: @Composable (Float) -> String,
    onChange: (Float) -> Unit,
) {
    var dragging by remember { mutableStateOf(false) }
    var local by remember { mutableFloatStateOf(value) }
    val current = if (dragging) local else value
    val text = shown(current)
    Column {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text(label, style = MaterialTheme.typography.labelLarge)
            Text(text, style = MaterialTheme.typography.labelLarge)
        }
        Slider(
            // Read as its label and the value shown, not a bare percentage.
            modifier = Modifier.semantics {
                contentDescription = label
                stateDescription = text
            },
            value = current.coerceIn(range.start, range.endInclusive),
            onValueChange = {
                dragging = true
                local = it
                onChange(it)
            },
            onValueChangeFinished = { dragging = false },
            valueRange = range,
        )
    }
}

@Composable
fun ToggleRow(label: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    // The whole row is the switch: its label can be tapped, and a screen
    // reader reads one control, named by it. At least 48 dp tall, as a
    // finger needs: the switch alone is 32.
    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .toggleable(value = checked, onValueChange = onChange, role = Role.Switch)
            .padding(vertical = 4.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.weight(1f)) { Text(label, style = MaterialTheme.typography.bodyLarge) }
        Switch(checked = checked, onCheckedChange = null)
    }
}
