package eu.animaengine.android.engine

import org.json.JSONArray
import org.json.JSONObject

/**
 * What the app asks the engine, by name (`crates/anima-android/src/commands.rs`).
 *
 * The engine keeps the scene. What comes back is a snapshot of it to show —
 * [SceneState], [Character] — and an edit is the fields to change, sent as
 * the engine's own `CharacterConfig` fields: the app holds no scene model
 * that could drift from what the engine saves.
 */
class EngineClient(private val runner: EngineRunner) {
    suspend fun state(): SceneState = scene(op("state"))
    suspend fun setEditing(on: Boolean): SceneState = scene(op("editing").put("on", on))
    suspend fun select(id: String?): SceneState = scene(op("select").put("id", id ?: JSONObject.NULL))

    /** Change [patch]'s fields of the character [id]. */
    suspend fun edit(id: String, patch: JSONObject): SceneState =
        scene(op("edit").put("id", id).put("patch", patch))

    suspend fun remove(id: String): SceneState = scene(op("remove").put("id", id))
    suspend fun duplicate(id: String): SceneState = scene(op("duplicate").put("id", id))
    suspend fun toFront(id: String): SceneState = scene(op("order").put("id", id).put("to", "front"))
    suspend fun toBack(id: String): SceneState = scene(op("order").put("id", id).put("to", "back"))
    suspend fun add(path: String): SceneState = scene(op("add").put("path", path))
    suspend fun undo(): SceneState = scene(op("undo"))
    suspend fun redo(): SceneState = scene(op("redo"))

    suspend fun scenes(): SceneShelf = shelf(op("scenes"))
    suspend fun saveScene(name: String): SceneShelf = shelf(op("save_scene").put("name", name))
    suspend fun openScene(path: String): SceneState = scene(op("open_scene").put("path", path))
    suspend fun renameScene(path: String, name: String): SceneShelf =
        shelf(op("rename_scene").put("path", path).put("name", name))
    suspend fun duplicateScene(path: String): SceneShelf = shelf(op("duplicate_scene").put("path", path))
    suspend fun deleteScene(path: String): SceneShelf = shelf(op("delete_scene").put("path", path))

    /** Write the scene, named [name], as an `.animascene` at [to] (in the engine's cache). */
    suspend fun exportScene(to: String, name: String) {
        runner.request(op("export_scene").put("to", to).put("name", name))
    }

    /** Write the saved scene at [path], under its own name, as an `.animascene` at [to] (in the engine's cache). */
    suspend fun exportSavedScene(path: String, to: String) {
        runner.request(op("export_saved_scene").put("path", path).put("to", to))
    }

    /** Write the character [id] as an `.animachar` at [to] (in the engine's cache). */
    suspend fun exportCharacter(id: String, to: String) {
        runner.request(op("export_character").put("id", id).put("to", to))
    }

    /** Take in the `.animascene` or `.animachar` at [from]: the name it was saved under, or null for characters. */
    suspend fun importScene(from: String): String? {
        val answer = runner.request(op("import_scene").put("from", from))
        return if (answer.optBoolean("character")) null else answer.optString("name")
    }

    suspend fun backup(to: String): Int = runner.request(op("backup").put("to", to)).optInt("scenes")
    suspend fun restore(from: String): Int = runner.request(op("restore").put("from", from)).optInt("scenes")

    suspend fun library(): List<LibraryAsset> =
        runner.request(op("library")).optJSONArray("assets").objects().map(LibraryAsset::from)

    /** Copy [from] into the library as [name]: the new asset's path. */
    suspend fun importAsset(from: String, name: String): String =
        runner.request(op("import_asset").put("from", from).put("name", name)).getString("path")

    suspend fun deleteAsset(path: String): List<LibraryAsset> =
        runner.request(op("delete_asset").put("path", path)).optJSONArray("assets").objects().map(LibraryAsset::from)

    suspend fun settings(): EngineSettings = EngineSettings.from(runner.request(op("settings")))
    suspend fun setSettings(settings: EngineSettings): EngineSettings =
        EngineSettings.from(runner.request(op("set_settings").put("settings", settings.toJson())))

    /** What the user should be told about how the scene's config loaded: none, mostly. */
    suspend fun notices(): List<String> {
        val list = runner.request(op("notices")).optJSONArray("notices") ?: return emptyList()
        return List(list.length()) { list.getString(it) }
    }

    /** Draw [backdrop] (`crates/anima-android/src/backdrop.rs`) behind the characters. */
    suspend fun setBackdrop(backdrop: JSONObject) {
        runner.request(op("backdrop").put("backdrop", backdrop), keep = true)
    }

