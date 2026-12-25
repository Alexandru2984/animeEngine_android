# Testing on a phone

What to install on a real phone, what to try, and what to send back.
Everything so far ran on emulators. A phone is where the GPU's real
driver, its decoders, its battery and its manufacturer's changes to
Android show.

## Which build

| Build | Where from | For |
| --- | --- | --- |
| **Release, signed with your own key** | `scripts/android-site-apk.sh` ([release.md](release.md#the-apk-for-the-website)) | The website's APK. Later versions, from the website or from Google Play once it has your key, install over it. |
| **Release, signed with the debug key** | Built locally, below | The real test. The same code as on Google Play: shrunk by R8, not debuggable, so the screens run as fast as they will for users. |
| Debug | Android CI's `animaengine-debug` artifact, kept 14 days | A quick look. Its screens are slower than the release build's; the native engine is the same. |

The release build, on the computer with the SDK:

```sh
cd android && ./gradlew assembleRelease
apksigner sign --ks ~/.android/debug.keystore --ks-pass pass:android \
  --ks-key-alias androiddebugkey \
  --out ../build/animaengine-release-debugkey.apk \
  app/build/outputs/apk/release/app-release-unsigned.apk
```

`~/.android/debug.keystore` is the key every local debug build is signed
with. It is not a key to publish with: Google Play refuses an upload
signed with it.

Android updates an app only with an APK signed by the same key. Each CI
run makes its own debug key, so before switching between a CI build and a
local one, uninstall the app. Back up first (Settings → Back up):
uninstalling deletes the scenes.

## Installing

- With a cable: turn on USB debugging (Developer options), then
  `adb install -r build/animaengine-release-debugkey.apk`.
- Without one: copy the APK to the phone, open it, and allow your file
  manager to install unknown apps when Android asks.

## What to try

Each line is something to do and what should happen. Note anything else.

**First start**
- [ ] The app opens on the home screen, and the scene moves in the
      preview.
- [ ] Settings → Diagnostics shows `backend=Vulkan`, or `last_gpu=Vulkan
      …`. If it says `Gl` on a phone that has Vulkan, Vulkan failed to
      start and OpenGL ES took over: send the diagnostics.

**Editor**
- [ ] Drag a character; throw one. Undo, redo.
- [ ] Change name, size, opacity, speed, behaviour. Duplicate, remove.
- [ ] Give a character a line under "What it says". Out of the editor,
      tap it: it hops, says the line in a bubble, and gets hearts. Turn on
      Settings → "Characters say hello when they meet", then drag one
      character next to another: they greet each other.
- [ ] Add a character from the library; import your own picture, a GIF,
      and a short MP4 from the phone.

**Scenes**
- [ ] Save the scene under a name, open another, rename, duplicate,
      delete.
- [ ] Export a scene to the phone's storage, then import that file:
      it comes back under a free name.
- [ ] Scenes → ⋮ → Send the scene on screen, to yourself in a chat or a
      mail. On the phone (or another one), tap the file there: the app
      opens on Scenes and the scene is among them. Do the same with one
      character, from the editor's **Send**.

**Wallpaper**
- [ ] Live wallpaper → preview → set it. Home screen: the scene moves;
      swipe between pages.
- [ ] Lock the phone and unlock it; open an app full screen and come
      back. The wallpaper picks up without a black frame or a freeze.
- [ ] Change the backdrop: solid colour, a picture.

**Floating characters**
- [ ] Start them: Android asks for "Display over other apps", then for
      notifications (Android 13 and later).
- [ ] Over another app the characters are see-through around their
      edges, never in boxes. On a phone without Vulkan they are refused
      with a message, by design.
- [ ] While they float, open **Edit scene**: they go away. Add a
      character from **Library**, importing a picture through **Import**:
      none of them comes back meanwhile. Leave the editor: they come back
      about a second later, the new character among them. Press Home with
      the editor open: they come back over the launcher.
- [ ] Tap a floating character (with "Pick characters up" on): it hops,
      gets hearts, says a line. Then tap an app's icon right under the
      bubble: the app opens.
- [ ] Pause and Stop from the notification. Starting again works.
- [ ] Stop them a few times each from the app, the notification and the
      tile, once right after starting them: every character goes at once
      and none comes back. With USB debugging, `adb logcat -s animaEngine`
      prints how long it took: "8 floating window(s) taken away 55 ms
      after stopping".
- [ ] **Add to Quick Settings** (Android 13 and later), or add the tile
      from Quick Settings' edit button. Leave the app, then tap the tile:
      the characters float. Tap it again: they go. A long press opens
      their screen.

**Settings and data**
- [ ] Theme: light, dark, system. Language (Android 13 and later):
      English, Română.
- [ ] Frame rate. With "Light while battery saver is on" chosen, turn
      battery saver on: the scene slows down.
- [ ] Back up to the phone's storage. Restore that file: the settings
      come back, and the scenes are added again under free names.

**Over time**
- [ ] Turn the phone round in the editor and on the home screen.
- [ ] Leave the wallpaper set for a few hours of normal use. Then
      Settings → Battery → app usage: how much did animaEngine use?
- [ ] Does the phone get warm with the wallpaper or the floating
      characters on?

**TalkBack** (optional)
- [ ] Turn on TalkBack: each button, slider and arrow says what it is.
      In **Library**, a card says its character's name and whether it is
      built in.
- [ ] Settings → Display → Font size at its largest: every screen can
      still be read and scrolled.

## What to send back

For each problem:

1. What you did, and what happened instead.
2. Settings → Diagnostics → **Copy**, pasted into the message. It holds
   the app's version, Android's, the phone's model, the GPU, and the
   engine's last failures, including the wallpaper's and the floating
   characters'.
3. A screenshot or a screen recording, if it shows the problem.

If the app closes by itself, and the phone is connected with USB
debugging, the log says why:

```sh
adb logcat -d > anima-log.txt
```

Send `anima-log.txt` too. It holds the whole phone's recent log, not only
the app's: read it before sending it anywhere public.
