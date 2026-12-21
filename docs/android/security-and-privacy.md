# Security and privacy

What the Android app may do, what it keeps, and how it treats files it did
not make. The live wallpaper and the floating characters have their own
pages, [wallpaper.md](wallpaper.md) and [floating.md](floating.md); this
page gathers what concerns the whole app.

## Offline, no data collection

- **No network permission.** The manifest asks for no `INTERNET`. The
  merged release manifest was checked with `aapt2 dump permissions`. The
  app cannot open a socket, and neither can any library inside it.
- **No telemetry.** No analytics, crash reporting or advertising, and no
  account. Nothing is collected; there is nowhere to send it.
- **Licences on the device.** Settings → About → Open-source licences
  reads them from the APK.
- **Diagnostics stay on the device.** Settings → Diagnostics shows the
  app's and Android's versions, the phone's model, the GPU and the
  engines' last failures. The failures are kept in memory only, never
  written to a file. The text leaves the screen only when the person taps
  Copy, and goes where they paste it.
- **A privacy policy** for Google Play says the same, in English and
  Romanian: [privacy-policy.md](privacy-policy.md).

## Permissions

| Permission | Why | When |
|---|---|---|
| `SYSTEM_ALERT_WINDOW` | The floating characters' windows above other apps | Only after the user turns it on in Android's settings, from the floating characters' screen |
| `FOREGROUND_SERVICE`, `FOREGROUND_SERVICE_SPECIAL_USE` | Keeps the floating characters alive while the user wants them, with a notification | Only while they are shown; started by the user from the app or its Quick Settings tile, never at boot |
| `POST_NOTIFICATIONS` | That notification's Pause and Stop | Asked when the floating characters start (Android 13 and later). They float whatever the answer |
| `eu.animaengine.android.DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION` | Added by AndroidX for receivers that are not exported (battery saver, screen on and off), on Android before 13 | Never seen by the user. It is a signature permission of the app's own |

Not requested, and not used:

- storage access of any kind (`READ_EXTERNAL_STORAGE`, media permissions,
  `MANAGE_EXTERNAL_STORAGE`);
- camera, microphone, location, contacts, phone;
- an accessibility service;
- boot completion;
- a wake lock;
- an exemption from battery optimisation.

**Exported components.** Six are exported:

