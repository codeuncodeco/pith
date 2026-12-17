import AppKit
import NotepadCore

/// The text view itself: indentation, line endings on typing and pasting,
/// the current line, and dropping files.
final class EditorTextView: NSTextView {
    var lineEnding = LineEnding.lf
    var tabWidth = 4
    var insertsSpaces = true
    var highlightsCurrentLine = true

    private var text: NSString { textStorage!.mutableString }

    /// The inherited version can lay out the whole document to work this out,
    /// which takes many seconds for a large file. Here it is always the inset.
    override var textContainerOrigin: NSPoint { NSPoint(x: textContainerInset.width, y: textContainerInset.height) }

    // MARK: Typing

    override func insertNewline(_ sender: Any?) {
        let selection = selectedRange()
        let line = text.lineRange(for: NSRange(location: selection.location, length: 0))
        var end = line.location
        while end < selection.location, [9, 32].contains(text.character(at: end)) { end += 1 }
        let indent = text.substring(with: NSRange(location: line.location, length: end - line.location))
        insertText(lineEnding.string + indent, replacementRange: selection)
        scrollRangeToVisible(selectedRange())
    }

    override func insertTab(_ sender: Any?) {
        let selection = selectedRange()
        if selectedRanges.count == 1, selection.length > 0, spansLines(selection) { return changeIndent(by: 1) }
        guard insertsSpaces else { return insertText("\t", replacementRange: selection) }
        let width = tabWidth - column(at: selection.location) % tabWidth
        insertText(String(repeating: " ", count: width), replacementRange: selection)
    }

    override func insertBacktab(_ sender: Any?) { changeIndent(by: -1) }

    @objc func shiftRight(_ sender: Any?) { changeIndent(by: 1) }
    @objc func shiftLeft(_ sender: Any?) { changeIndent(by: -1) }

    private func spansLines(_ range: NSRange) -> Bool {
        text.rangeOfCharacter(from: .newlines, options: [], range: range).location != NSNotFound
    }

    /// Visual column, counting from zero, with tabs expanded.
    func column(at offset: Int) -> Int {
        let start = text.lineRange(for: NSRange(location: offset, length: 0)).location
        // Counting characters in an enormous line would be slow on every keystroke.
        guard offset - start < 10_000 else { return offset - start }
        return text.substring(with: NSRange(location: start, length: offset - start)).reduce(0) {
            $1 == "\t" ? ($0 / tabWidth + 1) * tabWidth : $0 + 1
        }
    }

    private func changeIndent(by direction: Int) {
        let selection = selectedRange()
        // A selection ending at the start of a line doesn't include that line.
        let used = NSRange(location: selection.location, length: max(0, selection.length - 1))
        let range = text.lineRange(for: used)
        let unit = insertsSpaces ? String(repeating: " ", count: tabWidth) : "\t"

        var out = "", firstShift = 0, position = range.location
        while position < NSMaxRange(range) || (position == range.location && range.length == 0) {
            let line = text.lineRange(for: NSRange(location: position, length: 0))
            var content = text.substring(with: line)
            let before = content.utf16.count
            if direction > 0 {
                if content.contains(where: { !$0.isNewline }) || range.length == line.length { content = unit + content }
            } else if content.hasPrefix("\t") {
                content.removeFirst()
            } else {
                content.removeFirst(min(tabWidth, content.prefix { $0 == " " }.count))
            }
            if position == range.location { firstShift = content.utf16.count - before }
            out += content
            if line.length == 0 { break }
            position = NSMaxRange(line)
        }
        guard out != text.substring(with: range), shouldChangeText(in: range, replacementString: out) else { return }
        textStorage!.replaceCharacters(in: range, with: NSAttributedString(string: out, attributes: typingAttributes))
        didChangeText()
        let length = out.utf16.count
        if selection.length == 0 {
            setSelectedRange(NSRange(location: max(range.location, selection.location + firstShift), length: 0))
        } else {
            setSelectedRange(NSRange(location: range.location, length: length))
        }
    }

    // MARK: Pasting and dropping

    /// Pasted and dropped text takes on the document's line endings.
    override func readSelection(from board: NSPasteboard, type: NSPasteboard.PasteboardType) -> Bool {
        guard type == .string, let string = board.string(forType: .string), selectedRanges.count == 1 else {
            return super.readSelection(from: board, type: type)
        }
        insertText(lineEnding.normalize(string), replacementRange: rangeForUserTextChange)
        return true
    }

