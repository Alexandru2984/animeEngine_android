# Development

Building, testing and checking the Android app, and taking in changes from
the desktop. [architecture.md](architecture.md) says how the parts fit
together.

## Tools

- JDK 17.
- The Android SDK, with:
  - platform `android-37.2` (compileSdk 37, minor level 2);
  - build tools 37.0.0;
  - NDK `28.2.13676358`, the version `android/app/build.gradle.kts` names
    (`ndkVersionUsed`).
- Rust, stable, with two targets:
  `rustup target add aarch64-linux-android x86_64-linux-android`.
- `cargo install --locked cargo-ndk@4.1.2`.
- Python 3, for the scripts.

Gradle finds the SDK through `ANDROID_HOME` or `android/local.properties`
(`sdk.dir=...`; never committed). It runs cargo from `$CARGO`, or else
from `~/.cargo/bin/cargo`.

## Building

```sh
cd android
./gradlew assembleDebug                       # both ABIs
./gradlew assembleDebug -Panima.abis=x86_64   # one ABI: the emulator's, faster
./gradlew assembleRelease bundleRelease       # unsigned release APK and bundle
```

Each variant's `CargoNdk` task builds the native library with
`cargo ndk --platform 26 ... build --locked --release -p anima-android`
into a generated `jniLibs` folder. Cargo's own target directory is shared,
so a second variant does not build the library again.

## Tests

