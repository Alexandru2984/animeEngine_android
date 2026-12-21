# Architecture

How the Android app is put together: the desktop's engine core, a native
library around it, and a Kotlin app that drives it. For building and
testing, see [development.md](development.md).

```
 Compose UI (MainActivity, ui/)   AnimaWallpaperService     FloatingService
            │                              │                        │
            │ EngineClient: requests by name, answered in JSON      │
            ▼                              ▼                        ▼
 EngineRunner: one per engine, each on its own thread (HandlerThread
               + Choreographer); surfaces, pausing, frame rate, sleep
            │
            │ NativeEngine (JNI): handles and plain numbers per frame,
            │ JSON only for requests
            ▼
 libanima_android.so (crates/anima-android)
   registry · engine · commands · floating · backdrop · video · android
            │
            ▼
 anima_engine (this repository's root crate) without its `desktop`
 feature: scenes, characters, animation, behaviours, physics, config,
 scene files, asset library, the wgpu renderer
```

## The repository

This repository started from the desktop's whole history, at
`81dc7841ef50fb09dac18cba04b9d1e590b8c739` (desktop 1.6.0), and adds the
Android work on its `main` branch. The desktop repository,
[`Alexandru2984/animaEngine`](https://github.com/Alexandru2984/animaEngine),
is not changed by it.

The porting plan suggested a branch of the desktop repository and a core
moved into `crates/anima-core`. Neither was done:

- **A separate repository** keeps the desktop's releases and its `v*` tags
  apart from Android's, and gives the Android line a default branch of
  its own.
- **The core stays where it is.** Moving `src/` would touch thousands of
  lines and turn every later merge from the desktop into a conflict.
  Instead, the core's `desktop` feature draws the line: everything that
  needs a desktop (windows, egui's panels and window glue, tray, D-Bus,
  X11, Wayland, audio, OpenH264) is behind it, and the Android library
  builds the core without it. Its `overlay` feature, part of `desktop`,
  holds egui and the painters of the hearts and speech bubbles alone: the
  Android library takes that. `cargo check --lib --no-default-features` keeps that line
  compiler-checked, and `scripts/android-verify.py deps` checks that none
  of the desktop's crates reaches the Android library.

So the core here is the desktop's, extracted in place and changed where
Android needed it. Taking these changes back into the desktop repository
is a later decision for its maintainer; nothing does it automatically.
[development.md](development.md#keeping-up-with-the-desktop) says how
desktop changes come in.

### What changed in the core for Android

Each change keeps the desktop's behaviour; the desktop's own tests and CI
(`ci.yml`) still run on every push here.

- The `desktop` feature boundary, and the `mp4` feature: the MP4 demuxer
  without OpenH264. A decoder is handed in through
  `video_loader::set_decoder`.
- A backdrop: one texture drawn under the characters, for the live
  wallpaper.
- The config watcher works without the desktop.
- Errors carry their message in the user's language (`AnimaError::said`).
- `open_image` and `decode_limits` are public, so the app decodes pictures
  within the engine's limits.
- The renderer:
  - asks an adapter below wgpu's default limits for its own limits (an
    OpenGL ES 3.0 device has no compute shaders);
  - takes Android's `Inherit` (Vulkan) or `Opaque` (OpenGL ES) alpha mode,
    letting the window decide how it is composed;
  - encodes to sRGB in the shader when the surface does not (`SURFACE_SRGB`
    in `src/shaders/sprite.wgsl`).

## The native library (`crates/anima-android`)

A `cdylib`, `libanima_android.so`, built for `arm64-v8a` and `x86_64` by
cargo-ndk from Gradle (`CargoNdk` in `android/app/build.gradle.kts`).

| Module | What it does |
| --- | --- |
| `lib.rs` | The JNI entry points (`NativeEngine`): `init`, `setLocale`, `create`, `destroy`, surfaces, `frame`, `pointer`, `call`, the floating windows, `importBackdrop`. Every one catches panics and errors and throws `EngineException`. |
| `registry.rs` | Engines by handle. Handles are never reused. An engine lives on the thread that made it and is refused on any other. |
| `engine.rs` | One engine: its scene, its view (surface, stage, density) and renderer, its config. Editable engines save; viewer engines (wallpaper, floating) only show the saved scene and follow its changes. |
| `commands.rs` | The requests the app makes beyond drawing, in JSON: the editor's edits with undo, scenes, scene files, backup, library, settings, backdrop, notices. Paths from the app must be inside its own folders. |
| `floating.rs` | The floating characters: one engine, one GPU device, a window per character (at most 8). |
| `backdrop.rs` | The wallpaper's backdrop: colour, gradient or picture. |
| `video.rs` | H.264 through the NDK's `AMediaCodec` and `AImageReader`, for the core's MP4 loader. |
| `android.rs` | The native window wgpu draws into, and logging to logcat. |

The boundary is built so that a mistake on one side cannot corrupt the
other:

- No pointers cross it. The app holds numbers, and a stale handle is an
  error, not a use after free.
- No panic unwinds into the JVM (`guard` in `lib.rs`).
- Frames take and return plain numbers. JSON is only for requests, which
  are rare.
- The only `unsafe` is the native window and MediaCodec plumbing
  ([security-and-privacy.md](security-and-privacy.md#the-native-boundary)).

## The app (`android/app`)

One Gradle module, Kotlin and Jetpack Compose with Material 3.

| Package | What it holds |
| --- | --- |
| `AnimaApp` | The composition root: the app's engine (made when first needed), settings, frame-rate policy (battery saver, thermal status), and the rule that lets the engine sleep when no activity is started. |
| `engine` | `NativeEngine` (the JNI declarations), `EngineRunner` (an engine's thread, surface and frame loop), `EngineClient` (requests by name, typed answers). |
| `ui` | The screens: home, editor, scenes, library, live wallpaper, floating, settings, licences. |
| `data` | DataStore settings; file transfer through the Storage Access Framework; files sent to and received from other apps (`Sharing`, a `FileProvider`). |
| `wallpaper` | `AnimaWallpaperService`: a runner with a viewer engine for each place Android shows the wallpaper. |
| `floating` | `FloatingService`, a `specialUse` foreground service, and its windows. |

### Engines and threads

Every place that draws has its own engine on its own thread:

- the app's (home preview and editor);
- each wallpaper engine Android makes (the wallpaper, the picker's
  preview, a lock screen);
- the floating characters'.

An `EngineRunner` owns that thread: a `HandlerThread` with a
`Choreographer`, which paces frames to the display and to the frame-rate
limit. Surfaces are attached, resized and detached on that thread, in the
order Android reports them. A request from the UI is posted to it and
answered through a coroutine. The scene is never shared between
threads.

Only the app's engine edits and saves the scene. The others are viewers:
they load the saved scene, refuse requests that would change it, and
reload it when the app saves (the core's config watcher).

When no activity of the app is started, the app's engine is let go of, and
made again from the saved config when next needed. The wallpaper or the
floating characters may keep the process alive, and this stops the app's
copy of the scene from staying in memory with them
([performance.md](performance.md#the-apps-engine-lets-go-of-its-scene-when-no-screen-of-the-app-is-in-sight)).

### Rendering

The core's wgpu renderer draws straight into Android's surfaces (a
`SurfaceView`'s, a wallpaper's, an overlay window's):

- **Vulkan** where the device has it.
- **OpenGL ES 3.0** otherwise, as on the API 26 emulator, or when
  Vulkan offers an adapter and then fails to start on it. There the
  floating characters are refused: wgpu's framebuffer may have no alpha,
  and each character would stand in a black box over other apps
  ([floating.md](floating.md#limits)).

## Further reading

- [feature-parity.md](feature-parity.md): what of the desktop is on
  Android, and why the rest is not.
- [wallpaper.md](wallpaper.md) and [floating.md](floating.md): the two
  modes that run outside the app.
- [security-and-privacy.md](security-and-privacy.md).
- [performance.md](performance.md).
