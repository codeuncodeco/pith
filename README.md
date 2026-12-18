# Pith

A small, fast, native text editor for the Mac, now also on [Android](android/README.md).

<picture>
  <source media="(prefers-color-scheme: dark)" srcset="docs/demos/code-dark.gif">
  <img src="docs/demos/code-light.gif" width="760" alt="Typing HTML in Pith: syntax colours appear as you type, closing tags are added automatically, and ⌘/ comments a line out and back in">
</picture>

Inspired by [Notepad2](https://www.flos-freeware.ch) by Florian Balmer, the light,
quick Windows editor. This is a separate project, written from scratch for macOS. It is
not affiliated with or endorsed by its author.

## What it does

Everything Notepad2 does, apart from Windows-only parts, the Mac way. See
[docs/parity.md](docs/parity.md) for every Notepad2 command and where it is in Pith.

- **Lines and blocks:** move, duplicate, join, split, sort, align, enclose, pad, number
  with Modify Lines, remove blanks and trailing spaces, change case, tabs to spaces
- **Code:** colours for 33 languages, from C and Python to Swift, Rust, TypeScript,
  Markdown, YAML and Terraform; toggle comments ⌘/; bracket matching; closing HTML tags
- **Find:** a find bar with regular expressions, whole words, replace in selection,
  match counts and recent searches
- **Files:** about 60 encodings, detected or chosen; LF, CRLF and CR line endings;
  Emacs-style file variables such as `tab-width: 8`; Favourites; Open With; `.LOG` files
- **View:** line numbers, indent guides, long line marker, spaces and line endings,
  wrap marks, editable light and dark colours, keep on top, zoom
- **Mac:** tabs, autosave, Versions, printing, Option-drag to edit columns, VoiceOver,
  dictation and input methods
- **Terminal:** `pith file:12`, `--find`, `--wait` for Git, and piped input

### In action

**Lines:** sort a block, move a line with ⌥⌘], duplicate with ⌘D, delete with ⇧⌘K.

<picture>
  <source media="(prefers-color-scheme: dark)" srcset="docs/demos/lines-dark.gif">
  <img src="docs/demos/lines-light.gif" width="760" alt="Sorting six import lines in Pith, moving one down with Option-Command-right bracket, then duplicating and deleting a line">
</picture>

**Columns:** Option-drag down a column, then type on every line at once.

<picture>
  <source media="(prefers-color-scheme: dark)" srcset="docs/demos/columns-dark.gif">
  <img src="docs/demos/columns-light.gif" width="760" alt="Typing export const once in Pith adds it to the start of five lines, then as const is added before every semicolon">
</picture>

**Find and replace:** regular expressions with groups, counted and highlighted as you type.

<picture>
  <source media="(prefers-color-scheme: dark)" srcset="docs/demos/find-dark.gif">
  <img src="docs/demos/find-light.gif" width="760" alt="Pith finding dates like 2026-01-04 with a regular expression and replacing all six with 04/01/2026">
</picture>

The demos are recorded from real Pith windows by `Scripts/make-demos.sh`.

Files you don't edit are never altered, and a file is never saved in an encoding that
would lose characters.

**Autosave is on**, as in TextEdit: edits go to the file without pressing Save. To get an
earlier version back, use File > Revert To. To save only when you press ⌘S, turn it off
in Settings > Files.

## The pith command

```sh
pith notes.txt                    # open a file
pith src/main.c:120:5             # at line 120, column 5
pith --find TODO app.js           # with the first TODO selected
pith -e windows-1251 old.txt      # read as a particular encoding
git log | pith                    # piped text in a new document
git config --global core.editor "pith --wait"
```

`pith --help` lists the rest. Homebrew links it for you. Otherwise, link it from the
app:

```sh
ln -s /Applications/Pith.app/Contents/Helpers/pith /usr/local/bin/pith
```

## Install

Needs macOS 14 or later. To build it you need only the Command Line Tools
(`xcode-select --install`), not Xcode.

```sh
Scripts/bundle.sh
open dist/Pith.app
```

There is also a Homebrew formula in [Formula/pith.rb](Formula/pith.rb), which installs
the app and the `pith` command.

### Android

Test builds are on the [Releases](https://github.com/codeuncodeco/pith/releases) page
as signed APKs. Pith for Android runs on Android 10 and later; see
[android/README.md](android/README.md) for what it does and how to build it.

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
| `Sources/PithCore` | Encodings, line index, lexers, text commands, search. No AppKit |
| `Sources/PithUI` | Document, editor, find bar, gutter, status bar, menus, settings |
| `Sources/PithTool` | The `pith` command |
| `site-src`, `site` | The website at pith.codeuncode.com; see [site-src/README.md](site-src/README.md) |
| `Sources/CoreChecks` | Checks for the core, including random edits |
| `Sources/EditorChecks` | Checks that drive real editor windows |
| `android` | Pith for Android, in Kotlin; see [android/README.md](android/README.md) |
| `fixtures` | The Mac core's answers, which the Android core must match |

```sh
swift run -c release CoreChecks
swift run EditorChecks
swift build -c release -Xswiftc -enable-testing --product EditorChecks
.build/release/EditorChecks --speed some-big-file.js
```

To add a language, write a lexer in `Sources/PithCore/Lexers` and list it in `Syntax.swift`.

## License

[BSD 3-Clause](LICENSE). Much of Pith's behaviour is ported from Notepad2, whose
license and copyright notice are in [NOTICE](NOTICE).
