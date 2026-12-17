import AppKit
import SwiftUI
import PithCore
@testable import PithUI

// Drives real editor windows. Run with:
//   swift run EditorChecks [--speed file ...] [--snapshots folder] [--demos folder]
// For meaningful speed figures add: -c release -Xswiftc -enable-testing

var failures = 0, passes = 0
func check(_ ok: Bool, _ what: @autoclosure () -> String, line: UInt = #line) {
    if ok { passes += 1 } else { failures += 1; print("FAIL line \(line): \(what())") }
}
func expect<T: Equatable>(_ got: T, _ want: T, _ what: String, line: UInt = #line) {
    check(got == want, "\(what)\n   got  \(got)\n   want \(want)", line: line)
}

let app = NSApplication.shared
app.setActivationPolicy(.accessory)

/// This program has no Info.plist listing document types, so tell AppKit
/// what the app bundle would. The first controller made becomes the shared one.
final class ChecksDocumentController: NSDocumentController {
    override func documentClass(forType typeName: String) -> AnyClass? { Document.self }
    override func typeForContents(of url: URL) throws -> String { "public.plain-text" }
    override var defaultType: String? { "public.plain-text" }
}
_ = ChecksDocumentController()
// Settings used here must not touch the user's own.
UserDefaults.standard.removePersistentDomain(forName: ProcessInfo.processInfo.processName)
let delegate = AppDelegate()
app.delegate = delegate
app.finishLaunching()
setvbuf(stdout, nil, _IONBF, 0)

// Prints the menu tree with shortcuts, for docs/parity.md.
if CommandLine.arguments.contains("--print-menu") {
    func symbols(_ item: NSMenuItem) -> String {
        guard !item.keyEquivalent.isEmpty else { return "" }
        let m = item.keyEquivalentModifierMask, key = item.keyEquivalent
        let shifted = key.lowercased() != key
        let names: [String: String] = ["\u{8}": "⌫", "\u{7f}": "⌫", "\r": "↩", "\t": "⇥", "\u{1b}": "⎋",
            String(UnicodeScalar(NSUpArrowFunctionKey)!): "↑", String(UnicodeScalar(NSDownArrowFunctionKey)!): "↓",
            String(UnicodeScalar(NSLeftArrowFunctionKey)!): "←", String(UnicodeScalar(NSRightArrowFunctionKey)!): "→"]
        return (m.contains(.control) ? "⌃" : "") + (m.contains(.option) ? "⌥" : "") + (m.contains(.shift) || shifted ? "⇧" : "")
            + (m.contains(.command) ? "⌘" : "") + (names[key] ?? key.uppercased())
    }
    func dump(_ menu: NSMenu, _ depth: Int) {
        for item in menu.items where !item.isSeparatorItem {
            let keys = symbols(item)
            print(String(repeating: "  ", count: depth) + item.title + (keys.isEmpty ? "" : "  " + keys))
            if let sub = item.submenu { dump(sub, depth + 1) }
        }
    }
    dump(MainMenu.make(delegate), 0)
    exit(0)
}

let folder = FileManager.default.temporaryDirectory.appendingPathComponent("PithChecks-\(ProcessInfo.processInfo.processIdentifier)")
try FileManager.default.createDirectory(at: folder, withIntermediateDirectories: true)

func pump(_ seconds: Double = 0.02) {
    let end = Date(timeIntervalSinceNow: seconds)
    repeat {
        autoreleasepool {
            if let event = app.nextEvent(matching: .any, until: end, inMode: .default, dequeue: true) { app.sendEvent(event) }
        }
    } while Date() < end
}

func open(_ data: Data, name: String) throws -> Document {
    let url = folder.appendingPathComponent(name)
    try data.write(to: url)
    let document = try Document(contentsOf: url, ofType: "public.plain-text")
    document.makeWindowControllers()
    document.windowControllers.first!.shouldCascadeWindows = false
    document.windowControllers.first!.window!.setFrame(NSRect(x: 80, y: 120, width: 840, height: 600), display: true)
    document.windowControllers.first!.window!.orderFrontRegardless()
    pump()
    return document
}
func open(_ text: String, name: String = "test.txt") throws -> Document { try open(Data(text.utf8), name: name) }

extension Document {
    var view: EditorTextView { editor!.textView }
    var window: NSWindow { windowControllers.first!.window! }
    func type(_ text: String) { view.insertText(text, replacementRange: NSRange(location: NSNotFound, length: 0)); pump() }
    func select(_ location: Int, _ length: Int = 0) { view.setSelectedRange(NSRange(location: location, length: length)) }
    func finish() { updateChangeCount(.changeCleared); close() }
    var topLine: Int {
        let manager = view.textLayoutManager!, content = manager.textContentManager!
        let y = view.visibleRect.minY - view.textContainerOrigin.y + 1
        guard let f = manager.textLayoutFragment(for: CGPoint(x: 10, y: y)) else { return -1 }
        return editor!.highlighter.index.line(at: content.offset(from: content.documentRange.location, to: f.rangeInElement.location))
    }
}

// Records the README and website demos instead of running the checks.
if let i = CommandLine.arguments.firstIndex(of: "--demos"), i + 1 < CommandLine.arguments.count {
    try recordDemos(to: URL(fileURLWithPath: CommandLine.arguments[i + 1]))
    exit(0)
}

func saveSync(_ document: Document, _ operation: NSDocument.SaveOperationType = .saveOperation) -> Error? {
    var result: Error?, done = false
    document.save(to: document.fileURL!, ofType: document.fileType!, for: operation) { result = $0; done = true }
    let end = Date(timeIntervalSinceNow: 10)
    while !done, Date() < end { pump() }
    check(done, "save finished")
    return result
}

// MARK: Files keep their bytes

for encoding in TextEncoding.allCases where encoding.group == "Unicode" || [.windows1252, .latin1, .macRoman].contains(encoding) {
    let data = encoding.encode("name\tcafé\r\nlong enough to recognise\rmixed\n")!
    let document = try open(data, name: "bytes-\(encoding.rawValue).txt")
    if encoding != .macRoman, encoding != .latin1 { expect(document.encoding, encoding, "detected encoding") }
    check(document.hasMixedLineEndings, "mixed endings noticed")
    check(saveSync(document) == nil, "unedited file saves")
    expect(try Data(contentsOf: document.fileURL!), data, "unedited \(encoding.label) file")
    document.finish()
}

// MARK: Typing

