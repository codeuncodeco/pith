import AppKit
import PithCore

/// The text view itself: indentation, line endings on typing and pasting,
/// the current line, and dropping files.
final class EditorTextView: NSTextView {
    var lineEnding = LineEnding.lf
    var tabWidth = 4
    /// Zero means the same as the tab width.
    var indentWidth = 0
    var insertsSpaces = true
    var autoIndent = true
    /// Tab and Backspace in leading blanks move by whole indentation levels.
    var tabIndents = true
    var backspaceUnindents = false
    var autoCloseTags = false
    var highlightsCurrentLine = true
    var indentGuides = false { didSet { if oldValue != indentGuides { needsDisplay = true } } }
    var longLineMode = "off" { didSet { if oldValue != longLineMode { needsDisplay = true } } }
    var longLineColumn = 80 { didSet { if oldValue != longLineColumn { needsDisplay = true } } }
    /// The width of a space in the current font, for columns.
    var columnWidth: CGFloat = 7.8
    var syntax = Syntax.plain

    private var text: NSString { textStorage!.mutableString }

    /// NSTextView merges several empty selections into one, so after typing
    /// into a column the carets on each line are kept here and drawn by hand.
    /// Any other selection change clears them.
    private(set) var columnCarets: [Int] = []
    private var keepingCarets = false
    private var inColumns: Bool { selectedRanges.count > 1 || columnCarets.count > 1 }

    /// Find matches, sorted, drawn behind the visible text.
    var matchRanges: [NSRange] = [] { didSet { if oldValue != matchRanges { needsDisplay = true } } }
    /// The bracket next to the caret and its partner, if there is one.
    private(set) var braceRanges: [NSRange] = []
    private var braceMatched = true

    /// The inherited version can lay out the whole document to work this out,
    /// which takes many seconds for a large file. Here it is always the inset.
    override var textContainerOrigin: NSPoint { NSPoint(x: textContainerInset.width, y: textContainerInset.height) }

    var editContext: EditContext {
        let carets = columnCarets.filter { $0 <= text.length }
        let selections = carets.count > 1 ? carets.map { NSRange(location: $0, length: 0) } : selectedRanges.map(\.rangeValue)
        return EditContext(text: text, selections: selections, tabWidth: tabWidth, indentWidth: indentWidth,
                    insertSpaces: insertsSpaces, lineEnding: lineEnding)
    }

