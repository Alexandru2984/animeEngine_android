//! What a live wallpaper draws behind its characters. On a desktop the
//! overlay shows the desktop through; a wallpaper has nothing behind it,
//! so it shows a colour, a gradient, or a picture the user chose — drawn
//! by the renderer, under everything (`SurfaceState::set_backdrop`).
//!
//! The picture is the app's own copy, made when the user picks one: a
//! file the engine decoded within its usual limits, made at most
//! [`MAX_PICTURE_SIDE`] a side and opaque, and kept as a PNG. A wallpaper
//! then only ever opens that.

use std::io::Cursor;
use std::path::{Path, PathBuf};

use anima_engine::animation::frame::Frame;
use anima_engine::renderer::wgpu_renderer::BackdropFit;
use serde::Deserialize;

/// The picture's largest side once taken: a phone screen's, about, and
/// 12 MB decoded at most for a screen's shape.
pub const MAX_PICTURE_SIDE: u32 = 2560;

/// Rows in a gradient's picture: enough that no band shows.
const GRADIENT_ROWS: u32 = 256;

/// What is drawn behind the characters, as the app asks for it.
#[derive(Debug, Clone, PartialEq, Eq, Deserialize)]
#[serde(tag = "kind", rename_all = "snake_case")]
pub enum Backdrop {
    /// Nothing: the surface shows black (a wallpaper is opaque).
    None,
    /// One colour, `#rrggbb`.
    Solid { color: String },
    /// From `top` down to `bottom`, both `#rrggbb`.
    Gradient { top: String, bottom: String },
    /// The picture the user chose ([`import_picture`]).
    Picture,
}

impl Backdrop {
    /// The picture to draw and how to lay it; `None` for nothing to draw.
    pub fn frame(&self) -> Result<Option<(Frame, BackdropFit)>, String> {
        Ok(match self {
            Self::None => None,
            Self::Solid { color } => {
                let [r, g, b] = rgb(color)?;
                Some((Frame::new(vec![r, g, b, 255], 1, 1), BackdropFit::Stretch))
            }
            Self::Gradient { top, bottom } => {
                Some((gradient(rgb(top)?, rgb(bottom)?), BackdropFit::Stretch))
            }
            Self::Picture => {
                let path = picture_path()?;
                if !path.is_file() {
                    // Removed, or never taken: nothing rather than an error
                    // on every surface the wallpaper gets.
                    tracing::warn!("The wallpaper's picture is missing");
                    return Ok(None);
                }
                let image = anima_engine::animation::loader::open_image(&path)
                    .map_err(|e| format!("the wallpaper's picture could not be read: {e}"))?
                    .into_rgba8();
                let (w, h) = image.dimensions();
                Some((Frame::new(image.into_raw(), w, h), BackdropFit::Cover))
            }
        })
    }
}

/// Where the wallpaper's picture is kept: in the app's own files.
pub fn picture_path() -> Result<PathBuf, String> {
    let dirs = anima_engine::util::app_dirs().ok_or("the engine is not set up")?;
    Ok(dirs.data_dir().join("wallpaper").join("backdrop.png"))
}

/// Take the picture at `from` as the wallpaper's: decoded within the
/// engine's limits, made at most [`MAX_PICTURE_SIDE`] a side, made opaque
/// over black, and kept as a PNG at [`picture_path`], replacing the last.
/// Where it was kept.
pub fn import_picture(from: &Path) -> Result<PathBuf, String> {
    if !anima_engine::util::resolves_to_regular_file(from) {
        return Err("not a picture file".into());
    }
    let image = anima_engine::animation::loader::open_image(from).map_err(|e| match e {
        image::ImageError::Limits(_) => format!(
            "the picture is too large: at most {} pixels a side",
            anima_engine::constants::MAX_IMAGE_DIM
        ),
        image::ImageError::Unsupported(_) => "not a picture this app can read".into(),
        e => format!("the picture could not be read: {e}"),
    })?;
    let mut rgba = image.into_rgba8();
    for px in rgba.pixels_mut() {
        let a = u16::from(px[3]);
        for c in 0..3 {
            px[c] = (u16::from(px[c]) * a / 255) as u8;
        }
        px[3] = 255;
    }
    let (w, h) = rgba.dimensions();
    let frame = Frame::new(rgba.into_raw(), w, h)
        .resized(MAX_PICTURE_SIDE)
        .map_err(|e| format!("the picture could not be made smaller: {e}"))?;
    let image = image::RgbaImage::from_raw(frame.width, frame.height, frame.rgba)
        .ok_or("the picture came out the wrong size")?;
    let mut png = Vec::new();
    image
        .write_to(&mut Cursor::new(&mut png), image::ImageFormat::Png)
        .map_err(|e| format!("the picture could not be kept: {e}"))?;
    let to = picture_path()?;
    anima_engine::util::atomic_write_bytes(&to, &png)
        .map_err(|e| format!("the picture could not be kept: {e}"))?;
    tracing::info!(
        "Wallpaper picture taken: {w}x{h} → {}x{}",
        image.width(),
        image.height()
    );
    Ok(to)
}

