//! The native side of animaEngine for Android: the engine core behind a
//! small JNI surface, called by `eu.animaengine.android.engine.NativeEngine`.
//!
//! Every entry point catches a panic and turns it, like any error, into an
//! `EngineException` on the Kotlin side: nothing unwinds into the JVM.
//! Engines are named by handle (`registry`), never by pointer. The frame
//! path takes and returns plain numbers; no scene data crosses per frame.

#[cfg(target_os = "android")]
mod android;
mod backdrop;
mod commands;
mod engine;
mod floating;
mod overlay;
mod registry;
#[cfg(target_os = "android")]
mod video;

use std::panic::AssertUnwindSafe;
use std::path::PathBuf;

use jni::objects::{JClass, JObject, JString};
use jni::sys::{jboolean, jfloat, jint, jintArray, jlong, jstring, JNI_FALSE, JNI_TRUE};
use jni::JNIEnv;

use engine::{Engine, PointerAction};

const EXCEPTION: &str = "eu/animaengine/android/engine/EngineException";

/// Run `body`; an error or a panic becomes an `EngineException` and the
/// caller gets `fallback`.
fn guard<T>(
    env: &mut JNIEnv,
    fallback: T,
    body: impl FnOnce(&mut JNIEnv) -> Result<T, String>,
) -> T {
    let outcome = std::panic::catch_unwind(AssertUnwindSafe(|| body(env)));
    let message = match outcome {
        Ok(Ok(value)) => return value,
        Ok(Err(message)) => message,
        Err(panic) => {
            let what = panic
                .downcast_ref::<&str>()
                .map(|s| s.to_string())
                .or_else(|| panic.downcast_ref::<String>().cloned())
                .unwrap_or_else(|| "unknown panic".into());
            format!("internal engine error: {what}")
        }
    };
    tracing::warn!("Engine call failed: {message}");
    // One already thrown by a JNI call inside `body` says more.
    if !env.exception_check().unwrap_or(false) {
        let _ = env.throw_new(EXCEPTION, &message);
    }
    fallback
}

fn string(env: &mut JNIEnv, s: &JString) -> Result<String, String> {
    env.get_string(s)
        .map(Into::into)
        .map_err(|e| format!("bad string argument: {e}"))
}

fn optional_string(env: &mut JNIEnv, s: &JString) -> Result<Option<String>, String> {
    if s.is_null() {
        Ok(None)
    } else {
        string(env, s).map(Some)
    }
}

/// Process-wide setup, before any engine: logging, the app's private
/// directories (in place of XDG's), the language, the first run's demo
/// characters. Calling it again with the same directories is harmless.
fn init(
    config: PathBuf,
    data: PathBuf,
    cache: PathBuf,
    locale: Option<&str>,
    verbose: bool,
) -> Result<(), String> {
    #[cfg(target_os = "android")]
    android::init_logging(verbose);
    #[cfg(not(target_os = "android"))]
    let _ = verbose;
    for dir in [&config, &data, &cache] {
        std::fs::create_dir_all(dir).map_err(|e| format!("cannot create app directory: {e}"))?;
    }
    let dirs = anima_engine::util::AppDirs::new(config, data, cache);
    if !anima_engine::util::set_app_dirs(dirs) {
        return Err("the engine was already set up with other directories".into());
    }
    anima_engine::i18n::init(locale);
    // MP4 characters, decoded by the system's MediaCodec.
    #[cfg(target_os = "android")]
    anima_engine::animation::video_loader::set_decoder(video::new_decoder);
    anima_engine::demo::generate_assets();
    tracing::info!(
        "animaEngine {} ready (locale {})",
        anima_engine::constants::ENGINE_VERSION,
        anima_engine::i18n::current_locale()
    );
    Ok(())
}

/// Point a host test process at directories of its own, never the
/// developer's real config.
#[cfg(test)]
pub(crate) fn test_dirs() {
    static ONCE: std::sync::Once = std::sync::Once::new();
    ONCE.call_once(|| {
        let root = std::env::temp_dir().join(format!("anima-android-tests-{}", std::process::id()));
        init(
            root.join("config"),
            root.join("files"),
            root.join("cache"),
            Some("en"),
            false,
        )
        .expect("test directories");
    });
}

#[no_mangle]
pub extern "system" fn Java_eu_animaengine_android_engine_NativeEngine_init(
    mut env: JNIEnv,
    _class: JClass,
    config_dir: JString,
    data_dir: JString,
    cache_dir: JString,
    locale: JString,
    verbose: jboolean,
) {
    guard(&mut env, (), |env| {
        let config = string(env, &config_dir)?;
        let data = string(env, &data_dir)?;
        let cache = string(env, &cache_dir)?;
        let locale = optional_string(env, &locale)?;
        init(
            config.into(),
            data.into(),
            cache.into(),
            locale.as_deref(),
            verbose != 0,
        )
    })
}

