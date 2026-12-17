# Pith and Notepad2, command by command

Every menu command and command-line switch in Notepad2 4.2.25, and where to find it in
Pith. Where Pith leaves something out, the reason is given. Shortcuts follow Mac
conventions rather than Notepad2's, because Option types characters on a Mac. Commands
without a shortcut can be given one in System Settings > Keyboard > Keyboard Shortcuts >
App Shortcuts.

✓ means the same feature, under the name shown.
– means left out, with the reason.

## File

| Notepad2 | Pith |
|---|---|
| New | ✓ File > New ⌘N, or New Tab ⌘T |
| Open… | ✓ File > Open… ⌘O |
| Revert | ✓ File > Revert To > Last Saved Version, plus Browse All Versions… |
| Save, Save As… | ✓ ⌘S, ⌥⇧⌘S. Autosave is on by default; turn it off in Settings > Files |
| Save Copy… | ✓ File > Save a Copy… |
| Read Only | ✓ File > Read Only |
| Launch > New Window, Empty Window | ✓ File > New, New Tab |
| Launch > Execute Document | – Use File > Open With, whose first entry is the file's default app |
| Launch > Open with… | ✓ File > Open With |
| Launch > Command… | – Use Terminal |
| Encoding > ANSI, Unicode, Unicode Big Endian, UTF-8, UTF-8 with Signature | ✓ Format > Text Encoding > Western European (Windows-1252), UTF-16 LE, UTF-16 BE, UTF-8, UTF-8 with BOM |
| Encoding > More… | ✓ About 60 encodings in Format > Text Encoding, grouped by region |
| Encoding > Recode… | ✓ Format > Text Encoding > Reopen With |
| Encoding > Default… | ✓ Settings > Files > New documents |
| Line Endings > Windows, Unix, Mac | ✓ Format > Line Endings |
| Line Endings > Default… | ✓ Settings > Files > New documents |
| Page Setup…, Print… | ✓ ⇧⌘P, ⌘P. Header, colours and text size in Settings > Files |
| Properties… | – Use File > Show in Finder ⇧⌘R, then Get Info |
| Create Desktop Link | – Windows only |
| Favorites > Open Favorites…, Add Current File… | ✓ File > Favourites, File > Add to Favourites |
| Favorites > Manage… | ✓ Remove from Favourites and Clear Favourites, in the same menu |
| Recent (History)… | ✓ File > Open Recent |
| Exit | ✓ Pith > Quit ⌘Q |

Also in Pith: File > Copy Path ⌃⇧⌘C, Rename…, Move To…, Duplicate ⇧⌘S.

## Edit

| Notepad2 | Pith |
|---|---|
| Undo, Redo, Cut, Copy, Paste, Select All | ✓ The usual shortcuts |
| Clear | ✓ Edit > Delete |
| Copy All | ✓ Edit > Clipboard > Copy All |
| Copy Add | ✓ Edit > Clipboard > Copy and Add to Clipboard |
| Swap | ✓ Edit > Clipboard > Swap with Clipboard |
| Clear Clipboard | ✓ Edit > Clipboard > Clear Clipboard |

### Lines

All in Text > Lines unless noted.

| Notepad2 | Pith |
|---|---|
| Move Up, Move Down | ✓ Text > Move Line Up ⌥⌘[, Move Line Down ⌥⌘] |
| Duplicate Line | ✓ ⌘D |
| Cut Line, Copy Line | ✓ |
| Delete Line | ✓ ⇧⌘K |
| Column Wrap… | ✓ Wrap at Column… |
| Split Lines | ✓ Split Lines to Window Width |
| Join Lines | ✓ ⌥⌘J |
| Join Paragraphs | ✓ |

Also in Pith: Delete to Start of Line, Delete to End of Line.

### Block

All in Text > Block unless noted.