- the launcher activity, which also takes a file another app opens with
  it or sends to it (`ACTION_VIEW`, `ACTION_SEND`; see
  [Received from another app](#received-from-another-app));
- its `WallpaperSettings` alias, which the wallpaper picker opens;
- the wallpaper service, which only the system can bind
  (`BIND_WALLPAPER`);
- the floating characters' Quick Settings tile, which only the system can
  bind (`BIND_QUICK_SETTINGS_TILE`);
- its `FloatingTileSettings` alias, which a long press on the tile opens;
- AndroidX's `ProfileInstallReceiver`, which requires the system's `DUMP`
  permission.

The floating characters' service is not exported, nor is the
`FileProvider` that serves files on their way out.

## Overlay restrictions

- The floating characters are ordinary `TYPE_APPLICATION_OVERLAY`
  windows, each the size of its character.
- They do not read what is beneath them, and they cannot.
- A touch on a character, or near it, goes to the character. Elsewhere,
  touches pass through.
- Android hides them over its own sensitive screens: settings and
  permission dialogs.
- If the user takes the permission back while they float, the service sees
  it and stops: windows, engine, thread and notification all go. Checked
  on the emulator by turning the permission off in Android's settings.
- More detail is in [floating.md](floating.md).

## What the app keeps, and where

Everything is in the app's private storage. No other app can read it, and
nothing is written to shared storage.

| Where | What |
|---|---|
| `files/config/config.toml` | The scene on screen and the engine's settings, as on the desktop |
| `files/config/scenes/` | Saved scenes and their thumbnails |
| `files/data/` | The built-in characters' pictures, pictures and videos the user imported, and the wallpaper's backdrop picture |
| `files/datastore/` | The app's own settings: theme, the wallpaper's backdrop (and its picture's version), touch on or off for the wallpaper and the floating characters |
| `cache/engine/textures/` | Decoded frames, capped at 1 GiB. Android may clear it |
| `cache/` (other) | Files on their way in or out, deleted once handled |

- **Atomic writes.** The config and scene files are written through a
  temporary file and a rename, mode 0600. A write cut short leaves the
  old file, never half of one.
- **Backups.**
  - Cloud backup is off for every file (`data_extraction_rules.xml`, and
    `allowBackup="false"` before Android 12).
  - A device-to-device transfer, which the user starts, may carry the
    scenes to a new phone.
  - The app's own backup (Settings → Back up) writes one file where the
    user chooses.
- **Logs.**
  - The release build logs warnings and errors only, without the tracing
    spans' fields, so a log line does not carry every file the engine
    touched.
  - A warning may still name a file in the app's own storage, for example
    a missing picture.
  - Since Android 4.1 only the app itself, the system and a computer
    connected with USB debugging can read its log.

## Files from outside

Pictures, videos, scene files and backups reach the app through
Android's document picker (the Storage Access Framework). Scene and
character files can also come from another app, opened with or sent to
this one. Either way the app sees only the one document, and keeps no
lasting access to it.

### Going in

1. **The document is copied into the app's cache, with a size cap.** At
   most 200 MB for a picture or video, and 512 MB for a scene file or a
   backup. A bigger document is stopped as soon as it passes the cap,
   not after it has been read whole.
2. **The engine opens files only from its own folders.** A request names a
   file in the app's cache. The engine resolves the file's folder with
   `canonicalize` and refuses a path that leads anywhere else.
3. **A picture is read as far as its size before it is kept.** A file
   named like a picture that does not open as one is refused, rather
   than kept in the library to fail later.
4. **Pictures and videos face the desktop's limits:**
   - 4096 px a side;
   - 600 frames;
   - 256 MiB decoded;
   - 64 characters in a scene.

   A video is decoded by Android's `MediaCodec`, inside the same limits.
   A decoder that stops answering is given up after 2 s.
   [feature-parity.md](feature-parity.md) has the details.
5. **Scene files and backups are read by the desktop's own reader:**
   - stored entries only (a compressed or encrypted entry is refused);
   - at most 4096 entries;
   - every entry named `assets/<number>/<name>.<ext>`, so nothing can
     reach outside its folder;
   - every picture checked as a dropped file would be;
   - written into a fresh folder of its own for each import or restore,
     which is removed again if anything fails.
6. **A config that cannot be read** is set aside as
   `config.toml.bak-corrupt`, the default scene is loaded, and the app
   says so once, in the user's language. That is the desktop's banner,
   shown on Android as a dialog. A config only partly understood (from a
   newer version, say) keeps what it could not read, and the app says
   that too.

### Received from another app

- Only a `content://` document is read; a `file://` path, which could name
  the app's own private files, is ignored.
- The document then goes the way of a picked one: copied with the 512 MB
  cap, read by the desktop's reader. What it is (scene, character, or
  neither) is read from its contents, not its name or type.
- The filters take `application/octet-stream`, the type apps give any
  file they cannot name, so other such files may be offered to the app.
  They are refused and nothing is kept
  ([sharing.md](sharing.md#receiving)).

### Going out

- **What an export contains.** A scene export or a backup is written to
  the app's cache, then copied to the document the user created.
- **Failure.** If anything fails, the half-written document is deleted.
  The user is not left with an empty or broken file that looks like an
  export.
- **Sending.** A scene or character sent through the share sheet is
  written to `cache/engine/shared/`. The app's `FileProvider` serves that
  folder alone, and the receiving app gets a read grant to the one file,
  through the intent. Files there go after an hour, at the next send.

### Scripts

- Android has no way to bring a Rhai script in. The library takes
  pictures and videos only.
- The desktop's sharing code leaves scripts out of scene files, and makes
  scripted characters stand still in backups.
- The Rhai sandbox is compiled in unchanged, with the desktop's limits.

## The native boundary

- **Handles, not pointers.** Kotlin holds a number for each engine. A
  handle that was destroyed, or never given out, is an error the app is
  told about, never a read of freed memory. Handles are not reused.
- **One thread per engine.** Each engine lives on the thread that made it,
  its runtime's render thread. A call from another thread is refused by
  name. No lock is held across a frame.
- **Rust errors and panics become `EngineException`s.** A panic at the JNI
  boundary is caught and turned into an exception, so it never unwinds
  into the JVM.
- **`unsafe` stays at the edges.** The crate has three `unsafe` blocks,
  each with its safety argument:
  - the call to Android's log;
  - two `ANativeWindow_fromSurface` calls.

  MediaCodec is used through the `ndk` crate's safe wrappers.

## Dependencies and licences

- **Licence inventory.** `scripts/android-third-party-licenses.py` lists
  every crate built into the Android library (from `cargo tree` for the
  Android targets) and every Java library in the release runtime
  classpath, with their licences.
  - It writes the file the app shows.
  - `--check` fails when that file is out of date, or when a licence is
    not on the allowed list.
- **Advisories.** `cargo deny` and `cargo audit` run in CI on both
  lockfiles, with the desktop's policy and its list of justified
  exceptions (`ci.yml`). Android CI also runs `cargo deny` on the native
  library's own graph for both Android targets, where none of those
  exceptions is needed.
  - None of the crates `cargo audit` flags is built into the Android
    library. That was checked against `cargo tree` for both Android
    targets.
  - Of those crates, the library has only `quick-xml`, at 0.41.0: the
    version that fixes its advisories.
- **SBOM.** A release build comes with a CycloneDX SBOM of the same
  crates and libraries ([release.md](release.md#what-it-publishes)).
