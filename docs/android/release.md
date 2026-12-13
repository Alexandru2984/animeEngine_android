# Releasing the Android app

How a release is built, signed and put on Google Play. The build is
automated; signing and publishing are not, and need the owner's own key
and Play Console account.

## 1. Version and tag

In `android/app/build.gradle.kts`:

- **`versionCode`:** add one for every build that leaves your hands,
  including test builds. Google Play refuses a code it has seen.
- **`versionName`:** `MAJOR.MINOR.PATCH`, with `-alpha.N`, `-beta.N` or
  `-rc.N` after it for a pre-release, such as `0.1.0-alpha.1`.

Commit and push to `main`. Wait for Android CI and Android Emulator Tests
to pass on that commit. Then tag it and push the tag, alone:

```sh
git tag -a android-v0.1.0-alpha.1 -m "animaEngine for Android 0.1.0-alpha.1"
git push origin android-v0.1.0-alpha.1
```

Android tags start with `android-v`. A `v*` tag is the desktop's, and must
never be pushed here ([development.md](development.md#keeping-up-with-the-desktop)).

## 2. The release build

The tag starts **Android Release Build** (`android-release.yml`).

### What it checks first

`scripts/android-release-check.py`:

- the tag's form;
- that the tag names the commit, and that the commit is on `main`;
- that `versionName` is the tag's version;
- that `versionCode` is above that of every earlier `android-v` tag.

### What it builds

It runs the native library's tests, the unit tests and the release lint, then
builds. `scripts/android-verify.py` checks the result: ABIs, 16 KB pages,
permissions, exported components, the version, and that it is not
debuggable.

### What it publishes

Nothing: it creates no GitHub release and no tag, and uploads to no store.

The run keeps one artifact for 90 days, `animaengine-android-<version>`:

| File | What it is |
| --- | --- |
| `animaengine-<version>-unsigned.aab` | The app bundle, for Google Play. |
| `animaengine-<version>-unsigned.apk` | The release APK, both ABIs, for installing directly. |
| `THIRD-PARTY-LICENSES.txt`, `LICENSE` | The licences, as the app shows them. |
| `animaengine-<version>.cdx.json` | A CycloneDX SBOM. |
| `build-info.json` | Version, SDK levels, ABIs, permissions, commit, tag, toolchain, run. |
| `SHA256SUMS` | Every file above. |

The SBOM lists the crates linked into the native library on Android, and
the Maven libraries in the release build. It is built from cargo's and
Gradle's own resolution (`scripts/android-third-party-licenses.py --sbom`),
not by `cargo-cyclonedx`. In this workspace, `cargo-cyclonedx` resolves the
core with its desktop features, and listed windowing and audio crates that
the Android library does not contain.

Run by hand (**Run workflow**, on `main`), the workflow builds the same
files without a tag: a dry run of everything but the tag's checks.

Download the artifact from the run's page, or:

```sh
gh run download <run-id> -R Alexandru2984/animeEngine_android
cd animaengine-android-<version> && sha256sum -c SHA256SUMS
```

## 3. Signing

Nothing in this repository or its workflows holds a key, and nothing
generates one. The keys are yours.

### The upload key (Google Play)

Google Play signs the app for users with its own key (Play App Signing).
You sign what you upload with an **upload key**, made once:

```sh
keytool -genkeypair -v -keystore ~/keys/animaengine-upload.jks \
  -alias upload -keyalg RSA -keysize 4096 -validity 10000
```

Keep the keystore and its passwords out of every repository and out of
CI, and back them up. If the upload key is lost, Google Play can reset
it, after you ask; the app's own signing key stays with Google.

Then sign a copy of the bundle:

```sh
cp animaengine-<version>-unsigned.aab animaengine-<version>.aab
jarsigner -keystore ~/keys/animaengine-upload.jks \
  -sigalg SHA256withRSA -digestalg SHA-256 animaengine-<version>.aab upload
jarsigner -verify -certs animaengine-<version>.aab
```

### An APK to install directly

Sign it with `apksigner` from the SDK's build tools:

```sh
apksigner sign --ks ~/keys/animaengine-upload.jks --ks-key-alias upload \
  --out animaengine-<version>.apk animaengine-<version>-unsigned.apk
apksigner verify --verbose --print-certs animaengine-<version>.apk
```

The APK is already aligned for 16 KB pages, and signing keeps that.

Android installs an update only over the same signature. So an APK
installed this way, signed with your key, cannot be updated from Google
Play, which signs with Google's key, nor the other way round. Uninstalling
loses the app's scenes: back them up first (Settings → Backup).

## 4. Google Play

These are the requirements as of December 2026. The Play Console says what
applies to an account at the time.

- **Testing first, for a new personal account.** A personal developer
  account made after 13 November 2023 must run a closed test with at
  least 12 testers, opted in for 14 days in a row, before it can apply for
  production.
- **Target level.** New apps must target API 36 or higher from
  31 August 2026. This app targets 37.
- **16 KB pages.** Required for apps that target Android 15 and later.
  `verify` checks it on every build.
- **App bundle.** New apps are published as an AAB, with Play App
  Signing.
- **Foreground service declaration.** The floating characters run as a
  `specialUse` foreground service. Play Console asks you to:
  - say what it does, under App content → Foreground service
    permissions;
  - show it in a short video.

  Google may refuse `specialUse`. If it does, a first release can leave
  the floating characters out; the wallpaper and the app do not depend on
  them.
- **Data safety.** The app collects and shares nothing, and has no
  network access.
- **A privacy policy.** It needs a public URL, saying that the app
  collects nothing, keeps its files on the device, and has no network
  access.
- **Store listing.** Content rating, target audience, and declaring that
  there are no ads. The overlay permission should be explained in the
  description.

## Before the first upload

Still to do, by the owner:

- Run the app on at least one real phone. Every measurement so far is from
  an emulator ([performance.md](performance.md)).
  [device-testing.md](device-testing.md) says what to install and what
  to try.
- Export, import, back up and restore through the system's file picker
  on the phone. On the emulator all four work; the instrumented tests
  reach the engine below the picker.
- Make the upload key, publish the privacy policy
  ([privacy-policy.md](privacy-policy.md)), and fill in the Play
  Console's forms with [play-console.md](play-console.md)'s answers.