| Notepad2 | Pith |
|---|---|
| Indent, Unindent | ✓ Text > Shift Right ⌘], Shift Left ⌘[, or Tab and ⇧Tab |
| Enclose Selection… | ✓ |
| Duplicate Selection | ✓ |
| Pad With Spaces | ✓ Pad with Spaces |
| Strip First Character, Strip Last Character | ✓ Remove First Character, Remove Last Character |
| Strip Trailing Blanks | ✓ Remove Trailing Spaces |
| Compress Whitespace | ✓ |
| Merge Blank Lines, Remove Blank Lines | ✓ |
| Modify Lines… | ✓ With `$(L)`, `$(0L)`, `$(N)`, `$(0N)`, `$(I)` and `$(0I)` numbering |
| Align Lines… | ✓ Left, right, centre, justify, justify paragraphs |
| Sort Lines… | ✓ Ascending, descending, shuffle, ignore case, numeric (logical), merge or remove duplicates, remove unique lines, from a column |

### Convert

All in Text > Convert.

| Notepad2 | Pith |
|---|---|
| Uppercase, Lowercase | ✓ Make Uppercase ⌃⌘U, Make Lowercase ⌃⌘L |
| Invert Case, Title Case, Sentence Case | ✓ |
| Tabify Selection, Untabify Selection | ✓ Spaces to Tabs, Tabs to Spaces |
| Tabify Indent, Untabify Indent | ✓ Indentation to Tabs, Indentation to Spaces |

### Insert

All in Text > Insert.

| Notepad2 | Pith |
|---|---|
| HTML/XML Tag… | ✓ HTML or XML Tag… |
| Encoding Identifier | ✓ Encoding Name |
| Time/Date (Short Form), (Long Form) | ✓ Date and Time, Short and Long |
| Filename, Path and Filename | ✓ File Name, File Path |

### Special

| Notepad2 | Pith |
|---|---|
| Line Comment (Toggle) | ✓ Text > Toggle Comment ⌘/ |
| Stream Comment | ✓ Text > Block Comment ⌃⌘/ |
| URL Encode, URL Decode | ✓ Text > Convert |
| Escape C Chars, Unescape C Chars | ✓ Text > Convert > Escape and Unescape Quotes and Backslashes |
| Char To Hex, Hex To Char | ✓ Text > Convert > Character to Hex Code, Hex Code to Character |
| Find Matching Brace | ✓ Text > Go to Matching Bracket ⌃⌘B |
| Select To Matching Brace | ✓ Edit > Selection > Select to Matching Bracket ⌃⇧⌘B |
| Select To Next, Select To Previous | ✓ Edit > Find > Select to Next Match ⌃⌘G, Select to Previous Match ⌃⇧⌘G |
| Update Timestamps (⇧F5) | ✓ Text > Update $Date$ Stamps |
| Increase and decrease number | ✓ Text > Increase Number ⌃⌥⌘=, Decrease Number ⌃⌥⌘- |

Also in Pith: Edit > Selection > Select Word, Then Line; Select Line ⇧⌘L; Previous and
Next Block ⌃⌥↑ and ⌃⌥↓; Show Start and End of Selection.

### Find

All in Edit > Find unless noted. The find bar sits above the text, as in other Mac apps.

| Notepad2 | Pith |
|---|---|
| Find… | ✓ ⌘F |
| Replace… | ✓ Find and Replace… ⌥⌘F |
| Find Next, Find Previous | ✓ ⌘G, ⇧⌘G |
| Replace Next | ✓ Replace and Find Next ⌥⌘G |
| Save Find Text | ✓ Use Selection for Find ⌘E. Use Selection for Replace is ⇧⌘E |
| Match case, whole word, word start, regular expression, backslash escapes, no wrap, close after find | ✓ In the find bar's options menu |
| Replace in selection | ✓ The find bar's In Selection button |
| Recent search strings | ✓ The search field's recent searches |
| Goto… | ✓ Edit > Go to Line… ⌘L, as `line` or `line:column` |

Regular expressions use Apple's engine, which does more than Notepad2's. Notepad2's
`\<`, `\>` and `\1` still work.

## View

| Notepad2 | Pith |
|---|---|
| Syntax Scheme… | ✓ Format > Syntax, including Always Use for Files Like This |
| 2nd Default Scheme | – Pith has light and dark palettes, chosen by the system or in Settings > General |
| Customize Schemes… | ✓ Settings > Colours. One palette for all languages, with import and export |
| Default Font… | ✓ Settings > General |
| Word Wrap | ✓ View > Wrap Lines ⌥⌘L |
| Long Line Marker | ✓ View > Long Line Marker: Off, Line, Background, Column… |
| Indentation Guides | ✓ View > Show Indent Guides |
| Show Whitespace | ✓ View > Show Spaces and Tabs ⇧⌘I |
| Show Line Endings | ✓ View > Show Line Endings |
| Show Wrap Symbols | ✓ View > Show Wrap Marks |
| Visual Brace Matching | ✓ Always on |
| Highlight Current Line | ✓ View > Highlight Current Line |
| Line Numbers | ✓ View > Line Numbers |
| Selection Margin | – The line numbers take its place |
| Zoom In, Zoom Out, Reset Zoom | ✓ ⌘+, ⌘-, ⌘0 |

## Settings

| Notepad2 | Pith |
|---|---|
| Insert Tabs as Spaces | ✓ Format > Insert Spaces for Tabs |
| Tab Settings… | ✓ Settings > Editing: tab width, indent size, Tab and Backspace in the indentation |
| Word Wrap Settings… | ✓ Settings > View: break at words or characters, indent of wrapped rows, wrap marks |
| Long Line Settings… | ✓ View > Long Line Marker > Column… |
| Auto Indent Text | ✓ Format > Auto-Indent |
| Auto Close HTML/XML | ✓ Format > Close HTML and XML Tags |
| Reuse Window, Single File Instance | – macOS opens each file once and brings its window forward |
| Sticky Window Position | – macOS restores window positions |
| Always On Top | ✓ Window > Keep on Top |
| Minimize To Tray | – Windows only |
| Transparent Mode | ✓ Window > See Through |
| File Change Notification… | ✓ Settings > Files: reload, ask first, or keep my version |
| Window Title Display: filename, with directory, full path | ✓ Settings > General > Title shows |
| Window Title Display: Text Excerpt | – Left out |
| Esc Key Function | – Esc closes the find bar, as in other Mac apps |
| Save Before Running Tools | – No tools to run |
| Remember Recent Files, Remember Search Strings | ✓ Always on; Open Recent has Clear Menu |
| Show Toolbar, Customize Toolbar… | – Pith has a quiet window with no toolbar |
| Show Statusbar | ✓ View > Status Bar ⌥⌘/ |
| Save Settings On Exit, Save Settings Now | – Settings save as you change them |
| About… | ✓ Pith > About Pith, and Help > License and Credits |

## Files

| Notepad2 | Pith |
|---|---|
| Encoding detection: BOM, UTF-8, declared encodings | ✓ Including `<?xml encoding=…?>`, `<meta charset=…>` and `coding:` |
| Emacs file variables | ✓ `tab-width`, `c-basic-indent`, `indent-tabs-mode`, `c-tab-always-indent`, `truncate-lines`, `fill-column`, `coding`/`charset`, `mode`. Can be turned off in Settings > Files |
| `.LOG` files | ✓ The date and time is added at the end when opened. Can be turned off |
| Column selection with Alt and the mouse | ✓ Option-drag; typing goes into every line |

Also in Pith: Settings > Files can remove trailing spaces and make mixed line endings
consistent on ⌘S. This never happens during autosave.

## Command line

Notepad2's switches, and the `pith` command's equivalents. Run `pith --help` for the
full list.

| Notepad2 | `pith` |
|---|---|
| `file` | ✓ `pith file …`, with relative paths, `~`, and any number of files |
| `/g ln[,col]` | ✓ `--line ln[:col]`, or `file:ln:col` |
| `/m text` | ✓ `--find text`, using the find bar's current options |
| `/e id` | ✓ `--encoding name`, such as `utf-8`, `windows-1251` or `shift_jis` |
| `/crlf`, `/lf`, `/cr` | ✓ `--crlf`, `--lf`, `--cr` |
| `/s ext` | ✓ `--syntax name`, such as `python` or `md` |
| `/d`, `/h`, `/x` | ✓ `--syntax plain`, `--syntax html`, `--syntax xml` |
| `/q` | ✓ Files that don't exist open empty and are created when saved |
| `/c` | ✓ `--clipboard` |
| `/n` | ✓ `--new` for an empty document. Files always get their own window or tab |
| `/o` | ✓ Window > Keep on Top, which applies to every window |
| `/b` paste board | – It watches the clipboard all the time, which macOS warns people about |
| `/ansi`, `/unicode`, `/utf8`… | – Open the file, then use Format > Text Encoding > Convert To |
| `/l` | – Settings > Files > When another app changes a file |
| `/r`, `/rs`, `/ns` | – macOS opens each file once |
| `/p`, `/t`, `/i`, `/f`, `/u`, `/z` | – Window position, title, tray, ini file, elevation and registry switches are Windows only |

New in `pith`: `--wait` until the documents are closed, for Git and other tools that
start an editor, and piped input with `some-command | pith`.

```sh
git config --global core.editor "pith --wait"
```

## Languages

Notepad2 4.2.25 colours 21 languages. Pith keeps the ones still in common use and adds
the ones people need now.

| Kept from Notepad2 | Added |
|---|---|
| HTML, XML, CSS, JavaScript, JSON, C and C++, C#, Java, Python, PHP, SQL, Perl, PowerShell, batch files, makefiles, diffs, Apache config, config and INI files | TypeScript, Swift, Go, Rust, Kotlin, Dart, Ruby, Lua, shell scripts, Markdown, YAML, TOML, SCSS and Less, Dockerfile, Terraform |

Left out: VBScript, Visual Basic, classic ASP, resource scripts, Pascal and assembly.
