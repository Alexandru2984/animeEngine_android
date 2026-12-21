//! One engine instance: a scene, what its scripts need, and — while the
//! app shows it — the surface it is drawn on.
//!
//! Each runtime (the in-app preview, a wallpaper, the floating characters)
//! owns one, on its own render thread (`crate::registry`). Nothing here is
//! shared between instances but the engine's process-wide settings (the
//! app directories, the language, the picture detail).

use std::path::PathBuf;
use std::time::{Duration, Instant};

use anima_engine::audio::AudioHost;
use anima_engine::config::AppConfig;
use anima_engine::config_watch::{ConfigWatcher, Poll, Reloaded};
use anima_engine::input::drag::DragController;
use anima_engine::input::multi;
use anima_engine::input::selection::SelectionState;
use anima_engine::monitor::DesktopBounds;
use anima_engine::renderer::wgpu_renderer::{BackdropFit, EditMarks, WgpuRenderer};
use anima_engine::scene::Scene;
use anima_engine::scripting::{ScriptContext, ScriptHost};
use anima_engine::undo::UndoHistory;

use crate::backdrop::Backdrop;
use crate::floating::Floating;
use crate::overlay::{Marks, Overlay};

/// How many frames in a row may find the surface lost or outdated before
/// the renderer is built again from the window; and how many rebuilds
/// before giving up, rather than spin on a device that is gone.
const LOSSES_BEFORE_REBUILD: u32 = 3;
const MAX_REBUILDS: u32 = 2;

/// The largest stage side, in scene units: far past any screen.
const MAX_STAGE: f32 = 16_384.0;

/// How far, in scene units, a finger may wander and still have tapped.
const TAP_RADIUS: f32 = 8.0;

/// What drives a pointer: a finger going down, moving, or lifting.
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum PointerAction {
    Down,
    Move,
    Up,
}

impl PointerAction {
    /// From the action code the app sends (`MotionEvent`'s, masked).
    pub fn from_code(code: i32) -> Option<Self> {
        match code {
            0 => Some(Self::Down),
            2 => Some(Self::Move),
            1 | 3 => Some(Self::Up),
            _ => None,
        }
    }
}

/// The surface an instance draws on, and the renderer made for it. Only
/// ever made on Android; the host builds it for its tests of the rest.
#[cfg_attr(not(target_os = "android"), allow(dead_code))]
struct View {
    /// Declared before `window`: fields drop in order, and the wgpu
    /// surface must go before the native window it was made from.
    renderer: WgpuRenderer,
    #[cfg(target_os = "android")]
    window: ndk::native_window::NativeWindow,
    /// The surface's size in pixels, and how the scene is laid on it.
    pixels: (u32, u32),
    density: f32,
    layout: Layout,
    /// The last frame drawn, so an unchanged scene is not drawn again.
    last_frame: Option<u64>,
    /// What paints the hearts and bubbles, once there were any; and
    /// whether the last frame had some, so the one after them clears them.
    overlay: Option<Overlay>,
    marked: bool,
    losses: u32,
    rebuilds: u32,
}

pub struct Engine {
    pub(crate) config: AppConfig,
    pub(crate) scene: Scene,
    scripts: ScriptHost,
    audio: AudioHost,
    pub(crate) library_root: Option<PathBuf>,
    view: Option<View>,
    running: bool,
    /// Where the finger is, in scene units, while it is down: what a
    /// cursor-following character follows here.
    pointer: Option<(f32, f32)>,
    frames_drawn: u64,
    /// The editor's: what is selected, a character being dragged, and the
    /// steps to undo — the desktop's own, fed by touch.
    pub(crate) selection: SelectionState,
    drag: DragController,
    pub(crate) undo: UndoHistory,
    /// Whether the selection is marked on the scene: the editor is open.
    pub(crate) editing: bool,
    /// The space the scene is laid out in, in scene units — the phone's
    /// screen — when the view only shows it, scaled: an in-app preview.
    /// Without one, the scene is the view's size.
    stage: Option<(f32, f32)>,
    /// Whether this instance may change the saved scene: the app's does;
    /// a wallpaper only shows it, and takes it up again when the app
    /// saves (`watcher`).
    pub(crate) editable: bool,
    watcher: Option<ConfigWatcher>,
    /// What is drawn behind the characters: a wallpaper's colour or
    /// picture. Made into a texture for each surface it gets.
    backdrop: Backdrop,
    /// The floating characters' windows, when this instance shows the
    /// scene that way (`crate::floating`) rather than on one surface.
    pub(crate) floating: Option<Floating>,
}

