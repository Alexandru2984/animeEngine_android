# Android and desktop: what each has

The Android app runs the desktop's engine core (`anima_engine` without
its `desktop` feature) under a Compose UI. This page says what of the
desktop is on Android, what is not, and why. "Verified" means seen working
on an emulator (API 35, x86_64; the instrumented tests also on API 26);
see each mode's page for what was measured.

## On Android

| Desktop feature | On Android | Verified |
| --- | --- | --- |
| Rendering (wgpu) | The same renderer, drawing into Android's surfaces: Vulkan where the device has it, OpenGL ES 3.0 otherwise, or when Vulkan fails to start; floating characters need Vulkan ([floating.md](floating.md#limits)) | Yes: Vulkan on API 35, OpenGL ES on API 26, and after a forced Vulkan failure on API 35 |
| Characters from PNG, GIF, WebP, JPEG | Imported into the app's library with the system file picker (SAF); a picture that does not open is refused, not kept | Yes |
| Characters from MP4 (H.264) | Imported the same way; decoded by the device's MediaCodec — see [Video](#video) | Yes |
| Asset caps (4096 px, 600 frames, 256 MiB decoded, 200 MB file) | The same core checks | Yes (600-frame cap) |
| Edit mode, Inspector | The editor screen: name, scale, opacity, speed, position, visible, playing, physics, behaviour and its speed, layer order, duplicate, remove | Yes |
| Behaviours | Idle, Walk around, Follow cursor (follows the finger), Bounce can be chosen; the others (wander, follow a character, tag, script) run and are shown, not changed | Partly: the four chosen ones |
| Physics, bumping, throwing | Yes; a character is thrown by dragging it | Yes |
| Undo / redo | In the editor | Yes |
| Named scenes | Saved, opened, renamed, duplicated, deleted | Opening and saving |
| `.animascene` / `.animachar` | Exported and imported through SAF. Sent to other apps from the share sheet: the scene on screen, a saved scene, or one character from the editor. A file opened with the app, or sent to it, is taken in ([sharing.md](sharing.md)) | A scene exported and imported through the picker on the emulator. Sending opened the share sheet; a scene file tapped in the Files app opened in the app and joined its scenes. Not yet on a device |
| Backup (`.animabackup`) | Back up and restore in Settings | Through the picker on the emulator; not yet on a device |
| Reduce motion, frame rate, battery | In Settings; battery saver lowers the frame rate | Yes |
| Hot-reload | The wallpaper and the floating characters take up every save of the app. The floating characters step aside while the scene is edited, and come back with its last save | Yes |
| Hearts, dust, z's ("little effects") and speech bubbles | Painted over the characters by the desktop's own painters (egui, the core's `overlay` feature), in the app, on the wallpaper and over other apps around the floating characters. A tap on a character pokes it, as on the desktop: it hops, says one of its lines and gets hearts. Not in the editor, where a tap picks the character to change. Settings → "Hearts, dust and z's" and "Larger text in speech bubbles". Bubbles in Chinese, Japanese or Korean show empty boxes: the desktop loads a CJK face from the system, the Android library has egui's own fonts only | Yes: hearts on a tap, a Romanian line with its diacritics, in the app (Vulkan and OpenGL ES), in the system's wallpaper preview and over the launcher |
| A character's lines | The editor's "What it says": lines added and removed, one said when the character is tapped, and how often it speaks up on its own (off, 1, 5, 15 or 60 minutes). Its sound, bubble colour and text size stay as the desktop set them | Yes: a line added, then said on a tap |
| Characters greeting each other | Settings → "Characters say hello when they meet": one says hello, the other answers, a heart between them | Yes: two characters dragged together |
| Over other apps / under them | Floating characters over apps ([floating.md](floating.md)), started and stopped from the app, its notification or a Quick Settings tile; the live wallpaper under them ([wallpaper.md](wallpaper.md)) | Yes |
| Languages | English and Romanian screens; the engine's messages follow the screens' language | Yes (Romanian) |
| Accessibility | Every control named for TalkBack — sliders by their label and value, the position arrows as "Move left" and so on; buttons and lists instead of every gesture (character chips select, arrows move); touch targets of 48 dp; both themes at WCAG AA contrast ([accessibility.md](accessibility.md)) | Every screen through Google's Accessibility Test Framework, on each tap of the tests; a pass with TalkBack itself not yet |
| Licences | Settings → About → Open-source licences: the app's MIT licence and those of the 175 crates and the AndroidX and Kotlin libraries it is built with (`scripts/android-third-party-licenses.py`) | Yes |

## Not on Android

| Desktop feature | Why |
| --- | --- |
| Scripted behaviours (Rhai) | No way to bring a script in: the library imports pictures and videos only, and the core leaves scripts out of shared scenes and makes them stand still in backups. The Rhai sandbox is still compiled in, unchanged. |
| Sounds (a tap's, a script's, a reminder's) | Nothing can ask for one: no scripts, and no way to bring a sound file in or choose one. Audio output (rodio, cpal, AAudio) is not built in, rather than shipping volume and mute controls for sounds that never play. |
| Reminders, focus timer, bedtime, dozing, hours | Not offered: they need a scene that runs when they are due, or the desktop's notifications, and Android holds a scene that cannot be seen. Kept in the config. |
| Sprite groups, easing curves, multi-select, snapping | Not offered in the editor; groups and curves made on the desktop are kept and still work. |
| Bundled presets, command palette, keyboard shortcuts, tray, global hotkeys, D-Bus, start at login, multi-monitor | Desktop integrations with no Android counterpart here. |
| Library thumbnails of videos | As on the desktop, none: one would mean decoding the whole video. The card shows a video icon. |
| GIF export of a character | Not offered. |

## Video

The core reads the MP4 itself — `mp4_guard` walks the boxes, then the
sample table is checked — and hands only the H.264 units to a decoder
(`video_loader::set_decoder`). The desktop's is OpenH264, compiled in;
the Android library brings no H.264 decoder of its own and uses the
device's, through the NDK's `AMediaCodec` (`crates/anima-android/src/video.rs`):

- Pictures come out through an `AImageReader` in `YUV_420_888`, with
  their crop; each plane is checked to hold the picture before it is
  read, and converted to RGBA once, at load. There is no copy across JNI.
- MediaCodec usually decodes in a separate system process. That is the
  device's arrangement, not something the app relies on: the checks above
  hold either way.
- Limits: the core's caps (600 frames, 4096 px, 256 MiB decoded, 200 MB
  file); one decode at a time, on the engine thread; no decode longer than
  60 s; a codec that neither takes a unit nor gives a picture for 2 s, or
  whose pictures stop reaching the reader three times running, fails the
  load. The codec and reader are released when the load ends, failed or not.
- A file that is not an MP4 with H.264 — or a damaged one — is refused
  with "… cannot be played as a video: it may be damaged, or not an MP4
  holding H.264", in the app's language.

Measured on the emulator (Android 15, `c2.goldfish.h264.decoder`):

| Clip | Result | Load time |
| --- | --- | --- |
| 320×240, 30 fps, 2 s, baseline | 60 frames; colours as the source | 266 ms |
| 250×190 (coded 256×192), 24 fps, 3 s, High, 3 B-frames | 72 frames, in presentation order (no reordering warning), cropped to 250×190 | 66 ms |
| 160×120, 30 fps, 25 s | stopped at the 600-frame cap, as on the desktop | — |
| First 30 KB of an MP4; 4 KB of random bytes; the first half of a `faststart` MP4 | refused at the container, before any decoding | immediate |
| Valid container, H.264 overwritten every 37 bytes from 4 KB on | refused when the codec stalled ("stopped answering for 2 s"); before that check, it held the engine for the full 60 s | 2.2 s |

Not yet verified on a real device: every number above is the emulator's
software decoder.

While a video decodes, the engine draws nothing else; a long one on a
slow device can make leaving the home screen wait up to 5 s for the
engine (`EngineRunner.detachSurfaceBlocking`), after which the screen goes
on without it.
