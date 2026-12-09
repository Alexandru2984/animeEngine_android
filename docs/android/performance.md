# Performance and memory

What the Android app costs, as measured, and what keeps it small.

**Every number here comes from an emulator, not a phone.** No real device
has been measured yet. Nothing in this file says anything about battery
life, GPU load or thermal behaviour on a real phone.

## How it was measured

- **Device:** AVD `caiet35`: Android 15 (API 35), x86_64, 1080×2340 at
  420 dpi. Graphics go to the host GPU (an NVIDIA RTX 5060 Laptop) through
  the emulator's Vulkan passthrough.
- **Build:** the release build, unless a row says *debug*.
  - For the test, the release build was signed with the debug key.
  - The debug APK's native library is built with Cargo's release profile
    too. Its native numbers are therefore close to the release build's.
    Its Java side is not.
- **Memory:** `adb shell dumpsys meminfo eu.animaengine.android`.
  - **PSS** is `TOTAL PSS`. It counts the app's pages that zram swapped
    out, so an idle app does not look smaller than it is.
  - **Native allocated** is the native heap's *Heap Alloc* column: the
    bytes the engine has live, swapped or not.
  - **Graphics** reads 0 on this emulator: GPU memory sits in the host and
    is not counted. GPU memory on a phone is unmeasured.
- **CPU:** user plus system time of the app's process, from
  `/proc/<pid>/stat`, over 10 s, as a percentage of one core.
- **Start:** `TotalTime` of `adb shell am start -W`.
  - A cold start follows `am force-stop`.
  - A warm start follows Back: the activity is closed and the process
    lives on.
- **Frames:** frames a second that a surface presented, from the last 128
  timestamps of `dumpsys SurfaceFlinger --latency <layer>`.
- **Scene:** two scenes were used.
  - *Demo scene:* the first-run scene, 5 characters.
  - *Big scene:* 16 characters.

## Size

| What | Bytes |
|---|---|
| Release APK, both ABIs, unsigned | 24,541,573 |
| `libanima_android.so`, arm64-v8a, stripped | 10,707,472 |
| `libanima_android.so`, x86_64, stripped | 12,091,256 |
| Debug APK | 48,612,287 |

The native libraries are stored uncompressed, so the APK stays mappable.

**16 KB pages.** Every `.so` in the APK has its LOAD segments aligned to
0x4000, for both ABIs. That includes AndroidX's two small libraries. Both
checks pass:

- `zipalign -c -P 16 -v 4 app-release-unsigned.apk`;
- `llvm-readelf -l`, which shows the LOAD alignment.

## Start

| Start | TotalTime |
|---|---|
| Cold, first run after `pm clear` (demo scene) | 282 ms |
| Cold, demo scene | 328, 341, 351 ms |
| Cold, big scene | 347, 350, 351, 347 ms |
| Warm, after Back, 10 times | 53–179 ms |

The first run makes the demo characters' pictures and the texture cache.
Later starts read them back.

## Memory and CPU

Release build. Rows marked *before* were measured before the app's engine
learnt to let go of its scene (see below).

| State | PSS | Native allocated | CPU |
|---|---|---|---|
| Home, demo scene, animating | 53.5 MB | — | 5.5 % |
| Home, demo scene, paused | — | — | 0.0 % |
| Home, demo scene, app hidden (Home key), *before* | 52.9 MB | — | 0.0 % |
| App closed with Back, process cached, *before* | 47.5 MB | — | 0.0 % |
| Home, big scene, animating | 87.1 MB | 77.3 MB | 8.1 % |
| Big scene, app hidden (Home key) | 35.2 MB | 26.8 MB | 0.0 % |
| Floating characters (8) over the launcher, app hidden, *before* | 150.4 MB | — | 23.4 % |
| Floating characters (8) over the launcher, app hidden | 94.2 MB | 83.7 MB | 20.4 % |
| Floating stopped, app hidden | 40.7 MB | 28.0 MB | 0.0 % |

The process has about 29 threads when only the app runs, and about 37 once
the floating characters have run. Most of the difference is the binder
pool, which Android grows and does not shrink. Neither count grows with
use: see the repeated runs below.

**Hidden or paused costs no CPU.** Out of sight, or paused, the runtime
schedules no frame and the scene does not tick. Measured CPU is 0.0 %.

### The live wallpaper

The wallpaper has not been set on this emulator: Android cannot put the
emulator's own wallpaper back exactly afterwards. It was measured in
Android's own live-wallpaper preview instead. That preview runs the real
`WallpaperService` engine at full screen; the measurement then pressed
Back and set nothing.

| State (debug build) | PSS | Native allocated | CPU |
|---|---|---|---|
| Wallpaper preview, big scene, 1080×2340, colour backdrop | 151.2 MB | 88.0 MB | 8.7 % |

While the preview showed, the app's own engine had already let go of its
scene.

### Frame rate on the emulator

- **Smooth (60 a second) presents only about 24 frames a second here.** The
  emulator's GPU path is the limit, not the pacing: the process used 8 % of
  a core while doing it.
- How smooth a phone runs is unmeasured.
- The thermal limit (below) was checked on this emulator with
  `cmd thermalservice override-status`:

| Thermal status (debug build) | Frames a second |
|---|---|
| None | 24.0 |
| Moderate (at most 30) | 20.2 |
| Severe (at most 15) | 14.0 |
| Reset | 23.8 |

At Moderate the measured rate fell to 20, not 30. With frames taking longer
than one 60 Hz vsync on this emulator, a 30-a-second cap appears to land
every second or third vsync. That cause has not been confirmed.

## Repeated use

Each loop below was run on the release build with the big scene. PSS and
the thread count were read before and after.

| Loop | Before | After | Result |
|---|---|---|---|
| Rotate the device 20 times, 2 s apart | 91.3 MB, 34 threads | 100.2 MB, 30 threads | Levels off after the first 10 rotations (100.0 MB) |
| Open the other saved scene, 10 times | 95.3 MB, 30 threads | 97.8 MB, 30 threads | Steady |
| Start and stop the floating characters, 8 times | 78.7 MB native allocated after the first stop | 78.9 MB after the last | Steady. No floating thread left behind |
| Launch, then Back, 10 times | 91.8 MB, 38 threads | 92.7 MB, 39 threads | Steady |

A stress run then showed no crash, no ANR and no restart: the same process
ID throughout, and the state the UI showed matched the engine's. The run
was:

1. 30 taps on Pause as fast as `adb` sends them;
2. 8 rotations 0.3 s apart;
3. 5 rounds of Home and relaunch.

## What keeps memory down

### The app's engine lets go of its scene when no screen of the app is in sight

- **The problem.** Each runtime has its own engine on its own thread, with
  its own decoded frames: the app's, the wallpaper's, Android's wallpaper
  preview, the floating characters'. The wallpaper or the floating
  characters keep the process alive long after the app's screens are
  gone. Until now the app's engine stayed loaded all that time, a second
  copy of the scene that nothing showed. With the big scene that copy was
  about 50 MB.
- **What happens now.** When the app's last activity stops (not when it is
  only being re-created for a rotation), `EngineRunner.sleep()` saves the
  scene and destroys the engine. That happens only if no surface is
  attached and the editor is not open.
  - The next request, or the next surface, makes it again from the saved
    config.
  - The runner then re-applies its stage, the pause and the preview's
    backdrop.
  - Destroying an engine saves any edit still settling first, so nothing
    is lost even if the editor closes and the app is left at once.
- **Why not `onTrimMemory`.** `onTrimMemory(TRIM_MEMORY_UI_HIDDEN)` would
  be the usual signal, but it never comes while the floating characters'
  foreground service keeps the process in the foreground. That was
  checked on the emulator, and those are the cases that matter.
- **Cost of coming back.** Making the big scene again took 35, 40 and
  42 ms, because the texture cache holds the decoded frames.
- **What is lost.** The undo history: after the app has been out of sight,
  the editor opens with nothing to undo. That also happens whenever
  Android ends the process.
- **What was checked on the emulator:**
  - a nudge made in the editor survives;
  - the wallpaper screen's preview backdrop is restored;
  - the scene name and its 16 characters come back.

### Other limits

- **Decode limits** (shared with the desktop): 4096 px a side, 600
  frames, 256 MiB decoded per asset, 64 characters. On the emulator a
  4096×4096 PNG loads (decoded in about 90 ms, then scaled to the size it
  is shown at), and a 4097×4097 one is refused with a placeholder shape.
- **Frames are scaled down when loaded.** Frames are kept at most 256
  units a side, the desktop's size for a dropped picture. In pixels that
  is up to twice as many on a dense screen: 512 on this emulator. A
  large picture is held at full size only while it is decoded.
- **A bounded cache.** Decoded frames are cached on disk, in the app's
  cache folder. The cache is capped at 1 GiB; the oldest entries are
  swept first, and Android may clear the folder.
- **Frame rate.** Frames come from the runtime thread's `Choreographer`,
  never from a loop, at the engine's frame-rate setting:
  - *Light while battery saver is on* follows battery saver.
  - From Android 10, every runtime is also capped by the device's heat:
    at most 30 a second from `THERMAL_STATUS_MODERATE`, and at most 15
    from `THERMAL_STATUS_SEVERE`.
  - After a pause, the first step is clamped, so nothing tries to catch
    up.

## Not done, and not measured

- **Real devices.** Every number above is from an emulator. Not measured
  on a phone:
  - battery drain;
  - GPU load and GPU memory;
  - sustained thermal behaviour;
  - smoothness at 60 a second;
  - behaviour on a low-memory device.
- **A wallpaper that is set.** It was measured only in Android's preview.
  Not measured: a preview and a set wallpaper running together, which
  means two wallpaper engines, each with its own copy of the scene.
- **Shared decoded frames.** Engines do not share decoded frames: each
  lives on its own thread, by design. Sharing would need the core's frame
  store to be shared across threads.
- **Memory pressure on the viewers.** The wallpaper and floating engines do
  not drop their frames under memory pressure. They are what the user is
  looking at.
- **`am send-trim-memory`.** It changed nothing: the app has no
  `onTrimMemory` handler, for the reason given above.