/// How a scene is drawn on a surface: `units` is the surface's size in
/// scene units, `scale` the pixels a unit, `origin` the scene point at its
/// top left.
#[derive(Debug, Clone, Copy, PartialEq)]
struct Layout {
    units: (u32, u32),
    scale: f32,
    origin: (f32, f32),
}

impl Layout {
    /// A surface of `pixels`, at `density` pixels a unit, showing `stage`
    /// whole and centred if there is one — else as many units as fit.
    fn of(pixels: (u32, u32), density: f32, stage: Option<(f32, f32)>) -> Self {
        let (w, h) = (pixels.0.max(1) as f32, pixels.1.max(1) as f32);
        let Some((sw, sh)) = stage else {
            return Self {
                units: to_units(pixels.0, pixels.1, density),
                scale: density,
                origin: (0.0, 0.0),
            };
        };
        let scale = (w / sw).min(h / sh);
        let units = (
            ((w / scale).ceil() as u32).max(1),
            ((h / scale).ceil() as u32).max(1),
        );
        let origin = (-(units.0 as f32 - sw) / 2.0, -(units.1 as f32 - sh) / 2.0);
        Self {
            units,
            scale,
            origin,
        }
    }

    /// The scene point under the pixel `x`,`y`.
    fn to_scene(self, x: f32, y: f32) -> (f32, f32) {
        (
            x / self.scale + self.origin.0,
            y / self.scale + self.origin.1,
        )
    }
}

impl Engine {
    /// The scene the app last saved, as the desktop builds it at start.
    pub fn load() -> Self {
        let mut config = AppConfig::load();
        // A first run's demo characters, named in the app's language, as
        // the desktop names them: the default config does not know it.
        if anima_engine::config::first_run() && config.name_demo_characters() {
            if let Err(e) = config.save() {
                tracing::warn!("Could not save the named demo characters: {e}");
            }
        }
        let mut scene = Scene::from_config(&config);
        apply_settings(&mut scene, &config);
        let library_root = anima_engine::asset_library::ensure_asset_root();
        if let Some(root) = &library_root {
            anima_engine::sounds::set_root(root);
        }
        tracing::info!(
            "Engine loaded: {} character(s), {} decoded bytes",
            scene.entities.len(),
            scene.total_decoded_bytes()
        );
        Self {
            config,
            scene,
            scripts: ScriptHost::new(),
            audio: AudioHost::new(),
            library_root,
            view: None,
            running: true,
            pointer: None,
            frames_drawn: 0,
            selection: SelectionState::new(),
            drag: DragController::new(),
            undo: UndoHistory::default(),
            editing: false,
            stage: None,
            editable: true,
            watcher: None,
            backdrop: Backdrop::None,
            floating: None,
        }
    }

    /// Show the scene as floating characters, each in a window of its
    /// own, at `density` pixels a scene unit. The stage is the display.
    pub fn start_floating(&mut self, density: f32) {
        self.floating = Some(Floating::new(sane_density(density)));
    }

    /// A finger at `x`,`y` display pixels, on a floating character's
    /// window: the whole gesture, wherever the window is.
    pub fn floating_pointer(&mut self, action: PointerAction, x: f32, y: f32) {
        let Some(at) = self.floating.as_ref().map(|f| f.to_scene(x, y)) else {
            return;
        };
        self.pointer_at(action, at);
    }

    /// The saved scene, only to be shown — a wallpaper. It never writes
    /// the config, and takes the scene up again whenever the app saves it.
    pub fn viewer() -> Self {
        let mut engine = Self::load();
        engine.editable = false;
        engine.watcher = Some(ConfigWatcher::new());
        engine
    }

    /// Write what the scene holds to the config, as the desktop does when
    /// an edit settles.
    pub(crate) fn save(&mut self) -> Result<(), String> {
        if !self.editable {
            return Ok(());
        }
        self.config.take_scene(&self.scene);
        self.config
            .save()
            .map_err(|e| format!("the scene could not be saved: {e}"))
    }

    /// Close the edit in progress, if any, and save it.
    pub(crate) fn flush(&mut self) {
        if self.undo.finish(&self.scene) {
            if let Err(e) = self.save() {
                tracing::warn!("{e}");
            }
        }
    }

