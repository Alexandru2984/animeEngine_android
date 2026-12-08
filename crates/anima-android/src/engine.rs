//! One engine instance: a scene, what its scripts need, and — while the
//! app shows it — the surface it is drawn on.
//!
//! Each runtime (the in-app preview, a wallpaper, the floating characters)
//! owns one, on its own render thread (`crate::registry`). Nothing here is
//! shared between instances but the engine's process-wide settings (the
//! app directories, the language, the picture detail).

use std::path::PathBuf;
use std::time::Instant;

use anima_engine::audio::AudioHost;
use anima_engine::config::AppConfig;
use anima_engine::monitor::DesktopBounds;
use anima_engine::renderer::wgpu_renderer::{EditMarks, WgpuRenderer};
use anima_engine::scene::Scene;
use anima_engine::scripting::{ScriptContext, ScriptHost};

/// How many frames in a row may find the surface lost or outdated before
/// the renderer is built again from the window; and how many rebuilds
/// before giving up, rather than spin on a device that is gone.
const LOSSES_BEFORE_REBUILD: u32 = 3;
const MAX_REBUILDS: u32 = 2;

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
    /// Its size in scene units (pixels over the density).
    units: (u32, u32),
    density: f32,
    /// The last frame drawn, so an unchanged scene is not drawn again.
    last_frame: Option<u64>,
    losses: u32,
    rebuilds: u32,
}

pub struct Engine {
    config: AppConfig,
    scene: Scene,
    scripts: ScriptHost,
    audio: AudioHost,
    library_root: Option<PathBuf>,
    view: Option<View>,
    running: bool,
    /// Where the finger is, in scene units, while it is down: what a
    /// cursor-following character follows here.
    pointer: Option<(f32, f32)>,
    frames_drawn: u64,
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
        let scene = Scene::from_config(&config);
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
        self.running = running;
        self.scene.set_suspended(!running);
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
        let units = to_units(width, height, density);
        let renderer = build_renderer(&window, units, density)?;
        let info = renderer.shared.adapter.get_info();
        tracing::info!(
            "Surface attached: {width}x{height} px, {}x{} units, {:?} on {}",
            units.0,
            units.1,
            info.backend,
            info.name
        );
        anima_engine::entity::set_detail_scale(density);
        self.scene.sharpen(anima_engine::entity::picture_cap());
        self.fit(units);
        self.mark_all_dirty();
        self.view = Some(View {
            renderer,
            window,
            units,
            density,
            last_frame: None,
            losses: 0,
            rebuilds: 0,
        });
        Ok(())
    }

    /// Stop drawing on the surface: the renderer and its wgpu surface go,
    /// then the native window is released. The scene stays.
    pub fn detach(&mut self) {
        if self.view.take().is_some() {
            tracing::info!("Surface detached");
        }
    }

    /// The surface is now `width`×`height` pixels.
    pub fn resize(&mut self, width: u32, height: u32) {
        let Some(view) = self.view.as_mut() else {
            return;
        };
        let units = to_units(width, height, view.density);
        if units != view.units {
            view.units = units;
            view.renderer.resize(units.0, units.1);
            view.last_frame = None;
            self.fit(units);
        }
    }

    /// Bring the characters into a view `units` big: a scene laid out on a
    /// desktop's screens, or before a rotation, keeps its arrangement but
    /// stands where it can be seen. One already in view stays put.
    #[cfg_attr(not(target_os = "android"), allow(dead_code))]
    fn fit(&mut self, units: (u32, u32)) {
        let bounds = DesktopBounds::from_size(units.0 as f32, units.1 as f32);
        if anima_engine::scene_file::fit_onto(&mut self.scene, bounds) {
            tracing::info!("Characters moved into the {}x{} view", units.0, units.1);
        }
    }

    /// A finger at `x`,`y` pixels on the surface.
    pub fn pointer(&mut self, action: PointerAction, x: f32, y: f32) {
        let density = self.view.as_ref().map_or(1.0, |v| v.density);
        let at = (x / density, y / density);
        self.pointer = match action {
            PointerAction::Down | PointerAction::Move if at.0.is_finite() && at.1.is_finite() => {
                Some(at)
            }
            _ => None,
        };
    }

    /// Step the scene and draw it. `Ok(true)` while there is a scene going
    /// on to draw again; `Ok(false)` when held or without a surface. An
    /// error is a renderer that could not be brought back.
    pub fn frame(&mut self) -> Result<bool, String> {
        if !self.running {
            return Ok(false);
        }
        let Some(view) = self.view.as_mut() else {
            return Ok(false);
        };
        let bounds = DesktopBounds::from_size(view.units.0 as f32, view.units.1 as f32);
        let scripts = self.library_root.as_deref().map(|root| ScriptContext {
            host: &mut self.scripts,
            audio: &mut self.audio,
            root,
        });
        self.scene.tick(bounds, self.pointer, scripts);
        self.scene.fade_step(Instant::now());

        let renderer = &mut view.renderer;
        renderer.prune_stale_textures(&self.scene.entities);
        for entity in &mut self.scene.entities {
            if entity.texture_dirty {
                renderer.ensure_texture(entity);
                entity.texture_dirty = false;
            }
        }
        let drawn = self.scene.drawn_entities();
        let marks = EditMarks::default();
        let origin = (0.0, 0.0);
        let key = renderer.primary.frame_key(
            &renderer.shared,
            &drawn,
            &self.scene.groups,
            false,
            marks,
            origin,
        );
        if view.last_frame == Some(key) {
            return Ok(true);
        }
        match renderer.render(&drawn, &self.scene.groups, false, marks, origin) {
            Ok(frame) => {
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
                    renderer.resize(view.units.0, view.units.1);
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
            match build_renderer(&view.window, view.units, view.density) {
                Ok(renderer) => {
                    view.renderer = renderer;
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
                out.push(format!("surface_units={}x{}", view.units.0, view.units.1));
                out.push(format!("density={}", view.density));
                out.push(format!(
                    "texture_bytes={}",
                    view.renderer.shared.texture_bytes()
                ));
            }
            None => out.push("surface=none".into()),
        }
        out.join("\n")
    }
}

fn anima_engine_version() -> &'static str {
    anima_engine::constants::ENGINE_VERSION
}