/// Speak `locale` from now on: the app's language changed.
#[no_mangle]
pub extern "system" fn Java_eu_animaengine_android_engine_NativeEngine_setLocale(
    mut env: JNIEnv,
    _class: JClass,
    locale: JString,
) {
    guard(&mut env, (), |env| {
        anima_engine::i18n::set_locale(&string(env, &locale)?);
        Ok(())
    })
}

/// A new engine on the calling thread: the app's, which may change the
/// saved scene, or — not `editable` — a viewer, which only shows it.
#[no_mangle]
pub extern "system" fn Java_eu_animaengine_android_engine_NativeEngine_create(
    mut env: JNIEnv,
    _class: JClass,
    editable: jboolean,
) -> jlong {
    guard(&mut env, 0, |_| {
        let engine = if editable != JNI_FALSE {
            Engine::load()
        } else {
            Engine::viewer()
        };
        Ok(registry::insert(engine))
    })
}

#[no_mangle]
pub extern "system" fn Java_eu_animaengine_android_engine_NativeEngine_destroy(
    mut env: JNIEnv,
    _class: JClass,
    handle: jlong,
) -> jboolean {
    guard(&mut env, JNI_FALSE, |_| {
        // An edit still settling is saved first: the app may make the
        // engine again from the config, and must find the scene as left.
        let _ = registry::with(handle, |e| e.flush());
        Ok(if registry::remove(handle) {
            JNI_TRUE
        } else {
            JNI_FALSE
        })
    })
}

#[no_mangle]
pub extern "system" fn Java_eu_animaengine_android_engine_NativeEngine_attachSurface(
    mut env: JNIEnv,
    _class: JClass,
    handle: jlong,
    surface: JObject,
    width: jint,
    height: jint,
    density: jfloat,
) {
    guard(&mut env, (), |env| {
        if surface.is_null() {
            return Err("no surface to attach".into());
        }
        let (width, height) = (width.max(1) as u32, height.max(1) as u32);
        #[cfg(target_os = "android")]
        {
            // SAFETY: `env` is this thread's JNIEnv and `surface` is a live
            // android.view.Surface local reference for this call. The
            // window comes back acquired; `NativeWindow` releases it on drop.
            let window = unsafe {
                ndk::native_window::NativeWindow::from_surface(
                    env.get_raw().cast(),
                    surface.as_raw().cast(),
                )
            }
            .ok_or("the surface has no native window (already released?)")?;
            registry::with(handle, |e| e.attach(window, width, height, density))?
        }
        #[cfg(not(target_os = "android"))]
        {
            let _ = (env, width, height, density);
            registry::with(handle, |_| Err("surfaces exist only on Android".into()))?
        }
    })
}

#[no_mangle]
pub extern "system" fn Java_eu_animaengine_android_engine_NativeEngine_detachSurface(
    mut env: JNIEnv,
    _class: JClass,
    handle: jlong,
) {
    guard(&mut env, (), |_| registry::with(handle, Engine::detach))
}

#[no_mangle]
pub extern "system" fn Java_eu_animaengine_android_engine_NativeEngine_resize(
    mut env: JNIEnv,
    _class: JClass,
    handle: jlong,
    width: jint,
    height: jint,
) {
    guard(&mut env, (), |_| {
        registry::with(handle, |e| {
            e.resize(width.max(1) as u32, height.max(1) as u32)
        })
    })
}

#[no_mangle]
pub extern "system" fn Java_eu_animaengine_android_engine_NativeEngine_setRunning(
    mut env: JNIEnv,
    _class: JClass,
    handle: jlong,
    running: jboolean,
) {
    guard(&mut env, (), |_| {
        registry::with(handle, |e| e.set_running(running != JNI_FALSE))
    })
}

#[no_mangle]
pub extern "system" fn Java_eu_animaengine_android_engine_NativeEngine_frame(
    mut env: JNIEnv,
    _class: JClass,
    handle: jlong,
) -> jboolean {
    guard(&mut env, JNI_FALSE, |_| {
        let going = registry::with(handle, Engine::frame)??;
        Ok(if going { JNI_TRUE } else { JNI_FALSE })
    })
}

#[no_mangle]
pub extern "system" fn Java_eu_animaengine_android_engine_NativeEngine_pointer(
    mut env: JNIEnv,
    _class: JClass,
    handle: jlong,
    action: jint,
    x: jfloat,
    y: jfloat,
) {
    guard(&mut env, (), |_| {
        let Some(action) = PointerAction::from_code(action) else {
            return Ok(());
        };
        registry::with(handle, |e| e.pointer(action, x, y))
    })
}