    /// The space the characters move in, in scene units: the stage, or
    /// the view. None before either is known.
    pub(crate) fn scene_size(&self) -> Option<(f32, f32)> {
        self.stage.or_else(|| {
            self.view
                .as_ref()
                .map(|v| (v.layout.units.0 as f32, v.layout.units.1 as f32))
        })
    }

    /// Lay the scene out on a `width`×`height` stage, in scene units, and
    /// show it scaled to the view. The characters are moved onto it if
    /// they were off it.
    pub fn set_stage(&mut self, width: f32, height: f32) {
        let sane = |v: f32| v.is_finite() && (1.0..=MAX_STAGE).contains(&v);
        if !sane(width) || !sane(height) {
            return;
        }
        self.stage = Some((width, height));
        self.fit();
        if let Some(view) = self.view.as_mut() {
            let pixels = view.pixels;
            self.resize(pixels.0, pixels.1);
        }
    }

    #[cfg(test)]
    pub fn character_count(&self) -> usize {
        self.scene.entities.len()
    }

    #[cfg(test)]
    pub fn is_running(&self) -> bool {
        self.running
    }

    /// Hold the scene still (out of sight, paused by the user) or let it go
    /// on. A held scene neither ticks nor draws; when it goes on, the first
    /// tick's step is clamped by the scene, so nothing jumps.
    pub fn set_running(&mut self, running: bool) {
        if running == self.running {
            return;
        }
        if !running {
            self.flush();
        }
        self.running = running;
        self.scene.set_suspended(!running);
        // Said so a held scene can be seen to draw nothing until it goes on.
        tracing::info!(
            "Engine {} after {} frame(s)",
            if running { "running" } else { "held" },
            self.frames_drawn
        );
        // Coming back into sight, a viewer looks for the app's saves now.
        if let (true, Some(watcher)) = (running, self.watcher.as_mut()) {
            watcher.check_soon();
        }
    }

    /// Draw `backdrop` behind the characters, from now on and on every
    /// surface the engine gets.
    pub(crate) fn set_backdrop(&mut self, backdrop: Backdrop) -> Result<(), String> {
        if backdrop == self.backdrop {
            return Ok(());
        }
        // Checked before it is kept: a bad colour is the caller's error.
        let made = backdrop.frame()?;
        self.backdrop = backdrop;
        if let Some(view) = self.view.as_mut() {
            show_backdrop(view, made);
        }
        Ok(())
    }

    /// A viewer takes up the scene the app saved, once it is read.
    fn follow_saves(&mut self) {
        let Some(watcher) = self.watcher.as_mut() else {
            return;
        };
        match watcher.poll(false) {
            Poll::Ready(reloaded) => self.take_up(*reloaded),
            Poll::Failed(reason) => tracing::warn!("The saved scene could not be read: {reason}"),
            Poll::WorkerLost => tracing::warn!("The saved scene's reader stopped"),
            Poll::Idle | Poll::Discarded => {}
        }
    }

    /// Take up the scene the app saved, now, if it changed since this
    /// viewer last read it, waiting for the read at most two seconds.
    /// Whether it did.
    ///
    /// For a viewer coming back into sight after the app changed the
    /// scene: the floating characters, after the editor. Their first frame
    /// then shows the new scene, rather than the old one until a poll
    /// (`follow_saves`) swaps it in a moment later.
    pub(crate) fn follow_saves_now(&mut self) -> bool {
        let Some(watcher) = self.watcher.as_mut() else {
            return false;
        };
        let deadline = Instant::now() + Duration::from_secs(2);
        watcher.check_soon();
        let reloaded = loop {
            match watcher.poll(false) {
                Poll::Ready(reloaded) => break Some(reloaded),
                Poll::Failed(reason) => {
                    tracing::warn!("The saved scene could not be read: {reason}");
                    break None;
                }
                Poll::WorkerLost => {
                    tracing::warn!("The saved scene's reader stopped");
                    break None;
                }
                // A read under way: its answer is near.
                Poll::Idle | Poll::Discarded if watcher.waiting() && Instant::now() < deadline => {
                    std::thread::sleep(Duration::from_millis(5));
                }
                // Nothing saved since, or no answer in time: the poll
                // takes it up when it comes.
                Poll::Idle | Poll::Discarded => break None,
            }
        };
        match reloaded {
            Some(reloaded) => {
                self.take_up(*reloaded);
                true
            }
            None => false,
        }
    }

