//! egui-based immediate-mode UI integrated with the wgpu sprite pipeline.
//!
//! `EguiRenderer` is the bridge between winit events, the egui context, and
//! the wgpu renderer. App constructs it once in `resumed()`, forwards window
//! events through `handle_event` before running its own input logic, and
//! invokes `render` after `WgpuRenderer::render` so the UI sits on top of
//! sprites.
//!
//! UI itself is defined in `panels` and friends — `EguiRenderer` does not
//! know what's being painted, only how to paint it.

#[cfg(feature = "desktop")]
pub mod accessible;
#[cfg(feature = "desktop")]
pub mod banner;
pub mod collapse;
#[cfg(feature = "desktop")]
pub mod effects;
#[cfg(feature = "desktop")]
mod egui_renderer;
#[cfg(feature = "desktop")]
pub mod icons;
#[cfg(feature = "desktop")]
pub mod keyboard;
#[cfg(feature = "desktop")]
pub mod motion;
pub mod onboarding;
#[cfg(feature = "desktop")]
pub mod panels;
#[cfg(feature = "desktop")]
pub mod perf_overlay;
#[cfg(feature = "desktop")]
pub mod speech;
#[cfg(feature = "desktop")]
pub mod states;
#[cfg(feature = "desktop")]
pub mod surface_egui;
pub mod theme;
#[cfg(feature = "desktop")]
pub mod toasts;
#[cfg(feature = "desktop")]
pub mod whats_new;

#[cfg(feature = "desktop")]
pub use banner::Warning;
pub use collapse::CollapseState;
#[cfg(feature = "desktop")]
pub use egui_renderer::EguiRenderer;
#[cfg(feature = "desktop")]
pub use keyboard::Action;
pub use onboarding::OnboardingProgress;
#[cfg(feature = "desktop")]
pub use theme::Palette;
pub use theme::Theme;
#[cfg(feature = "desktop")]
pub use toasts::ToastQueue;
