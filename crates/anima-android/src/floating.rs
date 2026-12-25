//! The floating characters: the scene's characters each in a small window
//! of its own, above other apps.
//!
//! One engine ticks the scene on the display — its stage, in dp — so the
//! characters walk, fall and meet as in any other view. The app puts a
//! window around each of at most [`MAX_FLOATING`] of them, where
//! [`Floating::windows`] says, and each window shows its one character,
//! drawn by the engine's own renderer. All the windows share one GPU
//! device: a window adds only its small swapchain.
//!
//! A window is a character's drawn rectangle and a margin, the character
//! in its middle. It moves with its character, a frame at a time, so what
//! it shows stays the same as it goes: Android moves a window a frame
//! before or after the app draws in it, never with it, and a window that
//! lagged and then caught up would make its character jump. A character
//! standing still moves nothing; one that grows or shrinks a lot has its
//! window made again, to fit.
//!
//! Windows of one kind stack in the order they are shown, so each slot
//! also says its layer — its place in the scene's drawing order among the
//! floating, 0 the farthest back — for the app to stack them as the scene
//! does.
//!
//! The hearts, dust and speech bubbles have a window of their own, slot
//! [`MARKS`]: the whole display, above the characters, shown only while
//! there are some. It takes no touch, and the app makes it as see-through
//! as Android needs to let touches through to the apps below: a bubble may
//! sit anywhere around its character, and a character's window that grew
//! to hold one would take the touches there.

use std::time::{Duration, Instant};

use anima_engine::input::arrange::Rect;
use anima_engine::renderer::wgpu_renderer::{EditMarks, GpuShared, SurfaceState};
use anima_engine::scene::Scene;

use crate::overlay::{Marks, Overlay};

/// The most characters floating at once: each is a window, and windows
/// over other apps should be few.
pub const MAX_FLOATING: usize = 8;

/// The slot of the window the hearts and speech bubbles are painted in,
/// after the characters' own.
pub const MARKS: usize = MAX_FLOATING;

/// How long that window stays after the last mark in it, so the next
/// heart, coming soon, does not make it again.
const MARKS_LINGER: Duration = Duration::from_millis(1500);

/// `last_frame` of the marks' window once it was cleared.
const CLEARED: u64 = 0;

/// Room around a character in its window, in dp.
const MARGIN: f32 = 16.0;

/// How much of its margin a character may grow into before its window is
/// made bigger, in dp.
const SLACK: f32 = 4.0;

/// A window's place on the display, in pixels.
#[derive(Debug, Clone, Copy, PartialEq, Eq, Default)]
pub struct PxRect {
    pub x: i32,
    pub y: i32,
    pub w: u32,
    pub h: u32,
}

/// A character that floats, where its window goes, and how far back.
struct Slot {
    id: String,
    rect: PxRect,
    layer: usize,
}

/// The surface of a window the app made for a slot. The wgpu surface
/// holds its own reference to the native window, which lives as long.
#[cfg_attr(not(target_os = "android"), allow(dead_code))]
struct Window {
    surface: SurfaceState,
    last_frame: Option<u64>,
    /// What paints the marks, in their window.
    overlay: Option<Overlay>,
}

pub struct Floating {
    density: f32,
    /// The device every window draws with, made with the first window.
    shared: Option<GpuShared>,
    slots: [Option<Slot>; MAX_FLOATING],
    /// The characters' windows, then the marks'.
    windows: [Option<Window>; MAX_FLOATING + 1],
    /// A window to show, move or take away since the app last asked.
    changed: bool,
    /// The marks to paint, where their window goes (none: zero wide),
    /// and until when it stays without any.
    marks: Marks,
    marks_rect: PxRect,
    marks_until: Option<Instant>,
    /// The slot whose window waited its full second for an image at the
    /// last frame ([`MARKS`] for the marks'): drawn last at the next, so
    /// that one window the compositor holds keeps none of the others
    /// still. Said once, not each frame.
    stalled: Option<usize>,
}

impl Floating {
    pub fn new(density: f32) -> Self {
        Self {
            density,
            shared: None,
            slots: std::array::from_fn(|_| None),
            windows: std::array::from_fn(|_| None),
            changed: true,
            marks: Marks::default(),
            marks_rect: PxRect::default(),
            marks_until: None,
            stalled: None,
        }
    }