    fn take_up(&mut self, reloaded: Reloaded) {
        self.config = reloaded.config;
        self.scene = reloaded.scene;
        apply_settings(&mut self.scene, &self.config);
        self.scene.set_suspended(!self.running);
        self.selection.deselect();
        self.drag = DragController::new();
        self.pointer = None;
        if let Some(view) = self.view.as_mut() {
            self.scene.sharpen(anima_engine::entity::picture_cap());
            view.last_frame = None;
        }
        self.fit();
        tracing::info!(
            "Took up the saved scene: {} character(s)",
            self.scene.entities.len()
        );
    }

    /// Draw on `window` from now on, `width`×`height` pixels at `density`
    /// pixels a scene unit.
    #[cfg(target_os = "android")]
    pub fn attach(
        &mut self,
        window: ndk::native_window::NativeWindow,
        width: u32,
        height: u32,
        density: f32,
    ) -> Result<(), String> {
        self.view = None;
        let density = sane_density(density);
        let layout = Layout::of((width, height), density, self.stage);
        let renderer = build_renderer(&window, layout.units, layout.scale)?;
        let info = renderer.shared.adapter.get_info();
        tracing::info!(
            "Surface attached: {width}x{height} px, {}x{} units at {:.3} px each, {:?} on {}",
            layout.units.0,
            layout.units.1,
            layout.scale,
            info.backend,
            info.name
        );
        anima_engine::entity::set_detail_scale(density);
        self.scene.sharpen(anima_engine::entity::picture_cap());
        self.mark_all_dirty();
        let mut view = View {
            renderer,
            window,
            pixels: (width, height),
            density,
            layout,
            last_frame: None,
            overlay: None,
            marked: false,
            losses: 0,
            rebuilds: 0,
        };
        show_backdrop(&mut view, self.backdrop_frame());
        self.view = Some(view);
        if self.stage.is_none() {
            self.fit();
        }
        Ok(())
    }

    /// Stop drawing on the surface: the renderer and its wgpu surface go,
    /// then the native window is released. The scene stays.
    pub fn detach(&mut self) {
        self.flush();
        if self.view.take().is_some() {
            tracing::info!("Surface detached");
        }
    }

    /// The surface is now `width`×`height` pixels.
    pub fn resize(&mut self, width: u32, height: u32) {
        let stage = self.stage;
        let Some(view) = self.view.as_mut() else {
            return;
        };
        view.pixels = (width, height);
        let layout = Layout::of((width, height), view.density, stage);
        if layout != view.layout {
            let (old, renderer) = (view.layout, &mut view.renderer);
            if layout.units != old.units {
                renderer.resize(layout.units.0, layout.units.1);
            }
            if layout.scale != old.scale {
                renderer
                    .primary
                    .set_pixel_scale(&renderer.shared, layout.scale);
            }
            view.layout = layout;
            view.last_frame = None;
            // A view of the whole scene that changed size — a rotated
            // wallpaper — takes the characters along; a preview of a
            // stage only shows it bigger or smaller.
            if stage.is_none() {
                self.fit();
            }
        }
    }

    /// Bring the characters into the space they move in: a scene laid out
    /// on a desktop's screens, or before a rotation, keeps its arrangement
    /// but stands where it can be seen. One already in it stays put.
    pub(crate) fn fit(&mut self) {
        let Some((w, h)) = self.scene_size() else {
            return;
        };
        if anima_engine::scene_file::fit_onto(&mut self.scene, DesktopBounds::from_size(w, h)) {
            tracing::info!("Characters moved into the {w}x{h} scene");
        }
    }

    /// A finger at `x`,`y` pixels on the surface. A character under it is
    /// picked up — with the rest of its group — and goes where the finger
    /// goes, thrown if it is let go moving, as on the desktop. Elsewhere,
    /// in the editor, the finger clears the selection. Either way it is
    /// what a cursor-following character follows.
    pub fn pointer(&mut self, action: PointerAction, x: f32, y: f32) {
        let Some(layout) = self.view.as_ref().map(|v| v.layout) else {
            return;
        };
        self.pointer_at(action, layout.to_scene(x, y));
    }

