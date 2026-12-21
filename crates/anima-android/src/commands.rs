//! What the app asks of an engine beyond drawing: the editor, the scenes,
//! the library, import and export, the settings. One request at a time, as
//! JSON, answered in JSON — so the app holds no scene model of its own:
//! a character is its `CharacterConfig` as the engine serializes it, and
//! an edit is a few of its fields to change, applied, sanitized and
//! remembered for undo here, as the desktop's editor does.
//!
//! Paths the app passes are checked to be the app's own: a scene file in
//! the scenes folder, an asset in the library, a file to import that the
//! app copied into its cache.

use std::collections::HashSet;
use std::path::{Path, PathBuf};
use std::time::Instant;

use anima_engine::config::{AppConfig, CharacterConfig};
use anima_engine::constants::MAX_ENTITIES;
use anima_engine::scenes::{self, SavedScene};
use anima_engine::{asset_library, scene_file, scene_thumb};
use serde::Deserialize;
use serde_json::{json, Map, Value};

use crate::engine::{apply_settings, Engine};

/// The fields of a character the app may change. Its id, its asset and
/// its animations are the engine's to set.
const EDITABLE: &[&str] = &[
    "name",
    "x",
    "y",
    "scale",
    "opacity",
    "fps",
    "visible",
    "playing",
    "z_index",
    "physics_enabled",
    "behavior",
    "talk",
];

/// The longest name a character or a scene is given.
const MAX_NAME_CHARS: usize = 80;

#[derive(Debug, Deserialize)]
#[serde(tag = "op", rename_all = "snake_case")]
enum Request {
    /// The scene as the editor shows it.
    State,
    /// The editor opened or closed: the selection is marked, or not.
    Editing {
        on: bool,
    },
    Select {
        id: Option<String>,
    },
    /// Change the fields in `patch` of the character `id`.
    Edit {
        id: String,
        patch: Map<String, Value>,
    },
    Remove {
        id: String,
    },
    Duplicate {
        id: String,
    },
    Order {
        id: String,
        to: Order,
    },
    /// Add the picture or animation at `path`, in the library.
    Add {
        path: String,
    },
    Undo,
    Redo,
    Scenes,
    SaveScene {
        name: String,
    },
    OpenScene {
        path: String,
    },
    RenameScene {
        path: String,
        name: String,
    },
    DuplicateScene {
        path: String,
    },
    DeleteScene {
        path: String,
    },
    /// The scene as an `.animascene` at `to`, named `name`.
    ExportScene {
        to: String,
        name: String,
    },
    /// The saved scene at `path` as an `.animascene` at `to`, under its
    /// own name.
    ExportSavedScene {
        path: String,
        to: String,
    },
    /// The character `id` as an `.animachar` at `to`.
    ExportCharacter {
        id: String,
        to: String,
    },
    ImportScene {
        from: String,
    },
    Backup {
        to: String,
    },
    Restore {
        from: String,
    },
    Library,
    /// Take the file at `from`, which the app copied in, into the library
    /// as `name`.
    ImportAsset {
        from: String,
        name: String,
    },
    DeleteAsset {
        path: String,
    },
    Settings,
    SetSettings {
        settings: Settings,
    },
    /// Draw `backdrop` behind the characters (a wallpaper's).
    Backdrop {
        backdrop: crate::backdrop::Backdrop,
    },
    /// What the user should be told about how the config loaded, as the
    /// desktop's banners say it.
    Notices,
    /// A viewer coming back into sight: take up the app's last save now,
    /// so its first frame shows it.
    FollowSaves,
}

impl Request {
    /// Whether a viewer — a wallpaper, which only shows the scene — may
    /// be asked this.
    fn for_viewers(&self) -> bool {
        matches!(
            self,
            Self::State | Self::Settings | Self::Backdrop { .. } | Self::FollowSaves
        )
    }
}

#[derive(Debug, Clone, Copy, Deserialize, PartialEq, Eq)]
#[serde(rename_all = "snake_case")]
enum Order {
    Front,
    Back,
}

/// The engine settings the app shows. The rest of the config's stay as it
/// has them.
#[derive(Debug, Deserialize, serde::Serialize, PartialEq)]
struct Settings {
    playback: bool,
    reduced_motion: bool,
    bump: bool,
    frame_rate: anima_engine::pacing::FrameRate,
    /// Hearts, dust and z's (`little_effects`).
    effects: bool,
    /// Characters who meet say hello (`characters_greet`).
    greet: bool,
    /// Larger text in every speech bubble (`large_bubbles`).
    large_bubbles: bool,
}

