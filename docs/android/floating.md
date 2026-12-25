# Floating characters

The app can show the scene's characters above other apps, each in a small
window of its own, for as long as the user keeps them there. This page
covers how that is built, why it uses the permissions and service type it
does, what Android allows, and what was verified.

## How it works

- **One engine, many windows.** `FloatingCharacters` runs one viewer
  engine (`Engine::viewer`, the same kind the wallpaper uses: it never
  saves, and it follows the app's saves). Its stage is the display, in dp,
  so the characters walk and fall on the whole screen as they do in the
  app's preview.
- **A window per character, at most 8.** After each frame the engine says
  which characters float and where their windows go
  (`crates/anima-android/src/floating.rs`):
  - the 8 frontmost characters float; the others are not shown;
  - a window is the character's drawn rectangle with a 16 dp margin, in
    whole dp;
  - each window holds a `SurfaceView` above a `TYPE_APPLICATION_OVERLAY`
    window. No character's window covers the screen.
- **Hearts and speech bubbles get one more window.** They often reach past
  a character's window (a bubble is wider than a cat), so they are drawn
  in a window of their own over the whole display, above the characters'
  (slot 8, `MARKS`):
  - it exists only while something shows, and 1.5 s after (a heart
    fades out, a bubble lingers); then it is taken away;
  - it never takes a touch (`FLAG_NOT_TOUCHABLE`). Like every window that
    lets touches through, it is drawn at the opacity Android lets through
    from Android 12 (0.8 on the emulator), so a bubble looks slightly
    faded. Touches reach the app below whatever the touch setting;
  - it is called "animaEngine marks" and is hidden from screen readers,
    which already hear each character's window.
- **Windows are made once and moved.** A window is made when a character
  starts to float and removed when it stops. In between it is moved, and
  only when its character moved at least a pixel. It is made again only
  when the character grows past its margin or shrinks to well under its
  size.
- **Why a window follows its character every frame.** Android applies a
  window's new position and the app's new drawing in different frames,
  and their order is not fixed. A first version moved windows only when a
  character neared an edge, about 12 dp at a time. On the emulator, the
  character then jumped back by that much for one frame at every move.
  Now the character stays in the middle of its window, so moving the
  window changes nothing in what it shows. A frame of disagreement shifts
  the character by at most one frame's motion.
- **One GPU device.** The first window's surface creates the device. Every
  other window shares it and adds only its own small swapchain, drawing
  its one character.
- **Stacking.** Windows of one type stack in the order they are added. Each
  slot carries its layer in the scene's drawing order, and the app adds
  windows back to front. When the scene's order changes, it adds again the
  windows from the first one out of place.
- **Threads.** Windows are made, moved, touched and removed on the
  engine's own thread, through a window context for overlays (API 30 and
  later). A window's surface therefore reaches the engine on the thread
  that owns it.

## Permissions and the service

- **`SYSTEM_ALERT_WINDOW`, for this feature only.**
  - The app asks for it only after the user taps **Allow in Android
    settings** on the floating characters' screen. That button opens
    `Settings.ACTION_MANAGE_OVERLAY_PERMISSION`; from Android 11 this
    shows the list of apps, not the app's own page.
  - Nothing else in the app uses the permission.
  - Back on the screen, the app checks it again (`ON_RESUME`).
- **A foreground service the user starts.** `FloatingService` runs only
  after the user taps **Show over other apps**, or the Quick Settings tile
  (below):
  - Never at boot. It is `START_NOT_STICKY` and not restarted after its
    process ends.
  - No wake lock, no request to be exempt from battery optimisation, no
    accessibility service, no input monitoring.
  - The ongoing notification, on a silent channel, has **Pause** and
    **Stop**. Tapping it opens the floating characters' screen.
  - On Android 13 and later, starting asks for notification permission.
    The characters float whatever the answer. Without notifications, the
    app says to stop them from its screen or from Android's list of
    active apps.
- **Type `specialUse`.** Showing the user's characters above other apps is
  none of the other foreground service types: not media, location,
  connected device, data sync, health, phone call, camera, microphone,
  remote messaging or system exemption. The manifest declares it with a
  `PROPERTY_SPECIAL_USE_FGS_SUBTYPE`:

  > Shows the user's animated characters in small windows above other
  > apps, while the user keeps them on; paused or stopped from its
  > notification.

- **Background starts (Android 15).** The service is started from the
  app's own screen, while it is in front, or from a tap on its Quick
  Settings tile. Android lets a tile's tap start a foreground service with
  the app in the background (verified on API 35, with the app's process
  ended first). Should a device refuse it
  (`ForegroundServiceStartNotAllowedException`), the tap opens the app's
  screen instead. The notification's actions only reach a service that is
  already running. An action left over after the process ended makes the
  service stop at once.
