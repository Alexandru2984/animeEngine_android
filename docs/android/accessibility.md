# Accessibility on Android

What the app does for people who use a screen reader or need clear
contrast, how that is checked, and what is not checked yet. The target is
WCAG 2.2 level AA. The desktop's own work is in
[docs/accessibility.md](../accessibility.md).

## What the app does

- **Named controls.** TalkBack reads every control by its name:
  - sliders by their label and value;
  - the position arrows as "Move left" and so on;
  - each switch row as one switch named by its label;
  - each library card by its name, "Video" where it is one, and whether
    it is built in, in a scene or imported, even when the card is cut off
    at the screen's edge.
- **Buttons instead of gestures.** Character chips select a character and
  arrows move it, so nothing needs a drag.
- **Floating characters.** Each window is read by its character's name.
  The hearts' and bubbles' window is hidden from screen readers. The Quick
  Settings tile is read as a switch.
- **Touch targets** are at least 48 dp.
- **Colours** are the desktop design system's tokens
  ([design-system.md](../design-system.md)), with two made darker for
  contrast:
  - the light theme's accent, from `#5163E8` to `#4D5FE4`, so text in it
    reads at 4.5:1 on panels too;
  - the outline, from `#9CA3AF` (light) and `#6B7280` (dark) to `#7D8491`
    in both. It is the edge of text fields and the colour of a switch
    that is off, which must stand out at 3:1 (WCAG 1.4.11).

## How it is checked

- **On every tap and scroll of the instrumented tests**, Google's
  Accessibility Test Framework checks the whole screen. It looks for
  missing labels, small touch targets and low contrast, among others. An
  error fails the test. It comes in through
  `androidx.compose.ui:ui-test-junit4-accessibility` (ATF 4.1.1).
- **Every screen**, in `AppTest.everyScreenPassesTheAccessibilityChecks`:
  - home, scenes, library, wallpaper, floating characters, settings;
  - the editor, with and without a character chosen.
- **Both themes**, in `ThemeContrastTest`, on the JVM:
  - text at 4.5:1 on every surface;
  - the outline and the accent at 3:1.

The warnings left were reviewed on 25 December 2026, on the API 35
emulator, in the light and dark themes:

| Warning | Why it stays |
| --- | --- |
| The text fields of a character's lines, at 3.4:1 (dark: 4.4:1) | The framework takes the field's outline for its text. An outline needs 3:1, and the text inside is the theme's body text |
| The **Save** button of the scene name dialog, at 1.77:1 | It is disabled until a name is typed. WCAG exempts inactive controls |

The checks found three faults, all fixed on 25 December 2026:

- library cards cut off at the screen's edge had no label;
- switch rows were 40 dp tall;
- the outline stood at 2.3:1 on the light theme.

## Not checked yet

- TalkBack itself, on a phone ([device-testing.md](device-testing.md)).
- Android's largest font and display sizes.
- Switch Access and keyboard navigation.
