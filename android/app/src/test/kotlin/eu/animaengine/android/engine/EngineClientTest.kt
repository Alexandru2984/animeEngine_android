package eu.animaengine.android.engine

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The engine's answers, as `crates/anima-android/src/commands.rs` writes them. */
class EngineClientTest {
    @Test
    fun aSceneStateReadsTheEnginesCharacterConfigs() {
        val json = JSONObject(
            """
            {"characters": [
               {"id": "ghost", "name": "Ghost Demo", "asset_type": "png_sequence", "asset_path": "/d/ghost",
                "x": 10.5, "y": 20, "scale": 1.5, "opacity": 0.8, "fps": 8, "visible": true, "playing": false,
                "z_index": 3, "physics_enabled": true},
               {"id": "cat", "name": "Cat", "asset_type": "gif", "asset_path": "/d/cat.gif", "x": 0, "y": 0,
                "behavior": {"type": "follow_cursor", "speed": 120, "comfort_distance": 40}}
             ],
             "selected": "cat", "can_undo": true, "can_redo": false, "active_scene": null, "editing": true,
             "max_characters": 64}
            """,
        )
        val state = SceneState.from(json)
        assertEquals(2, state.characters.size)
        val ghost = state.characters[0]
        assertEquals(1.5, ghost.scale, 0.0)
        assertFalse(ghost.playing)
        assertTrue(ghost.physics)
        // Idle is left out of a saved character.
        assertEquals(Behavior.IDLE, ghost.behavior.type)
        assertEquals("cat", state.selectedCharacter?.id)
        assertEquals(Behavior.FOLLOW_CURSOR, state.selectedCharacter?.behavior?.type)
        assertNull(state.activeScene)
        assertTrue(state.canUndo)
        assertEquals(64, state.maxCharacters)
    }

    @Test
    fun aSpeedChangeKeepsTheBehaviorsOtherSettings() {
        val behavior = Behavior.from(JSONObject("""{"type": "follow_cursor", "speed": 120, "comfort_distance": 40}"""))
        val patch = behavior.withSpeed(200.0)
        assertEquals("follow_cursor", patch.getString("type"))
        assertEquals(200.0, patch.getDouble("speed"), 0.0)
        assertEquals(40, patch.getInt("comfort_distance"))
        // Script and other kinds are shown, not edited.
        assertFalse(Behavior.from(JSONObject("""{"type": "script", "path": "a.rhai"}""")).editable)
    }

    @Test
    fun settingsRoundTripInTheEnginesNames() {
        val settings = EngineSettings(
            playback = true,
            reducedMotion = true,
            bump = false,
            frameRate = FrameRate.LIGHT_ON_BATTERY,
            effects = false,
            greet = true,
            largeBubbles = true,
        )
        val json = settings.toJson()
        assertEquals("light_on_battery", json.getString("frame_rate"))
        assertTrue(json.getBoolean("reduced_motion"))
        assertFalse(json.getBoolean("effects"))
        assertTrue(json.getBoolean("large_bubbles"))
        assertEquals(settings, EngineSettings.from(json))
        assertEquals(30, FrameRate.LIGHT_ON_BATTERY.framesPerSecond(powerSaving = true))
        assertEquals(60, FrameRate.LIGHT_ON_BATTERY.framesPerSecond(powerSaving = false))
        assertEquals(FrameRate.SMOOTH, FrameRate.of("unknown"))
        // A hot device draws less, never more than it was set to.
        assertEquals(60, FrameRate.cooled(60, thermalStatus = 1))
        assertEquals(30, FrameRate.cooled(60, thermalStatus = FrameRate.THERMAL_MODERATE))
        assertEquals(15, FrameRate.cooled(30, thermalStatus = FrameRate.THERMAL_SEVERE))
        assertEquals(15, FrameRate.cooled(60, thermalStatus = 6))
        assertEquals(30, FrameRate.cooled(30, thermalStatus = FrameRate.THERMAL_MODERATE))
    }

    @Test
    fun linesChangeAndTheRestOfATalkIsKept() {
        val talk = Talk.from(
            JSONObject("""{"phrases": ["Hi"], "every_minutes": 5, "sound": "tap.ogg", "bubble": "#ffcc00"}"""),
        )
        assertEquals(listOf("Hi"), talk.phrases)
        assertEquals(5, talk.everyMinutes)
        val patch = talk.with(phrases = talk.phrases + "Salut!", everyMinutes = 0)
        assertEquals(2, patch.getJSONArray("phrases").length())
        assertEquals("Salut!", patch.getJSONArray("phrases").getString(1))
        assertEquals(0, patch.getInt("every_minutes"))
        assertEquals("tap.ogg", patch.getString("sound"))
        assertEquals("#ffcc00", patch.getString("bubble"))
        // A character that says nothing has no talk in its config.
        val silent = Talk.from(null)
        assertTrue(silent.phrases.isEmpty())
        assertEquals(0, silent.everyMinutes)
    }

    @Test
    fun shelfAndLibraryEntriesRead() {
        val shelf = SceneShelf.from(
            JSONObject("""{"scenes": [{"name": "Beach", "path": "/c/scenes/beach.toml", "thumbnail": null}], "active_scene": "Beach"}"""),
        )
        assertEquals("Beach", shelf.scenes.single().name)
        assertNull(shelf.scenes.single().thumbnail)
        val asset = LibraryAsset.from(
            JSONObject("""{"id": "demo/cat", "name": "Cat", "path": "/d/demo/cat", "kind": "demo", "thumbnail": "/d/demo/cat/0.png", "in_use": true}"""),
        )
        assertTrue(asset.builtIn)
        assertTrue(asset.inUse)
    }
}
