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
generates one. The key is yours.

### Your key, for the website and for Google Play

Made once (the owner made it on 20 December 2026):

```sh
keytool -genkeypair -v -keystore ~/keys/animaengine-upload.jks \
  -alias animaengine -keyalg RSA -keysize 4096 -validity 10000
```

- Keep the keystore and its password out of every repository and out of
  CI. Back both up in two places, one of them offline. Without the key,
  nobody who installed the app from the website can be given an update.
- The certificate's name, organisation and place, as typed into
  `keytool`, are in every APK signed with it. Anyone can read them
  (`apksigner verify --print-certs`).

The same key signs the website's APK and, given to Google Play as the
app's signing key, what Google Play installs. Android installs an update
only over the same signature: with one key, an APK from the website and
one from Google Play replace each other, and the scenes stay.

**Giving the key to Google Play.** At the first upload, Play Console's
app signing page offers to let Google make the app's signing key, or to
use your own. Choose to export and upload a key from a Java keystore. It
shows a command for Google's PEPK tool, with an encryption key of its own,
which encrypts the key for the upload. Uploads can then be signed with
the same key: Google allows it, though it recommends a separate upload
key ([Use Play App Signing](https://support.google.com/googleplay/android-developer/answer/9842756)).

If Google makes the key instead, the website's APK and Google Play's
cannot replace each other. Moving to Google Play then means a backup
(Settings → Back up), uninstalling, and a restore; the download page says
so ([site-download.md](site-download.md)).

### The bundle, for Google Play

```sh
cp animaengine-<version>-unsigned.aab animaengine-<version>.aab
jarsigner -keystore ~/keys/animaengine-upload.jks \
  -sigalg SHA256withRSA -digestalg SHA-256 animaengine-<version>.aab animaengine
jarsigner -verify -certs animaengine-<version>.aab
```

### The APK for the website

```sh
scripts/android-site-apk.sh [KEYSTORE] [ALIAS]   # ~/keys/animaengine-upload.jks, animaengine
```

- It builds the release for `arm64-v8a` alone: 12.4 MB, against 24.7 MB
  with both ABIs. Phones are `arm64-v8a`; `x86_64` is for emulators and
  some Chromebooks.
- It checks the APK as a release is checked (`android-verify.py apk
  --release --abis arm64-v8a`, and its version name), signs it
  (`apksigner` asks for the password) and checks it again.
- It writes `build/site/animaengine-<version>-arm64-v8a.apk` and its
  `.sha256`, and prints the APK's SHA-256 and the certificate's, for the
  download page ([site-download.md](site-download.md)).

Build it from the tagged commit, so that the website's APK is the
release's version, and attach the APK and its `.sha256` to the GitHub
pre-release: the website links to them there, and its own README says
how it takes up a new version. The Gradle build's release APK is then
left with `arm64-v8a` alone.

### An APK with both ABIs

The release build's APK, signed with `apksigner` from the SDK's build
tools:

```sh
apksigner sign --ks ~/keys/animaengine-upload.jks --ks-key-alias animaengine \
  --out animaengine-<version>.apk animaengine-<version>-unsigned.apk
apksigner verify --verbose --print-certs animaengine-<version>.apk
```

The APK is already aligned for 16 KB pages, and signing keeps that.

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
- Give your key to Google Play at the first upload (section 3), and fill
  in the Play Console's forms with [play-console.md](play-console.md)'s
  answers. The privacy policy is on the website since 20 December 2026:
  <https://animaengine.eu/privacy/#android>.