    /// Which characters float and where their windows go, after a tick:
    /// the topmost shown, at most [`MAX_FLOATING`]. A slot keeps its
    /// character while it floats; one that stops floating frees it. And
    /// the marks, on the display — `stage`, in dp.
    pub fn plan(&mut self, scene: &Scene, stage: (f32, f32)) {
        self.plan_marks(scene, stage);
        let mut wanted: Vec<(String, Rect)> = scene
            .drawn_entities()
            .iter()
            .rev()
            .take(MAX_FLOATING)
            .filter_map(|e| {
                let idx = scene.entities.iter().position(|o| o.id == e.id)?;
                let rect = anima_engine::input::arrange::drawn_rect(scene, idx)?;
                Some((e.id.clone(), rect))
            })
            .collect();
        // Back to front, as they are drawn: an index is a layer.
        wanted.reverse();
        for slot in &mut self.slots {
            if slot
                .as_ref()
                .is_some_and(|s| !wanted.iter().any(|(id, _)| *id == s.id))
            {
                *slot = None;
                self.changed = true;
            }
        }
        for (layer, (id, drawn)) in wanted.into_iter().enumerate() {
            let i = match self
                .slots
                .iter()
                .position(|s| s.as_ref().is_some_and(|s| s.id == id))
            {
                Some(i) => i,
                None => {
                    let Some(free) = self.slots.iter().position(Option::is_none) else {
                        continue;
                    };
                    self.slots[free] = Some(Slot {
                        id,
                        rect: PxRect::default(),
                        layer,
                    });
                    free
                }
            };
            if let Some(slot) = self.slots[i].as_mut() {
                if slot.layer != layer {
                    slot.layer = layer;
                    self.changed = true;
                }
                if let Some(rect) = place(slot.rect, drawn, self.density) {
                    slot.rect = rect;
                    self.changed = true;
                }
            }
        }
    }

    /// The marks of `scene` on a display of `stage` dp, and whether their
    /// window is wanted: while there are any, and a little after.
    fn plan_marks(&mut self, scene: &Scene, stage: (f32, f32)) {
        let now = Instant::now();
        self.marks = Marks::of(scene, (0.0, 0.0), stage, now);
        if !self.marks.is_empty() {
            self.marks_until = Some(now + MARKS_LINGER);
        }
        let px = |v: f32| {
            if v.is_finite() {
                (v * self.density).round().clamp(0.0, 65_536.0) as u32
            } else {
                0
            }
        };
        let rect = match self.marks_until {
            Some(until) if now < until => PxRect {
                x: 0,
                y: 0,
                w: px(stage.0),
                h: px(stage.1),
            },
            _ => PxRect::default(),
        };
        if rect != self.marks_rect {
            self.marks_rect = rect;
            self.changed = true;
        }
    }

    /// Where each slot's window goes, if that changed since last asked:
    /// `[x, y, width, height, layer]` a slot, in pixels, a width of 0 for
    /// no window — the characters' slots, then [`MARKS`], above them all.
    pub fn windows(&mut self) -> Option<Vec<i32>> {
        if !std::mem::take(&mut self.changed) {
            return None;
        }
        let mut out = Vec::with_capacity((MAX_FLOATING + 1) * 5);
        for slot in &self.slots {
            let (r, layer) = slot.as_ref().map(|s| (s.rect, s.layer)).unwrap_or_default();
            out.extend([r.x, r.y, r.w as i32, r.h as i32, layer as i32]);
        }
        let r = self.marks_rect;
        out.extend([r.x, r.y, r.w as i32, r.h as i32, MARKS as i32]);
        Some(out)
    }

    /// The character the window of `slot` shows, by name, for the app to
    /// tell screen readers.
    pub fn character(&self, slot: usize) -> Option<&str> {
        self.slots.get(slot)?.as_ref().map(|s| s.id.as_str())
    }

