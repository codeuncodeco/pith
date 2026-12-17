# Notepad

A small, fast, native text editor for the Mac.

<picture>
  <source media="(prefers-color-scheme: dark)" srcset="docs/dark.png">
  <img src="docs/light.png" width="840" alt="Notepad showing an HTML file with line numbers, syntax colours and a status bar">
</picture>

Inspired by [Notepad2](https://www.flos-freeware.ch) by Florian Balmer, the light,
quick Windows editor. This is a separate project, written from scratch for macOS. It is
not affiliated with or endorsed by its author.

## What it does

- Tabs, autosave, Versions, printing and recent files, the way Mac apps do them
- Find and replace, Go to Line (`12` or `12:5`), Option-drag to select columns
- Syntax colours for HTML, XML, CSS, JavaScript, JSON, C, C++, Python and config files
- UTF-8, UTF-16, Windows-1252, ISO Latin-1 and Mac Roman, detected when opened
- LF, CRLF and CR line endings, detected and convertible
- Line numbers, line wrapping, invisibles, zoom, light and dark

Files you don't edit are never altered, and a file is never saved in an encoding that
would lose characters.

**Autosave is on**, as in TextEdit: edits go to the file without pressing Save. To get an
earlier version back, use File > Revert To.

## Install

Needs macOS 14 or later. To build it you need only the Command Line Tools
(`xcode-select --install`), not Xcode.

```sh
Scripts/bundle.sh
open dist/Notepad.app
```

There is also a Homebrew formula in [Formula/notepad.rb](Formula/notepad.rb).

## Speed

Measured on an M1 with 16 GB of memory, with `EditorChecks` (below). Times include
drawing. These are the slowest results from several runs, typing at the start, middle and
end of each file.

| | 10 MB of JavaScript | 100 MB of text |
|---|---|---|
| Open to first text | 0.21 s | 1.3 s |
| Typing, typical | 3 ms | 3 ms |
| Typing, 95% of keys within | 10 ms | 10 ms |
| Scrolling a page, 95% within | 14 ms | 11 ms |

Known limits:

- The first keystroke after a long scroll takes about 50 ms.
- A file that is one enormous line, such as 1 MB of minified JSON, opens but is slow to
  edit, at up to half a second per key. Apple's text system lays out a whole line at a time.
- Syntax colours are off above 20 MB.

## How it's built

Swift and AppKit, with no dependencies. The editor is an `NSTextView` on TextKit 2, so
input methods, dictation, spelling and VoiceOver come from the system.

| | |
|---|---|
| `Sources/NotepadCore` | Encodings, line index, lexers. No AppKit |
| `Sources/NotepadUI` | Document, editor, gutter, status bar, menus |
| `Sources/CoreChecks` | Checks for the core, including random edits |
| `Sources/EditorChecks` | Checks that drive real editor windows |

```sh
swift run -c release CoreChecks
swift run EditorChecks
swift build -c release -Xswiftc -enable-testing --product EditorChecks
.build/release/EditorChecks --speed some-big-file.js
```

To add a language, write a lexer in `Sources/NotepadCore/Lexers` and list it in `Syntax.swift`.

## License

[BSD 3-Clause](LICENSE). Some keyword lists and detection logic come from Notepad2, whose
license and copyright notice are in [NOTICE](NOTICE).