/// Answer `request` for `engine`: the answer's JSON, or what went wrong,
/// for the user.
pub fn run(engine: &mut Engine, request: &str, cache: &Path) -> Result<String, String> {
    let request: Request =
        serde_json::from_str(request).map_err(|e| format!("bad request: {e}"))?;
    if !engine.editable && !request.for_viewers() {
        return Err("this view only shows the scene; it cannot change it".into());
    }
    let answer = match request {
        Request::State => state(engine),
        Request::Editing { on } => {
            engine.editing = on;
            if !on {
                engine.flush();
            }
            state(engine)
        }
        Request::Select { id } => {
            match id.and_then(|id| index_of(engine, &id).ok()) {
                Some(i) => engine.selection.select(i),
                None => engine.selection.deselect(),
            }
            state(engine)
        }
        Request::Edit { id, patch } => {
            edit(engine, &id, patch)?;
            state(engine)
        }
        Request::Remove { id } => {
            let i = index_of(engine, &id)?;
            step(engine, |engine| {
                engine.scene.remove_entity(i);
                engine.selection.removed(i);
                Ok(())
            })?;
            state(engine)
        }
        Request::Duplicate { id } => {
            duplicate(engine, &id)?;
            state(engine)
        }
        Request::Order { id, to } => {
            index_of(engine, &id)?;
            engine.flush();
            let z = match to {
                Order::Front => engine.scene.next_z_index(),
                Order::Back => engine
                    .scene
                    .entities
                    .iter()
                    .map(|e| e.z_index)
                    .min()
                    .unwrap_or(0)
                    .saturating_sub(10),
            };
            let mut patch = Map::new();
            patch.insert("z_index".into(), json!(z));
            edit(engine, &id, patch)?;
            if engine.undo.finish(&engine.scene) {
                engine.save()?;
            }
            state(engine)
        }
        Request::Add { path } => {
            add(engine, &path)?;
            state(engine)
        }
        Request::Undo => {
            if engine.undo.undo(&mut engine.scene, &mut engine.selection) {
                engine.save()?;
            }
            state(engine)
        }
        Request::Redo => {
            if engine.undo.redo(&mut engine.scene, &mut engine.selection) {
                engine.save()?;
            }
            state(engine)
        }
        Request::Scenes => list_scenes(engine),
        Request::SaveScene { name } => {
            let name = name_from(&name)?;
            engine.flush();
            scenes::save_in(&scenes::dir(), &name, &engine.scene).map_err(|e| e.said())?;
            engine.config.global.active_scene = Some(name);
            engine.save()?;
            list_scenes(engine)
        }
        Request::OpenScene { path } => {
            let path = scene_path(&path)?;
            let saved = scenes::load(&path).map_err(|e| e.said())?;
            open(engine, &saved)?;
            state(engine)
        }
        Request::RenameScene { path, name } => {
            rename_scene(engine, &scene_path(&path)?, &name_from(&name)?)?;
            list_scenes(engine)
        }
        Request::DuplicateScene { path } => {
            let path = scene_path(&path)?;
            let mut saved = scenes::load(&path).map_err(|e| e.said())?;
            let dir = scenes::dir();
            saved.name = scenes::free_name(&scenes::list_in(&dir), &saved.name);
            let copy = scenes::write_in(&dir, &saved).map_err(|e| e.said())?;
            let _ = std::fs::copy(scene_thumb::path_for(&path), scene_thumb::path_for(&copy));
            list_scenes(engine)
        }
        Request::DeleteScene { path } => {
            let path = scene_path(&path)?;
            let name = scenes::load(&path).ok().map(|s| s.name);
            scenes::delete(&path).map_err(|e| e.said())?;
            if name.is_some() && engine.config.global.active_scene == name {
                engine.config.global.active_scene = None;
                engine.save()?;
            }
            list_scenes(engine)
        }
        Request::ExportScene { to, name } => {
            let to = in_cache(cache, &to)?;
            engine.flush();
            let saved = SavedScene {
                name: name_from(&name)?,
                characters: engine.scene.to_character_configs(),
                groups: engine.scene.groups.clone(),
            };
            let thumb =
                scene_thumb::render(&engine.scene).and_then(|i| scene_thumb::encode(&i).ok());
            exported(scene_file::export(&saved, thumb.as_deref(), &to))?
        }
        Request::ExportSavedScene { path, to } => {
            let to = in_cache(cache, &to)?;
            let path = scene_path(&path)?;
            let saved = scenes::load(&path).map_err(|e| e.said())?;
            let thumb = scene_thumb::read(&scene_thumb::path_for(&path)).ok();
            exported(scene_file::export(&saved, thumb.as_deref(), &to))?
        }
        Request::ExportCharacter { id, to } => {
            let to = in_cache(cache, &to)?;
            let i = index_of(engine, &id)?;
            engine.flush();
            let config = engine.scene.entities[i].to_config();
            exported(scene_file::export_character(&config, &to))?
        }
        Request::ImportScene { from } => import_scene(engine, &in_cache(cache, &from)?)?,
        Request::Backup { to } => {
            let to = in_cache(cache, &to)?;
            engine.flush();
            let saved: Vec<_> = scenes::list_in(&scenes::dir())
                .into_iter()
                .filter_map(|entry| {
                    let scene = scenes::load(&entry.path).ok()?;
                    let thumb = scene_thumb::read(&scene_thumb::path_for(&entry.path)).ok();
                    Some((scene, thumb))
                })
                .collect();
            let count = saved.len();
            scene_file::backup::back_up(&engine.config, &saved, &to).map_err(|e| e.said())?;
            json!({ "scenes": count })
        }
        Request::Restore { from } => {
            let from = in_cache(cache, &from)?;
            engine.flush();
            let into = scene_file::fresh_dir(&scene_file::imports_dir(), "backup");
            let restored = scene_file::backup::read(&from, &into).map_err(|e| e.said())?;
            let count = scene_file::backup::put_in_place(restored).map_err(|e| e.said())?;
            reload(engine);
            json!({ "scenes": count })
        }
        Request::Library => library(engine),
        Request::ImportAsset { from, name } => {
            let path = import_asset(engine, &in_cache(cache, &from)?, &name)?;
            json!({ "path": path.to_string_lossy() })
        }
        Request::DeleteAsset { path } => {
            delete_asset(engine, &path)?;
            library(engine)
        }
        Request::Settings => settings(engine),
        Request::SetSettings { settings: s } => {
            let global = &mut engine.config.global;
            global.playback_enabled = s.playback;
            global.reduced_motion = s.reduced_motion;
            global.characters_bump = s.bump;
            global.frame_rate = s.frame_rate;
            global.little_effects = s.effects;
            global.characters_greet = s.greet;
            global.large_bubbles = s.large_bubbles;
            apply_settings(&mut engine.scene, &engine.config);
            engine.save()?;
            settings(engine)
        }
        Request::Backdrop { backdrop } => {
            engine.set_backdrop(backdrop)?;
            json!({})
        }
        Request::Notices => json!({ "notices": notices(engine) }),
        Request::FollowSaves => json!({ "took_up": engine.follow_saves_now() }),
    };
    Ok(answer.to_string())
}

