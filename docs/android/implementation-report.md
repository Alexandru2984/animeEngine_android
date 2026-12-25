# Implementation report

The Android port of animaEngine, as of December 2026. It covers what was
built, the decisions taken, how it was checked, and what is still open.
Every number here comes from the pages it links to, and every one was
measured on an emulator.

## In short

The app is complete enough to test with people. It runs the desktop's
engine core unchanged in behaviour, under a native Compose UI. It shows a
scene in the app, behind the home screen as a live wallpaper, and over
other apps as floating characters. It is offline, and asks for no
permission until a feature needs one.

On a phone it has run only in its owner's hands so far, which found
fault 9. Its pre-releases are signed with the owner's key and offered on
the website. It is not on Google Play, and getting there takes steps
only the owner can take ([release.md](release.md)).

| | |
| --- | --- |
| App | Kotlin, Jetpack Compose, Material 3; one module, about 4,600 lines |
| Native library | `crates/anima-android`, about 3,800 lines of Rust |
| Core | The desktop's `anima_engine` without its `desktop` feature; 33 files changed for Android (+886 / −158 lines) |
| Android | minSdk 26, targetSdk 37; `arm64-v8a` and `x86_64`; 16 KB pages |
| Size | Release APK 24.5 MB, both ABIs |
| Strings | English and Romanian, every user-facing string |
| Tests | 41 native, 17 Kotlin unit, 23 instrumented; the desktop's own suite |

## What was built

| Stage | Commits | What |
| --- | --- | --- |
| 1. Repository | `f14f476` | A separate repository, seeded from the desktop's history at `81dc784` (1.6.0). |
| 2. Core | `3d63f2e`, `5588639`, `3b12e75` | The `desktop` feature boundary. Drawing on Android surfaces. Two helpers made public. |
| 3. Native library | `79b2ece` | The JNI surface: handles, a panic guard, plain numbers per frame. |
| 4. App and preview | `f18cec9`, `c1bcf19`, `464c1af` | The Gradle project, cargo-ndk in the build, a live scene preview. |
| 5. Editor and screens | `b4adad3`, `938b310` | Editor with undo, saved scenes, scene files, backup, library, settings; files through the Storage Access Framework. |
| 6. Live wallpaper | `8e0d3cc`, `05550dd`, `862c438` | Backdrops, viewer engines that follow the app's saves, the wallpaper service and its screen. |
| 7. Floating characters | `84e8d70` | A window per character over other apps, in a `specialUse` foreground service. |
| 8. Media and polish | `5fad9d6` | MP4 through MediaCodec, errors in the user's language, licences screen, TalkBack names. |
| 9. Hardening | `b9a66af` | The app's engine sleeps out of sight, config notices, a thermal frame cap, measurements. |
| 10. CI, tests, docs | this one | Instrumented tests; three workflows; build verification; fixes for OpenGL ES devices; this documentation. |

## Decisions

Taken during the work under the owner's delegation; each has its reasons
in the page linked.

