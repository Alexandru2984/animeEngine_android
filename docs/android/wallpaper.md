# The live wallpaper

animaEngine's Android app can be the system's live wallpaper: the scene
the user edits in the app, drawn by the same Rust engine behind their apps.
This page covers how it is built, the constraints Android sets, and what
was verified.

## How it works

- `AnimaWallpaperService` is a real `WallpaperService`. It is registered
  with `BIND_WALLPAPER`, so only the system may bind it, and
  `res/xml/wallpaper.xml` describes it to the picker.
- Android creates one `WallpaperService.Engine` for each place it shows
  the wallpaper: the wallpaper that is set, the picker's preview before the
  user confirms, and a lock-screen copy on Android 14 and later. Several
  can exist at once. Each owns an `EngineRunner`, which means its own
  thread, its own native engine instance and its own surface. No renderer
  or scene state is shared between them.
- A wallpaper's engine instance is a **viewer** (`Engine::viewer` in
  `crates/anima-android/src/engine.rs`):
  - It never writes the config.
  - It refuses every request that would change the scene, with the
    allow-list in `Request::for_viewers`.
  - It takes the scene up again when the app saves it. For that it reuses
    the desktop's `config_watch::ConfigWatcher`: a `stat` every 2 s while
    visible, plus one as soon as it becomes visible, and a worker thread
    that rebuilds the scene.
- The wallpaper lays the scene out on the same **stage** as the app's
  previews: the screen, in dp, upright. In portrait the stage is exactly
  the surface, so the wallpaper shows the scene as the editor does. A
  landscape surface shows the whole stage scaled and centred, with the
  backdrop filling the sides.
- **Backdrop.** A wallpaper is opaque, so it always draws something behind
  the characters: a colour, a vertical gradient, or a picture the user
  chose. The renderer draws it as one quad under everything
  (`SurfaceState::set_backdrop`):
  - A colour or gradient is stretched over the surface.
  - A picture covers the surface, cropped to its shape.
  - The picture is chosen through the system photo picker, so no storage
    permission is needed. The engine decodes it within its usual limits
    (4096 px a side, 256 MiB decoded), makes it at most 2560 px a side,
    flattens it over black, and keeps it as
    `files/data/wallpaper/backdrop.png`. Larger pictures are refused with
    a message.
  - The backdrop setting lives in the app's DataStore. Every wallpaper
    instance collects it, so a change in the app shows at once.
- The system's colours (Material You, contrast on the home screen) come
  from `onComputeColors`. They are the backdrop's colours, or for a
  picture, colours sampled at 1/8 scale on a background thread.

## Activation

The app's **Live wallpaper** screen opens
`WallpaperManager.ACTION_CHANGE_LIVE_WALLPAPER` with this component, or the
live wallpaper chooser where that is not available. The user sees the
system's full-screen preview and confirms there. On API 35 the system also
asks whether to set it on the home screen or on both the home and lock
screens. The app never sets the wallpaper itself.

The picker's settings button opens the app on its wallpaper screen through
the `.WallpaperSettings` activity alias. Going back returns to the picker.

## Lifecycle and battery

- `onVisibilityChanged(false)` holds the engine:
  - nothing ticks;
  - no frame is drawn;
  - no Choreographer callback is scheduled.
- When it becomes visible again, the scene goes on from where it was. The
  first step after the pause is clamped, so physics does not fast-forward.
- No foreground service: the wallpaper's own lifecycle is all the
  execution it needs.
- Frame pacing follows the engine's frame-rate setting, the same as the
  app's preview. With "light while battery saver is on", it follows
  battery saver as it changes (`ACTION_POWER_SAVE_MODE_CHANGED`). From
  Android 10 a hot device lowers it further (performance.md).
- There is no audio: the Android build has no audio backend yet.

## Constraints Android sets

- **No transparency over another wallpaper.** Android shows one wallpaper
  at a time; a live wallpaper cannot show a static one through it. That is
  why the backdrop exists.
- **Launcher offsets are not used.** The scene is laid out on one screen,
  so `onOffsetsChanged` is left alone. Characters stay where they were
  placed when the user swipes between home pages. Most current launchers
  send no offsets anyway.
- **Touch is opt-in.**
  - Off by default.
  - When it is on, Android gives the wallpaper a copy of the touches the
    launcher receives. A swipe between pages can therefore move a
    character too, and the app says so beside the switch.
  - The launcher takes over its own gestures (the app drawer swipe, page
    scrolling) and cancels the wallpaper's touch. A drag can end early.
  - Moves made on the wallpaper are never saved.
- **Every instance has its own scene.** The preview and the wallpaper
  that is set each decode the scene while both exist, as does a
  lock-screen copy. A demo scene costs little. A scene near the limits
  (64 characters, 256 MiB decoded per asset) costs that much per
  instance.
- **Process death.** If the process is killed, the system binds the
  service again. The new instance loads the saved scene and the backdrop
  from disk.

## What was verified

All on the `caiet35` emulator (API 35, x86_64, Vulkan through the host's
NVIDIA RTX 5060). An emulator is not a phone; these numbers say nothing
about battery life on a device.

| Check | Result |
| --- | --- |
| System preview from the app's button | The scene shows full-screen on the chosen gradient; the picker shows its settings button |
| Activation | Set only after "Set wallpaper" and the home-screen choice in the system's dialog |
| Hidden: frames | `frames_drawn` was 659 when held and still 659 when running again 12.7 s later |
| Hidden: CPU, whole app process | 0 ticks in 10 s (`/proc/<pid>/stat`, `CLK_TCK` 100) |
| Visible: CPU, whole app process | 103 ticks in 10 s, about 10% of one core |
| An app edit reaching the wallpaper | Taken up 43 ms after the wallpaper became visible (playback turned off in the app's settings) |
| Picture backdrop | A 3000×2000 JPEG taken as a 2560×1707 PNG (277 KB); covers the screen, cropped to its middle |
| Touch, when enabled | A character on the home screen moved under the finger |
| Process killed | The system rebound the service about 1.5 s later, showing the same scene and picture |
| Picker's settings button | Opens the app's wallpaper screen; back returns to the picker |

Not yet verified:

- landscape on a launcher that rotates;
- a lock-screen instance;
- real devices.