    /// Draw every window whose picture changed.
    ///
    /// A window whose image does not come within wgpu's second
    /// (`SurfaceError::Timeout`) ends the frame: the compositor is not
    /// taking images, as when Android hides overlays, and each window
    /// after it would wait as long. Nine windows would hold the engine's
    /// thread, and with it the windows' removal when the user stops
    /// them, for nine seconds. That window is drawn last at the next
    /// frame.
    pub fn draw(&mut self, scene: &mut Scene) -> Result<(), String> {
        let Some(shared) = self.shared.as_mut() else {
            return Ok(());
        };
        let stalled = self.stalled.take();
        let density = self.density;
        let last = stalled.filter(|&i| i < MAX_FLOATING);
        for i in (0..MAX_FLOATING).filter(|&i| Some(i) != last).chain(last) {
            let (Some(slot), Some(window)) = (&self.slots[i], &mut self.windows[i]) else {
                continue;
            };
            let Some(entity) = scene.entities.iter_mut().find(|e| e.id == slot.id) else {
                continue;
            };
            if entity.texture_dirty {
                shared.ensure_texture(entity);
                entity.texture_dirty = false;
            }
            let entity = &*entity;
            let drawn = [entity];
            let origin = (slot.rect.x as f32 / density, slot.rect.y as f32 / density);
            let marks = EditMarks::default();
            let key = window
                .surface
                .frame_key(shared, &drawn, &scene.groups, false, marks, origin);
            if window.last_frame == Some(key) {
                continue;
            }
            match window
                .surface
                .render(shared, &drawn, &scene.groups, false, marks, origin)
            {
                Ok(frame) => {
                    window.surface.present(shared, frame);
                    window.last_frame = Some(key);
                }
                Err(wgpu::SurfaceError::Timeout) => {
                    self.stalled = Some(i);
                    if stalled.is_none() {
                        tracing::warn!(
                            "A floating window waited a second for an image: frame given up"
                        );
                    }
                    return Ok(());
                }
                Err(wgpu::SurfaceError::Lost | wgpu::SurfaceError::Outdated) => {
                    let (w, h) = (window.surface.window_width, window.surface.window_height);
                    window.surface.resize(shared, w, h);
                    window.last_frame = None;
                }
                Err(e) => return Err(format!("a floating window could not be drawn: {e}")),
            }
        }
        // The marks, over a clear window; once cleared, nothing more.
        let Some(window) = self.windows[MARKS].as_mut() else {
            return Ok(());
        };
        let marks = &self.marks;
        if marks.is_empty() && window.last_frame == Some(CLEARED) {
            return Ok(());
        }
        let none: [&anima_engine::entity::Entity; 0] = [];
        match window.surface.render(
            shared,
            &none,
            &scene.groups,
            false,
            EditMarks::default(),
            (0.0, 0.0),
        ) {
            Ok(frame) => {
                if !marks.is_empty() {
                    let overlay = window
                        .overlay
                        .get_or_insert_with(|| Overlay::new(&shared.device, shared.surface_format));
                    let [w, h] = window.surface.pixel_size();
                    overlay.paint(
                        (&shared.device, &shared.queue),
                        &frame.create_view(),
                        (w, h),
                        density,
                        marks,
                    );
                }
                window.surface.present(shared, frame);
                window.last_frame = marks.is_empty().then_some(CLEARED);
            }
            Err(wgpu::SurfaceError::Timeout) => {
                self.stalled = Some(MARKS);
                if stalled.is_none() {
                    tracing::warn!(
                        "The floating marks waited a second for an image: frame given up"
                    );
                }
            }
            Err(wgpu::SurfaceError::Lost | wgpu::SurfaceError::Outdated) => {
                let (w, h) = (window.surface.window_width, window.surface.window_height);
                window.surface.resize(shared, w, h);
                window.last_frame = None;
            }
            Err(e) => return Err(format!("the floating marks could not be drawn: {e}")),
        }
        Ok(())
    }

    /// Draw the window of `slot` on `native` from now on, `width`×`height`
    /// pixels.
    #[cfg(target_os = "android")]
    pub fn attach(
        &mut self,
        slot: usize,
        native: ndk::native_window::NativeWindow,
        width: u32,
        height: u32,
        scene: &mut Scene,
    ) -> Result<(), String> {
        if slot > MARKS {
            return Err(format!("no floating window {slot}"));
        }
        self.windows[slot] = None;
        let units = self.units(width, height);
        let surface = match &self.shared {
            Some(shared) => {
                let surface = shared
                    .instance
                    .create_surface(crate::android::Window(native.clone()))
                    .map_err(|e| format!("a floating window has no surface: {e}"))?;
                let mut surface = SurfaceState::new(shared, surface, units.0, units.1);
                surface.set_pixel_scale(shared, self.density);
                surface
            }
            None => {
                let renderer = crate::engine::build_renderer(&native, units, self.density)?;
                // On OpenGL ES (a device without Vulkan) wgpu says `Opaque`
                // and may give a framebuffer with no alpha at all: each
                // character would stand in a black box over the apps below.
                // Refused rather than shown so (docs/android/floating.md).
                if renderer.shared.alpha_mode == wgpu::CompositeAlphaMode::Opaque {
                    return Err("this device's graphics cannot draw see-through windows".into());
                }
                let anima_engine::renderer::wgpu_renderer::WgpuRenderer { shared, primary } =
                    renderer;
                self.shared = Some(shared);
                // A new device: every picture is uploaded to it again.
                for entity in &mut scene.entities {
                    entity.texture_dirty = true;
                }
                primary
            }
        };
        self.windows[slot] = Some(Window {
            surface,
            last_frame: None,
            overlay: None,
        });
        Ok(())
    }