- **A separate repository, and the core left in place**, rather than a
  branch and a moved `crates/anima-core`
  ([architecture.md](architecture.md#the-repository)).
- **No audio and no Rhai scripts on Android.** Nothing on Android can
  bring in a script or a sound
  ([feature-parity.md](feature-parity.md#not-on-android)).
- **Hearts and speech bubbles painted with egui**, as on the desktop: the
  core's `overlay` feature builds its painters and nothing else of its
  UI. The release APK grows by about 2 MB an ABI (egui and its fonts).
- **Video through MediaCodec**, not OpenH264: the device's decoder, behind
  the core's own MP4 checks.
- **The app's engine sleeps** when no activity is started, because
  `onTrimMemory` never arrives while the floating service runs. The undo
  history is lost then ([performance.md](performance.md)).
- **Floating characters as a `specialUse` foreground service**: none of
  Android's other types fits ([floating.md](floating.md)).
- **An SBOM from cargo's and Gradle's own resolution**, because
  `cargo-cyclonedx` listed desktop crates the library does not contain
  ([release.md](release.md#what-it-publishes)).

## How it was checked

- **Native library:** 35 tests on the host, clippy with no warnings for
  the host and both Android targets, and `cargo deny` on its graph for
  Android (no advisory).
- **The desktop:** its whole suite and clippy, after every change to the
  core.
- **Kotlin:** 13 unit tests; Android lint, with warnings as errors.
- **Instrumented tests:** 16, run on API 35 (Vulkan) and API 26 (OpenGL
  ES 3.0) emulators ([development.md](development.md#instrumented-tests)).
- **Builds:** every APK and bundle is checked by
  `scripts/android-verify.py`: ABIs, 16 KB alignment, linking, the
  permission allow list, exported components, and that no desktop crate
  is in the native library.
- **By hand on the emulator:** every mode and screen, measured
  ([performance.md](performance.md), [wallpaper.md](wallpaper.md),
  [floating.md](floating.md)). Through the system's file picker on API 35:
  back up, restore, export a scene and import it, import a picture.
- **On GitHub:** Android CI passes; the instrumented tests pass on its
  API 35 and API 26 emulators (15 each); a run by hand of the release
  workflow builds the unsigned APK and bundle with their notices, SBOM,
  build information and checksums.

### What stage 10 found and fixed

Running the tests on a second emulator, and the engine's paths directly,
turned up four faults:

1. **No drawing at all on a device without Vulkan.** The renderer asked
   OpenGL ES 3.0 for compute limits it does not have, then refused its
   `Opaque` alpha mode. Both are fixed for Android, and the desktop's
   requests are unchanged.
2. **Dark colours, and gradients stepping to black, on a surface without
   sRGB.** The shader now encodes the colours itself there.
3. **Floating characters in black boxes on OpenGL ES.** They are now
   refused there, with a message, instead of covering other apps
   ([floating.md](floating.md#limits)).
4. **A broken file kept in the library.** A file named like a picture,
   but not one, was accepted, and failed only when added to the scene.
   Pictures are now read as far as their size before they are kept.

### Found since, before the first phone test

5. **A scene could be imported once.** The library gave the core the
   imports folder itself to unpack into, instead of a new folder in it,
   and the core refuses a folder that exists. The first import made it,
   and every later one, or any after a restore, failed with "the folder
   for its pictures is taken". Driving the file picker on the emulator
   found it; the library's test imported once, into a clean folder. Each
   import now gets a folder of its own, as on the desktop, and the test
   imports the same file twice.
6. **No fallback when Vulkan fails to start.** A phone whose Vulkan
   driver offers an adapter, then refuses the device, had no renderer.
   The renderer now tries OpenGL ES on Android, where the floating
   characters are refused as on any OpenGL ES device. Tested by forcing
   the Vulkan failure in a local build on the emulator; no real driver
   has failed in front of us.
7. **Diagnostics that could not be sent.** Settings → Diagnostics now
   also names the app's and Android's versions, the phone and the GPU
   last drawn on, and the last engine failures of the app, the wallpaper
   and the floating characters (kept in memory only), with a Copy button
   ([device-testing.md](device-testing.md#what-to-send-back)).
8. **Floating characters walking over the editor.** Reported by the
   owner: while the scene was edited, the floating characters kept
   walking over the app, and a picture imported and added to the scene
   popped up among them at once. They now step aside while the scene is
   edited, through the library and the file picker opened from it. They
   come back when the editor closes, showing its last save from their
   first frame ([floating.md](floating.md#permissions-and-the-service)).
   Bringing them back found a second fault: windows taken away while
   their characters still floated were never made again, because the
   engine told where windows go only when a character moved. The
   instrumented test now counts their windows in and out of the editor.

### Found on a phone

9. **Floating characters left on screen after Stop.** Reported by the
   owner from a phone: after **Stop** in the app, the characters stayed
   still on screen for a few seconds. Once, they stayed until the app was
   force stopped. The code had three causes, which the emulator never
   showed:
   - the windows' removal waited behind whatever was queued on the
     engine's thread; it now goes first;
   - a frame could wait a second for each window whose image the
     compositor did not take, nine seconds at most; it now gives up at
     the first;
   - a frame between the removal and the engine's end put windows back,
     and nothing took them away; no frame shows a window after Stop now.

   Also, one window that cannot be taken away no longer keeps the others
   on screen. On the emulator the windows go 45–65 ms after Stop, from the
   app or the notification
   ([floating.md](floating.md#what-was-verified)). An instrumented test
   starts and stops them five times, and checks that none comes back.

### Found by the accessibility checks

10. **Three accessibility faults.** Google's Accessibility Test Framework
    now checks every screen on each tap of the instrumented tests. It
    found three faults:
    - library cards cut off at the screen's edge had no label;
    - switch rows were 40 dp tall, under 48;
    - fields' outlines and switches that are off stood at 2.3:1 on the
      light theme.

    The cards now carry their own label, the rows are 48 dp, and two
    colours are darker. A unit test now holds both themes to WCAG AA
    contrast ([accessibility.md](accessibility.md)).

## Known limitations

- Floating characters need Vulkan; on devices that draw with OpenGL ES
  they are refused.
- Undo history does not survive the engine's sleep (leaving the app).
- Some of the desktop is not on Android: scripts, sounds, reminders,
  groups and curves in the editor
  ([feature-parity.md](feature-parity.md)).
- Four of the desktop's behaviours (wander, follow a character, tag, a
  script) run and are shown, but cannot be chosen in the editor.

## Not done, or not verified

- **No real device in these checks.** Every run and measurement here is
  on an emulator; the owner's phone found fault 9. Battery use, real
  GPUs' drivers and real decoders are unknown.
- **The system file picker was driven on the emulator only** (API 35):
  backup, restore, scene export and import, picture import. Not on a
  phone, and not by a test: an instrumented test cannot drive the
  system's picker.
- **Restoring a backup twice adds its scenes twice**, under free names.
  The core does that on the desktop too: a restore never overwrites.
- **TalkBack itself was not used.** The controls' names were read from the
  accessibility tree.
- **The release workflow has never run from a tag**, only by hand, where
  the tag's checks are skipped. Those were tested in a throwaway clone.
  The first run by hand failed: it asked for release unit tests, which
  AGP 9 does not make. It now runs the debug ones, and passes.
- **One emulator-tests run failed once** before building: Gradle could not
  resolve the Compose compiler plugin, which Android CI's identical build
  had resolved minutes before. The rerun passed, so it was taken for a
  passing fault of the repository, but this was not proven.
- **Not on Google Play yet.** The pre-releases on GitHub and the website
  are signed with the owner's key.

## Next steps

For the owner, in order:

1. Test on your own phone, with the website's APK:
   [device-testing.md](device-testing.md).
2. ~~Decide whether the first Play release includes the floating
   characters.~~ Decided on 20 December 2026: it does. If the review of
   the `specialUse` declaration takes longer, the release waits.
3. ~~Make your key.~~ Made on 20 December 2026. ~~Publish the privacy
   policy.~~ On the website since 20 December 2026. Fill in the Play
   Console listing and its forms ([play-console.md](play-console.md)).
4. ~~Tag a first pre-release.~~ `android-v0.1.0-alpha.1`, on GitHub since
   20 December 2026, with the website's APK; `android-v0.1.0-alpha.2`
   since 21 December, with what came after (effects and bubbles, lines,
   sending scenes, the Quick Settings tile); `android-v0.1.0-alpha.3` since
   25 December, with the fix for floating characters left after Stop.
   0.1.0-alpha.4 adds the accessibility checks and fixes. Sign its
   bundle, give Google Play your key at the first upload
   ([release.md](release.md#your-key-for-the-website-and-for-google-play)),
   and start the closed test: 12 testers for 14 days, for a new personal
   account.
5. ~~Offer the same version on the website.~~ Offered since 20 December
   2026 ([site-download.md](site-download.md)). Add the link to join the
   closed test once it exists. Downloads from the website do not count
   towards the closed test's testers.