/// The scene: its characters as saved, what is selected, what can be
/// undone.
fn state(engine: &Engine) -> Value {
    let selected = engine
        .selection
        .selected_index()
        .and_then(|i| engine.scene.entities.get(i))
        .map(|e| e.id.clone());
    json!({
        "characters": engine.scene.to_character_configs(),
        "selected": selected,
        "can_undo": engine.undo.can_undo(),
        "can_redo": engine.undo.can_redo(),
        "active_scene": engine.config.global.active_scene,
        "editing": engine.editing,
        "max_characters": MAX_ENTITIES,
    })
}

fn settings(engine: &Engine) -> Value {
    let g = &engine.config.global;
    json!(Settings {
        playback: g.playback_enabled,
        reduced_motion: g.reduced_motion,
        bump: g.characters_bump,
        frame_rate: g.frame_rate,
        effects: g.little_effects,
        greet: g.characters_greet,
        large_bubbles: g.large_bubbles,
    })
}

fn index_of(engine: &Engine, id: &str) -> Result<usize, String> {
    engine
        .scene
        .entities
        .iter()
        .position(|e| e.id == id)
        .ok_or_else(|| format!("no character {id:?} in the scene"))
}

/// Do `change` as one step of its own, then save.
fn step(
    engine: &mut Engine,
    change: impl FnOnce(&mut Engine) -> Result<(), String>,
) -> Result<(), String> {
    // Whatever was going on is a step before this one.
    engine.flush();
    engine
        .undo
        .input(&engine.scene, &engine.selection, Instant::now());
    let done = change(engine);
    if engine.undo.finish(&engine.scene) {
        engine.save()?;
    }
    done
}

/// Change the fields in `patch` of the character `id`. Edits in a row —
/// a slider dragged — make one step once they settle (`UndoHistory`).
fn edit(engine: &mut Engine, id: &str, patch: Map<String, Value>) -> Result<(), String> {
    if let Some(key) = patch.keys().find(|k| !EDITABLE.contains(&k.as_str())) {
        return Err(format!("{key:?} cannot be changed here"));
    }
    let i = index_of(engine, id)?;
    let mut configs = engine.scene.to_character_configs();
    let mut value = serde_json::to_value(&configs[i]).map_err(|e| e.to_string())?;
    let fields = value
        .as_object_mut()
        .ok_or("a character is not an object")?;
    for (key, v) in patch {
        fields.insert(key, v);
    }
    let mut changed: CharacterConfig =
        serde_json::from_value(value).map_err(|e| format!("bad value: {e}"))?;
    changed.name = changed.name.trim().chars().take(MAX_NAME_CHARS).collect();
    if changed.name.is_empty() {
        changed.name = configs[i].name.clone();
    }
    changed.sanitize();
    if changed == configs[i] {
        return Ok(());
    }
    engine
        .undo
        .input(&engine.scene, &engine.selection, Instant::now());
    configs[i] = changed;
    engine.scene.restore_configs(&configs);
    Ok(())
}

fn duplicate(engine: &mut Engine, id: &str) -> Result<(), String> {
    let i = index_of(engine, id)?;
    if engine.scene.entities.len() >= MAX_ENTITIES {
        return Err(too_many());
    }
    let mut copy = engine.scene.entities[i].to_config();
    copy.id = engine.scene.unique_id(&copy.id);
    // Beside the original, a little down and right, on top.
    copy.x += 24.0;
    copy.y += 24.0;
    copy.z_index = engine.scene.next_z_index();
    step(engine, |engine| {
        let mut configs = engine.scene.to_character_configs();
        configs.push(copy);
        engine.scene.restore_configs(&configs);
        let last = engine.scene.entities.len() - 1;
        engine.selection.select(last);
        Ok(())
    })
}

fn too_many() -> String {
    format!("a scene holds at most {MAX_ENTITIES} characters")
}

/// Add the asset at `path` — in the library, or a built-in demo — in the
/// middle of the view.
fn add(engine: &mut Engine, path: &str) -> Result<(), String> {
    let path = asset_path(engine, path)?;
    let (w, h) = engine.scene_size().unwrap_or((400.0, 600.0));
    let at = (w / 3.0, h / 3.0);
    step(engine, |engine| {
        let i = engine
            .scene
            .add_entity_from_path(&path, at.0, at.1)
            .map_err(|e| e.said())?;
        // A built-in character by its name in the app's language, as the
        // desktop names the first run's.
        if let Some(name) = demo_name(&path) {
            engine.scene.entities[i].name = anima_engine::i18n::Msg::new("demo-name")
                .arg("name", name)
                .said();
        }
        engine.selection.select(i);
        Ok(())
    })?;
    engine.fit();
    Ok(())
}

/// Make the scene the saved one, as one step, and remember it is the
/// active scene.
fn open(engine: &mut Engine, saved: &SavedScene) -> Result<(), String> {
    step(engine, |engine| {
        engine.scene.apply_saved(saved);
        engine.selection.deselect();
        Ok(())
    })?;
    engine.fit();
    engine.config.global.active_scene = Some(saved.name.clone());
    engine.save()
}

/// Everything changed under the engine — a restore: load it all again.
fn reload(engine: &mut Engine) {
    let editing = engine.editing;
    engine.config = anima_engine::config::AppConfig::load();
    engine.scene.reset_to_configs(&engine.config.characters);
    engine.scene.groups = engine.config.groups.clone();
    apply_settings(&mut engine.scene, &engine.config);
    engine.selection.deselect();
    engine.undo.clear();
    engine.editing = editing;
    engine.fit();
}

fn list_scenes(engine: &Engine) -> Value {
    let list: Vec<Value> = scenes::list_in(&scenes::dir())
        .into_iter()
        .map(|entry| {
            let thumb = scene_thumb::path_for(&entry.path);
            json!({
                "name": entry.name,
                "path": entry.path.to_string_lossy(),
                "thumbnail": thumb.is_file().then(|| thumb.to_string_lossy().into_owned()),
            })
        })
        .collect();
    json!({
        "scenes": list,
        "active_scene": engine.config.global.active_scene,
    })
}

