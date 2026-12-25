# animaEngine for Android

![animaEngine's characters: a ghost, a slime, a cat, a heart, a star, a bunny, a frog, a robot, a cloud and a mushroom on a dusk hillside](packaging/store/art/banner-1600x500.png)

[![Android CI](https://github.com/Alexandru2984/animeEngine_android/actions/workflows/android-ci.yml/badge.svg)](https://github.com/Alexandru2984/animeEngine_android/actions/workflows/android-ci.yml)
[![License: MIT](https://img.shields.io/badge/License-MIT-blue.svg)](LICENSE)

Animated characters on your phone: in the app, as your live wallpaper, or
walking over your other apps. This is the Android app of
[animaEngine](https://github.com/Alexandru2984/animaEngine). It uses the
desktop's Rust engine, the same scenes and the same file formats, with a
native Android interface (Kotlin, Jetpack Compose, Material 3).

> **Status: early preview.** Version 0.1.0-alpha.4 is a signed
> [pre-release](https://github.com/Alexandru2984/animeEngine_android/releases/tag/android-v0.1.0-alpha.4),
> an APK for 64-bit phones: read
> [animaengine.eu/download](https://animaengine.eu/download/#android-install)
> before installing it. Nothing is on Google Play yet. It is tested on the
> Android emulator, and on a phone only by its owner so far. See
> [Known limitations](#known-limitations).

## What it does

- **Scenes of characters.**
  - Characters come from your pictures (PNG, GIF, WebP, JPEG) and short
    videos (MP4 with H.264), or from the ten built-in ones.
  - They walk, fall, bounce, follow your finger and bump into each other.
    You can throw them with a drag.
- **Tap a character** and it hops, says one of its lines in a speech
  bubble, and gets hearts, as on the desktop.
- **An editor** for each character: size, opacity, speed, position,
  behaviour, layer, visibility, and what it says. You can undo and redo
  every change. Every gesture has a button too: chips to select a
  character, arrows to move it.
- **Saved scenes.** You can name, open, duplicate, rename and delete
  scenes. You can also export or import them as `.animascene` files, or
  back them all up to one `.animabackup` file. These are the desktop's
  formats.
- **Send a scene or a character** to a chat, a mail or a drive from the
  share sheet. A scene or character file you receive opens in the app.
- **A live wallpaper.** Your scene runs behind your apps, on a colour, a
  gradient or a picture of your choice. It is still when you cannot see
  it.
- **Floating characters.** Up to 8 characters walk over your other apps.
  You can stop them at any time, and a notification can pause or stop
  them. While you edit the scene they step aside, and come back with your
  changes.
- **English and Romanian.** Every control is labelled for TalkBack.

## Requirements

- Android 8.0 (API 26) or later. The app targets API 37.
- A 64-bit device: `arm64-v8a` (phones) or `x86_64` (the emulator).
- OpenGL ES 3.0. The engine draws with Vulkan where the device has it,
  and with OpenGL ES where Vulkan is missing or fails to start; the
  floating characters need Vulkan.
- 16 KB memory pages are supported.

## Install

There is no release yet.

- **Ready-made debug APK.** Each run of
  [Android CI](https://github.com/Alexandru2984/animeEngine_android/actions/workflows/android-ci.yml)
  on `main` keeps one for 14 days, as an artifact named
  `animaengine-debug.apk`. Install it with `adb install animaengine-debug.apk`.
- **Build it yourself.** See [Build](#build) below.

## Use

- **Live wallpaper.** Open **Live wallpaper** in the app, pick what goes
  behind the characters, then tap **Set as wallpaper**.
  - Android shows its own preview, and the wallpaper changes only when you
    confirm there.
  - The wallpaper always shows the scene you saved in the app.
- **Floating characters.** Open **Floating characters**.
  - The first time, **Allow in Android settings** opens the page where
    Android lets the app *display over other apps*. Turn it on, then come
    back.
  - **Show over other apps** starts the characters. **Stop**, in the app
    or in the notification, removes them.
  - **Add to Quick Settings** (Android 13 and later) adds a tile that
    starts and stops them from anywhere.

## Permissions

| Permission | Why |
|---|---|
| Display over other apps | The floating characters, and nothing else. You grant it in Android's settings |
| Foreground service (special use) | Keeps the floating characters alive while you want them |
| Notifications | The floating characters' Pause and Stop. They float without it too |

The app has **no internet access**. It collects nothing, sends nothing and
shows no ads. It never asks for your files: pictures and videos come in
only through Android's file picker, one file at a time. Details:
[security and privacy](docs/android/security-and-privacy.md).

## Known limitations

- **Tested mostly on the emulator** (Android 15, and Android 8.0 for the
  automated tests; x86_64). On a phone, only by its owner so far: that
  found the floating characters left on screen after Stop, fixed in
  0.1.0-alpha.3. Smoothness, battery use and GPU memory on real devices
  are unmeasured.
- **Not on Android** from the desktop: Rhai scripts, sounds and
  reminders. The list and the reasons are in
  [feature parity](docs/android/feature-parity.md).
- **Videos.** Only MP4 with H.264 plays, decoded by the device's own
  decoder.
- **Floating characters.**
  - They need Vulkan. On a device that draws with OpenGL ES, the app says
    so and stops them, rather than draw them in black boxes.
  - Android hides them over its own settings and permission screens.
  - At most 8 float at once: the front ones.
- **The live wallpaper** cannot be see-through. Android shows one
  wallpaper at a time, which is why it draws a backdrop.

## Build

You need:

- JDK 17;
- the Android SDK with NDK `28.2.13676358`;
- Rust (stable), with the `aarch64-linux-android` and
  `x86_64-linux-android` targets;
- `cargo-ndk`.

```sh
cd android
./gradlew assembleDebug                       # both ABIs
./gradlew assembleDebug -Panima.abis=x86_64   # the emulator's only: faster
```

Gradle builds the Rust engine with `cargo-ndk`, then packages it. The APK
lands in `android/app/build/outputs/apk/debug/`.

Tests, the emulator, the workflows and how a release is built:
[development](docs/android/development.md) and
[release](docs/android/release.md).

## Documentation

- [Architecture](docs/android/architecture.md): the shared core, the
  native bridge, threads, surfaces and the lifecycle.
- [Development](docs/android/development.md): building, testing, the
  emulator, CI, and taking in changes from the desktop.
- [Live wallpaper](docs/android/wallpaper.md) and
  [floating characters](docs/android/floating.md).
- [Sending and receiving scenes](docs/android/sharing.md).
- [Feature parity](docs/android/feature-parity.md) with the desktop.
- [Security and privacy](docs/android/security-and-privacy.md).
- [Accessibility](docs/android/accessibility.md): what TalkBack reads,
  contrast, and the checks every test run makes.
- [Performance](docs/android/performance.md): what was measured, and
  where.
- [Release](docs/android/release.md): building, signing and checking a
  release.
- [Testing on a phone](docs/android/device-testing.md): what to install,
  what to try, and what to send back.
- [Google Play Console](docs/android/play-console.md): the listing, the
  forms' answers and the closed test; the
  [privacy policy](docs/android/privacy-policy.md).
- [The download page](docs/android/site-download.md): the website's text
  for the preview APK, in English and Romanian.
- [Implementation report](docs/android/implementation-report.md).

This repository started from the desktop project's history. The desktop's
own code and documentation (`src/`, `docs/`, `packaging/`) are kept so its
changes can be taken in. They describe the desktop app.

## License

MIT; see [LICENSE](LICENSE). The licences of the libraries the app is built
with are listed in the app, under Settings → About → Open-source licences.