do {
    let document = try open("if x:\r\n    one\r\n")
    expect(document.lineEnding, .crlf, "CRLF detected")
    document.select(14)
    document.view.insertNewline(nil)
    document.type("two")
    expect(document.storage.string, "if x:\r\n    one\r\n    two\r\n", "auto-indent with CRLF")
    document.view.insertTab(nil)
    expect(document.storage.string, "if x:\r\n    one\r\n    two \r\n", "tab goes to the next stop")
    pump()
    while document.undoManager!.canUndo { document.undoManager!.undo() }
    expect(document.storage.string, "if x:\r\n    one\r\n", "undo restores the text")

    document.select(0, document.storage.length)
    document.view.insertTab(nil)
    expect(document.storage.string, "    if x:\r\n        one\r\n", "indent selected lines")
    document.view.insertBacktab(nil)
    document.view.insertBacktab(nil)
    expect(document.storage.string, "if x:\r\none\r\n", "unindent stops at the margin")

    let board = NSPasteboard(name: .init("PithChecks"))
    board.clearContents()
    board.setString("a\nb", forType: .string)
    document.select(document.storage.length)
    _ = document.view.readSelection(from: board, type: .string)
    expect(document.storage.string, "if x:\r\none\r\na\r\nb", "pasted text takes the document's line endings")
    pump()

    document.setLineEnding(.lf)
    pump()
    expect(document.storage.string, "if x:\none\na\nb", "convert to LF")
    expect(document.lineEnding, .lf, "line ending after converting")
    document.undoManager!.undo()
    expect(document.storage.string, "if x:\r\none\r\na\r\nb", "undo conversion")
    expect(document.lineEnding, .crlf, "line ending after undo")
    document.finish()
}

// MARK: Characters that don't fit the encoding

do {
    let document = try open(Data([0x63, 0x61, 0x66, 0xE9]), name: "latin.txt")
    document.select(4)
    document.type("→")
    do { try document.checkAutosavingSafety(); check(false, "autosave should refuse") }
    catch { check(error.localizedDescription.contains("→"), "error names the character: \(error.localizedDescription)") }
    document.setEncoding(.utf8)
    check((try? document.checkAutosavingSafety()) != nil, "autosave is fine as UTF-8")
    check(saveSync(document) == nil, "saves as UTF-8")
    expect(try String(contentsOf: document.fileURL!, encoding: .utf8), "café→", "converted file")
    document.finish()
}

// MARK: Changes made by another app

do {
    let document = try open("before\n", name: "watched.txt")
    pump(0.1)
    try Data("after\n".utf8).write(to: document.fileURL!)
    try FileManager.default.setAttributes([.modificationDate: Date(timeIntervalSinceNow: 5)], ofItemAtPath: document.fileURL!.path)
    document.reloadIfChangedOnDisk()
    expect(document.storage.string, "after\n", "follows outside changes")
    document.type("mine ")
    try Data("theirs\n".utf8).write(to: document.fileURL!)
    document.reloadIfChangedOnDisk()
    check(document.storage.string.contains("mine"), "never discards edits")
    document.finish()
}

do {   // the same, but noticed by the system rather than by calling the method
    let document = try open("one\n", name: "presented.txt")
    NSDocumentController.shared.addDocument(document)
    pump(1.1)
    try Data("two\n".utf8).write(to: document.fileURL!, options: .atomic)
    let end = Date(timeIntervalSinceNow: 5)
    while document.storage.string != "two\n", Date() < end { pump(0.1) }
    expect(document.storage.string, "two\n", "outside change arrives by itself")
    document.finish()
}

// MARK: Autosave

do {
    let document = try open("draft\n", name: "autosave.txt")
    document.select(5)
    document.type(" two")
    check(document.hasUnautosavedChanges, "edit marks the document")
    var finished = false
    document.autosave(withImplicitCancellability: false) { error in check(error == nil, "autosave: \(String(describing: error))"); finished = true }
    let end = Date(timeIntervalSinceNow: 5)
    while !finished, Date() < end { pump() }
    expect(try String(contentsOf: document.fileURL!, encoding: .utf8), "draft two\n", "autosaved to the file itself")
    document.finish()
}

// MARK: Files, encodings and saving