fn rename_scene(engine: &mut Engine, path: &Path, name: &str) -> Result<(), String> {
    let mut saved = scenes::load(path).map_err(|e| e.said())?;
    if saved.name == name {
        return Ok(());
    }
    let dir = scenes::dir();
    let old = std::mem::replace(
        &mut saved.name,
        scenes::free_name(&scenes::list_in(&dir), name),
    );
    let renamed = scenes::write_in(&dir, &saved).map_err(|e| e.said())?;
    let _ = std::fs::rename(scene_thumb::path_for(path), scene_thumb::path_for(&renamed));
    scenes::delete(path).map_err(|e| e.said())?;
    if engine.config.global.active_scene.as_deref() == Some(old.as_str()) {
        engine.config.global.active_scene = Some(saved.name);
        engine.save()?;
    }
    Ok(())
}

/// What an export wrote, or what went wrong, for the user.
fn exported(done: anima_engine::error::Result<scene_file::Exported>) -> Result<Value, String> {
    let done = done.map_err(|e| e.said())?;
    Ok(json!({
        "characters": done.characters,
        "scripts_left_out": done.scripts_left_out,
    }))
}

/// An `.animascene` goes on the shelf, under a free name; an `.animachar`
/// joins the scene.
fn import_scene(engine: &mut Engine, file: &Path) -> Result<Value, String> {
    // A folder of its own for each import's pictures, as the desktop makes:
    // the import refuses one that is already there.
    let stem = file
        .file_stem()
        .map(|s| s.to_string_lossy().into_owned())
        .unwrap_or_default();
    let into = scene_file::fresh_dir(&scene_file::imports_dir(), &stem);
    let imported = scene_file::import(file, &into).map_err(|e| e.said())?;
    if imported.character {
        if engine.scene.entities.len() + imported.scene.characters.len() > MAX_ENTITIES {
            scene_file::forget_unpacked(imported.dir.as_deref());
            return Err(too_many());
        }
        step(engine, |engine| {
            let mut configs = engine.scene.to_character_configs();
            for mut c in imported.scene.characters {
                c.id = engine.scene.unique_id(&c.id);
                c.z_index = engine.scene.next_z_index();
                configs.push(c);
            }
            engine.scene.restore_configs(&configs);
            Ok(())
        })?;
        engine.fit();
        return Ok(json!({ "character": true, "left_out": imported.left_out }));
    }
    let dir = scenes::dir();
    let mut saved = imported.scene;
    saved.name = scenes::free_name(&scenes::list_in(&dir), &saved.name);
    let path = scenes::write_in(&dir, &saved).map_err(|e| e.said())?;
    if let Some(image) = imported.thumbnail {
        if let Ok(png) = scene_thumb::encode(&image) {
            let _ = anima_engine::util::atomic_write_bytes(&scene_thumb::path_for(&path), &png);
        }
    }
    Ok(json!({
        "character": false,
        "name": saved.name,
        "path": path.to_string_lossy(),
        "left_out": imported.left_out,
    }))
}

/// The library's pictures and animations, with the built-in demo
/// characters first.
fn library(engine: &Engine) -> Value {
    let used = used_files(engine);
    let in_use = |path: &Path| used.contains(&canonical(path));
    let mut items = Vec::new();
    let demo = anima_engine::demo::dir();
    if let Ok(read) = std::fs::read_dir(&demo) {
        let mut dirs: Vec<PathBuf> = read
            .flatten()
            .map(|e| e.path())
            .filter(|p| p.is_dir())
            .collect();
        dirs.sort();
        for dir in dirs {
            let stem = dir.file_name().map(|n| n.to_string_lossy().into_owned());
            items.push(json!({
                "id": format!("demo/{}", stem.as_deref().unwrap_or_default()),
                "name": demo_name(&dir).or(stem),
                "path": dir.to_string_lossy(),
                "kind": "demo",
                "thumbnail": first_frame(&dir).map(|p| p.to_string_lossy().into_owned()),
                "in_use": in_use(&dir),
            }));
        }
    }
    if let Some(root) = &engine.library_root {
        for asset in asset_library::scan(root) {
            let path = root.join(&asset.path);
            let thumb = asset_library::ensure_thumbnail(root, &asset);
            items.push(json!({
                "id": asset.id,
                "name": path.file_stem().map(|s| s.to_string_lossy().into_owned()),
                "path": path.to_string_lossy(),
                "kind": asset.kind,
                "thumbnail": thumb.map(|p| p.to_string_lossy().into_owned()),
                "in_use": in_use(&path),
            }));
        }
    }
    json!({ "assets": items })
}

/// The desktop's startup warnings about the config, in the app's
/// language: replaced by the defaults when unreadable, or partly set aside.
fn notices(engine: &Engine) -> Vec<String> {
    let mut notices = Vec::new();
    if anima_engine::config::loaded_defaults_over_unreadable_config() {
        notices.push(anima_engine::i18n::t("warning-config-unreadable"));
    }
    if engine.config.set_aside.unread() {
        notices.push(anima_engine::i18n::t("warning-config-partly-unread"));
    }
    notices
}

/// The name, in the app's language, of the built-in character whose
/// frames are in `dir`.
fn demo_name(dir: &Path) -> Option<String> {
    let demo = anima_engine::demo::dir().canonicalize().ok()?;
    let dir = dir.canonicalize().ok()?;
    if dir.parent()? != demo {
        return None;
    }
    let key = format!("demo-{}", dir.file_name()?.to_str()?);
    let name = anima_engine::i18n::t(&key);
    // A key the language files lack comes back as itself, or marked.
    (name != key && !name.contains('?')).then_some(name)
}