| What | Command | Where it runs |
| --- | --- | --- |
| The native library | `cargo test --locked -p anima-android` | the host |
| Its lints | `cargo clippy --locked -p anima-android --target aarch64-linux-android --all-targets -- -D warnings` (and `x86_64-linux-android`, and the host) | the host |
| The core | `cargo test --locked` (the desktop's suite) | the host |
| Kotlin unit tests | `./gradlew testDebugUnitTest` | the JVM |
| Android lint | `./gradlew lintDebug` (warnings are errors) | — |
| Instrumented tests | see below | a device or emulator |

### Instrumented tests

`android/app/src/androidTest` holds three classes:

- **`AppTest`** drives the app through its screens: launch and drawing,
  every screen and back, the diagnostics and their Copy button, saving a
  scene, moving a character and undoing it, recreation and rotation, the
  wallpaper's backdrop and service, and the floating characters with and
  without the overlay permission, stepping aside from the editor, and
  stopped five times over with no window left or back (their windows
  counted in `dumpsys window windows`); their Quick Settings tile
  as declared, and its long press opening their screen. Every screen
  through the accessibility checks, one by one.
- **`EngineTest`** asks the app's engine directly, below the system's file
  picker (which a test cannot drive):
  - importing, using and deleting a picture;
  - refusing a file that is not what its name says, or that lies outside
    the app's folders;
  - an edit outliving its engine;
  - the engine waking from sleep with its scene.
- **`SharingTest`** sends the scene as the share sheet would and reads
  the file back through the app's provider, opens that file with the app
  (`ACTION_VIEW`) and finds it among the scenes, and checks that only
  `content://` documents are taken in.

In `AppTest` and `SharingTest`, every tap and scroll first runs Google's
Accessibility Test Framework on the whole screen. An error, such as a
control without a name or one under 48 dp, fails the test
([accessibility.md](accessibility.md)). The JVM's `ThemeContrastTest`
holds both themes to WCAG AA contrast.

With a device or emulator connected:

```sh
cd android
./gradlew -Panima.abis=x86_64 assembleDebug assembleDebugAndroidTest
cd ..
scripts/android-instrument.sh \
  android/app/build/outputs/apk/debug/app-debug.apk \
  android/app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk
```

The script installs both APKs as built and runs them with `am instrument`.
When a test fails, it gathers into `build/instrumented/`:

- the runner's report;
- logcat;
- the screenshot each failing test took as it failed.

`./gradlew connectedDebugAndroidTest` works too, but it uninstalls the app
afterwards, and the app's data with it.

The tests grant nothing. A test that needs the overlay permission runs
only where the user gave it, and its counterpart checks the refusal where
it is absent. The tests restore what they change: names, scenes,
backdrop, orientation.

Run on two emulators (x86_64, SwiftShader):

- **API 35** (Vulkan), with the overlay permission: of 15 tests, 13
  passed and 2 were skipped (they need the permission absent, or OpenGL
  ES). An earlier suite of 14 also passed on the host GPU.
- **API 26** (OpenGL ES 3.0), with the overlay permission: 13 passed, 2
  skipped (the permission absent, or Vulkan). Without it, the suite of 14
  before the last test was added: 13 passed, 1 skipped.
- The suite of 16, with the diagnostics test, on 13 December 2026:
  `OK (16 tests)` on API 35 (host GPU) and on API 26. On GitHub's
  emulators, the suite of 15 passed on both.
- The suite of 17, with stepping aside from the editor, on 20 December
  2026, both with the overlay permission: on API 35 (host GPU), 15 passed
  and 2 were skipped (the permission absent, or OpenGL ES); on API 26, 14
  passed and 3 were skipped (the permission absent, or Vulkan: the new
  test needs floating characters, which OpenGL ES refuses).
- The suite of 20, with `SharingTest`, on 21 December 2026: on API 35
  (host GPU), 18 passed and 2 were skipped; on API 26, the suite of 17
  before it: 14 passed and 3 were skipped.
- The suite of 21, with the Quick Settings tile, on 21 December 2026: on
  API 35, 19 passed and 2 were skipped.

The API 26 run is what found that the renderer could not start on OpenGL
ES, and that floating windows there would be opaque
([architecture.md](architecture.md#what-changed-in-the-core-for-android)).

### Emulators

Start an emulator with a time limit and without saving its state, and
stop it after the run. For example:

```sh
timeout 30m emulator -avd <name> -no-snapshot-save -no-boot-anim -no-audio \
  -gpu swiftshader_indirect   # software rendering, as CI draws
adb emu kill
```

## What the builds hold: `scripts/android-verify.py`

| Command | What it checks |
| --- | --- |
| `deps` | The native library's crates, on both Android targets, include none of the desktop's (windowing, egui's window glue, tray, D-Bus, X11, Wayland, audio, OpenH264); egui itself is the overlay's. |
| `apk APP.apk [--release] [--abis A,B]` | See below. |
| `aab APP.aab` | The bundle's ABIs and its libraries' alignment. |

The `apk` command checks:

- **ABIs:** exactly `arm64-v8a` and `x86_64`, or those `--abis` names:
  the website's APK holds `arm64-v8a` alone.
- **16 KB pages:** every native library has 16 KB `LOAD` segments, and is
  stored uncompressed at a 16 KB offset.
- **Linking:** the engine's library links only Android's own libraries.
- **Manifest:** the package, minSdk 26, targetSdk 37, the permission allow
  list (no `INTERNET`), and the exported components with the permission
  each requires.
- **Release only:** not debuggable.
- **Stray files:** nothing packaged that a build should not package.

`scripts/android-third-party-licenses.py` writes the licences file the
app shows. `--check` fails when it is out of date; `--sbom` writes the
same components as a CycloneDX SBOM.

## Continuous integration

Three workflows run on GitHub's own runners. None writes to the
repository or holds a secret, and every action is pinned to a commit.

| Workflow | When | What |
| --- | --- | --- |
| `android-ci.yml` (Android CI) | Every push to `main` and `android/**`, every pull request into `main` | `rust`: fmt, clippy (host and both targets), the core without `desktop`, the library's tests, `cargo deny` on the library's graph for Android, `verify deps`. `app`: unit tests, lint, debug, test and release builds once, `verify` on both APKs and the bundle, the licences check. Uploads `animaengine-debug.apk`. |
| `android-emulator.yml` (Android Emulator Tests) | The same, when what the app is built from changes; by hand | Builds the x86_64 APKs once, then runs the instrumented tests on API 35 and API 26 (KVM, SwiftShader). Uploads the reports, and on a failure logcat and screenshots. |
| `android-release.yml` (Android Release Build) | An `android-v*` tag; by hand, as a dry run | [release.md](release.md). |

The setup they share (JDK, Rust and its targets, cargo-ndk, the NDK and
SDK packages, Gradle's cache) is one composite action:
`.github/actions/android-toolchain`.

The emulator workflow skips documentation-only changes. **Do not make its
checks required** in branch protection: a pull request it skips would
wait for them for ever. Require Android CI's.

The desktop's `ci.yml` also runs on every push here, unchanged. It tests
the core and audits the whole workspace.

Before pushing a workflow change, lint it with actionlint at the version
`ci.yml` pins (1.7.12), with shellcheck installed.

## Keeping up with the desktop

The desktop is the `upstream` remote, fetched without its tags:

```sh
git remote add upstream https://github.com/Alexandru2984/animaEngine.git
git config remote.upstream.tagOpt --no-tags
git fetch upstream
git merge upstream/main
```

Expect conflicts in two places:

- **`README.md`** is the Android app's here: keep this one.
- **The core files changed for Android**, listed in
  [architecture.md](architecture.md#what-changed-in-the-core-for-android).
  Keep both sides' intent.

Then run the desktop's tests (`cargo test --locked`), the Android checks
above, and the instrumented tests.

**Never push the desktop's `v*` tags here.** Push only the branch
(`git push origin main`; never `--tags` or `--follow-tags`). The inherited
`release.yml` answers `v*` tags, and here `main` holds Android commits:
such a tag could open a draft desktop release built from them. It is only
a draft, and a person must publish it, but a tag ruleset on this
repository that refuses `v*` tags would rule it out.

## Conventions

- Documentation and commit messages in English. Every user-facing string
  in English (`values/`) and Romanian (`values-ro/`).
- No network: the app has no `INTERNET` permission, and `verify` keeps it
  so.
- Nothing measured is claimed without its numbers, where and how they were
  taken ([performance.md](performance.md)). Nothing unverified is
  described as working.