do {   // every encoding macOS converts keeps its bytes once chosen
    let sample = "name\tcafé\r\nlong enough to recognise\rmixed\n"
    let plain = "name\tcafe\r\nlong enough to recognise\rmixed\n"
    var tried = 0
    for encoding in TextEncoding.allCases where encoding.group != "Unicode" && ![.windows1252, .latin1, .macRoman].contains(encoding) {
        guard let data = encoding.encode(sample) ?? encoding.encode(plain) else { continue }
        let document = try open(data, name: "legacy-\(encoding.rawValue).txt")
        if document.encoding != encoding {
            let item = NSMenuItem(title: encoding.label, action: #selector(Document.reopenWithEncoding), keyEquivalent: "")
            item.representedObject = encoding.rawValue
            document.reopenWithEncoding(item)
            pump()
        }
        expect(document.encoding, encoding, "reopened as \(encoding.label)")
        check(document.storage.string == sample || document.storage.string == plain, "\(encoding.label) text: \(document.storage.string.debugDescription)")
        check(saveSync(document) == nil, "\(encoding.label) saves")
        expect(try Data(contentsOf: document.fileURL!), data, "unedited \(encoding.label) file")
        document.finish()
        tried += 1
    }
    check(tried > 40, "legacy encodings tried: \(tried)")

    let items = FormatMenu.encodingItems()
    func leaves(_ items: [NSMenuItem]) -> Int {
        items.reduce(0) { $0 + ($1.submenu.map { leaves($0.items) } ?? ($1.action == #selector(Document.convertEncoding) ? 1 : 0)) }
    }
    expect(leaves(items), TextEncoding.allCases.count, "every encoding is in Convert To")
    check(items.filter { $0.submenu != nil }.count > 5, "regions are grouped into submenus")
}

do {   // settings written in the file
    let text = "# -*- tab-width: 8; indent-tabs-mode: t; mode: python -*-\nif x:\n\tpass\n"
    let document = try open(text, name: "vars.txt")
    expect(document.view.tabWidth, 8, "tab-width from the file")
    expect(document.view.insertsSpaces, false, "indent-tabs-mode from the file")
    expect(document.syntax, .python, "mode from the file")
    document.finish()
    UserDefaults.standard.set(false, forKey: EditorSettings.Key.fileVariables)
    let ignored = try open(text, name: "vars-off.txt")
    expect(ignored.view.tabWidth, EditorSettings.current.tabWidth, "file variables can be turned off")
    expect(ignored.syntax, .plain, "mode ignored when off")
    ignored.finish()
    UserDefaults.standard.removeObject(forKey: EditorSettings.Key.fileVariables)
}

do {   // new documents and the autosave switch
    UserDefaults.standard.set(TextEncoding.utf16LE.rawValue, forKey: EditorSettings.Key.newEncoding)
    UserDefaults.standard.set(LineEnding.crlf.rawValue, forKey: EditorSettings.Key.newLineEnding)
    let blank = Document()
    expect(blank.encoding, .utf16LE, "new document encoding")
    expect(blank.lineEnding, .crlf, "new document line endings")
    UserDefaults.standard.removeObject(forKey: EditorSettings.Key.newEncoding)
    UserDefaults.standard.removeObject(forKey: EditorSettings.Key.newLineEnding)
    expect(Document().encoding, .utf8, "default encoding")
    check(Document.autosavesInPlace, "autosave on by default")
    UserDefaults.standard.set(false, forKey: EditorSettings.Key.autosave)
    check(!Document.autosavesInPlace, "autosave can be turned off")
    UserDefaults.standard.removeObject(forKey: EditorSettings.Key.autosave)
}

do {   // tidying on ⌘S only
    UserDefaults.standard.set(true, forKey: EditorSettings.Key.trimOnSave)
    UserDefaults.standard.set(true, forKey: EditorSettings.Key.fixEndingsOnSave)
    let document = try open("one  \r\ntwo\t\nthree   \r\n", name: "tidy.txt")
    document.select(3)
    document.type("!")
    var finished = false
    document.autosave(withImplicitCancellability: false) { _ in finished = true }
    var end = Date(timeIntervalSinceNow: 5)
    while !finished, Date() < end { pump() }
    expect(document.storage.string, "one!  \r\ntwo\t\nthree   \r\n", "autosave leaves the text alone")
    document.select(9)   // after the t of "two"
    document.save(nil)
    end = Date(timeIntervalSinceNow: 5)
    while document.isDocumentEdited, Date() < end { pump() }
    expect(document.storage.string, "one!\r\ntwo\r\nthree\r\n", "⌘S trims and makes endings consistent")
    expect(try String(contentsOf: document.fileURL!, encoding: .utf8), "one!\r\ntwo\r\nthree\r\n", "tidied file on disk")
    expect(document.view.selectedRange().location, 7, "insertion point stays in place")
    document.undoManager!.undo()
    expect(document.storage.string, "one!  \r\ntwo\t\nthree   \r\n", "one undo reverses the tidying")
    document.finish()
    UserDefaults.standard.removeObject(forKey: EditorSettings.Key.trimOnSave)
    UserDefaults.standard.removeObject(forKey: EditorSettings.Key.fixEndingsOnSave)
}

do {   // when another app changes the file: keep, or ask
    UserDefaults.standard.set("ignore", forKey: EditorSettings.Key.fileChanged)
    let document = try open("before\n", name: "kept.txt")
    try Data("after\n".utf8).write(to: document.fileURL!)
    try FileManager.default.setAttributes([.modificationDate: Date(timeIntervalSinceNow: 5)], ofItemAtPath: document.fileURL!.path)
    document.reloadIfChangedOnDisk()
    expect(document.storage.string, "before\n", "keeps its version when set to")

    UserDefaults.standard.set("ask", forKey: EditorSettings.Key.fileChanged)
    try FileManager.default.setAttributes([.modificationDate: Date(timeIntervalSinceNow: 10)], ofItemAtPath: document.fileURL!.path)
    document.reloadIfChangedOnDisk()
    pump()
    if let sheet = document.window.attachedSheet {
        document.window.endSheet(sheet, returnCode: .alertSecondButtonReturn)
        pump()
        expect(document.storage.string, "before\n", "Keep This Version")
        document.reloadIfChangedOnDisk()
        pump()
        check(document.window.attachedSheet == nil, "doesn't ask twice about the same change")
        try FileManager.default.setAttributes([.modificationDate: Date(timeIntervalSinceNow: 15)], ofItemAtPath: document.fileURL!.path)
        document.reloadIfChangedOnDisk()
        pump()
        if let again = document.window.attachedSheet { document.window.endSheet(again, returnCode: .alertFirstButtonReturn) }
        pump()
        expect(document.storage.string, "after\n", "Reload")
    } else {
        check(false, "asks before reloading")
    }
    document.finish()
    UserDefaults.standard.removeObject(forKey: EditorSettings.Key.fileChanged)
}

do {   // .LOG files
    let document = try open(".LOG\nfirst entry\n", name: "diary.txt")
    pump()
    let lines = document.storage.string.split(separator: "\n", omittingEmptySubsequences: false)
    expect(lines.count, 4, "a date line was added: \(document.storage.string.debugDescription)")
    check(lines.count == 4 && lines[2].contains(String(Calendar.current.component(.year, from: Date()))), "line holds the date")
    expect(document.view.selectedRange().location, document.storage.length, "ready to type the next entry")
    document.finish()
    let plain = try open("Not a log\n", name: "notlog.txt")
    expect(plain.storage.string, "Not a log\n", "other files are left alone")
    plain.finish()
}

do {   // read only, favourites, open with
    let document = try open("text\n", name: "locked.txt")
    NSDocumentController.shared.addDocument(document)
    document.toggleReadOnly(nil)
    pump()
    check(!document.view.isEditable, "read only stops typing")
    expect(document.window.subtitle, "Read Only", "window says read only")
    let upper = TextCommand.uppercase.menuItem()
    check(!document.view.validateMenuItem(upper), "text commands disabled when read only")
    document.toggleReadOnly(nil)
    pump()
    check(document.view.isEditable, "editable again")
    expect(document.window.subtitle, "", "subtitle cleared")

    let url = document.fileURL!
    Favourites.toggle(url)
    check(Favourites.contains(url), "added to favourites")
    let favourites = NSMenu(title: "Favourites")
    delegate.menuNeedsUpdate(favourites)
    check(favourites.items.contains { ($0.representedObject as? URL) == url }, "favourite listed in the menu")
    Favourites.toggle(url)
    check(!Favourites.contains(url), "removed from favourites")

    let openWith = NSMenu(title: "Open With")
    delegate.fillOpenWith(openWith, for: url)
    check(openWith.items.contains { $0.representedObject is URL }, "apps listed in Open With: \(openWith.items.map(\.title))")
    check(openWith.items.last?.action == #selector(Document.openWithOtherApplication), "Other… at the end")
    document.finish()
}

// MARK: The pith command, as the app sees it

do {
    func opened(_ url: URL) -> Document? {
        let end = Date(timeIntervalSinceNow: 5)
        while Date() < end {
            if let d = NSDocumentController.shared.documents.first(where: { $0.fileURL?.standardizedFileURL == url.standardizedFileURL }) as? Document { return d }
            pump()
        }
        return nil
    }
    var closed = [String]()
    let observer = DistributedNotificationCenter.default().addObserver(forName: .init(OpenRequest.closedNotification), object: nil, queue: .main) {
        if let token = $0.object as? String { closed.append(token) }
    }

    let url = folder.appendingPathComponent("cli.txt")
    try Data("one\r\ntwo three\r\nfour TODO here\r\n".utf8).write(to: url)
    var request = OpenRequest()
    request.files = [.init(path: url.path, line: 2, column: 5)]
    request.syntax = Syntax.python.rawValue
    request.lineEnding = LineEnding.lf.rawValue
    request.waitToken = "token-1"
    delegate.perform(request)
    if let document = opened(url) {
        pump(0.2)
        expect(document.syntax, .python, "--syntax")
        expect(document.storage.string, "one\ntwo three\nfour TODO here\n", "--lf converts")
        expect(document.view.selectedRange().location, 8, "line 2 column 5")
        var again = OpenRequest()
        again.files = [.init(path: url.path)]
        again.find = "TODO"
        delegate.perform(again)
        pump(0.2)
        expect(document.view.selectedRange(), NSRange(location: 19, length: 4), "--find selects the match in the open document")
        document.finish()
        let end = Date(timeIntervalSinceNow: 3)
        while !closed.contains("token-1"), Date() < end { pump(0.05) }
        check(closed.contains("token-1"), "closing announces the wait token")
    } else {
        check(false, "pith opens an existing file")
    }

    let fresh = folder.appendingPathComponent("fresh/new file.md")
    try FileManager.default.createDirectory(at: fresh.deletingLastPathComponent(), withIntermediateDirectories: true)
    var create = OpenRequest()
    create.files = [.init(path: fresh.path)]
    create.encoding = TextEncoding.utf16LE.rawValue
    delegate.perform(create)
    if let document = opened(fresh) {
        check(!FileManager.default.fileExists(atPath: fresh.path), "nothing written before saving")
        expect(document.syntax, .markdown, "language from the new file's name")
        expect(document.encoding, .utf16LE, "--encoding for a new file")
        document.type("# Hello\n")
        check(saveSync(document) == nil, "new file saves")
        expect(TextEncoding.utf16LE.decode(try Data(contentsOf: fresh)), "# Hello\n", "new file created on save")
        document.finish()
    } else {
        check(false, "pith opens a file that doesn't exist yet")
    }

    let before = Set(NSDocumentController.shared.documents.map(ObjectIdentifier.init))
    var piped = OpenRequest()
    piped.text = "from a pipe\n"
    delegate.perform(piped)
    pump()
    let added = NSDocumentController.shared.documents.filter { !before.contains(ObjectIdentifier($0)) }
    if let document = added.first as? Document, added.count == 1 {
        expect(document.storage.string, "from a pipe\n", "piped text in a new document")
        check(document.fileURL == nil && document.isDocumentEdited, "untitled and unsaved")
        document.finish()
    } else {
        check(false, "piped text opens one document, got \(added.count)")
    }

    // A plain open from the Finder still works.
    let finderFile = folder.appendingPathComponent("finder.txt")
    try Data("hi\n".utf8).write(to: finderFile)
    let event = NSAppleEventDescriptor(eventClass: AEEventClass(kCoreEventClass), eventID: AEEventID(kAEOpenDocuments), targetDescriptor: nil,
                                       returnID: AEReturnID(kAutoGenerateReturnID), transactionID: AETransactionID(kAnyTransactionID))
    let list = NSAppleEventDescriptor.list()
    list.insert(NSAppleEventDescriptor(fileURL: finderFile), at: 0)
    event.setParam(list, forKeyword: keyDirectObject)
    delegate.handleOpenDocuments(event, withReply: NSAppleEventDescriptor.null())
    if let document = opened(finderFile) { expect(document.storage.string, "hi\n", "Finder open"); document.finish() }
    else { check(false, "Finder open") }
    DistributedNotificationCenter.default().removeObserver(observer)
}

// MARK: Column selection with Option-drag

do {
    let document = try open("abcdef\nghijkl\nmnopqr\n", name: "columns.txt")
    let view = document.view, window = document.window
    func point(_ offset: Int) -> NSPoint {
        let rect = window.convertFromScreen(view.firstRect(forCharacterRange: NSRange(location: offset, length: 0), actualRange: nil))
        return NSPoint(x: rect.minX + 1, y: rect.midY)
    }
    func event(_ type: NSEvent.EventType, _ at: NSPoint) -> NSEvent {
        NSEvent.mouseEvent(with: type, location: at, modifierFlags: .option, timestamp: ProcessInfo.processInfo.systemUptime,
                           windowNumber: window.windowNumber, context: nil, eventNumber: 0, clickCount: 1, pressure: 1)!
    }
    app.postEvent(event(.leftMouseDragged, point(17)), atStart: false)
    app.postEvent(event(.leftMouseUp, point(17)), atStart: false)
    view.mouseDown(with: event(.leftMouseDown, point(1)))
    pump()
    expect(view.selectedRanges.map(\.rangeValue), [NSRange(location: 1, length: 2), NSRange(location: 8, length: 2), NSRange(location: 15, length: 2)], "column selection")
    document.finish()
}

// MARK: Text commands

do {
    let document = try open("abc\ndef\nghi\n", name: "commands.py")
    let view = document.view, undo = document.undoManager!
    func undoAll() { pump(); while undo.canUndo { undo.undo() } }

    view.setSelectedRanges([NSRange(location: 1, length: 1), NSRange(location: 5, length: 1), NSRange(location: 9, length: 1)].map { NSValue(range: $0) }, affinity: .downstream, stillSelecting: false)
    document.type("XY")
    expect(document.storage.string, "aXYc\ndXYf\ngXYi\n", "typing into a column selection")
    expect(view.editContext.selections, [3, 8, 13].map { NSRange(location: $0, length: 0) }, "a caret on each line after column typing")
    view.deleteBackward(nil)
    expect(document.storage.string, "aXc\ndXf\ngXi\n", "backspace on each line of a column")
    pump()
    undo.undo()
    expect(document.storage.string, "aXYc\ndXYf\ngXYi\n", "one undo per column edit")
    undoAll()

    document.select(1)
    view.perform(.moveDown)
    expect(document.storage.string, "def\nabc\nghi\n", "move line down")
    expect(view.selectedRange(), NSRange(location: 5, length: 0), "caret moves with the line")
    check(view.columnCarets.isEmpty, "moving the caret ends column typing")
    pump()
    view.perform(.duplicateLine)
    expect(document.storage.string, "def\nabc\nabc\nghi\n", "duplicate line")
    pump()
    expect(undo.undoActionName, "Duplicate Line", "undo names the command")
    undo.undo()
    expect(document.storage.string, "def\nabc\nghi\n", "duplicate undoes in one step")
    undo.undo()
    expect(document.storage.string, "abc\ndef\nghi\n", "move undoes in one step")

    document.select(0, 7)
    view.perform(.toggleComment)
    expect(document.storage.string, "# abc\n# def\nghi\n", "comment uses the language's token")
    view.perform(.toggleComment)
    expect(document.storage.string, "abc\ndef\nghi\n", "and toggles back")
    view.perform(.uppercase)
    expect(document.storage.string, "ABC\nDEF\nghi\n", "uppercase the selection")
    undoAll()

    document.select(4)
    document.type("  x ")
    document.select(7)
    view.perform(.selectWordOrLine)
    expect(view.selectedRange(), NSRange(location: 6, length: 1), "first press selects the word")
    view.perform(.selectWordOrLine)
    expect(view.selectedRange(), NSRange(location: 6, length: 5), "second press selects the line, less its indent")
    undoAll()

    let pasteboard = NSPasteboard.general
    let saved = pasteboard.string(forType: .string)
    view.perform(.copyAll)
    expect(pasteboard.string(forType: .string), "abc\ndef\nghi\n", "copy all")
    document.select(0, 3)
    view.perform(.copyAdd)
    expect(pasteboard.string(forType: .string), "abc\ndef\nghi\n\n\nabc", "copy add appends after a blank line")
    pasteboard.clearContents()
    pasteboard.setString("Z", forType: .string)
    document.select(4, 3)
    view.perform(.swapClipboard)
    expect(document.storage.string, "abc\nZ\nghi\n", "swap puts the clipboard in")
    expect(pasteboard.string(forType: .string), "def", "and the selection on the clipboard")
    pasteboard.clearContents()
    if let saved { pasteboard.setString(saved, forType: .string) }

    let item = TextCommand.deleteLine.menuItem()
    check(view.validateMenuItem(item), "editing commands work in an editable view")
    view.isEditable = false
    check(!view.validateMenuItem(item), "and are off in a read-only one")
    check(view.validateMenuItem(TextCommand.copyLine.menuItem()), "copying still works when read-only")
    view.isEditable = true
    document.finish()
}

do {
    let document = try open("<p>\n", name: "tags.html")
    document.select(3)
    document.view.insertNewline(nil)
    "<div class=\"a\">".forEach { document.type(String($0)) }
    expect(document.storage.string, "<p>\n<div class=\"a\"></div>\n", "typing > closes the tag")
    expect(document.view.selectedRange(), NSRange(location: 19, length: 0), "caret stays inside the tag")
    "<br>".forEach { document.type(String($0)) }
    expect(document.storage.string, "<p>\n<div class=\"a\"><br></div>\n", "empty elements aren't closed")
    expect([EditorTextView.tagPair("a href=\"x\"").0, EditorTextView.tagPair("a href=\"x\"").1], ["<a href=\"x\">", "</a>"], "insert tag works out the closing tag")
    document.finish()
}

// MARK: Find and replace

FindState.pasteboard = NSPasteboard(name: .init("PithChecksFind"))
do {
    let document = try open("cat bat\ncatalog (rat)\n", name: "find.txt")
    let view = document.view, finder = document.editor!.finder!, bar = finder.bar
    func waitForCount() { let end = Date(timeIntervalSinceNow: 2); repeat { pump(0.05) } while bar.count.stringValue.isEmpty && Date() < end; pump(0.1) }
    func set(_ key: String, _ on: Bool) { UserDefaults.standard.set(on, forKey: key) }

    document.select(0)
    document.editor!.showFind(nil)
    check(finder.isVisible, "find bar shows")
    check(document.window.firstResponder === bar.searchField.currentEditor(), "and takes the keyboard")
    bar.searchField.stringValue = "cat"
    bar.controlTextDidChange(Notification(name: NSControl.textDidChangeNotification, object: bar.searchField))
    waitForCount()
    expect(view.selectedRange(), NSRange(location: 0, length: 3), "typing finds the first match")
    expect(view.matchRanges, [NSRange(location: 0, length: 3), NSRange(location: 8, length: 3)], "matches are highlighted")
    expect(bar.count.stringValue, "1 of 2", "count shows the position")
    document.editor!.findNext(nil)
    expect(view.selectedRange(), NSRange(location: 8, length: 3), "find next")
    document.editor!.findNext(nil)
    expect(view.selectedRange(), NSRange(location: 0, length: 3), "find next wraps around")
    set(FindState.Key.noWrap, true)
    document.editor!.findPrevious(nil)
    expect(view.selectedRange(), NSRange(location: 0, length: 3), "with wrapping off, nothing before the first")
    set(FindState.Key.noWrap, false)

    set(FindState.Key.wholeWord, true)
    finder.recount()
    waitForCount()
    expect(view.matchRanges, [NSRange(location: 0, length: 3)], "whole words skip catalog")
    set(FindState.Key.wholeWord, false)

    set(FindState.Key.regex, true)
    FindState.text = "([bcr])at"
    FindState.replacement = "\\1og"
    document.select(0)
    expect(finder.replaceAll(inSelection: false), 4, "regex replace all count")
    expect(document.storage.string, "cog bog\ncogalog (rog)\n", "groups in the replacement")
    pump()
    document.undoManager!.undo()
    expect(document.storage.string, "cat bat\ncatalog (rat)\n", "replace all undoes in one step")
    document.select(0, 7)
    expect(finder.replaceAll(inSelection: true), 2, "replace in selection")
    expect(document.storage.string, "cog bog\ncatalog (rat)\n", "only the selection changes")
    expect(view.selectedRange(), NSRange(location: 0, length: 7), "and stays selected")

    FindState.text = "(unclosed"
    finder.recount()
    pump()
    expect(bar.count.stringValue, "Invalid pattern", "bad patterns are reported")
    set(FindState.Key.regex, false)

    FindState.text = "cog"
    FindState.replacement = "dog"
    document.select(0, 3)
    document.editor!.replaceAndFind(nil)
    expect(document.storage.string, "dog bog\ncatalog (rat)\n", "replace the current match")
    document.select(0, 3)
    document.editor!.useSelectionForFind(nil)
    expect(FindState.text, "dog", "use selection for find")

    document.editor!.hideFind(nil)
    check(!finder.isVisible, "find bar hides")
    expect(view.matchRanges, [], "and its highlights go")
    check(document.window.firstResponder === view, "the text gets the keyboard back")

    document.select(17)
    pump()
    expect(view.braceRanges, [NSRange(location: 16, length: 1), NSRange(location: 20, length: 1)], "brackets next to the caret are paired")
    document.select(3)
    pump()
    expect(view.braceRanges, [], "no brackets, no highlight")
    document.finish()
}

// MARK: Languages

do {
    let rust = try open("fn main() {}\n", name: "main.rs")
    expect(rust.syntax, .rust, "Rust detected")
    rust.select(0)
    rust.view.perform(.toggleComment)
    expect(rust.storage.string, "// fn main() {}\n", "Rust comments")
    rust.finish()
    let sql = try open("select 1\n", name: "q.sql")
    sql.view.perform(.toggleComment)
    expect(sql.storage.string, "-- select 1\n", "SQL comments")
    sql.finish()

    let inc = try open("<?php echo 1;\n", name: "header.inc")
    expect(inc.syntax, .php, "PHP found from the first line")
    inc.finish()
    let other = try open("plain words\n", name: "other.inc")
    expect(other.syntax, .plain, "no override yet")
    let item = NSMenuItem(title: "", action: #selector(Document.chooseSyntax), keyEquivalent: "")
    item.representedObject = Syntax.php.rawValue
    other.chooseSyntax(item)
    other.rememberSyntaxForExtension(nil)
    other.finish()
    let again = try open("plain words\n", name: "again.inc")
    expect(again.syntax, .php, "the chosen syntax sticks to the extension")
    again.rememberSyntaxForExtension(nil)
    again.finish()
    let after = try open("plain words\n", name: "after.inc")
    expect(after.syntax, .plain, "and can be untied")
    after.finish()
}

// MARK: Colours, guides and titles

do {
    func contrast(_ a: NSColor, _ b: NSColor) -> Double {
        func luminance(_ c: NSColor) -> Double {
            let c = c.usingColorSpace(.sRGB)!
            func channel(_ v: CGFloat) -> Double { let v = Double(v); return v <= 0.03928 ? v / 12.92 : pow((v + 0.055) / 1.055, 2.4) }
            return 0.2126 * channel(c.redComponent) + 0.7152 * channel(c.greenComponent) + 0.0722 * channel(c.blueComponent)
        }
        let (x, y) = (luminance(a), luminance(b))
        return (max(x, y) + 0.05) / (min(x, y) + 0.05)
    }
    for color in ThemeColor.allCases where color.isForeground {
        for dark in [false, true] {
            let fg = Theme.nsColor(color.defaults.0), bg = Theme.nsColor(ThemeColor.background.defaults.0)
            let pair = dark ? (Theme.nsColor(color.defaults.1), Theme.nsColor(ThemeColor.background.defaults.1)) : (fg, bg)
            let ratio = contrast(pair.0, pair.1)
            check(ratio >= 4.5, "\(color.label) in \(dark ? "dark" : "light") has contrast \(String(format: "%.2f", ratio)), under 4.5")
            // The current line number has its own colour, so line numbers never sit on the highlight.
            guard color != .gutterText else { continue }
            let onLine = contrast(pair.0, Theme.nsColor(dark ? ThemeColor.currentLine.defaults.1 : ThemeColor.currentLine.defaults.0))
            check(onLine >= 4.5, "\(color.label) on the current line in \(dark ? "dark" : "light"): \(String(format: "%.2f", onLine))")
        }
    }

    Theme.set(.keyword, dark: true, to: 0x123456)
    expect(Theme.value(.keyword, dark: true), 0x123456, "palette change sticks")
    expect(Theme.value(.keyword, dark: false), ThemeColor.keyword.defaults.light, "the other appearance is untouched")
    let exported = try Theme.export()
    Theme.reset()
    expect(Theme.value(.keyword, dark: true), ThemeColor.keyword.defaults.dark, "reset")
    check(!Theme.isCustomised, "nothing stored after a reset")
    try Theme.import(exported)
    expect(Theme.value(.keyword, dark: true), 0x123456, "import brings it back")
    check((try? Theme.import(Data("nonsense".utf8))) == nil, "bad files are refused")
    Theme.reset()

    let document = try open("short\n        " + String(repeating: "wrapped words ", count: 60) + "\n", name: "indent.txt")
    pump(0.2)
    var rows = [CGFloat]()
    document.view.textLayoutManager!.enumerateTextLayoutFragments(from: document.view.textLayoutManager!.documentRange.location, options: [.ensuresLayout]) { fragment in
        if fragment.textLineFragments.count > 1 { rows = fragment.textLineFragments.map { $0.typographicBounds.minX } }
        return rows.isEmpty
    }
    check(rows.count > 1, "the long line wraps")
    if rows.count > 1 { check(abs(rows[1] - 8 * document.view.columnWidth) < 1, "wrapped rows start under the text (\(rows[1]) against \(8 * document.view.columnWidth))") }
    UserDefaults.standard.set("none", forKey: EditorSettings.Key.wrapIndent)
    pump(0.3)
    rows = []
    document.view.textLayoutManager!.enumerateTextLayoutFragments(from: document.view.textLayoutManager!.documentRange.location, options: [.ensuresLayout]) { fragment in
        if fragment.textLineFragments.count > 1 { rows = fragment.textLineFragments.map { $0.typographicBounds.minX } }
        return rows.isEmpty
    }
    if rows.count > 1 { check(rows[1] < 1, "with no wrap indent, rows start at the edge (\(rows[1]))") }
    UserDefaults.standard.set("same", forKey: EditorSettings.Key.wrapIndent)

    UserDefaults.standard.set("path", forKey: EditorSettings.Key.titleStyle)
    pump(0.1)
    check(document.window.title.hasSuffix("/indent.txt"), "title shows the path: \(document.window.title)")
    UserDefaults.standard.set("name", forKey: EditorSettings.Key.titleStyle)
    pump(0.1)
    expect(document.window.title, "indent.txt", "title back to the name")

    UserDefaults.standard.set(true, forKey: EditorSettings.Key.alwaysOnTop)
    pump(0.1)
    expect(document.window.level, .floating, "keep on top")
    UserDefaults.standard.set(false, forKey: EditorSettings.Key.alwaysOnTop)
    pump(0.1)
    expect(document.window.level, .normal, "and off again")
    document.finish()
}

// MARK: Wrapping, tabs and accessibility

do {
    let document = try open(String(repeating: "wide ", count: 400) + "\nshort\n", name: "wide.txt")
    let wrapped = document.view.frame.width
    UserDefaults.standard.set(false, forKey: EditorSettings.Key.wrapLines)
    pump(0.2)
    check(document.view.frame.width > wrapped * 3, "unwrapped text gets wide (\(document.view.frame.width))")
    UserDefaults.standard.set(true, forKey: EditorSettings.Key.wrapLines)
    pump(0.2)
    expect(document.view.frame.width, wrapped, "wrapping again fits the window")
    UserDefaults.standard.set(false, forKey: EditorSettings.Key.lineNumbers)
    pump(0.1)
    check(!document.editor!.scrollView.rulersVisible, "line numbers hide")
    // Without a trackpad or mouse attached (as on CI machines), scroll bars are always shown.
    let scrollView = document.editor!.scrollView
    let scroller = scrollView.scrollerStyle == .legacy ? NSScroller.scrollerWidth(for: .regular, scrollerStyle: .legacy) : 0
    expect(document.view.frame.width, document.window.frame.width - scroller, "text uses the space line numbers left")
    UserDefaults.standard.set(true, forKey: EditorSettings.Key.lineNumbers)
    pump(0.1)
    expect(document.view.frame.width, wrapped, "and gives it back")
    document.window.setContentSize(NSSize(width: 600, height: 400))
    pump(0.1)
    expect(document.view.frame.width, 600 - (840 - wrapped), "text follows the window width")
    document.select(document.storage.length)
    document.type(String(repeating: "\n", count: 1200))
    expect(document.view.frame.width, 600 - scrollView.verticalRulerView!.ruleThickness - scroller, "text still fits after the line numbers widen")

    let second = try open("other", name: "second.txt")
    document.window.addTabbedWindow(second.window, ordered: .above)
    pump(0.1)
    expect(document.window.tabbedWindows?.count ?? 0, 2, "windows join as tabs")

    expect(document.view.accessibilityRole(), .textArea, "text area role")
    expect(document.view.accessibilityLabel(), "Document text", "text area label")
    for button in [document.editor!.statusBar.syntax, document.editor!.statusBar.encoding, document.editor!.statusBar.lineEnding] {
        check(!(button.accessibilityLabel() ?? "").isEmpty, "status menu has a label")
    }
    second.finish()
    document.finish()
}

// MARK: Menus

do {
    var seen = [String: String]()
    func walk(_ menu: NSMenu) {
        for item in menu.items {
            if !item.keyEquivalent.isEmpty {
                let shifted = item.keyEquivalent.lowercased() != item.keyEquivalent
                let key = "\(item.keyEquivalentModifierMask.union(shifted ? .shift : []).rawValue) \(item.keyEquivalent.lowercased())"
                check(seen[key] == nil, "shortcut used by both \(seen[key] ?? "") and \(item.title)")
                seen[key] = item.title
            }
            if let submenu = item.submenu { walk(submenu) }
        }
    }
    let menu = MainMenu.make(delegate)
    walk(menu)
    check(seen.count > 25, "menu shortcuts exist")
    var commands = Set<String>()
    func collect(_ menu: NSMenu) {
        for item in menu.items {
            if item.action == #selector(EditorTextView.performTextCommand(_:)), let raw = item.representedObject as? String { commands.insert(raw) }
            if let submenu = item.submenu { collect(submenu) }
        }
    }
    collect(menu)
    let missing = TextCommand.allCases.map(\.rawValue).filter { !commands.contains($0) }
    check(missing.isEmpty, "every text command is in a menu; missing \(missing)")
}

// MARK: Go to line and scrolling

do {
    let text = (1...50_000).map { "line \($0) " + String(repeating: "word ", count: $0 % 40) }.joined(separator: "\n")
    let document = try open(text, name: "long.txt")
    for target in [30_000, 100, 49_000, 2, 12_345] {
        document.editor!.scroll(toLine: target)
        pump()
        check(abs(document.topLine - target) <= 1, "scroll to line \(target) landed on \(document.topLine)")
    }
    document.editor!.go(to: "25000:3")
    pump()
    let index = document.editor!.highlighter.index
    expect(document.view.selectedRange().location, index.start(24_999) + 2, "go to 25000:3")
    check(document.editor!.scrollView.contentView.bounds.intersects(document.view.convert(document.window.convertFromScreen(
        document.view.firstRect(forCharacterRange: document.view.selectedRange(), actualRange: nil)), from: nil)), "target line is on screen")
    document.editor!.go(to: "999999")
    expect(index.line(at: document.view.selectedRange().location), 49_999, "past the end goes to the last line")
    check(!document.editor!.go(to: "abc"), "nonsense is refused")

    // The knob should move steadily with the line number.
    let scroller = document.editor!.scrollView.verticalScroller!
    var worst = 0.0
    for step in 0...50 {
        let line = step * 990
        document.editor!.scroll(toLine: line)
        pump(0.005)
        worst = max(worst, abs(scroller.doubleValue - Double(line) / 50_000))
    }
    check(worst < 0.01, "scroller strays by \(worst)")
    print(String(format: "  scroller strays from the true position by at most %.2f%%", worst * 100))
    check(document.view.textLayoutManager != nil, "still using TextKit 2")
    document.finish()
}

// MARK: Printing

do {
    let document = try open((1...300).map { "print(\($0))  # line" }.joined(separator: "\n"), name: "print.py")
    let pdf = folder.appendingPathComponent("out.pdf")
    let operation = try document.printOperation(withSettings: [.jobDisposition: NSPrintInfo.JobDisposition.save, .jobSavingURL: pdf])
    operation.showsPrintPanel = false
    operation.showsProgressPanel = false
    check(operation.run(), "print job ran")
    let pages = CGPDFDocument(pdf as CFURL)?.numberOfPages ?? 0
    check(pages > 3 && pages < 12, "300 lines printed on \(pages) pages")
    expect(operation.printInfo.dictionary()[NSPrintInfo.AttributeKey.headerAndFooter] as? Bool, true, "header and footer by default")

    UserDefaults.standard.set(20.0, forKey: EditorSettings.Key.printSize)
    UserDefaults.standard.set(false, forKey: EditorSettings.Key.printHeader)
    let big = folder.appendingPathComponent("big.pdf")
    let second = try document.printOperation(withSettings: [.jobDisposition: NSPrintInfo.JobDisposition.save, .jobSavingURL: big])
    second.showsPrintPanel = false
    second.showsProgressPanel = false
    check(second.run(), "second print job ran")
    let bigPages = CGPDFDocument(big as CFURL)?.numberOfPages ?? 0
    check(bigPages > pages, "larger print size takes more pages: \(bigPages) vs \(pages)")
    expect(second.printInfo.dictionary()[NSPrintInfo.AttributeKey.headerAndFooter] as? Bool, false, "header and footer can be turned off")
    UserDefaults.standard.removeObject(forKey: EditorSettings.Key.printSize)
    UserDefaults.standard.removeObject(forKey: EditorSettings.Key.printHeader)
    document.finish()
}

// MARK: Screenshots

var screenLocked: Bool {
    (CGSessionCopyCurrentDictionary() as? [String: Any])?["CGSSessionScreenIsLocked"] as? Bool ?? false
}

/// Window captures come back blank while the screen is locked, so pixel
/// checks are skipped then, and say so.
func capture(_ window: NSWindow) -> NSBitmapImageRep? {
    if screenLocked { print("  skipped a pixel check: the screen is locked"); return nil }
    pump(0.4)
    return CGWindowListCreateImage(.null, .optionIncludingWindow, CGWindowID(window.windowNumber), [.boundsIgnoreFraming]).map(NSBitmapImageRep.init)
}
func snapshot(_ window: NSWindow, _ name: String, in folder: URL) {
    guard let data = capture(window)?.representation(using: .png, properties: [:]) else { return check(false, "snapshot \(name)") }
    try? data.write(to: folder.appendingPathComponent(name + ".png"))
}

/// Counts distinct colours in part of the window, given in points from the top left.
func colours(_ image: NSBitmapImageRep, _ window: NSWindow, _ rect: NSRect) -> Int {
    let scale = Double(image.pixelsWide) / window.frame.width
    var seen = Set<Int>()
    for y in stride(from: Int(rect.minY * scale), to: Int(rect.maxY * scale), by: 1) {
        for x in stride(from: Int(rect.minX * scale), to: Int(rect.maxX * scale), by: 1) {
            guard let c = image.colorAt(x: x, y: y) else { continue }
            seen.insert(Int(c.redComponent * 255) << 16 | Int(c.greenComponent * 255) << 8 | Int(c.blueComponent * 255))
        }
    }
    return seen.count
}

/// Counts distinct clearly coloured (not grey) pixels, so font smoothing
/// on grey text doesn't count.
func vividColours(_ image: NSBitmapImageRep, _ window: NSWindow, _ rect: NSRect) -> Int {
    let scale = Double(image.pixelsWide) / window.frame.width
    var seen = Set<Int>()
    for y in stride(from: Int(rect.minY * scale), to: Int(rect.maxY * scale), by: 1) {
        for x in stride(from: Int(rect.minX * scale), to: Int(rect.maxX * scale), by: 1) {
            guard let c = image.colorAt(x: x, y: y)?.usingColorSpace(.deviceRGB),
                  c.saturationComponent > 0.35, c.brightnessComponent > 0.2 else { continue }
            seen.insert(Int(c.redComponent * 255) << 16 | Int(c.greenComponent * 255) << 8 | Int(c.blueComponent * 255))
        }
    }
    return seen.count
}

do {
    let plain = try open("let value = 42 // note\n", name: "pixels.txt")
    if let image = capture(plain.window) {
        check(colours(image, plain.window, NSRect(x: 4, y: 36, width: 36, height: 18)) > 4, "line number is drawn")
        let textRect = NSRect(x: 50, y: 36, width: 180, height: 18)
        check(colours(image, plain.window, textRect) > 4, "text is drawn")
        let grey = vividColours(image, plain.window, textRect)
        plain.finish()
        let code = try open("let value = 42 // note\n", name: "pixels.js")
        let vivid = capture(code.window).map { vividColours($0, code.window, textRect) } ?? 0
        check(vivid > grey + 10, "code is coloured (\(vivid) coloured shades against \(grey) in plain text)")
        code.finish()
    }
}

let arguments = CommandLine.arguments
if let i = arguments.firstIndex(of: "--snapshots"), i + 1 < arguments.count {
    let out = URL(fileURLWithPath: arguments[i + 1])
    try FileManager.default.createDirectory(at: out, withIntermediateDirectories: true)
    let html = """
    <!doctype html>
    <html lang="en">
    <head>
      <title>Pith &mdash; hello</title>
      <style>
        body { font: 16px/1.5 system-ui; color: #24262b; margin: 0 }
        a:hover { color: rebeccapurple !important }
      </style>
      <script>
        // Count the words in a piece of text
        const count = text => text.split(/\\s+/).length;
        console.log(`There are ${count("one two three")} words`);
      </script>
    </head>
    <body class="page">
      <!-- A comment that runs
           over two lines -->
      <h1 id="top">A small, quick editor</h1>
      <p>Plain text, kept plain. This paragraph is deliberately long so that it wraps onto a second row in the window.</p>
    </body>
    </html>

    """
    let python = "import sys\n\n@cache\ndef area(r: float) -> float:\n\t\"\"\"Area of a circle.\"\"\"\n\treturn 3.14159 * r ** 2  # close enough\n\nif __name__ == '__main__':\n    print(f'{area(2)}')\n"
    for name in ["light", "dark"] {
        UserDefaults.standard.set(name, forKey: EditorSettings.Key.appearance)
        let page = try open(html, name: "index.html")
        page.select((html as NSString).range(of: "<h1").location + 4)
        snapshot(page.window, "html-\(name)", in: out)
        page.finish()
        UserDefaults.standard.set(true, forKey: EditorSettings.Key.invisibles)
        let code = try open(python, name: "area.py")
        code.select(code.storage.length)
        snapshot(code.window, "python-invisibles-\(name)", in: out)
        FindState.text = "area"
        FindState.replacement = "size"
        code.select(0)
        code.editor!.showReplace(nil)
        code.editor!.findNext(nil)
        code.editor!.finder.recount()
        pump(0.3)
        snapshot(code.window, "find-\(name)", in: out)
        code.editor!.hideFind(nil)
        code.select(code.storage.string.utf16.count - 4)
        snapshot(code.window, "brackets-\(name)", in: out)
        for key in [EditorSettings.Key.indentGuides, EditorSettings.Key.lineEndingMarks, EditorSettings.Key.wrapMarks] { UserDefaults.standard.set(true, forKey: key) }
        UserDefaults.standard.set(false, forKey: EditorSettings.Key.invisibles)
        UserDefaults.standard.set("background", forKey: EditorSettings.Key.longLineMode)
        UserDefaults.standard.set(40, forKey: EditorSettings.Key.longLineColumn)
        code.window.setContentSize(NSSize(width: 560, height: 420))
        pump(0.3)
        snapshot(code.window, "guides-\(name)", in: out)
        for key in [EditorSettings.Key.indentGuides, EditorSettings.Key.lineEndingMarks, EditorSettings.Key.wrapMarks] { UserDefaults.standard.set(false, forKey: key) }
        UserDefaults.standard.set("off", forKey: EditorSettings.Key.longLineMode)
        code.finish()
        UserDefaults.standard.set(false, forKey: EditorSettings.Key.invisibles)
    }
    let markdown = "# Pith\n\nA *small*, **quick** editor with `code` and [links](https://example.com).\n\n- [x] Lists\n- Quotes:\n\n> Plain text, kept plain.\n\n```swift\nlet x = 1\n```\n"
    let rust = "#[derive(Debug)]\nstruct Point<'a> { name: &'a str, x: f64 }\n\nfn main() {\n    let p = Point { name: \"origin\", x: 0.0 };\n    println!(\"{:?} {}\", p, 'c'); // done\n}\n"
    for name in ["light", "dark"] {
        UserDefaults.standard.set(name, forKey: EditorSettings.Key.appearance)
        for (file, text) in [("README.md", markdown), ("main.rs", rust)] {
            let doc = try open(text, name: file)
            snapshot(doc.window, "\((file as NSString).pathExtension)-\(name)", in: out)
            doc.finish()
        }
    }
    UserDefaults.standard.set("light", forKey: EditorSettings.Key.appearance)
    delegate.showSettings(nil)
    if let window = app.windows.first(where: { $0.title == "Settings" }) { snapshot(window, "settings", in: out); window.close() }
    else { check(false, "settings window opens") }
    for (tab, name) in [(1, "editing"), (2, "view"), (3, "files"), (4, "colours")] {
        let window = NSWindow(contentViewController: NSHostingController(rootView: SettingsView(tab: tab)))
        window.orderFrontRegardless()
        snapshot(window, "settings-\(name)", in: out)
        window.close()
    }
    UserDefaults.standard.set("system", forKey: EditorSettings.Key.appearance)
}

// MARK: Speed

func milliseconds(_ body: () throws -> Void) rethrows -> Double {
    let start = DispatchTime.now()
    try autoreleasepool { try body() }
    return Double(DispatchTime.now().uptimeNanoseconds - start.uptimeNanoseconds) / 1e6
}
if let i = arguments.firstIndex(of: "--speed") {
    for path in arguments[(i + 1)...] where !path.hasPrefix("--") && FileManager.default.fileExists(atPath: path) {
        func show(_ name: String, _ samples: [Double]) {
            let sorted = samples.sorted()
            print(String(format: "  %-22@ typical %7.2f   95%% under %7.2f   worst %7.2f ms", name as NSString,
                         sorted[sorted.count / 2], sorted[Int(Double(sorted.count - 1) * 0.95)], sorted.last!))
        }
        func flush(_ d: Document) { d.window.layoutIfNeeded(); d.window.displayIfNeeded(); CATransaction.flush() }
        print((path as NSString).lastPathComponent)
        var document: Document!
        let opened = try milliseconds {
            document = try Document(contentsOf: URL(fileURLWithPath: path), ofType: "public.plain-text")
            document.makeWindowControllers()
            document.window.orderFrontRegardless()
            flush(document)
        }
        print(String(format: "  open to first text     %.0f ms", opened))
        let clip = document.editor!.scrollView.contentView
        var samples = [Double]()
        for _ in 0..<120 {
            samples.append(milliseconds {
                clip.scroll(to: NSPoint(x: 0, y: clip.bounds.minY + 500)); document.editor!.scrollView.reflectScrolledClipView(clip); flush(document)
            })
            pump(0.001)
        }
        show("scroll by a page", samples)
        pump(0.5)      // a person pauses before typing too
        for (name, place) in [("start", 0.0005), ("middle", 0.5), ("end", 0.9995)] {
            let line = Int(Double(document.editor!.highlighter.index.count) * place)
            print(String(format: "  jump to %@ %.0f ms", name as NSString, milliseconds { document.editor!.go(to: String(line + 1)); flush(document) }))
            samples = []
            pump(0.5)
            for k in 0..<80 {
                samples.append(milliseconds { k % 10 == 9 ? document.view.insertNewline(nil) : document.view.insertText("x", replacementRange: NSRange(location: NSNotFound, length: 0)); flush(document) })
                pump(0.001)
            }
            show("type at the \(name)", samples)
        }
        document.finish()
    }
}

try? FileManager.default.removeItem(at: folder)
print(failures == 0 ? "All \(passes) checks passed." : "\(failures) failed, \(passes) passed.")
exit(failures == 0 ? 0 : 1)