/// The first picture of a folder of frames, to show for it.
fn first_frame(dir: &Path) -> Option<PathBuf> {
    let mut frames: Vec<PathBuf> = std::fs::read_dir(dir)
        .ok()?
        .flatten()
        .map(|e| e.path())
        .filter(|p| p.extension().is_some_and(|x| x.eq_ignore_ascii_case("png")))
        .collect();
    frames.sort();
    frames.into_iter().next()
}

/// Whether a character of the scene or of a saved scene shows `path`.
/// Every file a character shows — in the scene on screen or a saved one —
/// as one name each. The config keeps a path as it was added: through the
/// link Android's app directory is reached by (`/data/user/0` is
/// `/data/data`), resolved, or a built-in's `assets/demo/…`; the library
/// lists the same file under the directory the app was given.
fn used_files(engine: &Engine) -> HashSet<PathBuf> {
    let mut used = HashSet::new();
    let mut add = |c: &CharacterConfig| {
        for asset in
            std::iter::once(&c.asset_path).chain(c.animations.values().map(|s| &s.asset_path))
        {
            used.insert(canonical(&AppConfig::resolve_asset_path(asset)));
        }
    };
    engine
        .scene
        .to_character_configs()
        .iter()
        .for_each(&mut add);
    for saved in scenes::list_in(&scenes::dir())
        .iter()
        .filter_map(|entry| scenes::load(&entry.path).ok())
    {
        saved.characters.iter().for_each(&mut add);
    }
    used
}

/// `path` with every link resolved, or as it is when it cannot be.
fn canonical(path: &Path) -> PathBuf {
    std::fs::canonicalize(path).unwrap_or_else(|_| path.to_path_buf())
}

/// Copy `from` into the library as `name`, once it is a file the engine
/// takes. Into the library's own folder: its `imported/` is the desktop's,
/// for files dropped straight on the scene, and the library leaves it out.
fn import_asset(engine: &Engine, from: &Path, name: &str) -> Result<PathBuf, String> {
    let root = engine
        .library_root
        .as_ref()
        .ok_or("the library could not be created")?;
    anima_engine::drop_validate::pre_validate_dropped_file(from).map_err(|m| m.said())?;
    // A picture is read as far as its size before it is kept: one that
    // does not open would otherwise wait in the library until added. A
    // video is the decoder's to judge, when it shows.
    anima_engine::animation::loader::validate_image_dimensions(from).map_err(|e| e.said())?;
    let name = file_name_from(name, from)?;
    std::fs::create_dir_all(root).map_err(|e| e.to_string())?;
    let to = free_file(root, &name);
    std::fs::copy(from, &to).map_err(|e| format!("the file could not be copied: {e}"))?;
    Ok(to)
}

/// A file name for an import: `name`'s last component, its characters
/// tame, and the extension the engine knows the file by.
fn file_name_from(name: &str, from: &Path) -> Result<String, String> {
    let ext = from
        .extension()
        .and_then(|e| e.to_str())
        .map(str::to_ascii_lowercase)
        .ok_or("the file has no extension")?;
    let stem = Path::new(name)
        .file_stem()
        .and_then(|s| s.to_str())
        .unwrap_or("asset");
    let stem: String = stem
        .chars()
        .map(|c| {
            if c.is_alphanumeric() || c == '-' || c == '_' {
                c
            } else {
                '-'
            }
        })
        .take(60)
        .collect();
    let stem = stem.trim_matches('-');
    let stem = if stem.is_empty() { "asset" } else { stem };
    Ok(format!("{stem}.{ext}"))
}

/// `dir/name`, or `name-2` and upward if that is taken.
fn free_file(dir: &Path, name: &str) -> PathBuf {
    let first = dir.join(name);
    if !first.exists() {
        return first;
    }
    let path = Path::new(name);
    let stem = path.file_stem().and_then(|s| s.to_str()).unwrap_or("asset");
    let ext = path.extension().and_then(|s| s.to_str()).unwrap_or("");
    (2..)
        .map(|n| dir.join(format!("{stem}-{n}.{ext}")))
        .find(|p| !p.exists())
        .unwrap_or(first)
}

fn delete_asset(engine: &Engine, path: &str) -> Result<(), String> {
    let root = engine
        .library_root
        .as_ref()
        .ok_or("the library could not be created")?;
    let path = inside(root, Path::new(path)).ok_or("not an asset of the library")?;
    if used_files(engine).contains(&canonical(&path)) {
        return Err("a scene still shows it".into());
    }
    if path.is_dir() {
        std::fs::remove_dir_all(&path)
    } else {
        std::fs::remove_file(&path)
    }
    .map_err(|e| e.to_string())
}

/// `path`, if it is the library's or a demo character's.
fn asset_path(engine: &Engine, path: &str) -> Result<PathBuf, String> {
    let path = Path::new(path);
    engine
        .library_root
        .as_deref()
        .and_then(|root| inside(root, path))
        .or_else(|| inside(&anima_engine::demo::dir(), path))
        .ok_or_else(|| "not an asset of the library".into())
}

/// `path` resolved, if it is below `dir` (and not `dir` itself).
fn inside(dir: &Path, path: &Path) -> Option<PathBuf> {
    let dir = dir.canonicalize().ok()?;
    let path = path.canonicalize().ok()?;
    (path != dir && path.starts_with(&dir)).then_some(path)
}

/// `path`, if it is a scene file in the scenes folder.
fn scene_path(path: &str) -> Result<PathBuf, String> {
    let path = inside(&scenes::dir(), Path::new(path)).ok_or("not a saved scene")?;
    if path.extension().is_some_and(|x| x == "toml") {
        Ok(path)
    } else {
        Err("not a saved scene".into())
    }
}

/// `path`, if it is a file in the app's cache, where it puts what it
/// imports and exports — or will be.
pub(crate) fn in_cache(cache: &Path, path: &str) -> Result<PathBuf, String> {
    let path = Path::new(path);
    let parent = path.parent().ok_or("not a file of the app's")?;
    let name = path.file_name().ok_or("not a file of the app's")?;
    let parent = inside_or_same(cache, parent).ok_or("not a file of the app's")?;
    Ok(parent.join(name))
}

