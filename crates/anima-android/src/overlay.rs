//! What is drawn over the characters: the little effects (hearts, dust,
//! z's) and the speech bubbles. The desktop's own painters draw them
//! (`anima_engine::ui::effects`, `ui::speech`), with egui, on the
//! renderer's device, over the frame the characters were just drawn in.
//!
//! The painters take scene units here, where the desktop gives them
//! pixels: egui's points are the scene's units, and its pixels a point the
//! view's pixels a unit. A heart is then the same size beside a character
//! on a phone as on a desktop.

use std::time::Instant;

use anima_engine::effects::Drawn;
use anima_engine::scene::Scene;
use anima_engine::speech::Shown;

/// What to paint over one frame.
#[derive(Debug, Default)]
pub struct Marks {
    pub effects: Vec<Drawn>,
    pub bubbles: Vec<Shown>,
}

impl Marks {
    /// The scene's, on a surface whose top left is the scene point
    /// `origin` and which is `size` scene units.
    pub fn of(scene: &Scene, origin: (f32, f32), size: (f32, f32), now: Instant) -> Self {
        Self {
            effects: scene.effects_shown(origin, size, now),
            bubbles: anima_engine::speech::shown(scene, origin, |_| true),
        }
    }

    pub fn is_empty(&self) -> bool {
        self.effects.is_empty() && self.bubbles.is_empty()
    }
}

/// egui and its renderer, for the surfaces of one device. Made on the
/// first frame with something to paint: a scene without effects or
/// bubbles never loads egui's fonts.
pub struct Overlay {
    context: egui::Context,
    renderer: egui_wgpu::Renderer,
    /// egui's clock starts here.
    started: Instant,
}

impl Overlay {
    pub fn new(device: &wgpu::Device, format: wgpu::TextureFormat) -> Self {
        Self {
            context: egui::Context::default(),
            renderer: egui_wgpu::Renderer::new(device, format, None, 1, false),
            started: Instant::now(),
        }
    }

    /// Paint `marks` over `view`, a surface of `pixels` at `scale` pixels
    /// a scene unit.
    pub fn paint(
        &mut self,
        (device, queue): (&wgpu::Device, &wgpu::Queue),
        view: &wgpu::TextureView,
        pixels: (u32, u32),
        scale: f32,
        marks: &Marks,
    ) {
        let scale = if scale.is_finite() {
            scale.max(0.1)
        } else {
            1.0
        };
        let size = egui::vec2(pixels.0 as f32 / scale, pixels.1 as f32 / scale);
        let screen = egui::Rect::from_min_size(egui::Pos2::ZERO, size);
        let id = self.context.viewport_id();
        let input = egui::RawInput {
            viewport_id: id,
            viewports: std::iter::once((
                id,
                egui::ViewportInfo {
                    native_pixels_per_point: Some(scale),
                    inner_rect: Some(screen),
                    ..Default::default()
                },
            ))
            .collect(),
            screen_rect: Some(screen),
            time: Some(self.started.elapsed().as_secs_f64()),
            ..Default::default()
        };
        let output = self.context.run(input, |ctx| {
            anima_engine::ui::effects::paint(ctx, &marks.effects, 1.0);
            anima_engine::ui::speech::paint(ctx, &marks.bubbles, 1.0);
        });
        let screen = egui_wgpu::ScreenDescriptor {
            size_in_pixels: [pixels.0, pixels.1],
            pixels_per_point: scale,
        };
        anima_engine::ui::surface_egui::paint_over(
            &mut self.renderer,
            &self.context,
            (device, queue),
            view,
            &screen,
            output.shapes,
            &output.textures_delta,
        );
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use anima_engine::config::AppConfig;
    use anima_engine::monitor::DesktopBounds;

    #[test]
    fn a_poked_character_has_hearts_and_its_line_to_paint() {
        let mut config = AppConfig::default();
        config.characters.truncate(1);
        config.characters[0].talk.phrases = vec!["Salut!".into()];
        let mut scene = Scene::from_config(&config);
        scene.set_little_effects(true);
        let now = Instant::now();
        assert!(Marks::of(&scene, (0.0, 0.0), (2000.0, 2000.0), now).is_empty());

        anima_engine::tap::poke(&mut scene, 0, 0.0, DesktopBounds::from_size(2000.0, 2000.0));
        let marks = Marks::of(&scene, (0.0, 0.0), (2000.0, 2000.0), Instant::now());
        assert!(!marks.effects.is_empty(), "hearts");
        assert_eq!(marks.bubbles.len(), 1);
        assert_eq!(marks.bubbles[0].text, "Salut!");

        // Seen from a surface further along, the same marks move back.
        let moved = Marks::of(&scene, (10.0, 20.0), (2000.0, 2000.0), Instant::now());
        let (l, t, ..) = marks.bubbles[0].character;
        let (ml, mt, ..) = moved.bubbles[0].character;
        assert_eq!((ml, mt), (l - 10.0, t - 20.0));
    }

    #[test]
    fn without_little_effects_a_poke_only_speaks() {
        let mut config = AppConfig::default();
        config.characters.truncate(1);
        config.characters[0].talk.phrases = vec!["Hi".into()];
        let mut scene = Scene::from_config(&config);
        scene.set_little_effects(false);
        anima_engine::tap::poke(&mut scene, 0, 0.0, DesktopBounds::from_size(2000.0, 2000.0));
        let marks = Marks::of(&scene, (0.0, 0.0), (2000.0, 2000.0), Instant::now());
        assert!(marks.effects.is_empty());
        assert_eq!(marks.bubbles.len(), 1);
    }
}