    /// The window of `slot` is now `width`×`height` pixels.
    pub fn resize(&mut self, slot: usize, width: u32, height: u32) {
        let units = self.units(width, height);
        let (Some(shared), Some(Some(window))) = (self.shared.as_ref(), self.windows.get_mut(slot))
        else {
            return;
        };
        window.surface.resize(shared, units.0, units.1);
        window.last_frame = None;
    }

    /// The window of `slot` is going: its surface is let go now.
    ///
    /// One taken away while its character still floats — every window,
    /// while the scene is edited in the app — is shown again: the app is
    /// told where each goes at its next ask, though nothing moved.
    pub fn detach(&mut self, slot: usize) {
        if let Some(window) = self.windows.get_mut(slot) {
            *window = None;
        }
        let wanted = match slot {
            MARKS => self.marks_rect.w > 0,
            _ => self.slots.get(slot).is_some_and(Option::is_some),
        };
        if wanted {
            self.changed = true;
        }
    }

    /// How many windows are drawn on.
    pub fn attached(&self) -> usize {
        self.windows.iter().flatten().count()
    }

    /// A display point, in pixels, in scene units.
    pub fn to_scene(&self, x: f32, y: f32) -> (f32, f32) {
        (x / self.density, y / self.density)
    }

    /// A window of `width`×`height` pixels in whole scene units: the sizes
    /// [`place`] gives come back exactly.
    fn units(&self, width: u32, height: u32) -> (u32, u32) {
        let unit = |px: u32| ((px as f32 / self.density).round() as u32).max(1);
        (unit(width), unit(height))
    }
}