    private suspend fun scene(request: JSONObject) = SceneState.from(runner.request(request))
    private suspend fun shelf(request: JSONObject) = SceneShelf.from(runner.request(request))

    private fun op(name: String) = JSONObject().put("op", name)
}

/** The scene as the editor shows it. */
data class SceneState(
    val characters: List<Character>,
    val selected: String?,
    val canUndo: Boolean,
    val canRedo: Boolean,
    val activeScene: String?,
    val maxCharacters: Int,
) {
    val selectedCharacter: Character? get() = characters.firstOrNull { it.id == selected }

    companion object {
        val EMPTY = SceneState(emptyList(), null, canUndo = false, canRedo = false, activeScene = null, maxCharacters = 0)

        fun from(json: JSONObject) = SceneState(
            characters = json.optJSONArray("characters").objects().map(Character::from),
            selected = json.optStringOrNull("selected"),
            canUndo = json.optBoolean("can_undo"),
            canRedo = json.optBoolean("can_redo"),
            activeScene = json.optStringOrNull("active_scene"),
            maxCharacters = json.optInt("max_characters"),
        )
    }
}

/** A character as the engine saves it (`CharacterConfig`), the fields the app shows. */
data class Character(
    val id: String,
    val name: String,
    val x: Double,
    val y: Double,
    val scale: Double,
    val opacity: Double,
    val fps: Double,
    val visible: Boolean,
    val playing: Boolean,
    val zIndex: Int,
    val physics: Boolean,
    val behavior: Behavior,
    val talk: Talk,
) {
    companion object {
        fun from(json: JSONObject) = Character(
            id = json.getString("id"),
            name = json.optString("name"),
            x = json.optDouble("x", 0.0),
            y = json.optDouble("y", 0.0),
            scale = json.optDouble("scale", 1.0),
            opacity = json.optDouble("opacity", 1.0),
            fps = json.optDouble("fps", 12.0),
            visible = json.optBoolean("visible", true),
            playing = json.optBoolean("playing", true),
            zIndex = json.optInt("z_index"),
            physics = json.optBoolean("physics_enabled"),
            behavior = Behavior.from(json.optJSONObject("behavior")),
            talk = Talk.from(json.optJSONObject("talk")),
        )
    }
}

/**
 * A character's behavior: its `type` and, for those that move, its speed.
 * Kinds the app does not edit (scripts, following another character) are
 * shown and kept as they are.
 */
data class Behavior(val type: String, val speed: Double?, private val json: String) {
    val editable: Boolean get() = type in EDITABLE

    /** This behavior at [speed], its other settings kept. */
    fun withSpeed(speed: Double): JSONObject = JSONObject(json).put("speed", speed)

    companion object {
        const val IDLE = "idle"
        const val WALK_AROUND = "walk_around"
        const val FOLLOW_CURSOR = "follow_cursor"
        const val BOUNCE = "bounce"
        val EDITABLE = listOf(IDLE, WALK_AROUND, FOLLOW_CURSOR, BOUNCE)

        /** The kinds whose `speed` the engine reads. */
        val HAS_SPEED = setOf(WALK_AROUND, FOLLOW_CURSOR)

        /** A behavior of kind [type], with the engine's defaults. */
        fun of(type: String): JSONObject = JSONObject().put("type", type)

        // Idle is left out of a saved character (`is_idle_behavior`).
        fun from(json: JSONObject?): Behavior {
            val type = json?.optString("type")?.takeIf { it.isNotEmpty() } ?: IDLE
            return Behavior(
                type = type,
                speed = json?.takeIf { it.has("speed") }?.optDouble("speed"),
                json = (json ?: of(type)).toString(),
            )
        }
    }
}

/**
 * What a character says (`config::Talk`): its own lines, one said when it
 * is tapped, and how often it speaks up on its own. Its other settings —
 * a sound, its bubble's colour and text size, set on the desktop — are
 * kept as they are.
 */
data class Talk(val phrases: List<String>, val everyMinutes: Int, private val json: String) {
    /** This talk with [phrases] and [everyMinutes], the rest kept. */
    fun with(phrases: List<String> = this.phrases, everyMinutes: Int = this.everyMinutes): JSONObject =
        JSONObject(json).put("phrases", JSONArray(phrases)).put("every_minutes", everyMinutes)

