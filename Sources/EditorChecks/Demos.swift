import AppKit
import PithCore
@testable import PithUI

// Records the short demos used by the README and the website: real Pith
// windows driven by script, captured frame by frame, with a label naming
// the keys pressed. Scripts/make-demos.sh turns the frames into GIFs and videos.
//   swift run -c release EditorChecks --demos folder

/// The frames of one demo, written as PNGs with an ffmpeg concat list.
final class Recorder {
    let window: NSWindow
    let folder: URL
    private var list = ""
    private var count = 0
    private var last: String?
    /// The keys and words shown in the label, if any.
    var label: (keys: String, words: String)?
    /// Dark windows get a light label, so it stands out from the text.
    var dark = false

    init(_ window: NSWindow, _ folder: URL) throws {
        self.window = window
        self.folder = folder
        try? FileManager.default.removeItem(at: folder)
        try FileManager.default.createDirectory(at: folder, withIntermediateDirectories: true)
    }

    /// Captures the window as it is now and shows it for the given time.
    func hold(_ milliseconds: Int) {
        // If another app took the focus, the window would be captured greyed out.
        for _ in 0..<20 where !(NSApp.isActive && window.isKeyWindow) {
            NSApp.activate(ignoringOtherApps: true)
            window.makeKeyAndOrderFront(nil)
            pump(0.15)
        }
        check(NSApp.isActive && window.isKeyWindow, "demo window is active for every frame")
        window.displayIfNeeded()
        pump(0.03)
        guard let image = CGWindowListCreateImage(.null, .optionIncludingWindow, CGWindowID(window.windowNumber), [.boundsIgnoreFraming, .bestResolution]) else {
            return check(false, "demo frame captured")
        }
        let rep = NSBitmapImageRep(cgImage: image)
        if let label { draw(label, on: rep) }
        count += 1
        let name = String(format: "%04d.png", count)
        try? rep.representation(using: .png, properties: [:])?.write(to: folder.appendingPathComponent(name))
        list += "file '\(name)'\nduration \(Double(milliseconds) / 1000)\n"
        last = name
    }

    func finish() {
        // ffmpeg's concat list ignores the last duration unless the file is listed again.
        if let last { list += "file '\(last)'\n" }
        try? list.write(to: folder.appendingPathComponent("frames.txt"), atomically: true, encoding: .utf8)
    }

    /// A dark pill near the bottom of the window: the keys, then what they did.
    private func draw(_ label: (keys: String, words: String), on rep: NSBitmapImageRep) {
        let scale = Double(rep.pixelsWide) / window.frame.width
        NSGraphicsContext.saveGraphicsState()
        NSGraphicsContext.current = NSGraphicsContext(bitmapImageRep: rep)
        let keys = NSAttributedString(string: label.keys, attributes: [
            .font: NSFont.systemFont(ofSize: 15 * scale, weight: .semibold), .foregroundColor: dark ? NSColor.black : NSColor.white])
        let words = NSAttributedString(string: label.words, attributes: [
            .font: NSFont.systemFont(ofSize: 15 * scale, weight: .regular), .foregroundColor: NSColor(white: dark ? 0 : 1, alpha: 0.82)])
        let gap = label.keys.isEmpty ? 0 : 10 * scale
        let width = keys.size().width + gap + words.size().width + 32 * scale
        let height = 36 * scale
        // Bitmap contexts draw from the bottom left; the status bar is 22 points tall.
        let pill = NSRect(x: (Double(rep.pixelsWide) - width) / 2, y: 34 * scale, width: width, height: height)
        (dark ? NSColor(calibratedWhite: 0.95, alpha: 0.95) : NSColor(calibratedRed: 0.11, green: 0.11, blue: 0.13, alpha: 0.92)).setFill()
        NSBezierPath(roundedRect: pill, xRadius: height / 2, yRadius: height / 2).fill()
        let baseline = pill.minY + (height - keys.size().height) / 2 - 1 * scale
        keys.draw(at: NSPoint(x: pill.minX + 16 * scale, y: baseline))
        words.draw(at: NSPoint(x: pill.minX + 16 * scale + keys.size().width + gap, y: baseline))
        NSGraphicsContext.restoreGraphicsState()
    }
}