    /// A finger at `at`, in scene units ([`Self::pointer`]).
    fn pointer_at(&mut self, action: PointerAction, at: (f32, f32)) {
        let at = (at.0.is_finite() && at.1.is_finite()).then_some(at);
        let now = Instant::now();
        match (action, at) {
            (PointerAction::Down, Some(at)) => {
                self.pointer = Some(at);
                if let Some(idx) = self.scene.entity_at_point(at.0, at.1) {
                    if self.editable {
                        self.undo.input(&self.scene, &self.selection, now);
                    }
                    multi::press_on(
                        &mut self.scene,
                        &mut self.selection,
                        &mut self.drag,
                        idx,
                        at,
                        false,
                    );
                } else if self.editing {
                    self.selection.deselect();
                }
            }
            (PointerAction::Move, Some(at)) => {
                self.pointer = Some(at);
                if self.drag.is_dragging() {
                    if self.editable {
                        self.undo.input(&self.scene, &self.selection, now);
                    }
                    multi::drag_to(&mut self.scene, &self.selection, &mut self.drag, at, None);
                }
            }
            (PointerAction::Up, _) | (_, None) => {
                self.pointer = None;
                if self.drag.is_dragging() {
                    let tapped = at.is_some_and(|(x, y)| self.drag.was_tap(x, y, TAP_RADIUS));
                    let pressed = self.drag.dragging_entity();
                    let undo = &mut self.undo;
                    // The flight a throw starts is play, not an edit: the
                    // step ends where the finger let go.
                    multi::end_drag(
                        &mut self.scene,
                        &mut self.selection,
                        &mut self.drag,
                        tapped,
                        false,
                        |scene| {
                            undo.finish(scene);
                        },
                    );
                    // A tap pokes the character, as on the desktop: a hop,
                    // a line of its own, hearts. Not in the editor, where a
                    // tap picks the character to change.
                    if let (true, false, Some(idx), Some((x, _))) =
                        (tapped, self.editing, pressed, at)
                    {
                        if let Some((w, h)) = self.scene_size() {
                            let bounds = DesktopBounds::from_size(w, h);
                            anima_engine::tap::poke(&mut self.scene, idx, x, bounds);
                        }
                    }
                }
            }
        }
    }

    /// Step the scene and draw it. `Ok(true)` while there is a scene going
    /// on to draw again; `Ok(false)` when held or without a surface. An
    /// error is a renderer that could not be brought back.
    pub fn frame(&mut self) -> Result<bool, String> {
        // An edit that has settled is a step, and saved.
        if self
            .undo
            .settle(&self.scene, self.drag.is_dragging(), Instant::now())
        {
            if let Err(e) = self.save() {
                tracing::warn!("{e}");
            }
        }
        if !self.running {
            return Ok(false);
        }
        if self.view.is_none() && self.floating.is_none() {
            return Ok(false);
        }
        self.follow_saves();
        let Some((w, h)) = self.scene_size() else {
            return Ok(false);
        };
        let bounds = DesktopBounds::from_size(w, h);
        let scripts = self.library_root.as_deref().map(|root| ScriptContext {
            host: &mut self.scripts,
            audio: &mut self.audio,
            root,
        });
        self.scene.tick(bounds, self.pointer, scripts);
        self.scene.fade_step(Instant::now());

        if let Some(floating) = self.floating.as_mut() {
            floating.plan(&self.scene, (w, h));
            floating.draw(&mut self.scene)?;
            self.frames_drawn += 1;
        }
        let Some(view) = self.view.as_mut() else {
            return Ok(true);
        };
        let renderer = &mut view.renderer;
        renderer.prune_stale_textures(&self.scene.entities);
        for entity in &mut self.scene.entities {
            if entity.texture_dirty {
                renderer.ensure_texture(entity);
                entity.texture_dirty = false;
            }
        }
        let drawn = self.scene.drawn_entities();
        let selected = if self.editing {
            self.selection.selected_ids(&self.scene)
        } else {
            Vec::new()
        };
        let selected: Vec<&str> = selected.iter().map(String::as_str).collect();
        let marks = EditMarks {
            selected: &selected,
            ..EditMarks::default()
        };
        let origin = view.layout.origin;
        let key = renderer.primary.frame_key(
            &renderer.shared,
            &drawn,
            &self.scene.groups,
            self.editing,
            marks,
            origin,
        );
        let units = view.layout.units;
        let over = Marks::of(
            &self.scene,
            origin,
            (units.0 as f32, units.1 as f32),
            Instant::now(),
        );
        // Hearts rise and bubbles end on their own: drawn while there are
        // any, and once more to clear the last.
        if view.last_frame == Some(key) && over.is_empty() && !view.marked {
            return Ok(true);
        }
        match renderer.render(&drawn, &self.scene.groups, self.editing, marks, origin) {
            Ok(frame) => {
                if !over.is_empty() {
                    let shared = &renderer.shared;
                    let overlay = view
                        .overlay
                        .get_or_insert_with(|| Overlay::new(&shared.device, shared.surface_format));
                    // The swapchain's own size, which the view's pixels
                    // may pass by one: egui must not draw past it.
                    let [w, h] = renderer.primary.pixel_size();
                    overlay.paint(
                        (&shared.device, &shared.queue),
                        &frame.create_view(),
                        (w, h),
                        view.layout.scale,
                        &over,
                    );
                }
                view.marked = !over.is_empty();
                renderer.present(frame);
                view.last_frame = Some(key);
                view.losses = 0;
                self.frames_drawn += 1;
                Ok(true)
            }
            Err(wgpu::SurfaceError::Timeout) => Ok(true),
            Err(wgpu::SurfaceError::Lost | wgpu::SurfaceError::Outdated) => {
                view.losses += 1;
                view.last_frame = None;
                if view.losses < LOSSES_BEFORE_REBUILD {
                    // The common transient: reconfigure in place.
                    renderer.resize(view.layout.units.0, view.layout.units.1);
                    return Ok(true);
                }
                self.rebuild()
            }
            Err(e) => Err(format!("rendering failed: {e}")),
        }
    }