    override func validateMenuItem(_ item: NSMenuItem) -> Bool {
        if item.action == #selector(performTextCommand(_:)) {
            guard let raw = item.representedObject as? String, let command = TextCommand(rawValue: raw) else { return false }
            switch command {
            case .toggleComment: return isEditable && syntax.lineComment != nil
            case .blockComment: return isEditable && syntax.blockComment != nil
            case .swapClipboard: return isEditable && NSPasteboard.general.string(forType: .string) != nil
            default: return isEditable || !command.changesText
            }
        }
        if item.action == #selector(shiftLeft(_:)) || item.action == #selector(shiftRight(_:)) { return isEditable }
        return super.validateMenuItem(item)
    }

    /// Makes one change as a single undoable step, then selects what it says.
    /// A nil change means the command didn't apply, which earns a beep.
    @discardableResult
    func apply(_ change: TextChange?, named name: String? = nil) -> Bool {
        guard let change else { NSSound.beep(); return false }
        let selections = change.selections.map { NSValue(range: NSRange(location: min($0.location, text.length + change.replacement.utf16.count), length: $0.length)) }
        guard let small = change.trimmed(in: text) else {
            select(selections)
            return true
        }
        guard isEditable else { return false }
        breakUndoCoalescing()
        guard shouldChangeText(in: small.range, replacementString: small.replacement) else { return false }
        textStorage!.replaceCharacters(in: small.range, with: NSAttributedString(string: small.replacement, attributes: typingAttributes))
        didChangeText()
        breakUndoCoalescing()
        if let name { undoManager?.setActionName(name) }
        select(selections)
        if let first = selections.first { scrollRangeToVisible(first.rangeValue) }
        return true
    }

    private func select(_ selections: [NSValue]) {
        guard !selections.isEmpty else { return }
        let ranges = selections.map(\.rangeValue)
        if ranges.count > 1, ranges.allSatisfy({ $0.length == 0 }) {
            keepingCarets = true
            selectedRanges = [selections[0]]
            keepingCarets = false
            columnCarets = ranges.map(\.location)
            needsDisplay = true
        } else {
            selectedRanges = selections
        }
    }

    // MARK: Typing

    override func insertNewline(_ sender: Any?) {
        guard autoIndent else { return insertPlainNewline() }
        let selection = selectedRange()
        let start = text.lineStart(at: selection.location)
        var end = start
        while end < selection.location, [9, 32].contains(text.character(at: end)) { end += 1 }
        let indent = text.substring(with: NSRange(location: start, length: end - start))
        insertText(lineEnding.string + indent, replacementRange: selection)
        scrollRangeToVisible(selectedRange())
    }

    /// Control-Return: a line break without indentation, as Ctrl+Enter is in Notepad2.
    /// The inherited version would insert a Unicode line separator.
    override func insertLineBreak(_ sender: Any?) {
        autoIndent ? insertPlainNewline() : insertNewline(sender)
    }

    private func insertPlainNewline() {
        insertText(lineEnding.string, replacementRange: selectedRange())
        scrollRangeToVisible(selectedRange())
    }

    override func insertNewlineIgnoringFieldEditor(_ sender: Any?) { insertNewline(sender) }

    override func insertTab(_ sender: Any?) {
        let selection = selectedRange()
        if selectedRanges.count == 1, selection.length > 0, spansLines(selection) { return shiftRight(sender) }
        if tabIndents, selectedRanges.count == 1, selection.length == 0, inLeadingBlanks(selection.location), !atLineStartOfEmptyLine(selection.location) {
            return reindent(selection.location, by: 1)
        }
        guard insertsSpaces else { return insertText("\t", replacementRange: selection) }
        let width = tabWidth - column(at: selection.location) % tabWidth
        insertText(String(repeating: " ", count: width), replacementRange: selection)
    }

    override func insertBacktab(_ sender: Any?) { shiftLeft(sender) }

    override func deleteBackward(_ sender: Any?) {
        if inColumns, !hasMarkedText() { return deleteInColumns(forward: false) }
        let selection = selectedRange()
        if backspaceUnindents, selection.length == 0, selection.location > text.lineStart(at: selection.location),
           inLeadingBlanks(selection.location) {
            return reindent(selection.location, by: -1)
        }
        super.deleteBackward(sender)
    }

    override func deleteForward(_ sender: Any?) {
        if inColumns, !hasMarkedText() { return deleteInColumns(forward: true) }
        super.deleteForward(sender)
    }

    @objc func shiftRight(_ sender: Any?) { apply(LineCommands.shiftIndent(editContext, by: 1), named: "Shift Right") }
    @objc func shiftLeft(_ sender: Any?) { apply(LineCommands.shiftIndent(editContext, by: -1), named: "Shift Left") }

    private func spansLines(_ range: NSRange) -> Bool {
        text.lineStart(at: range.location) != text.lineStart(at: NSMaxRange(range))
    }

    /// Whether everything between the start of the line and `offset` is blank,
    /// and the caret isn't past the indentation.
    private func inLeadingBlanks(_ offset: Int) -> Bool {
        let start = text.lineStart(at: offset)
        for i in start..<offset where ![9, 32].contains(text.character(at: i)) { return false }
        return true
    }

    private func atLineStartOfEmptyLine(_ offset: Int) -> Bool {
        text.lineContentEnd(at: offset) == text.lineStart(at: offset)
    }

    /// Moves a line's indentation one level in or out, leaving the caret at its end.
    private func reindent(_ offset: Int, by direction: Int) {
        let start = text.lineStart(at: offset)
        let end = text.lineContentEnd(at: offset)
        let line = text.substring(with: NSRange(location: start, length: end - start))
        let indent = Columns.indent(of: line, tabWidth: tabWidth)
        let unit = indentWidth > 0 ? indentWidth : tabWidth
        let target = direction > 0 ? (indent.width / unit + 1) * unit : max(0, (indent.width - 1) / unit * unit)
        let blanks = Columns.blanks(target, tabWidth: tabWidth, useTabs: !insertsSpaces)
        let range = NSRange(location: start, length: indent.length)
        apply(TextChange(range: range, replacement: blanks, selection: NSRange(location: start + blanks.utf16.count, length: 0)),
              named: direction > 0 ? "Indent" : "Unindent")
    }

    /// Visual column, counting from zero, with tabs expanded.
    func column(at offset: Int) -> Int {
        let start = text.lineStart(at: offset)
        // Counting characters in an enormous line would be slow on every keystroke.
        guard offset - start < 10_000 else { return offset - start }
        return Columns.width(text.substring(with: NSRange(location: start, length: offset - start)), tabWidth: tabWidth)
    }

    // MARK: Typing into a column selection

    override func insertText(_ string: Any, replacementRange: NSRange) {
        let typed = (string as? NSAttributedString)?.string ?? (string as? String) ?? ""
        if inColumns, replacementRange.location == NSNotFound, !hasMarkedText(), !typed.contains(where: \.isNewline) {
            var change = BlockCommands.mapSelections(editContext) { _ in typed }
                ?? TextChange(range: editContext.selection, replacement: text.substring(with: editContext.selection), selections: editContext.selections)
            change.selections = change.selections.map { NSRange(location: NSMaxRange($0), length: 0) }
            apply(change, named: "Typing")
            return
        }
        super.insertText(string, replacementRange: replacementRange)
        if typed == ">", autoCloseTags, syntax.isMarkup { closeTag() }
    }

    private func deleteInColumns(forward: Bool) {
        let ctx = editContext
        let ranges = ctx.selections.map { r -> NSRange in
            guard r.length == 0 else { return r }
            let start = text.lineStart(at: r.location), end = text.lineContentEnd(at: r.location)
            if forward { return r.location < end ? text.rangeOfComposedCharacterSequence(at: r.location) : r }
            return r.location > start ? text.rangeOfComposedCharacterSequence(at: r.location - 1) : r
        }
        var widened = ctx
        widened.selections = ranges
        guard ranges.contains(where: { $0.length > 0 }), var change = BlockCommands.mapSelections(widened, { _ in "" }) else { return NSSound.beep() }
        change.selections = change.selections.map { NSRange(location: $0.location, length: 0) }
        apply(change, named: "Delete")
    }

    /// Notepad2's tag closing: typing `>` after `<name …` adds `</name>`.
    private func closeTag() {
        let caret = selectedRange().location
        let from = max(0, caret - 512)
        let before = text.substring(with: NSRange(location: from, length: caret - from))
        guard before.count >= 3, !before.dropLast().hasSuffix("/"),
              let open = before.dropLast().lastIndex(where: { $0 == "<" || $0 == ">" }), before[open] == "<" else { return }
        let name = before[before.index(after: open)...].prefix { $0.isLetter || $0.isNumber || ":_-.".contains($0) }
        let void: Set<String> = ["area", "base", "br", "col", "embed", "hr", "img", "input", "link", "meta", "source", "track", "wbr", "bgsound", "param"]
        guard !name.isEmpty, !void.contains(name.lowercased()) else { return }
        apply(TextChange(range: NSRange(location: caret, length: 0), replacement: "</\(name)>", selection: NSRange(location: caret, length: 0)), named: "Typing")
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

    private func drawLineBackground(in rect: NSRect) {
        super.drawBackground(in: rect)
        guard highlightsCurrentLine, selectedRange().length == 0, let frame = currentLineFrame() else { return }
        Theme.currentLine.setFill()
        frame.intersection(rect).fill()
    }

    override func drawBackground(in rect: NSRect) {
        drawLineBackground(in: rect)
        drawGuides(in: rect)
        drawHighlights(in: rect)
    }

    /// The long line marker and indent guides, for the visible lines only.
    private func drawGuides(in rect: NSRect) {
        guard indentGuides || longLineMode != "off", let manager = textLayoutManager,
              let viewport = manager.textViewportLayoutController.viewportRange else { return }
        let origin = textContainerOrigin
        let left = origin.x + (textContainer?.lineFragmentPadding ?? 0)
        let limit = (left + CGFloat(longLineColumn) * columnWidth).rounded()
        if longLineMode == "line" {
            Theme.longLine.setFill()
            NSRect(x: limit, y: rect.minY, width: 1, height: rect.height).fill()
        }
        guard indentGuides || longLineMode == "background" else { return }
        let unit = max(1, indentWidth > 0 ? indentWidth : tabWidth)
        var lastIndent = 0
        manager.enumerateTextLayoutFragments(from: viewport.location, options: []) { fragment in
            let frame = fragment.layoutFragmentFrame.offsetBy(dx: origin.x, dy: origin.y)
            if frame.minY > rect.maxY { return false }
            if longLineMode == "background" {
                Theme.longLine.setFill()
                for line in fragment.textLineFragments {
                    let right = frame.minX + line.typographicBounds.maxX
                    if right > limit {
                        NSRect(x: limit, y: frame.minY + line.typographicBounds.minY, width: right - limit, height: line.typographicBounds.height)
                            .intersection(rect).fill()
                    }
                }
            }
            if indentGuides, frame.maxY >= rect.minY, let paragraph = fragment.textElement as? NSTextParagraph {
                // Blank lines carry on the guides of the line above, so blocks don't break up.
                let string = paragraph.attributedString.string
                var width = 0, blank = true
                for u in string.utf16.prefix(400) {
                    if u == 32 { width += 1 } else if u == 9 { width += tabWidth - width % tabWidth }
                    else { blank = u == 10 || u == 13; break }
                }
                let indent = blank ? lastIndent : width
                if !blank { lastIndent = width }
                Theme.indentGuide.setFill()
                var level = 0
                while level < indent {
                    NSRect(x: (left + CGFloat(level) * columnWidth).rounded(), y: frame.minY, width: 1, height: frame.height).intersection(rect).fill()
                    level += unit
                }
            }
            return true
        }
    }

    // MARK: Find matches and brackets

    /// Index of the first range that ends after `offset`.
    static func firstIndex(in ranges: [NSRange], endingAfter offset: Int) -> Int? {
        var low = 0, high = ranges.count
        while low < high {
            let mid = (low + high) / 2
            if NSMaxRange(ranges[mid]) <= offset { low = mid + 1 } else { high = mid }
        }
        return low < ranges.count ? low : nil
    }

    func updateBraces() {
        var ranges = [NSRange](), matched = true
        let selection = selectedRange()
        if selectedRanges.count == 1, selection.length == 0, columnCarets.isEmpty,
           let found = ConvertCommands.matchingBrace(text, near: selection.location, limit: 50_000) {
            ranges = [NSRange(location: found.brace, length: 1)]
            if let match = found.match { ranges.append(NSRange(location: match, length: 1)) } else { matched = false }
        }
        guard ranges != braceRanges || matched != braceMatched else { return }
        braceRanges = ranges
        braceMatched = matched
        needsDisplay = true
    }

    private var visibleCharacters: NSRange? {
        guard let manager = textLayoutManager, let content = manager.textContentManager,
              let viewport = manager.textViewportLayoutController.viewportRange else { return nil }
        let start = content.offset(from: content.documentRange.location, to: viewport.location)
        let end = content.offset(from: content.documentRange.location, to: viewport.endLocation)
        return NSRange(location: start, length: max(0, end - start))
    }

    private func fill(_ range: NSRange, in rect: NSRect) {
        guard let manager = textLayoutManager, let content = manager.textContentManager,
              let start = content.location(content.documentRange.location, offsetBy: range.location),
              let end = content.location(start, offsetBy: range.length),
              let textRange = NSTextRange(location: start, end: end) else { return }
        let origin = textContainerOrigin
        manager.enumerateTextSegments(in: textRange, type: .highlight, options: []) { _, frame, _, _ in
            NSRect(x: frame.minX + origin.x, y: frame.minY + origin.y, width: max(frame.width, 2), height: frame.height)
                .intersection(rect).fill()
            return true
        }
    }

    private func drawHighlights(in rect: NSRect) {
        guard !matchRanges.isEmpty || !braceRanges.isEmpty, let visible = visibleCharacters else { return }
        if !matchRanges.isEmpty, var i = Self.firstIndex(in: matchRanges, endingAfter: visible.location) {
            Theme.findMatch.setFill()
            var drawn = 0
            while i < matchRanges.count, matchRanges[i].location <= NSMaxRange(visible), drawn < 5000 {
                fill(matchRanges[i], in: rect)
                i += 1
                drawn += 1
            }
        }
        (braceMatched ? Theme.brace : Theme.badBrace).setFill()
        for range in braceRanges where NSIntersectionRange(range, visible).length > 0 { fill(range, in: rect) }
    }

    override func draw(_ dirtyRect: NSRect) {
        super.draw(dirtyRect)
        guard columnCarets.count > 1, let window, window.isKeyWindow, window.firstResponder === self else { return }
        // Only carets in view, worked out from the visible character range.
        let top = characterIndexForInsertion(at: NSPoint(x: visibleRect.minX, y: visibleRect.minY))
        let bottom = characterIndexForInsertion(at: NSPoint(x: visibleRect.maxX, y: visibleRect.maxY))
        insertionPointColor.setFill()
        for caret in columnCarets.dropFirst() where caret >= text.lineStart(at: top) && caret <= text.lineContentEnd(at: bottom) && caret <= text.length {
            let screen = firstRect(forCharacterRange: NSRange(location: caret, length: 0), actualRange: nil)
            let rect = convert(window.convertFromScreen(screen), from: nil)
            NSRect(x: rect.minX, y: rect.minY, width: 1, height: rect.height).intersection(dirtyRect).fill()
        }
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
        if !keepingCarets, !columnCarets.isEmpty { columnCarets = []; needsDisplay = true }
        if highlightsCurrentLine { needsDisplay = true }
    }
}