/// `#rrggbb` as its three bytes.
fn rgb(color: &str) -> Result<[u8; 3], String> {
    let hex = color
        .strip_prefix('#')
        .filter(|h| h.len() == 6 && h.bytes().all(|b| b.is_ascii_hexdigit()))
        .ok_or_else(|| format!("not a colour: {color:?}"))?;
    let byte = |i: usize| u8::from_str_radix(&hex[i..i + 2], 16).map_err(|e| e.to_string());
    Ok([byte(0)?, byte(2)?, byte(4)?])
}

/// A column from `top` to `bottom`, stretched over the surface.
fn gradient(top: [u8; 3], bottom: [u8; 3]) -> Frame {
    let mut rgba = Vec::with_capacity(GRADIENT_ROWS as usize * 4);
    for row in 0..GRADIENT_ROWS {
        let t = row as f32 / (GRADIENT_ROWS - 1) as f32;
        for c in 0..3 {
            let v = f32::from(top[c]) + (f32::from(bottom[c]) - f32::from(top[c])) * t;
            rgba.push(v.round() as u8);
        }
        rgba.push(255);
    }
    Frame::new(rgba, 1, GRADIENT_ROWS)
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn colours_are_read_strictly() {
        assert_eq!(rgb("#ff8000"), Ok([255, 128, 0]));
        assert_eq!(rgb("#0A0b0C"), Ok([10, 11, 12]));
        for bad in ["ff8000", "#ff80", "#ff800000", "#gg0000", "", "#+f8000"] {
            assert!(rgb(bad).is_err(), "{bad:?} taken");
        }
    }

    #[test]
    fn a_gradient_runs_from_top_to_bottom() {
        let f = gradient([0, 0, 0], [255, 100, 50]);
        assert!(f.is_drawable());
        assert_eq!((f.width, f.height), (1, GRADIENT_ROWS));
        assert_eq!(&f.rgba[..4], &[0, 0, 0, 255]);
        assert_eq!(&f.rgba[f.rgba.len() - 4..], &[255, 100, 50, 255]);
    }

    #[test]
    fn backdrops_come_from_the_apps_json() {
        let solid: Backdrop =
            serde_json::from_str(r##"{"kind":"solid","color":"#102030"}"##).unwrap();
        let (frame, fit) = solid.frame().unwrap().unwrap();
        assert_eq!(
            (frame.rgba, fit),
            (vec![16, 32, 48, 255], BackdropFit::Stretch)
        );
        let none: Backdrop = serde_json::from_str(r#"{"kind":"none"}"#).unwrap();
        assert!(none.frame().unwrap().is_none());
        let bad: Backdrop = serde_json::from_str(r#"{"kind":"solid","color":"red"}"#).unwrap();
        assert!(bad.frame().is_err());
    }

    #[test]
    fn a_picture_is_taken_smaller_opaque_and_as_png() {
        crate::test_dirs();
        let dir = std::env::temp_dir().join(format!("anima-backdrop-{}", std::process::id()));
        std::fs::create_dir_all(&dir).unwrap();
        // Wider than the cap, and half see-through.
        let from = dir.join("wide.png");
        image::RgbaImage::from_pixel(
            MAX_PICTURE_SIDE + 440,
            300,
            image::Rgba([200, 100, 50, 128]),
        )
        .save(&from)
        .unwrap();
        let to = import_picture(&from).unwrap();
        assert_eq!(to, picture_path().unwrap());
        let (frame, fit) = Backdrop::Picture.frame().unwrap().unwrap();
        assert_eq!(fit, BackdropFit::Cover);
        assert_eq!(frame.width, MAX_PICTURE_SIDE);
        assert!(frame.rgba.chunks(4).all(|px| px[3] == 255), "not opaque");
        assert!(
            (frame.rgba[0] as i32 - 100).abs() <= 1,
            "not over black: {}",
            frame.rgba[0]
        );

        let text = dir.join("not-a-picture.png");
        std::fs::write(&text, b"hello").unwrap();
        assert!(import_picture(&text).is_err());
        assert!(import_picture(&dir).is_err(), "a directory taken");
        std::fs::remove_dir_all(&dir).unwrap();
    }
}