    /// The surface keeps coming back lost: build the renderer again from
    /// the window, a bounded number of times.
    fn rebuild(&mut self) -> Result<bool, String> {
        #[cfg(target_os = "android")]
        {
            let Some(view) = self.view.as_mut() else {
                return Ok(false);
            };
            if view.rebuilds >= MAX_REBUILDS {
                self.view = None;
                return Err("the GPU surface could not be recovered".into());
            }
            view.rebuilds += 1;
            view.losses = 0;
            tracing::warn!("Surface lost repeatedly; rebuilding the renderer");
            match build_renderer(&view.window, view.layout.units, view.layout.scale) {
                Ok(renderer) => {
                    view.renderer = renderer;
                    // Its textures were the old device's.
                    view.overlay = None;
                    let backdrop = self.backdrop_frame();
                    if let Some(view) = self.view.as_mut() {
                        show_backdrop(view, backdrop);
                    }
                    self.mark_all_dirty();
                    Ok(true)
                }
                Err(e) => {
                    self.view = None;
                    Err(e)
                }
            }
        }
        #[cfg(not(target_os = "android"))]
        {
            let _ = (LOSSES_BEFORE_REBUILD, MAX_REBUILDS);
            self.view = None;
            Err("the GPU surface could not be recovered".into())
        }
    }

    /// The backdrop's picture, made again for a new surface; nothing for
    /// one that cannot be made now (its file gone).
    #[cfg(target_os = "android")]
    fn backdrop_frame(&self) -> Option<(anima_engine::animation::frame::Frame, BackdropFit)> {
        self.backdrop.frame().unwrap_or_else(|e| {
            tracing::warn!("{e}");
            None
        })
    }

    #[cfg(target_os = "android")]
    fn mark_all_dirty(&mut self) {
        for entity in &mut self.scene.entities {
            entity.texture_dirty = true;
        }
    }

    /// What the app shows on its diagnostics screen: `key=value` lines.
    pub fn diagnostics(&self) -> String {
        let mut out = vec![
            format!("engine_version={}", anima_engine_version()),
            format!("characters={}", self.scene.entities.len()),
            format!("decoded_bytes={}", self.scene.total_decoded_bytes()),
            format!("running={}", self.running),
            format!("frames_drawn={}", self.frames_drawn),
            format!("editable={}", self.editable),
            match self.stage {
                Some((w, h)) => format!("stage={w}x{h}"),
                None => "stage=view".into(),
            },
            format!("locale={}", anima_engine::i18n::current_locale()),
            format!("scripts_root={}", self.library_root.is_some()),
            format!("config_schema={}", self.config.schema_version),
        ];
        match &self.view {
            Some(view) => {
                let info = view.renderer.shared.adapter.get_info();
                out.push(format!("backend={:?}", info.backend));
                out.push(format!("adapter={}", info.name));
                out.push(format!("driver={} {}", info.driver, info.driver_info));
                out.push(format!("surface_px={}x{}", view.pixels.0, view.pixels.1));
                out.push(format!(
                    "surface_units={}x{}",
                    view.layout.units.0, view.layout.units.1
                ));
                out.push(format!("density={}", view.density));
                out.push(format!(
                    "texture_bytes={}",
                    view.renderer.shared.texture_bytes()
                ));
            }
            None => {
                out.push("surface=none".into());
                if let Some(gpu) = LAST_GPU.lock().unwrap_or_else(|e| e.into_inner()).as_ref() {
                    out.push(format!("last_gpu={gpu}"));
                }
            }
        }
        if let Some(floating) = &self.floating {
            out.push(format!("floating_windows={}", floating.attached()));
        }
        out.join("\n")
    }
}