#[no_mangle]
pub extern "system" fn Java_eu_animaengine_android_engine_NativeEngine_diagnostics(
    mut env: JNIEnv,
    _class: JClass,
    handle: jlong,
) -> jstring {
    guard(&mut env, std::ptr::null_mut(), |env| {
        let mut text = registry::with(handle, |e| e.diagnostics())?;
        text.push_str(&format!("\nlive_engines={}", registry::live()));
        env.new_string(text)
            .map(|s| s.into_raw())
            .map_err(|e| format!("cannot return diagnostics: {e}"))
    })
}

/// Lay the scene out on a stage of `width`×`height` scene units, shown
/// scaled in the view (`Engine::set_stage`).
#[no_mangle]
pub extern "system" fn Java_eu_animaengine_android_engine_NativeEngine_setStage(
    mut env: JNIEnv,
    _class: JClass,
    handle: jlong,
    width: jfloat,
    height: jfloat,
) {
    guard(&mut env, (), |_| {
        registry::with(handle, |e| e.set_stage(width, height))
    })
}

/// Answer a request of the app's (`crate::commands`): JSON in, JSON out.
#[no_mangle]
pub extern "system" fn Java_eu_animaengine_android_engine_NativeEngine_call(
    mut env: JNIEnv,
    _class: JClass,
    handle: jlong,
    request: JString,
) -> jstring {
    guard(&mut env, std::ptr::null_mut(), |env| {
        let request = string(env, &request)?;
        let cache = anima_engine::util::app_dirs()
            .map(|dirs| dirs.cache_dir().to_path_buf())
            .ok_or("the engine is not set up")?;
        let answer = registry::with(handle, |e| commands::run(e, &request, &cache))??;
        env.new_string(answer)
            .map(|s| s.into_raw())
            .map_err(|e| format!("cannot return the answer: {e}"))
    })
}

/// Show the scene as floating characters (`crate::floating`), at
/// `density` pixels a scene unit; the stage is the display.
#[no_mangle]
pub extern "system" fn Java_eu_animaengine_android_engine_NativeEngine_startFloating(
    mut env: JNIEnv,
    _class: JClass,
    handle: jlong,
    density: jfloat,
) {
    guard(&mut env, (), |_| {
        registry::with(handle, |e| e.start_floating(density))
    })
}

/// Where the floating characters' windows go, when that changed since
/// last asked: `[x, y, width, height]` a slot in display pixels, a width
/// of 0 for none. Null when nothing changed.
#[no_mangle]
pub extern "system" fn Java_eu_animaengine_android_engine_NativeEngine_floatingWindows(
    mut env: JNIEnv,
    _class: JClass,
    handle: jlong,
) -> jintArray {
    guard(&mut env, std::ptr::null_mut(), |env| {
        let rects = registry::with(handle, |e| e.floating.as_mut().and_then(|f| f.windows()))?;
        let Some(rects) = rects else {
            return Ok(std::ptr::null_mut());
        };
        let array = env
            .new_int_array(rects.len() as i32)
            .map_err(|e| format!("cannot return the windows: {e}"))?;
        env.set_int_array_region(&array, 0, &rects)
            .map_err(|e| format!("cannot return the windows: {e}"))?;
        Ok(array.into_raw())
    })
}

/// The name of the character the floating window `slot` shows.
#[no_mangle]
pub extern "system" fn Java_eu_animaengine_android_engine_NativeEngine_floatingName(
    mut env: JNIEnv,
    _class: JClass,
    handle: jlong,
    slot: jint,
) -> jstring {
    guard(&mut env, std::ptr::null_mut(), |env| {
        let name = registry::with(handle, |e| {
            let id = e.floating.as_ref()?.character(slot.max(0) as usize)?;
            let entity = e.scene.entities.iter().find(|en| en.id == id)?;
            Some(entity.name.clone())
        })?;
        match name {
            Some(name) => env
                .new_string(name)
                .map(|s| s.into_raw())
                .map_err(|e| format!("cannot return the name: {e}")),
            None => Ok(std::ptr::null_mut()),
        }
    })
}