/// Where the window of a character drawn at `drawn` (dp) goes, given that
/// it is at `current` now: `None` to leave it. The window keeps its size
/// and centres on the character — moving only when that is a pixel away —
/// while the character fits in it with [`SLACK`] to spare; else it is
/// made again, [`MARGIN`] around the character, whole dp a side, as it is
/// when it is far too big.
fn place(current: PxRect, drawn: Rect, density: f32) -> Option<PxRect> {
    let (l, t, r, b) = drawn;
    if ![l, t, r, b].iter().all(|v| v.is_finite()) {
        return None;
    }
    let units = |v: f32| (v + 2.0 * MARGIN).ceil().max(1.0);
    let size = (
        (units(r - l) * density).round() as u32,
        (units(b - t) * density).round() as u32,
    );
    let room = 2.0 * SLACK;
    let fits = current.w > 0
        && (r - l + room) * density <= current.w as f32
        && (b - t + room) * density <= current.h as f32;
    let not_too_big = current.w <= size.0 * 3 / 2 && current.h <= size.1 * 3 / 2;
    let (w, h) = if fits && not_too_big {
        (current.w, current.h)
    } else {
        size
    };
    let (cx, cy) = ((l + r) / 2.0 * density, (t + b) / 2.0 * density);
    let wanted = PxRect {
        x: (cx - w as f32 / 2.0).round() as i32,
        y: (cy - h as f32 / 2.0).round() as i32,
        w,
        h,
    };
    (wanted != current).then_some(wanted)
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn a_window_is_the_character_and_a_margin_centred() {
        // 100×50 dp at 2 px a dp: (100 + 32) × (50 + 32) dp.
        let r = place(PxRect::default(), (10.0, 20.0, 110.0, 70.0), 2.0).unwrap();
        assert_eq!((r.w, r.h), (264, 164));
        assert_eq!((r.x, r.y), (120 - 132, 90 - 82));
    }

    #[test]
    fn a_window_moves_with_its_character_and_only_then() {
        let at = |x: f32| (x, 20.0, x + 100.0, 70.0);
        let first = place(PxRect::default(), at(10.0), 2.0).unwrap();
        // Standing still, or less than half a pixel on: nothing to do.
        assert_eq!(place(first, at(10.0), 2.0), None);
        assert_eq!(place(first, at(10.2), 2.0), None);
        // A step on: the window goes along, as big as it was.
        let moved = place(first, at(13.0), 2.0).unwrap();
        assert_eq!((moved.w, moved.h), (first.w, first.h));
        assert_eq!((moved.x - first.x, moved.y), (6, first.y));
    }

    #[test]
    fn a_window_follows_its_character_growing_or_shrinking_a_lot() {
        let first = place(PxRect::default(), (0.0, 0.0, 100.0, 100.0), 1.0).unwrap();
        // Twice the size: it does not fit.
        let bigger = place(first, (0.0, 0.0, 200.0, 200.0), 1.0).unwrap();
        assert_eq!(bigger.w, 232);
        // A little smaller: it still fits, and stays.
        assert_eq!(place(first, (10.0, 10.0, 90.0, 90.0), 1.0), None);
        // A fifth the size: made again, smaller.
        assert_eq!(place(first, (40.0, 40.0, 60.0, 60.0), 1.0).unwrap().w, 52);
    }

    #[test]
    fn nonsense_bounds_leave_a_window_alone() {
        assert_eq!(
            place(PxRect::default(), (f32::NAN, 0.0, 1.0, 1.0), 2.0),
            None
        );
    }

    #[test]
    fn the_topmost_characters_float_and_keep_their_windows() {
        crate::test_dirs();
        let engine = crate::engine::Engine::load();
        let mut floating = Floating::new(2.0);
        floating.plan(&engine.scene, (2000.0, 2000.0));
        let rects = floating.windows().expect("the first plan is news");
        let shown: Vec<&[i32]> = rects.chunks(5).filter(|r| r[2] > 0).collect();
        assert_eq!(
            shown.len(),
            engine.scene.drawn_entities().len().min(MAX_FLOATING)
        );
        // One layer each, back to front as drawn, slots given out in that order.
        let mut layers: Vec<i32> = shown.iter().map(|r| r[4]).collect();
        assert_eq!(layers[0], 0);
        layers.sort();
        assert_eq!(layers, (0..shown.len() as i32).collect::<Vec<_>>());
        // Nothing moved: nothing to tell.
        floating.plan(&engine.scene, (2000.0, 2000.0));
        assert_eq!(floating.windows(), None);
        assert!(floating.character(0).is_some());
        assert_eq!(floating.character(MAX_FLOATING), None);
        // The app took a window away, its character still floating: where
        // every window goes is told again, for it to be shown again.
        floating.detach(0);
        assert_eq!(floating.windows(), Some(rects));
        // A slot with no character: nothing to show again.
        let empty = (0..=MAX_FLOATING)
            .find(|&slot| floating.character(slot).is_none())
            .unwrap();
        floating.detach(empty);
        assert_eq!(floating.windows(), None);
    }

    #[test]
    fn hearts_and_bubbles_have_a_window_over_the_whole_display() {
        let mut config = anima_engine::config::AppConfig::default();
        config.characters.truncate(1);
        config.characters[0].talk.phrases = vec!["Hi".into()];
        let mut scene = Scene::from_config(&config);
        scene.set_little_effects(true);
        let mut floating = Floating::new(2.0);
        floating.plan(&scene, (400.0, 800.0));
        let rects = floating.windows().unwrap();
        let marks = &rects[MARKS * 5..];
        assert_eq!(marks[2], 0, "no marks, no window");

        let bounds = anima_engine::monitor::DesktopBounds::from_size(400.0, 800.0);
        anima_engine::tap::poke(&mut scene, 0, 0.0, bounds);
        floating.plan(&scene, (400.0, 800.0));
        let rects = floating.windows().expect("the marks' window is news");
        assert_eq!(&rects[MARKS * 5..], &[0, 0, 800, 1600, MARKS as i32]);
        assert!(!floating.marks.effects.is_empty() && floating.marks.bubbles.len() == 1);
        // Taken away by the app while wanted: shown again.
        floating.detach(MARKS);
        assert!(floating.windows().is_some());
    }
}
