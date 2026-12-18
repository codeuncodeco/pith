# Pith for Android

The same small, fast editor as the Mac app, for phones, tablets and foldables.
It runs on Android 10 and later and needs no permissions at all, not even internet:
files arrive through the system's own file picker and share sheet.

## What it does

- **Files:** new, open, save, save a copy, recent files and share. Pith opens text
  files from the Files app and from other apps. Autosave is on, with a switch.
- **Saving safely:** Android writes over files in place, so Pith keeps a private
  copy until a save has been read back and checked. The same copy brings back
  unsaved edits if Android closes the app.
- **Encodings and line endings:** detected when a file opens and kept when it saves,
  as on the Mac. Both can be changed from the line under the file name.
- **Code:** colours for 33 languages, detected from the file name or first line.
  Line numbers, current line, bracket matching, auto-indent, word wrap and pinch to zoom.
- **Find:** find and replace with regular expressions, whole words, match case and
  a match count. Go to line.
- **Lines:** move, duplicate, delete, join, sort, indent, toggle comment, change case
  and remove trailing spaces.
- **Typing:** a row of keys above the on-screen keyboard for Tab, arrows, brackets
  and symbols. Autocorrect is on for plain text and Markdown and off for code.
- **Keyboards and mice:** arrows, Ctrl shortcuts and drag to select, as on a desktop.
- **TalkBack:** the editor is a text field to TalkBack, Switch Access and Voice Access:
  it reads by character, word, line and paragraph, echoes typing, and selects, cuts,
  copies and pastes. Magnifiers and Select to Speak can find each character. Big files
  show screen readers the few thousand characters around the caret, which follow it.
  Works at 200% text size. Tab types a tab, so Ctrl+Tab (or Esc, then Tab) leaves
  the editor.

Left for later: column editing, Modify Lines, Align, favourites, printing, editable
colours, and tabs or split view.

## Build

Needs JDK 17 and the Android SDK (platform 36).

```sh
cd android
./gradlew :core:test          # the core against the Mac version's fixtures
./gradlew :app:assembleDebug  # app/build/outputs/apk/debug/app-debug.apk
```

Debug builds carry on-device checks: `ImeCheckActivity` (keyboards) and
`A11yCheckActivity` (accessibility), plus `A11yProbeService`, a stand-in for
TalkBack on emulators without it. Each file says how to run it.

`Scripts/android-release.sh` builds a signed release. The signing key never lives
in this repo; without it, release builds use the debug key and are for testing only.

## How it's built

| | |
|---|---|
| `core` | Plain Kotlin, no Android: gap buffer, line index, lexers, text commands, search, encodings. Ported from `Sources/PithCore` |
| `app/.../editor` | The editor view. It lays out and draws only the lines on screen, and talks to keyboards directly through `InputConnection`, so a 10 MB file opens and scrolls smoothly |
| `app/.../doc` | Opening, saving, autosave, recovery and recent files |
| `app/.../find` | Find bar, go to line and the Lines sheet |
| `app/.../ui` | Top bar, key row, sheets and settings, in Jetpack Compose |
| `docs/encodings.md` | Which encodings are available on Android, and why a few aren't |

**Keeping both versions the same.** The Mac version writes its answers for colours,
commands, searches and encodings to `../fixtures` (`swift run CoreChecks --fixtures fixtures`).
The Kotlin core must give identical answers, and CI fails if the fixtures are out of
date, so neither version can drift unnoticed.

The app icon is drawn from the Mac icon's shapes by `Scripts/make-android-icon.py`.
The editor font is [JetBrains Mono](https://www.jetbrains.com/lp/mono/) (SIL Open Font
License), bundled because some phones replace the system's monospace font.