fn inside_or_same(dir: &Path, path: &Path) -> Option<PathBuf> {
    let dir = dir.canonicalize().ok()?;
    let path = path.canonicalize().ok()?;
    path.starts_with(&dir).then_some(path)
}

fn name_from(name: &str) -> Result<String, String> {
    let name: String = name.trim().chars().take(MAX_NAME_CHARS).collect();
    if name.is_empty() {
        Err("a scene needs a name".into())
    } else {
        Ok(name)
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    fn engine() -> Engine {
        crate::test_dirs();
        Engine::load()
    }

    fn ask(engine: &mut Engine, request: Value) -> Result<Value, String> {
        let cache = std::env::temp_dir();
        run(engine, &request.to_string(), &cache).map(|s| serde_json::from_str(&s).unwrap())
    }

    #[test]
    fn the_state_is_the_characters_as_saved() {
        let mut e = engine();
        let s = ask(&mut e, json!({"op": "state"})).unwrap();
        let chars = s["characters"].as_array().unwrap();
        assert_eq!(chars.len(), e.scene.entities.len());
        assert!(chars[0]["asset_path"].is_string());
        assert_eq!(s["max_characters"], MAX_ENTITIES);
    }

    #[test]
    fn an_edit_is_sanitized_and_undone() {
        let mut e = engine();
        let id = e.scene.entities[0].id.clone();
        let before = e.scene.entities[0].to_config();
        ask(
            &mut e,
            json!({"op": "edit", "id": id, "patch": {"scale": 99.0, "opacity": 0.5}}),
        )
        .unwrap();
        let now = e.scene.entities[0].to_config();
        assert_eq!(now.scale, 5.0, "clamped as a config file's would be");
        assert_eq!(now.opacity, 0.5);
        let s = ask(&mut e, json!({"op": "undo"})).unwrap();
        assert_eq!(e.scene.entities[0].to_config(), before);
        assert_eq!(s["can_redo"], true);
    }

    #[test]
    fn the_asset_and_the_id_are_not_the_apps_to_change() {
        let mut e = engine();
        let id = e.scene.entities[0].id.clone();
        for key in ["asset_path", "id", "animations"] {
            let mut patch = Map::new();
            patch.insert(key.into(), json!("/etc/passwd"));
            let err = ask(&mut e, json!({"op": "edit", "id": id, "patch": patch})).unwrap_err();
            assert!(err.contains("cannot be changed"), "{err}");
        }
    }

    #[test]
    fn duplicate_remove_and_order_are_steps() {
        let mut e = engine();
        let n = e.scene.entities.len();
        let id = e.scene.entities[0].id.clone();
        let s = ask(&mut e, json!({"op": "duplicate", "id": id})).unwrap();
        assert_eq!(e.scene.entities.len(), n + 1);
        let copy = s["selected"].as_str().unwrap().to_string();
        assert_ne!(copy, id);
        ask(&mut e, json!({"op": "order", "id": id, "to": "back"})).unwrap();
        let min = e.scene.entities.iter().map(|e| e.z_index).min().unwrap();
        assert_eq!(e.scene.entities[index_of(&e, &id).unwrap()].z_index, min);
        ask(&mut e, json!({"op": "remove", "id": copy})).unwrap();
        assert_eq!(e.scene.entities.len(), n);
        ask(&mut e, json!({"op": "undo"})).unwrap();
        ask(&mut e, json!({"op": "undo"})).unwrap();
        assert_eq!(e.scene.entities.len(), n + 1, "the removal undone");
    }

    #[test]
    fn paths_outside_the_apps_folders_are_refused() {
        let mut e = engine();
        assert!(ask(&mut e, json!({"op": "add", "path": "/etc/passwd"})).is_err());
        assert!(ask(&mut e, json!({"op": "open_scene", "path": "/etc/passwd"})).is_err());
        assert!(ask(&mut e, json!({"op": "delete_asset", "path": "/"})).is_err());
        let cache = std::env::temp_dir().join("anima-cmd-cache");
        std::fs::create_dir_all(&cache).unwrap();
        let err = run(
            &mut e,
            &json!({"op": "import_scene", "from": "/etc/hostname"}).to_string(),
            &cache,
        )
        .unwrap_err();
        assert!(err.contains("not a file of the app's"), "{err}");
    }

    #[test]
    fn a_scene_saved_opens_renames_duplicates_and_goes() {
        let mut e = engine();
        let name = format!("Test scene {}", std::process::id());
        let list = ask(&mut e, json!({"op": "save_scene", "name": name})).unwrap();
        let path = list["scenes"]
            .as_array()
            .unwrap()
            .iter()
            .find(|s| s["name"] == name.as_str())
            .unwrap()["path"]
            .as_str()
            .unwrap()
            .to_string();
        ask(&mut e, json!({"op": "open_scene", "path": path})).unwrap();
        let renamed = format!("{name} renamed");
        let list = ask(
            &mut e,
            json!({"op": "rename_scene", "path": path, "name": renamed}),
        )
        .unwrap();
        assert_eq!(list["active_scene"], renamed.as_str());
        let entry = |list: &Value, n: &str| {
            list["scenes"]
                .as_array()
                .unwrap()
                .iter()
                .find(|s| s["name"] == n)
                .map(|s| s["path"].as_str().unwrap().to_string())
        };
        let path = entry(&list, &renamed).unwrap();
        let list = ask(&mut e, json!({"op": "duplicate_scene", "path": path})).unwrap();
        let copy = format!("{renamed} (2)");
        let copy_path = entry(&list, &copy)
            .or_else(|| {
                list["scenes"]
                    .as_array()
                    .unwrap()
                    .iter()
                    .find(|s| {
                        s["name"].as_str().unwrap().starts_with(&renamed)
                            && s["name"] != renamed.as_str()
                    })
                    .map(|s| s["path"].as_str().unwrap().to_string())
            })
            .expect("a copy");
        ask(&mut e, json!({"op": "delete_scene", "path": copy_path})).unwrap();
        let list = ask(&mut e, json!({"op": "delete_scene", "path": path})).unwrap();
        assert!(entry(&list, &renamed).is_none());
        assert_eq!(list["active_scene"], Value::Null);
    }

    #[test]
    fn a_scene_exported_comes_back_in_again_and_again() {
        let mut e = engine();
        let cache = std::env::temp_dir().join(format!("anima-cmd-export-{}", std::process::id()));
        std::fs::create_dir_all(&cache).unwrap();
        let file = cache.join("out.animascene");
        run(
            &mut e,
            &json!({"op": "export_scene", "to": file.to_string_lossy(), "name": "Exported"})
                .to_string(),
            &cache,
        )
        .unwrap();
        // The same file twice: each import's pictures in a folder of their
        // own. On Android the second, or one after a restore, was refused.
        let mut pictures = Vec::new();
        for _ in 0..2 {
            let back: Value = serde_json::from_str(
                &run(
                    &mut e,
                    &json!({"op": "import_scene", "from": file.to_string_lossy()}).to_string(),
                    &cache,
                )
                .unwrap(),
            )
            .unwrap();
            assert_eq!(back["character"], false);
            let path = back["path"].as_str().unwrap().to_string();
            let saved = scenes::load(Path::new(&path)).unwrap();
            assert_eq!(saved.characters.len(), e.scene.entities.len());
            let picture = PathBuf::from(&saved.characters[0].asset_path);
            assert!(picture.exists(), "{}", picture.display());
            pictures.push(picture);
            ask(&mut e, json!({"op": "delete_scene", "path": path})).unwrap();
        }
        assert_ne!(pictures[0].parent(), pictures[1].parent());
    }

    #[test]
    fn a_saved_scene_and_one_character_go_out_as_files_of_their_own() {
        let mut e = engine();
        let cache = std::env::temp_dir().join(format!("anima-cmd-send-{}", std::process::id()));
        std::fs::create_dir_all(&cache).unwrap();
        let send = |e: &mut Engine, request: Value| -> Value {
            serde_json::from_str(&run(e, &request.to_string(), &cache).unwrap()).unwrap()
        };
        let name = format!("Sent scene {}", std::process::id());
        let list = ask(&mut e, json!({"op": "save_scene", "name": name})).unwrap();
        let path = list["scenes"]
            .as_array()
            .unwrap()
            .iter()
            .find(|s| s["name"] == name.as_str())
            .unwrap()["path"]
            .as_str()
            .unwrap()
            .to_string();
        let n = e.scene.entities.len();

        let file = cache.join("saved.animascene");
        let out = send(
            &mut e,
            json!({"op": "export_saved_scene", "path": path, "to": file.to_string_lossy()}),
        );
        assert_eq!(out["characters"], n);
        let back = send(
            &mut e,
            json!({"op": "import_scene", "from": file.to_string_lossy()}),
        );
        assert_eq!(back["character"], false);
        assert!(back["name"].as_str().unwrap().starts_with(&name), "{back}");
        ask(&mut e, json!({"op": "delete_scene", "path": back["path"]})).unwrap();
        ask(&mut e, json!({"op": "delete_scene", "path": path})).unwrap();

        let id = e.scene.entities[0].id.clone();
        let file = cache.join("one.animachar");
        let out = send(
            &mut e,
            json!({"op": "export_character", "id": id, "to": file.to_string_lossy()}),
        );
        assert_eq!(out["characters"], 1);
        let back = send(
            &mut e,
            json!({"op": "import_scene", "from": file.to_string_lossy()}),
        );
        assert_eq!(back["character"], true);
        assert_eq!(e.scene.entities.len(), n + 1);
        ask(&mut e, json!({"op": "undo"})).unwrap();
        assert_eq!(e.scene.entities.len(), n);

        for bad in [
            json!({"op": "export_saved_scene", "path": "/etc/passwd", "to": cache.join("x").to_string_lossy()}),
            json!({"op": "export_character", "id": "nobody", "to": cache.join("x").to_string_lossy()}),
            json!({"op": "export_character", "id": id, "to": "/etc/x.animachar"}),
        ] {
            assert!(run(&mut e, &bad.to_string(), &cache).is_err(), "{bad}");
        }
        let _ = std::fs::remove_dir_all(&cache);
    }

    #[test]
    fn a_config_that_loaded_whole_has_nothing_to_say() {
        let mut e = engine();
        let s = ask(&mut e, json!({"op": "notices"})).unwrap();
        assert_eq!(s["notices"], json!([]));
        // The words it would say exist.
        for key in ["warning-config-unreadable", "warning-config-partly-unread"] {
            assert_ne!(anima_engine::i18n::t(key), key);
        }
    }

    #[test]
    fn settings_round_trip() {
        let mut e = engine();
        let mut s = ask(&mut e, json!({"op": "settings"})).unwrap();
        s["reduced_motion"] = json!(true);
        s["frame_rate"] = json!("light");
        let back = ask(&mut e, json!({"op": "set_settings", "settings": s})).unwrap();
        assert_eq!(back["reduced_motion"], true);
        assert_eq!(back["frame_rate"], "light");
        assert!(e.scene.reduces_motion());
        s["reduced_motion"] = json!(false);
        s["frame_rate"] = json!("smooth");
        ask(&mut e, json!({"op": "set_settings", "settings": s})).unwrap();
    }

    #[test]
    fn effects_greetings_and_bubble_size_are_settings() {
        let mut e = engine();
        let mut s = ask(&mut e, json!({"op": "settings"})).unwrap();
        let before = s.clone();
        s["effects"] = json!(false);
        s["greet"] = json!(true);
        s["large_bubbles"] = json!(true);
        let back = ask(&mut e, json!({"op": "set_settings", "settings": s})).unwrap();
        assert_eq!(
            (&back["effects"], &back["greet"], &back["large_bubbles"]),
            (&json!(false), &json!(true), &json!(true))
        );
        let g = &e.config.global;
        assert!(!g.little_effects && g.characters_greet && g.large_bubbles);
        assert!(e.scene.large_bubbles());
        // What the app does not show stays as the config has it.
        e.config.global.notify_reminders = true;
        ask(&mut e, json!({"op": "set_settings", "settings": before})).unwrap();
        assert!(e.config.global.notify_reminders && e.config.global.little_effects);
        e.config.global.notify_reminders = false;
        e.save().unwrap();
    }

    #[test]
    fn a_characters_lines_are_tidied_and_its_other_talk_kept() {
        let mut e = engine();
        let id = e.scene.entities[0].id.clone();
        let mut talk = serde_json::to_value(&e.scene.entities[0].to_config().talk).unwrap();
        talk["phrases"] = json!(["  Salut!  ", "", "Hai\u{7}!"]);
        talk["every_minutes"] = json!(5);
        talk["sound"] = json!("tap.ogg");
        let state = ask(
            &mut e,
            json!({"op": "edit", "id": id, "patch": {"talk": talk}}),
        )
        .unwrap();
        let saved = &state["characters"][0]["talk"];
        assert_eq!(saved["phrases"], json!(["Salut!", "Hai!"]));
        assert_eq!(saved["every_minutes"], 5);
        assert_eq!(saved["sound"], "tap.ogg");
        ask(&mut e, json!({"op": "undo"})).unwrap();
        assert!(e.scene.entities[0].to_config().talk.phrases.is_empty());
    }

    #[test]
    fn an_imported_file_is_in_the_library_until_deleted() {
        crate::test_dirs();
        let engine = Engine::load();
        let cache = anima_engine::util::app_dirs()
            .unwrap()
            .cache_dir()
            .to_path_buf();
        std::fs::create_dir_all(&cache).unwrap();
        let from = cache.join("incoming-test.png");
        image::RgbaImage::from_pixel(4, 4, image::Rgba([200, 40, 90, 255]))
            .save(&from)
            .unwrap();
        let path = import_asset(&engine, &from, "My pet!.png").unwrap();
        let listed = |engine: &Engine| {
            library(engine)["assets"]
                .as_array()
                .unwrap()
                .iter()
                .any(|a| a["path"].as_str() == Some(path.to_str().unwrap()))
        };
        assert!(listed(&engine), "{} is not listed", path.display());
        delete_asset(&engine, path.to_str().unwrap()).unwrap();
        assert!(!listed(&engine));
    }

    #[test]
    fn a_picture_that_does_not_open_is_not_kept() {
        crate::test_dirs();
        let engine = Engine::load();
        let cache = anima_engine::util::app_dirs()
            .unwrap()
            .cache_dir()
            .to_path_buf();
        std::fs::create_dir_all(&cache).unwrap();
        let from = cache.join("not-a-picture.png");
        std::fs::write(&from, b"not a picture").unwrap();
        let said = import_asset(&engine, &from, "never-kept.png").unwrap_err();
        assert!(!said.contains(cache.to_str().unwrap()), "{said}");
        // By its name: other tests import into the same library meanwhile.
        let kept = library(&engine)["assets"]
            .as_array()
            .unwrap()
            .iter()
            .any(|a| a["path"].as_str().is_some_and(|p| p.contains("never-kept")));
        assert!(!kept, "a file that is not a picture was kept");
    }

    /// Android's app directory is reached through a link (`/data/user/0` is
    /// `/data/data`): the scene keeps the file under one name, the library
    /// lists it under the other, and it is the same file — in use.
    #[test]
    #[cfg(unix)]
    fn a_file_the_scene_shows_under_another_name_is_in_use() {
        crate::test_dirs();
        let mut engine = Engine::load();
        let cache = anima_engine::util::app_dirs()
            .unwrap()
            .cache_dir()
            .to_path_buf();
        std::fs::create_dir_all(&cache).unwrap();
        let from = cache.join("linked-test.png");
        image::RgbaImage::from_pixel(4, 4, image::Rgba([20, 140, 90, 255]))
            .save(&from)
            .unwrap();
        let path = import_asset(&engine, &from, "linked.png").unwrap();
        let link = cache.join("library-link");
        let _ = std::fs::remove_file(&link);
        std::os::unix::fs::symlink(path.parent().unwrap(), &link).unwrap();

        let mut characters = engine.scene.to_character_configs();
        let mut shown = characters[0].clone();
        shown.id = "linked".into();
        shown.asset_path = link
            .join(path.file_name().unwrap())
            .to_string_lossy()
            .into_owned();
        characters.push(shown);
        engine.scene.reset_to_configs(&characters);

        let entry = library(&engine)["assets"]
            .as_array()
            .unwrap()
            .iter()
            .find(|a| a["path"].as_str() == Some(path.to_str().unwrap()))
            .cloned()
            .unwrap();
        assert_eq!(entry["in_use"], true);
        assert!(delete_asset(&engine, path.to_str().unwrap()).is_err());
        assert!(path.exists());

        characters.pop();
        engine.scene.reset_to_configs(&characters);
        delete_asset(&engine, path.to_str().unwrap()).unwrap();
        std::fs::remove_file(&link).unwrap();
    }

    #[test]
    fn import_names_are_tamed() {
        let from = Path::new("/x/y.GIF");
        assert_eq!(
            file_name_from("../../evil name.gif", from).unwrap(),
            "evil-name.gif"
        );
        assert_eq!(file_name_from("", from).unwrap(), "asset.gif");
        assert!(file_name_from("a", Path::new("/x/noext")).is_err());
    }
}