/// A density to divide by: the system's, or 1 for one that makes no sense.
#[cfg(any(test, target_os = "android"))]
fn sane_density(density: f32) -> f32 {
    if density.is_finite() && density >= 0.5 {
        density
    } else {
        1.0
    }
}

/// A surface's size in scene units, at least one each way.
fn to_units(width: u32, height: u32, density: f32) -> (u32, u32) {
    let unit = |px: u32| ((px as f32 / density).round() as u32).max(1);
    (unit(width), unit(height))
}

#[cfg(target_os = "android")]
fn build_renderer(
    window: &ndk::native_window::NativeWindow,
    units: (u32, u32),
    density: f32,
) -> Result<WgpuRenderer, String> {
    let make = |instance: &wgpu::Instance| -> anima_engine::Result<wgpu::Surface<'static>> {
        // The surface holds its own reference to the window, so the
        // window lives as long as the surface does.
        Ok(instance.create_surface(crate::android::Window(window.clone()))?)
    };
    let mut renderer = WgpuRenderer::with_surface_from(&make, units.0, units.1)
        .map_err(|e| format!("the renderer could not start: {e}"))?;
    renderer.primary.set_pixel_scale(&renderer.shared, density);
    Ok(renderer)
}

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
    fn a_desktop_layout_is_brought_into_a_phone_view() {
        crate::test_dirs();
        let mut engine = Engine::load();
        // The demo stands as far as x = 1300 on a desktop.
        engine.fit((393, 609));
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