fn anima_engine_version() -> &'static str {
    anima_engine::constants::ENGINE_VERSION
}

/// A density to divide by: the system's, or 1 for one that makes no sense.
fn sane_density(density: f32) -> f32 {
    if density.is_finite() && density >= 0.5 {
        density
    } else {
        1.0
    }
}

/// Draw `backdrop` on `view` from now on.
fn show_backdrop(
    view: &mut View,
    backdrop: Option<(anima_engine::animation::frame::Frame, BackdropFit)>,
) {
    let renderer = &mut view.renderer;
    renderer.primary.set_backdrop(
        &renderer.shared,
        backdrop.as_ref().map(|(frame, fit)| (frame, *fit)),
    );
    view.last_frame = None;
}

/// The settings of `config` the scene keeps a copy of.
pub(crate) fn apply_settings(scene: &mut Scene, config: &AppConfig) {
    let global = &config.global;
    scene.global_playing = global.playback_enabled;
    scene.set_reduced_motion(global.reduced_motion);
    // Hearts, dust and speech bubbles are painted over the characters
    // (`crate::overlay`), as on the desktop.
    scene.set_little_effects(global.little_effects);
    scene.set_greet(global.characters_greet);
    scene.set_large_bubbles(global.large_bubbles);
    scene.set_bump(global.characters_bump);
}

/// A surface's size in scene units, at least one each way.
fn to_units(width: u32, height: u32, density: f32) -> (u32, u32) {
    let unit = |px: u32| ((px as f32 / density).round() as u32).max(1);
    (unit(width), unit(height))
}

/// A renderer for `window`, `units` scene units at `scale` pixels each.
#[cfg(target_os = "android")]
pub(crate) fn build_renderer(
    window: &ndk::native_window::NativeWindow,
    units: (u32, u32),
    scale: f32,
) -> Result<WgpuRenderer, String> {
    let make = |instance: &wgpu::Instance| -> anima_engine::Result<wgpu::Surface<'static>> {
        // The surface holds its own reference to the window, so the
        // window lives as long as the surface does.
        Ok(instance.create_surface(crate::android::Window(window.clone()))?)
    };
    let mut renderer = WgpuRenderer::with_surface_from(&make, units.0, units.1)
        .map_err(|e| format!("the renderer could not start: {e}"))?;
    renderer.primary.set_pixel_scale(&renderer.shared, scale);
    let info = renderer.shared.adapter.get_info();
    *LAST_GPU.lock().unwrap_or_else(|e| e.into_inner()) = Some(format!(
        "{:?} {} ({} {})",
        info.backend, info.name, info.driver, info.driver_info
    ));
    Ok(renderer)
}