    private func files(_ info: NSDraggingInfo) -> [URL] {
        info.draggingPasteboard.readObjects(forClasses: [NSURL.self], options: [.urlReadingFileURLsOnly: true]) as? [URL] ?? []
    }

    override func draggingEntered(_ info: NSDraggingInfo) -> NSDragOperation {
        files(info).isEmpty ? super.draggingEntered(info) : .generic
    }

    override func draggingUpdated(_ info: NSDraggingInfo) -> NSDragOperation {
        files(info).isEmpty ? super.draggingUpdated(info) : .generic
    }

    override func performDragOperation(_ info: NSDraggingInfo) -> Bool {
        let urls = files(info)
        guard !urls.isEmpty else { return super.performDragOperation(info) }
        for url in urls {
            NSDocumentController.shared.openDocument(withContentsOf: url, display: true) { _, _, error in
                if let error { NSApp.presentError(error) }
            }
        }
        return true
    }

    // MARK: Current line

    override func drawBackground(in rect: NSRect) {
        super.drawBackground(in: rect)
        guard highlightsCurrentLine, selectedRange().length == 0, let frame = currentLineFrame() else { return }
        Theme.currentLine.setFill()
        frame.intersection(rect).fill()
    }

    private func currentLineFrame() -> NSRect? {
        guard let manager = textLayoutManager, let location = manager.textSelections.first?.textRanges.first?.location else { return nil }
        guard let fragment = manager.textLayoutFragment(for: location) ?? lastFragment(of: manager) else { return nil }
        var frame = fragment.layoutFragmentFrame
        // The empty last line belongs to the fragment before it.
        if let last = fragment.textLineFragments.last, last.characterRange.length == 0, fragment.textLineFragments.count > 1 {
            let extra = last.typographicBounds
            if selectedRange().location == text.length { frame.origin.y += extra.minY; frame.size.height = extra.height }
            else { frame.size.height = extra.minY }
        }
        return NSRect(x: bounds.minX, y: frame.minY + textContainerOrigin.y, width: bounds.width, height: frame.height)
    }

    private func lastFragment(of manager: NSTextLayoutManager) -> NSTextLayoutFragment? {
        var result: NSTextLayoutFragment?
        manager.enumerateTextLayoutFragments(from: manager.documentRange.endLocation, options: .reverse) { result = $0; return false }
        return result
    }

    override func setSelectedRanges(_ ranges: [NSValue], affinity: NSSelectionAffinity, stillSelecting: Bool) {
        super.setSelectedRanges(ranges, affinity: affinity, stillSelecting: stillSelecting)
        if highlightsCurrentLine { needsDisplay = true }
    }
}

/// Draws marks for spaces, tabs and line endings over the normal text.
final class InvisiblesFragment: NSTextLayoutFragment {
    override var renderingSurfaceBounds: CGRect { super.renderingSurfaceBounds.insetBy(dx: -24, dy: 0) }

    override func draw(at point: CGPoint, in context: CGContext) {
        super.draw(at: point, in: context)
        NSGraphicsContext.saveGraphicsState()
        defer { NSGraphicsContext.restoreGraphicsState() }
        NSGraphicsContext.current = NSGraphicsContext(cgContext: context, flipped: true)
        let clip = context.boundingBoxOfClipPath

        for line in textLineFragments {
            let string = line.attributedString.string as NSString
            let range = line.characterRange
            guard range.length > 0, let font = line.attributedString.attribute(.font, at: range.location, effectiveRange: nil) as? NSFont else { continue }
            let attributes: [NSAttributedString.Key: Any] = [.font: font, .foregroundColor: Theme.invisible]
            let top = point.y + line.typographicBounds.minY + line.glyphOrigin.y - font.ascender
            for i in range.location..<NSMaxRange(range) {
                let mark: String
                switch string.character(at: i) {
                case 32: mark = "·"
                case 9: mark = "→"
                case 10: mark = "¬"
                case 13: mark = i + 1 < string.length && string.character(at: i + 1) == 10 ? "↵" : "←"
                case 0xA0: mark = "⍽"
                default: continue
                }
                if mark == "¬", i > 0, string.character(at: i - 1) == 13 { continue }
                let x = point.x + line.typographicBounds.minX + line.locationForCharacter(at: i).x
                if x > clip.maxX { break }
                if x >= clip.minX - 20 { (mark as NSString).draw(at: CGPoint(x: x, y: top), withAttributes: attributes) }
            }
        }
    }
}