func recordDemos(to out: URL) throws {
    guard !screenLocked else { print("The screen is locked, so windows can't be captured."); exit(1) }
    let defaults = UserDefaults.standard
    // Keep the demo's searches off the system-wide find pasteboard.
    FindState.pasteboard = NSPasteboard(name: .init("PithDemosFind"))
    defaults.set(15, forKey: EditorSettings.Key.fontSize)
    defaults.set(true, forKey: EditorSettings.Key.autoCloseTags)
    defaults.set(true, forKey: EditorSettings.Key.currentLine)
    // A caret that blinks would come and go between frames.
    defaults.set(1e6, forKey: "NSTextInsertionPointBlinkPeriodOn")
    defaults.set(0, forKey: "NSTextInsertionPointBlinkPeriodOff")
    NSApp.activate(ignoringOtherApps: true)

    func make(_ text: String, _ file: String) throws -> Document {
        let doc = try open(text, name: file)
        doc.window.setFrame(NSRect(x: 80, y: 120, width: 760, height: 476), display: true)
        // Activation can take a moment, and can be lost to another app; keep asking.
        for _ in 0..<20 where !(NSApp.isActive && doc.window.isKeyWindow) {
            NSApp.activate(ignoringOtherApps: true)
            doc.window.makeKeyAndOrderFront(nil)
            pump(0.15)
        }
        doc.window.makeFirstResponder(doc.view)
        pump(0.3)
        check(doc.window.isKeyWindow, "demo window \(file) is key")
        return doc
    }
    func typeSlowly(_ doc: Document, _ rec: Recorder, _ text: String, _ ms: Int = 55) {
        for ch in text {
            doc.view.insertText(String(ch), replacementRange: NSRange(location: NSNotFound, length: 0))
            rec.hold(ch == " " ? ms / 2 : ms)
        }
    }
    func lineStart(_ doc: Document, _ line: Int) -> Int {
        let s = doc.storage.string as NSString
        var loc = 0
        for _ in 1..<line { loc = NSMaxRange(s.lineRange(for: NSRange(location: loc, length: 0))) }
        return loc
    }

    for scheme in ["light", "dark"] {
        defaults.set(scheme, forKey: EditorSettings.Key.appearance)

        // Typing HTML: colour as you type, tags closing themselves, a comment toggled.
        do {
            let text = "<!doctype html>\n<html lang=\"en\">\n<head>\n  <title>Pith</title>\n</head>\n<body>\n  \n</body>\n</html>\n"
            let doc = try make(text, "index.html")
            let rec = try Recorder(doc.window, out.appendingPathComponent("code-\(scheme)"))
            rec.dark = scheme == "dark"
            doc.select(lineStart(doc, 7) + 2)
            rec.hold(700)
            typeSlowly(doc, rec, "<nav class=\"menu\">")
            rec.label = ("", "Tags close as you type")
            rec.hold(900)
            doc.view.insertNewline(nil); rec.hold(80)
            doc.view.insertNewline(nil); rec.hold(80)
            doc.view.moveUp(nil); doc.view.moveToEndOfLine(nil); rec.hold(120)
            rec.label = nil
            typeSlowly(doc, rec, "  <a href=\"/\">")
            typeSlowly(doc, rec, "Home")
            doc.view.moveToEndOfLine(nil)
            doc.view.insertNewline(nil); rec.hold(80)
            typeSlowly(doc, rec, "<a href=\"/docs/\">Docs")
            rec.hold(500)
            rec.label = ("⌘/", "Toggle comment")
            doc.view.perform(.toggleComment); rec.hold(1100)
            doc.view.perform(.toggleComment); rec.hold(900)
            rec.label = ("⌥⌘[", "Move line up")
            doc.view.perform(.moveUp); rec.hold(600)
            rec.label = nil
            rec.hold(1400)
            rec.finish()
            doc.finish()
        }

        // Lines: sort, move, duplicate, delete.
        do {
            let text = """
            import sys
            import re
            from pathlib import Path
            import json
            import argparse
            import os

            def main() -> None:
                parser = argparse.ArgumentParser()
                parser.add_argument("path", type=Path)
                args = parser.parse_args()
                print(json.dumps(sorted(os.listdir(args.path))))

            """
            let doc = try make(text, "tidy.py")
            let rec = try Recorder(doc.window, out.appendingPathComponent("lines-\(scheme)"))
            rec.dark = scheme == "dark"
            doc.select(0)
            rec.hold(700)
            rec.label = ("⇧⌘L", "Select lines")
            for line in 1...6 {
                doc.select(0, lineStart(doc, line + 1) - 1)
                rec.hold(70)
            }
            rec.hold(500)
            rec.label = ("", "Text ▸ Block ▸ Sort Lines")
            doc.view.apply(BlockCommands.sort(doc.view.editContext, []), named: "Sort Lines")
            rec.hold(1300)
            doc.select(0)
            rec.label = ("⌥⌘]", "Move line down")
            for _ in 0..<5 { doc.view.perform(.moveDown); rec.hold(260) }
            rec.hold(500)
            doc.select(lineStart(doc, 10) + 4)
            rec.label = ("⌘D", "Duplicate line")
            rec.hold(400)
            doc.view.perform(.duplicateLine); rec.hold(1000)
            rec.label = ("⇧⌘K", "Delete line")
            doc.view.perform(.deleteLine); rec.hold(1000)
            rec.label = nil
            rec.hold(1200)
            rec.finish()
            doc.finish()
        }

        // Columns: a caret on every line, typing once.
        do {
            let text = "red    = \"#e5484d\";\norange = \"#f76b15\";\ngreen  = \"#30a46c\";\nblue   = \"#0090ff\";\nviolet = \"#8e4ec6\";\n"
            let doc = try make(text, "palette.ts")
            let rec = try Recorder(doc.window, out.appendingPathComponent("columns-\(scheme)"))
            rec.dark = scheme == "dark"
            doc.select(0)
            rec.hold(700)
            rec.label = ("⌥ drag", "Select a column")
            for n in 2...5 {
                let carets = (1...n).map { NSRange(location: lineStart(doc, $0), length: 0) }
                doc.view.apply(TextChange(range: NSRange(location: 0, length: 0), replacement: "", selections: carets))
                rec.hold(120)
            }
            rec.hold(600)
            rec.label = ("", "Type on every line at once")
            typeSlowly(doc, rec, "export const ", 70)
            rec.hold(900)
            // Then the end of every line.
            let ends = (1...5).map { line -> NSRange in
                let s = doc.storage.string as NSString
                let r = s.lineRange(for: NSRange(location: lineStart(doc, line), length: 0))
                return NSRange(location: NSMaxRange(r) - 2, length: 0)
            }
            doc.view.apply(TextChange(range: NSRange(location: 0, length: 0), replacement: "", selections: ends))
            rec.label = ("", "Or at the end of each line")
            rec.hold(500)
            typeSlowly(doc, rec, " as const", 70)
            rec.label = nil
            rec.hold(1500)
            rec.finish()
            doc.finish()
        }

        // Find and replace with a regular expression.
        do {
            let text = "date,amount,note\n2026-01-04,12.50,coffee beans\n2026-01-11,4.20,bus ticket\n2026-02-02,89.00,keyboard\n2026-02-14,31.75,dinner\n2026-03-09,7.99,notebook\n2026-03-21,15.00,haircut\n"
            let doc = try make(text, "spending.csv")
            let rec = try Recorder(doc.window, out.appendingPathComponent("find-\(scheme)"))
            rec.dark = scheme == "dark"
            let finder = doc.editor!.finder!, bar = finder.bar
            doc.select(0)
            defaults.set(false, forKey: FindState.Key.regex)
            FindState.text = ""
            FindState.replacement = ""
            bar.searchField.stringValue = ""
            bar.replaceField.stringValue = ""
            rec.hold(600)
            rec.label = ("⌥⌘F", "Find and replace")
            doc.editor!.showReplace(nil)
            doc.window.makeFirstResponder(bar.searchField)
            rec.hold(700)
            rec.label = ("", "Regular expressions on")
            defaults.set(true, forKey: FindState.Key.regex)
            bar.updatePlaceholder()
            rec.hold(800)
            rec.label = nil
            func typeInto(_ field: NSSearchField, _ text: String) {
                for ch in text {
                    field.stringValue += String(ch)
                    // Focusing a field selects its text; keep a caret at the end instead.
                    (field.currentEditor() as? NSTextView)?.setSelectedRange(NSRange(location: field.stringValue.utf16.count, length: 0))
                    bar.controlTextDidChange(Notification(name: NSControl.textDidChangeNotification, object: field))
                    pump(0.09)
                    rec.hold(55)
                }
            }
            typeInto(bar.searchField, "(\\d{4})-(\\d\\d)-(\\d\\d)")
            finder.recount(); pump(0.2)
            rec.hold(900)
            doc.window.makeFirstResponder(bar.replaceField)
            typeInto(bar.replaceField, "\\3/\\2/\\1")
            rec.hold(600)
            rec.label = ("All", "Replace every match")
            rec.hold(400)
            _ = finder.replaceAll(inSelection: false)
            pump(0.2)
            rec.hold(1500)
            rec.label = nil
            rec.hold(800)
            rec.finish()
            doc.editor!.hideFind(nil)
            defaults.set(false, forKey: FindState.Key.regex)
            doc.finish()
        }
    }
    defaults.set("system", forKey: EditorSettings.Key.appearance)
    print(failures == 0 ? "Recorded demos in \(out.path)" : "\(failures) problems while recording")
}