- **Permission taken back.** The service watches
  `OPSTR_SYSTEM_ALERT_WINDOW` and stops when the permission goes. Stopping
  removes every window, ends the engine and its thread, and takes the
  notification away.
- **Stopping takes the windows away at once, and for good.** Their
  removal goes ahead of everything waiting on the engine's thread, and
  from then on no frame shows a window again. Before, a frame between the
  removal and the engine's end could put windows back, and nothing then
  took them away. A frame now waits at most about a second: the first
  window whose image the compositor does not take within wgpu's second
  ends it, where each window after it would have waited as long. That
  window is drawn last at the next frame, so it cannot keep the others
  still. If one window cannot be taken away, the others still go. The
  log says how long it took: "8 floating window(s) taken away 55 ms after
  stopping".
- **Screen off or locked.** Overlays stay behind the lock screen, so the
  service holds the engine on `ACTION_SCREEN_OFF`. It runs again on
  `ACTION_USER_PRESENT`, or on `ACTION_SCREEN_ON` when no keyguard is
  locked.
- **Configuration changes.** On rotation or a change of display size, the
  stage becomes the display as it is now, and characters outside it are
  brought in.
- **Out of the editor's way.** While the scene is being edited, the
  characters step aside: every window is taken away and nothing is drawn.
  This covers the library opened from the editor and the system's file
  picker opened from there (`AnimaApp.floatingAside`). The service keeps
  running and its notification stays.
  - Before this, they kept walking over the editor, on their own. Each
    save of an edit then appeared on them at once: a character imported
    and added popped up among them.
  - When the editor closes, its last save is written first. The engine
    then takes it up before its first frame (`follow_saves`), so the
    characters come back showing the scene as it was left.
  - Leaving the app with the editor still open (Home, another app) brings
    them back; coming back to the editor sends them away again.
  - The file picker belongs to Android, and the app cannot tell when it
    leaves the screen. Leaving the app from the picker keeps them aside
    until the picker is answered or closed.

## Quick Settings tile

`FloatingTileService` puts a tile, **Floating characters**, in Quick
Settings, if the user adds it.

- **Adding it.** On Android 13 and later, the floating characters' screen
  has **Add to Quick Settings**: Android asks the user
  (`StatusBarManager.requestAddTileService`), and the app says whether it
  was added. Before 13, the screen says to add it from Quick Settings' edit
  button.
- **What it shows.** On while the characters float, paused or not; "Paused"
  under its name while they are. It reads `FloatingService.state` while
  Quick Settings is open, and nothing while it is closed. It is marked
  toggleable (`TOGGLEABLE_TILE`), so screen readers call it a switch.
- **A tap.**
  - While they float: stops them.
  - Otherwise, with the permission to draw over other apps: starts them,
    as **Show over other apps** does. Notifications are not asked for here;
    the app's screen asks the first time it starts them.
  - Without that permission, or where Android refuses the start: opens the
    app on the floating characters' screen, and folds Quick Settings away.
