# Sending and receiving scenes

A scene or a character goes from the app to any app that takes a file:
a chat, an email, a cloud drive, Bluetooth. A scene or character file that
reaches the phone opens in the app. The files are the desktop's
`.animascene` and `.animachar`, so a scene sent from a phone opens on the
desktop too, and back.

## Sending

- **Where.**
  - Scenes → ⋮ → **Send the scene on screen**.
  - Scenes → a scene's ⋮ → **Send**: a saved scene, without opening it.
  - The editor, with a character selected → **Send**: that character
    alone, as an `.animachar`.
- **How.**
  1. The engine writes the file, with its pictures, into the app's cache:
     `cache/engine/shared/<random>/<name>.animascene`. It is the export the
     Scenes menu already makes (`export_scene`), or `export_saved_scene`
     and `export_character`, which the native library gained for this.
  2. Android's share sheet opens (`ACTION_SEND`, type
     `application/octet-stream`) with a `content://` link to that one file.
  3. The link comes from the app's `FileProvider`
     (`<applicationId>.files`). The provider is not exported and serves
     only the `engine/shared/` folder (`res/xml/shared_files.xml`). The
     app the user picks gets a read grant to that file, carried by the
     intent, and nothing else.
- **The file's name** is the scene's or character's, without the
  characters file systems refuse (`/ \ : * ? " < > |`, control
  characters), at most 80 of them. A name with nothing left becomes
  "My scene" or "Character", in the app's language.
- **How long a file stays.** An app may read the file well after the share
  sheet closes, so it is not deleted at once. A file older than an hour is
  deleted at the next send. The cache is also Android's to clear.
- **Not to itself.** The app takes scene files in, so its share sheet
  would offer the app. It is left out (`EXTRA_EXCLUDE_COMPONENTS`).
- **Scripts stay home**, as in any export of the desktop's: a character's
  Rhai script is not put in the file.

## Receiving

- **Ways in.**
  - Open a received file: tap it in a chat, a mail or the Files app.
    Android opens it with animaEngine (`ACTION_VIEW`), or asks which app
    should.
  - Send a file to the app from another app's share sheet
    (`ACTION_SEND`).
  - Scenes → ⋮ → **Import a scene file**, as before.
- **What happens.**
  - The app opens on its Scenes screen, over its home, and takes the file
    in. A scene joins the saved scenes under a free name, and the screen
    says which. The scene on screen does not change: the user opens the
    new one when they want it. A character joins the scene on screen.
  - Back goes to the app's home.
- **The type.** Apps know nothing of `.animascene` and `.animachar`, and
  hand them on as `application/octet-stream`, the type of any file they
  cannot name. The app's filters therefore take that type. They take
  `application/vnd.animaengine.scene` and
  `application/vnd.animaengine.character` too. The cost: Android offers
  animaEngine for other files it cannot name. Such a file is refused with
  "That is not a scene or a character from animaEngine.", and nothing is
  kept.
  On a phone where animaEngine is the only app for that type, Android
  opens it without asking.
- **Checks.**
  - Only a `content://` document is read. A `file://` path is ignored: it
    could name the app's own private files.
  - The document is copied into the cache with the 512 MB cap of any
    scene file, then read by the desktop's own reader, entry by entry
    ([security-and-privacy.md](security-and-privacy.md#going-in)).
  - Whether a file is a scene, a character or neither is read from what it
    holds, not from its name.
  - A file is taken in once. Rotating the screen does not read it again.

## What was verified

On the `caiet35` emulator (API 35), in Romanian, 21 Dec 2026:

| Check | Result |
| --- | --- |
| Scenes → ⋮ → Send the scene on screen | The share sheet opened. The emulator has no app that takes files, so it said so; animaEngine was not offered. `Scena mea.animascene`, 3.9 MB, was in `cache/engine/shared/` |
| Editor → ghost → Send | The share sheet opened; `Fantomă (demo).animachar`, 0.5 MB |
| That scene file in Download, tapped in the Files app | animaEngine opened (the only app for the type) on its Scenes screen: "Importată ca Scena mea." Back went to the app's home |
| A file of random bytes, tapped in the Files app | "Aceasta nu este o scenă sau un personaj din animaEngine." Nothing kept |

Instrumented tests (`SharingTest`, 3) check:

- the file the share sheet offers: its type, its read grant and its name
  through the provider; it is a zip;
- that the file, opened with the app, joins its saved scenes;
- that only `content://` documents are taken in.

Not yet verified: a real chat or mail app on a phone, both ways.