    companion object {
        /** `phrases::MAX_PHRASES` and `speech::MAX_CHARS`. */
        const val MAX_LINES = 50
        const val MAX_CHARS = 140

        /** `phrases::EVERY_CHOICES`, in minutes: 0 is only when tapped. */
        val EVERY = listOf(0, 1, 5, 15, 60)

        // An empty talk is left out of a saved character.
        fun from(json: JSONObject?): Talk {
            val lines = json?.optJSONArray("phrases")
            return Talk(
                phrases = List(lines?.length() ?: 0) { lines!!.optString(it) },
                everyMinutes = json?.optInt("every_minutes") ?: 0,
                json = (json ?: JSONObject()).toString(),
            )
        }
    }
}

data class SavedScene(val name: String, val path: String, val thumbnail: String?)

data class SceneShelf(val scenes: List<SavedScene>, val activeScene: String?) {
    companion object {
        fun from(json: JSONObject) = SceneShelf(
            scenes = json.optJSONArray("scenes").objects().map {
                SavedScene(it.getString("name"), it.getString("path"), it.optStringOrNull("thumbnail"))
            },
            activeScene = json.optStringOrNull("active_scene"),
        )
    }
}

data class LibraryAsset(
    val id: String,
    val name: String,
    val path: String,
    val kind: String,
    val thumbnail: String?,
    val inUse: Boolean,
) {
    val builtIn: Boolean get() = kind == "demo"
    val isVideo: Boolean get() = kind == "video"

    companion object {
        fun from(json: JSONObject) = LibraryAsset(
            id = json.getString("id"),
            name = json.optString("name"),
            path = json.getString("path"),
            kind = json.optString("kind"),
            thumbnail = json.optStringOrNull("thumbnail"),
            inUse = json.optBoolean("in_use"),
        )
    }
}

/** The engine's own settings the app offers; saved in its config. */
data class EngineSettings(
    val playback: Boolean,
    val reducedMotion: Boolean,
    val bump: Boolean,
    val frameRate: FrameRate,
    /** Hearts, dust and z's. */
    val effects: Boolean,
    /** Characters who meet say hello. */
    val greet: Boolean,
    val largeBubbles: Boolean,
) {
    fun toJson(): JSONObject = JSONObject()
        .put("playback", playback)
        .put("reduced_motion", reducedMotion)
        .put("bump", bump)
        .put("frame_rate", frameRate.key)
        .put("effects", effects)
        .put("greet", greet)
        .put("large_bubbles", largeBubbles)

    companion object {
        fun from(json: JSONObject) = EngineSettings(
            playback = json.optBoolean("playback", true),
            reducedMotion = json.optBoolean("reduced_motion"),
            bump = json.optBoolean("bump", true),
            frameRate = FrameRate.of(json.optString("frame_rate")),
            effects = json.optBoolean("effects", true),
            greet = json.optBoolean("greet"),
            largeBubbles = json.optBoolean("large_bubbles"),
        )
    }
}

/** The engine's `FrameRate`: about 60 a second, or 30 — always, or on battery saver. */
enum class FrameRate(val key: String) {
    SMOOTH("smooth"),
    LIGHT("light"),
    LIGHT_ON_BATTERY("light_on_battery"),
    ;

    /** Frames a second, as the engine's `FRAME_INTERVAL` and `LIGHT_FRAME_INTERVAL` have it. */
    fun framesPerSecond(powerSaving: Boolean): Int = when {
        this == LIGHT || (this == LIGHT_ON_BATTERY && powerSaving) -> 30
        else -> 60
    }

    companion object {
        fun of(key: String) = entries.firstOrNull { it.key == key } ?: SMOOTH

        /** `PowerManager.THERMAL_STATUS_MODERATE` and `_SEVERE` (Android 10). */
        const val THERMAL_MODERATE = 2
        const val THERMAL_SEVERE = 3

        /**
         * [framesPerSecond] for a device whose heat is [thermalStatus] (a
         * `PowerManager.THERMAL_STATUS_*`): at most 30 once it is moderate,
         * 15 once severe, so the characters are not what keeps it hot.
         */
        fun cooled(framesPerSecond: Int, thermalStatus: Int): Int = when {
            thermalStatus >= THERMAL_SEVERE -> minOf(framesPerSecond, 15)
            thermalStatus >= THERMAL_MODERATE -> minOf(framesPerSecond, 30)
            else -> framesPerSecond
        }
    }
}

private fun JSONArray?.objects(): List<JSONObject> =
    if (this == null) emptyList() else (0 until length()).mapNotNull { optJSONObject(it) }

private fun JSONObject.optStringOrNull(name: String): String? =
    if (isNull(name)) null else optString(name).takeIf { it.isNotEmpty() }