- **A long press** opens the same screen (`.FloatingTileSettings`, an alias
  of the app's activity for `ACTION_QS_TILE_PREFERENCES`).
- Only the system can bind the tile (`BIND_QUICK_SETTINGS_TILE`).

## Touch

- **Pick characters up** (on by default). A window takes the touches that
  fall in it (`FLAG_NOT_TOUCH_MODAL`): a finger on a character picks it up
  and drags it. A touch anywhere in the window goes to it, including the
  margin and the character's see-through parts. A character can therefore
  cover a button of the app below. The app says so, with the way out: move
  the character, or turn the option off. Pixel-exact pass-through is not
  possible: Android decides who gets a touch by window, not by pixel.
- **Let touches through.** Windows are `FLAG_NOT_TOUCHABLE`. From Android
  12, Android passes touches only through overlay windows that are at
  least partly see-through
  (`InputManager.getMaximumObscuringOpacityForTouch`, 0.8 on the
  emulator). In this mode the windows are drawn at that opacity, so the
  characters look slightly faded.
- Moving a character only affects the floating view. The scene stays as
  saved, and what the app saves shows up in the floating view too.

## Limits

- At most 8 characters float, the frontmost ones.
- Hearts and bubbles over other apps are drawn at 0.8 opacity (see
  above), even when the characters themselves are not.
- Android hides overlays over some of its own screens: the permission and
  settings pages, the notification shade and the lock screen.
- The density is read when the service starts. If the display size
  setting changes while the characters float, they keep the old scale
  until started again.
- **Vulkan is needed.** On a device that draws with OpenGL ES, wgpu may
  give a framebuffer with no alpha, and each character would stand in a
  black box over the apps below. The first window refuses such a surface,
  and the service stops with a message: "This device's graphics cannot
  draw characters over other apps, so they were stopped." Seen on the
  API 26 emulator, which has no Vulkan; the app, the editor and the
  wallpaper draw there as usual. The same happens on a device whose
  Vulkan fails to start, where the renderer falls back to OpenGL ES.

## What was verified

All on the `caiet35` emulator (API 35, x86_64, Vulkan through the host's
NVIDIA RTX 5060), with the scene's 6 characters. CPU is for the whole app
process, from `/proc/<pid>/stat` (`CLK_TCK` 100), over 10 s. An emulator
is not a phone: these numbers say nothing about a device's battery.

| Check | Result |
| --- | --- |
| Permission flow | Before the permission is given, the screen explains it and offers the settings button. The system list opened, the switch was turned on, and the screen then offered **Show over other apps** |
| Start | Notification permission asked first. Then 6 windows of about 440×440 px (160 dp), `fmt=TRANSLUCENT`, service foreground with type `0x40000000` (specialUse) |
| Stacking | After the fix, a character dragged over another is drawn in front of it, as in the scene |
| Drag | A character followed the finger over the launcher, and its window moved with it |
| Jump while dragging | Frame-by-frame screen recording of a 2 s drag. Hysteresis version: backward jumps of 20–36 px every few frames. Final version: largest backward step 3.3 px |
| Notification | Silent; **Pause** turned into **Resume** and changed the text; **Stop** removed all windows, the service and the notification |
| CPU, floating alone | 240 ticks (24% of one core); 215 in a second run |
| CPU, floating and wallpaper on the home screen | 415 ticks; 104 with the floating paused, the same as the wallpaper alone (103 in its own test) |
| CPU, stopped | 0 ticks |
| Screen off | 230 ticks before the fix; 0 after |
| Lock screen showing | Floating engine held (log: "Engine held"); the remaining CPU was the wallpaper's, drawing behind the lock screen |
| Let touches through | Windows at alpha 0.8; a swipe over a character did not move it and opened the launcher's app drawer |
| Permission taken back while floating | The service stopped by itself: 0 windows, no service, same process |
| Rotation (app in front) | The stage became 2340×1080 and the characters were placed inside it again |
| Stopping | No "Handler on a dead thread" warnings after the engine thread was changed to quit last |
| Stopping, timed (25 Dec 2026) | The 8 windows were taken away 46–66 ms after **Stop** in the app (3 times) and 56 ms after **Stop** in the notification. With Android's overlay settings page hiding them: 49 ms. Started and stopped 0.15–1 s apart: 0 windows after, in 46–342 ms. The instrumented test, 5 rounds: 0 windows within 2 s, still 0 1.5 s later. The emulator did not show the fault reported from a phone: the old code passed the same test |
| Editing (20 Dec 2026, 16-character scene) | `dumpsys window windows` counted 8 windows on the app's home and 0 in the editor. Still 0 in the library opened from it, in the system file picker, and back in the library after importing a picture. Still 0 back in the editor after adding the picture to the scene |
| Leaving the editor | 0, 0, 3, then 8 windows, sampled every 0.25 s. The log reads "Took up the saved scene: 17 character(s)" before "Engine running"; the new picture floated with the others |
| Home with the editor open | 8 windows over the launcher; 0 again back in the editor; 8 on the app's home |
| Quick Settings tile (21 Dec 2026) | **Add to Quick Settings**: Android's dialog, then "Adăugat în Setări rapide." With the app's process ended and the launcher in front, a tap on the tile: 8 windows, foreground service `specialUse`, the launcher still in front, the tile on. Pause from the notification: the tile read "În pauză". A long press opened the floating characters' screen. A tap stopped them: 0 windows, only the tile's service bound |
| Hearts and bubbles (21 Dec 2026) | A tap on a floating cat: hearts over it and its line in a bubble, in a ninth window (1080×2340, alpha 0.8, not touchable). A tap on the launcher's Gallery through that window opened Gallery. 7 s later the ninth window was gone and the 8 characters' stayed |

One ANR was seen during the lock-screen test: "Input dispatching timed
out (Application does not have a focused window)". It came after a MENU
key was injected while the keyguard covered the app. The main thread was
idle (`Looper.pollOnce`) in the ANR report. This looks like a side effect
of the test, not of the app, but it is recorded here.

Not yet verified:

- resuming after unlocking a real lock screen (`ACTION_USER_PRESENT`);
  without a keyguard, resuming on `ACTION_SCREEN_ON` was verified;
- a launcher that rotates;
- Android 8–11 and Android 16;
- the tile's fallback, which opens the app: the permission to draw over
  other apps was on, and Android allowed the start;
- real devices.