/// Draws marks for spaces, tabs, line endings and wrapped lines over the normal text.
final class MarksFragment: NSTextLayoutFragment {
    /// Shared by every window, as the settings are.
    static var spaces = false, lineEndings = false, wraps = false
    static var anything: Bool { spaces || lineEndings || wraps }

    override var renderingSurfaceBounds: CGRect { super.renderingSurfaceBounds.insetBy(dx: -24, dy: 0) }

    override func draw(at point: CGPoint, in context: CGContext) {
        super.draw(at: point, in: context)
        NSGraphicsContext.saveGraphicsState()
        defer { NSGraphicsContext.restoreGraphicsState() }
        NSGraphicsContext.current = NSGraphicsContext(cgContext: context, flipped: true)
        let clip = context.boundingBoxOfClipPath
        let lines = textLineFragments

        for (n, line) in lines.enumerated() {
            let string = line.attributedString.string as NSString
            let range = line.characterRange
            guard range.length > 0, let font = line.attributedString.attribute(.font, at: range.location, effectiveRange: nil) as? NSFont else { continue }
            let attributes: [NSAttributedString.Key: Any] = [.font: font, .foregroundColor: Theme.invisible]
            let top = point.y + line.typographicBounds.minY + line.glyphOrigin.y - font.ascender
            func x(_ i: Int) -> CGFloat { point.x + line.typographicBounds.minX + line.locationForCharacter(at: i).x }
            for i in range.location..<NSMaxRange(range) {
                let mark: String
                switch string.character(at: i) {
                case 32 where Self.spaces: mark = "·"
                case 9 where Self.spaces: mark = "→"
                case 0xA0 where Self.spaces: mark = "⍽"
                case 10 where Self.lineEndings: mark = "¬"
                case 13 where Self.lineEndings: mark = i + 1 < string.length && string.character(at: i + 1) == 10 ? "↵" : "←"
                default: continue
                }
                if mark == "¬", i > 0, string.character(at: i - 1) == 13 { continue }
                let at = x(i)
                if at > clip.maxX { break }
                if at >= clip.minX - 20 { (mark as NSString).draw(at: CGPoint(x: at, y: top), withAttributes: attributes) }
            }
            // A line that continues on the next row gets a return arrow at its end.
            let last = string.character(at: NSMaxRange(range) - 1)
            if Self.wraps, n < lines.count - 1, last != 10, last != 13 {
                let at = point.x + line.typographicBounds.maxX + 2
                ("↩" as NSString).draw(at: CGPoint(x: at, y: top), withAttributes: attributes)
            }
        }
    }
}