/// The GPU the last renderer in this process was made on, for diagnostics
/// read while no surface shows (the app's settings): Vulkan, or OpenGL ES
/// where Vulkan is missing or would not start.
static LAST_GPU: std::sync::Mutex<Option<String>> = std::sync::Mutex::new(None);

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn pointer_codes_follow_motion_event() {
        assert_eq!(PointerAction::from_code(0), Some(PointerAction::Down));
        assert_eq!(PointerAction::from_code(2), Some(PointerAction::Move));
        assert_eq!(PointerAction::from_code(1), Some(PointerAction::Up));
        // ACTION_CANCEL lifts the finger too.
        assert_eq!(PointerAction::from_code(3), Some(PointerAction::Up));
        assert_eq!(PointerAction::from_code(42), None);
    }

    #[test]
    fn units_are_pixels_over_density_and_never_zero() {
        assert_eq!(to_units(1080, 2400, 2.625), (411, 914));
        assert_eq!(to_units(0, 0, 3.0), (1, 1));
        assert_eq!(sane_density(f32::NAN), 1.0);
        assert_eq!(sane_density(0.0), 1.0);
        assert_eq!(sane_density(2.0), 2.0);
    }

    #[test]
    fn a_stage_is_shown_whole_and_centred() {
        // A 400×800 stage in a 1000×1000 px preview: 1.25 px a unit, the
        // height filled, the sides left over.
        let l = Layout::of((1000, 1000), 2.75, Some((400.0, 800.0)));
        assert_eq!(l.scale, 1.25);
        assert_eq!(l.units, (800, 800));
        assert_eq!(l.origin, (-200.0, 0.0));
        // The preview's middle is the stage's.
        assert_eq!(l.to_scene(500.0, 500.0), (200.0, 400.0));
        // Without a stage, the view is the scene, a unit a dp.
        let v = Layout::of((1080, 2400), 2.625, None);
        assert_eq!(
            (v.units, v.scale, v.origin),
            ((411, 914), 2.625, (0.0, 0.0))
        );
        assert_eq!(v.to_scene(262.5, 0.0), (100.0, 0.0));
    }

    #[test]
    fn a_viewer_only_shows_the_scene_and_takes_up_the_apps() {
        crate::test_dirs();
        let cache = std::env::temp_dir();
        let mut viewer = Engine::viewer();
        let id = viewer.scene.entities[0].id.clone();
        for request in [
            format!(r#"{{"op":"remove","id":"{id}"}}"#),
            r#"{"op":"editing","on":true}"#.to_string(),
            r#"{"op":"undo"}"#.to_string(),
            r#"{"op":"set_settings","settings":{}}"#.to_string(),
        ] {
            let err = crate::commands::run(&mut viewer, &request, &cache).unwrap_err();
            assert!(
                err.contains("only shows") || err.contains("bad request"),
                "{request}: {err}"
            );
        }
        assert_eq!(viewer.character_count(), viewer.config.characters.len());
        for request in [
            r#"{"op":"state"}"#,
            r#"{"op":"settings"}"#,
            r##"{"op":"backdrop","backdrop":{"kind":"gradient","top":"#000000","bottom":"#ffffff"}}"##,
        ] {
            crate::commands::run(&mut viewer, request, &cache).unwrap();
        }
        assert!(crate::commands::run(
            &mut viewer,
            r#"{"op":"backdrop","backdrop":{"kind":"solid","color":"blue"}}"#,
            &cache
        )
        .is_err());

        // What the app saved, read: the viewer shows it, nothing selected.
        viewer.selection.select(0);
        let mut config = viewer.config.clone();
        config.characters.truncate(1);
        let scene = Scene::from_config(&config);
        viewer.take_up(Reloaded { config, scene });
        assert_eq!(viewer.character_count(), 1);
        assert!(viewer.selection.selected_ids(&viewer.scene).is_empty());
    }

    #[test]
    fn a_viewer_coming_back_takes_up_the_last_save_at_once() {
        crate::test_dirs();
        let cache = std::env::temp_dir();
        let mut viewer = Engine::viewer();
        // A save since the viewer last read the file: its time moves on.
        // The content stays, for the other tests reading it meanwhile.
        let path = AppConfig::config_path();
        std::fs::File::options()
            .write(true)
            .open(&path)
            .unwrap()
            .set_modified(std::time::SystemTime::now() + Duration::from_secs(2))
            .unwrap();
        let answer: serde_json::Value = serde_json::from_str(
            &crate::commands::run(&mut viewer, r#"{"op":"follow_saves"}"#, &cache).unwrap(),
        )
        .unwrap();
        assert_eq!(answer["took_up"], true);
        assert_eq!(viewer.character_count(), viewer.config.characters.len());
        // The app's own engine makes the saves: it has none to follow.
        let mut editor = Engine::load();
        let answer: serde_json::Value = serde_json::from_str(
            &crate::commands::run(&mut editor, r#"{"op":"follow_saves"}"#, &cache).unwrap(),
        )
        .unwrap();
        assert_eq!(answer["took_up"], false);
    }

    #[test]
    fn a_desktop_layout_is_brought_into_a_phone_view() {
        crate::test_dirs();
        let mut engine = Engine::load();
        // The demo stands as far as x = 1300 on a desktop.
        engine.set_stage(393.0, 609.0);
        for e in &engine.scene.entities {
            assert!(
                e.x >= 0.0 && e.x + e.scaled_width() <= 393.0 + 0.5,
                "x {}",
                e.x
            );
            assert!(
                e.y >= 0.0 && e.y + e.scaled_height() <= 609.0 + 0.5,
                "y {}",
                e.y
            );
        }
    }
}
