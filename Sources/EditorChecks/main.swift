import AppKit
import NotepadCore
@testable import NotepadUI

// Drives real editor windows. Run with:
//   swift run EditorChecks [--speed file ...] [--snapshots folder]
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
// Settings used here must not touch the user's own.
UserDefaults.standard.removePersistentDomain(forName: ProcessInfo.processInfo.processName)
let delegate = AppDelegate()
app.delegate = delegate
app.finishLaunching()
setvbuf(stdout, nil, _IONBF, 0)

let folder = FileManager.default.temporaryDirectory.appendingPathComponent("NotepadChecks-\(ProcessInfo.processInfo.processIdentifier)")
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

func saveSync(_ document: Document, _ operation: NSDocument.SaveOperationType = .saveOperation) -> Error? {
    var result: Error?, done = false
    document.save(to: document.fileURL!, ofType: document.fileType!, for: operation) { result = $0; done = true }
    let end = Date(timeIntervalSinceNow: 10)
    while !done, Date() < end { pump() }
    check(done, "save finished")
    return result
}

// MARK: Files keep their bytes

for encoding in TextEncoding.allCases {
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

    let board = NSPasteboard(name: .init("NotepadChecks"))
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
    document.finish()
}

// MARK: Screenshots

func capture(_ window: NSWindow) -> NSBitmapImageRep? {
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

do {
    let plain = try open("let value = 42 // note\n", name: "pixels.txt")
    if let image = capture(plain.window) {
        check(colours(image, plain.window, NSRect(x: 4, y: 36, width: 36, height: 18)) > 4, "line number is drawn")
        let grey = colours(image, plain.window, NSRect(x: 50, y: 36, width: 180, height: 18))
        check(grey > 4, "text is drawn")
        plain.finish()
        let code = try open("let value = 42 // note\n", name: "pixels.js")
        let vivid = capture(code.window).map { colours($0, code.window, NSRect(x: 50, y: 36, width: 180, height: 18)) } ?? 0
        check(vivid > grey * 2, "code is coloured (\(vivid) colours against \(grey))")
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
      <title>Notepad &mdash; hello</title>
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
        code.select(12, 60)
        let item = NSMenuItem()
        item.tag = NSTextFinder.Action.showReplaceInterface.rawValue
        code.view.performFindPanelAction(item)
        snapshot(code.window, "find-\(name)", in: out)
        code.finish()
        UserDefaults.standard.set(false, forKey: EditorSettings.Key.invisibles)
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