/// Draw the floating window `slot` on `surface`, `width`×`height` pixels.
#[no_mangle]
pub extern "system" fn Java_eu_animaengine_android_engine_NativeEngine_attachWindow(
    mut env: JNIEnv,
    _class: JClass,
    handle: jlong,
    slot: jint,
    surface: JObject,
    width: jint,
    height: jint,
) {
    guard(&mut env, (), |env| {
        if surface.is_null() || slot < 0 {
            return Err("no surface to attach".into());
        }
        let (width, height) = (width.max(1) as u32, height.max(1) as u32);
        #[cfg(target_os = "android")]
        {
            // SAFETY: as in `attachSurface`: this thread's JNIEnv and a
            // live android.view.Surface; the window comes back acquired.
            let window = unsafe {
                ndk::native_window::NativeWindow::from_surface(
                    env.get_raw().cast(),
                    surface.as_raw().cast(),
                )
            }
            .ok_or("the surface has no native window (already released?)")?;
            registry::with(handle, |e| {
                let scene = &mut e.scene;
                match e.floating.as_mut() {
                    Some(f) => f.attach(slot as usize, window, width, height, scene),
                    None => Err("the engine shows no floating characters".into()),
                }
            })?
        }
        #[cfg(not(target_os = "android"))]
        {
            let _ = (env, width, height);
            registry::with(handle, |_| Err("surfaces exist only on Android".into()))?
        }
    })
}

#[no_mangle]
pub extern "system" fn Java_eu_animaengine_android_engine_NativeEngine_resizeWindow(
    mut env: JNIEnv,
    _class: JClass,
    handle: jlong,
    slot: jint,
    width: jint,
    height: jint,
) {
    guard(&mut env, (), |_| {
        registry::with(handle, |e| {
            if let Some(f) = e.floating.as_mut() {
                f.resize(
                    slot.max(0) as usize,
                    width.max(1) as u32,
                    height.max(1) as u32,
                );
            }
        })
    })
}

/// Let go of the floating window `slot`'s surface, before it is destroyed.
#[no_mangle]
pub extern "system" fn Java_eu_animaengine_android_engine_NativeEngine_detachWindow(
    mut env: JNIEnv,
    _class: JClass,
    handle: jlong,
    slot: jint,
) {
    guard(&mut env, (), |_| {
        registry::with(handle, |e| {
            if let Some(f) = e.floating.as_mut() {
                f.detach(slot.max(0) as usize);
            }
        })
    })
}

/// A finger on a floating window, at `x`,`y` display pixels.
#[no_mangle]
pub extern "system" fn Java_eu_animaengine_android_engine_NativeEngine_floatingPointer(
    mut env: JNIEnv,
    _class: JClass,
    handle: jlong,
    action: jint,
    x: jfloat,
    y: jfloat,
) {
    guard(&mut env, (), |_| {
        let Some(action) = PointerAction::from_code(action) else {
            return Ok(());
        };
        registry::with(handle, |e| e.floating_pointer(action, x, y))
    })
}

/// Take the picture at `from`, a file the app copied into its cache, as
/// the wallpaper's (`backdrop::import_picture`); where it was kept. No
/// engine is needed, so the app calls it off every engine's thread.
#[no_mangle]
pub extern "system" fn Java_eu_animaengine_android_engine_NativeEngine_importBackdrop(
    mut env: JNIEnv,
    _class: JClass,
    from: JString,
) -> jstring {
    guard(&mut env, std::ptr::null_mut(), |env| {
        let from = string(env, &from)?;
        let cache = anima_engine::util::app_dirs()
            .map(|dirs| dirs.cache_dir().to_path_buf())
            .ok_or("the engine is not set up")?;
        let from = commands::in_cache(&cache, &from)?;
        let kept = backdrop::import_picture(&from)?;
        env.new_string(kept.to_string_lossy())
            .map(|s| s.into_raw())
            .map_err(|e| format!("cannot return the answer: {e}"))
    })
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn an_engine_loads_the_first_run_scene_without_a_surface() {
        test_dirs();
        let h = registry::insert(Engine::load());
        let (count, drew) = registry::with(h, |e| (e.character_count(), e.frame())).unwrap();
        assert!(count > 0, "the first run brings demo characters");
        // No surface: nothing drawn, and no error.
        assert_eq!(drew, Ok(false));
        let diag = registry::with(h, |e| e.diagnostics()).unwrap();
        assert!(diag.contains("surface=none"), "{diag}");
        assert!(registry::remove(h));
    }

    #[test]
    fn a_held_engine_does_not_step() {
        test_dirs();
        let h = registry::insert(Engine::load());
        registry::with(h, |e| e.set_running(false)).unwrap();
        assert_eq!(registry::with(h, Engine::frame).unwrap(), Ok(false));
        assert!(registry::remove(h));
    }

    #[test]
    fn setting_up_twice_with_other_directories_is_refused() {
        test_dirs();
        let other = std::env::temp_dir().join("anima-android-other");
        let err = init(
            other.join("c"),
            other.join("d"),
            other.join("e"),
            None,
            false,
        )
        .unwrap_err();
        assert!(err.contains("other directories"), "{err}");
    }
}
