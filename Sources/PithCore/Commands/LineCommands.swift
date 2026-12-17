import Foundation

/// Commands that work on whole lines: indenting, moving, duplicating, deleting,
/// joining, wrapping and commenting. Each returns one replacement, or nil when
/// there is nothing to do.
public enum LineCommands {

    // MARK: Indent

    /// Indents or unindents the selected lines by one level. Empty lines are left
    /// alone unless they are all that is selected.
    public static func shiftIndent(_ ctx: EditContext, by direction: Int) -> TextChange? {
        let span = ctx.selectedLines, text = ctx.text
        var lines = text.lines(in: span)
        var firstShift = 0
        for i in lines.indices {
            let before = lines[i].text.utf16Count
            if direction > 0 {
                if !lines[i].text.isEmpty || lines.count == 1 { lines[i].text = ctx.indentUnit + lines[i].text }
            } else if lines[i].text.hasPrefix("\t") {
                lines[i].text.removeFirst()
            } else {
                lines[i].text.removeFirst(min(ctx.indentWidth, lines[i].text.prefix { $0 == " " }.count))
            }
            if i == 0 { firstShift = lines[i].text.utf16Count - before }
        }
        let out = lines.joined
        let selection = ctx.selection
        if selection.length == 0 {
            let caret = max(span.location, selection.location + firstShift)
            return TextChange(range: span, replacement: out, selection: NSRange(location: caret, length: 0))
        }
        return TextChange(range: span, selecting: out)
    }

    // MARK: Moving lines

    /// Swaps the selected lines with the line above or below. Line breaks stay
    /// where they are, so the last line of a file never gains or loses one.
    public static func move(_ ctx: EditContext, up: Bool) -> TextChange? {
        let text = ctx.text, span = ctx.selectedLines
        let union: NSRange
        if up {
            guard span.location > 0 else { return nil }
            let above = text.fullLineRange(at: span.location - 1)
            union = NSRange(location: above.location, length: NSMaxRange(span) - above.location)
        } else {
            guard NSMaxRange(span) < text.length else { return nil }
            let below = text.fullLineRange(at: NSMaxRange(span))
            guard below.length > 0 else { return nil }
            union = NSRange(location: span.location, length: NSMaxRange(below) - span.location)
        }
        var lines = text.lines(in: union)
        let endings = lines.map(\.ending)
        var texts = lines.map(\.text)
        if up { texts.append(texts.removeFirst()) } else { texts.insert(texts.removeLast(), at: 0) }
        for i in lines.indices { lines[i] = Line(texts[i], endings[i]) }
        let out = lines.joined
        // Where the moved block starts now.
        let blockStart: Int
        if up { blockStart = union.location }
        else { blockStart = union.location + texts[0].utf16Count + endings[0].utf16Count }
        let shift = blockStart - span.location
        let moved = ctx.selections.map { NSRange(location: min(union.location + out.utf16Count, max(0, $0.location + shift)), length: $0.length) }
        return TextChange(range: union, replacement: out, selections: moved)
    }

    /// Copies the selected lines below themselves and moves the selection onto the copy.
    public static func duplicate(_ ctx: EditContext) -> TextChange? {
        let text = ctx.text, span = ctx.selectedLines
        let block = text.substring(with: span)
        let endsWithBreak = span.length > 0 && text.isBreak(NSMaxRange(span) - 1)
        let insert = endsWithBreak ? block : ctx.lineEnding.string + block
        let at = NSRange(location: NSMaxRange(span), length: 0)
        let shift = endsWithBreak ? span.length : span.length + ctx.lineEnding.string.utf16Count
        return TextChange(range: at, replacement: insert, selections: ctx.selections.map { NSRange(location: $0.location + shift, length: $0.length) })
    }

    /// Removes the selected lines. At the end of a file, the break before them goes too.
    public static func delete(_ ctx: EditContext) -> TextChange? {
        let text = ctx.text
        var span = ctx.selectedLines
        if NSMaxRange(span) == text.length, span.location > 0, span.length == 0 || !text.isBreak(NSMaxRange(span) - 1) {
            let previous = text.lineStart(at: span.location - 1)
            let breakStart = text.lineContentEnd(at: previous)
            span = NSRange(location: breakStart, length: NSMaxRange(span) - breakStart)
        }
        guard span.length > 0 else { return nil }
        let caret = span.location == text.lineStart(at: span.location) ? span.location : text.lineStart(at: span.location)
        return TextChange(range: span, replacement: "", selection: NSRange(location: caret, length: 0))
    }

    // MARK: Joining and splitting

    /// Joins the selected lines with single spaces, or the current line with the next.
    public static func join(_ ctx: EditContext) -> TextChange? {
        let text = ctx.text
        var span = ctx.selectedLines
        var lines = text.lines(in: span)
        if lines.count < 2 || (lines.count == 2 && lines[1].text.isEmpty && lines[1].ending.isEmpty) {
            // One line: take the next one too.
            let next = NSMaxRange(span)
            guard next < text.length else { return nil }
            span = NSRange(location: span.location, length: NSMaxRange(text.fullLineRange(at: next)) - span.location)
            lines = text.lines(in: span)
        }
        guard lines.count >= 2 else { return nil }
        var out = lines[0].text.trimmingTrailingBlanks()
        for line in lines.dropFirst() {
            let piece = line.text.trimmingBlanks()
            if piece.isEmpty { continue }
            out += out.isEmpty ? piece : " " + piece
        }
        let ending = lines.last!.ending
        return TextChange(range: span, replacement: out + ending,
                          selection: NSRange(location: span.location, length: out.utf16Count))
    }

    /// Joins the lines of each paragraph, keeping one blank line between paragraphs.
    /// From Notepad2's `EditJoinLinesEx`.
    public static func joinParagraphs(_ ctx: EditContext) -> TextChange? {
        let range = ctx.hasSelection
            ? NSRange(location: ctx.text.lineStart(at: ctx.selection.location), length: NSMaxRange(ctx.selection) - ctx.text.lineStart(at: ctx.selection.location))
            : NSRange(location: 0, length: ctx.text.length)
        let units = Array(ctx.text.substring(with: range).utf16)
        let eol = Array(ctx.lineEnding.string.utf16)
        var out = [UInt16]()
        out.reserveCapacity(units.count)
        var i = 0
        func isBreak(_ k: Int) -> Bool { k < units.count && (units[k] == 10 || units[k] == 13) }
        while i < units.count {
            let u = units[i]
            if u == 10 || u == 13 {
                if u == 13, i + 1 < units.count, units[i + 1] == 10 { i += 1 }
                if !isBreak(i + 1), i + 1 < units.count {
                    out.append(32)
                } else {
                    while isBreak(i + 1) { i += 1 }
                    if i + 1 < units.count {
                        out += eol
                        if out.count > eol.count { out += eol }
                    }
                }
            } else {
                out.append(u)
            }
            i += 1
        }
        let replacement = String(utf16CodeUnits: out, count: out.count)
        return TextChange(range: range, selecting: replacement)
    }

    /// Wraps long lines at word boundaries so none is wider than `column`,
    /// keeping each line's indentation. From Notepad2's `EditWrapToColumn`.
    public static func wrap(_ ctx: EditContext, column: Int) -> TextChange? {
        let column = max(1, column)
        let span = ctx.selectedLinesOrAll
        var out = [Line]()
        for line in ctx.text.lines(in: span) {
            let indent = Columns.indent(of: line.text, tabWidth: ctx.tabWidth)
            let lead = String(line.text.utf16.prefix(indent.length))!
            let words = String(line.text.utf16.dropFirst(indent.length))!
                .split(whereSeparator: { $0 == " " || $0 == "\t" }).map(String.init)
            guard !words.isEmpty, Columns.width(line.text, tabWidth: ctx.tabWidth) > column else { out.append(line); continue }
            var current = lead, width = indent.width
            var pieces = [String]()
            for word in words {
                let w = Columns.width(word, tabWidth: ctx.tabWidth)
                if width > indent.width, width + 1 + w > column {
                    pieces.append(current)
                    current = lead + word
                    width = indent.width + w
                } else {
                    current += (width > indent.width ? " " : "") + word
                    width += (width > indent.width ? 1 : 0) + w
                }
            }
            pieces.append(current)
            for (k, piece) in pieces.enumerated() {
                out.append(Line(piece, k == pieces.count - 1 ? line.ending : ctx.lineEnding.string))
            }
        }
        let replacement = out.joined
        return TextChange(range: span, selecting: replacement)
    }

    // MARK: Comments

    /// Adds or removes a line comment such as `//` on the selected lines, decided
    /// by the first non-blank line. With `atStart`, comments go at the very start
    /// of the line, as Notepad2 does for `#`; otherwise at the shallowest indent.
    public static func toggleLineComment(_ ctx: EditContext, token: String, atStart: Bool) -> TextChange? {
        let span = ctx.selectedLines
        var lines = ctx.text.lines(in: span)
        let content = lines.filter { !$0.text.isBlank }
        guard !content.isEmpty else { return nil }
        let minIndent = atStart ? 0 : content.map { Columns.indent(of: $0.text, tabWidth: ctx.tabWidth).width }.min()!
        func strippedStart(_ text: String) -> Int { Columns.indent(of: text, tabWidth: ctx.tabWidth).length }
        let first = content[0].text
        let remove = String(first.utf16.dropFirst(strippedStart(first)))!.lowercased().hasPrefix(token.lowercased())
        var caretShift = 0
        let caretLine = ctx.text.lineStart(at: ctx.selection.location)
        var lineStart = span.location
        for i in lines.indices {
            defer { lineStart += lines[i].text.utf16Count + lines[i].ending.utf16Count }
            let text = lines[i].text
            guard !text.isBlank else { continue }
            var units = Array(text.utf16)
            let before = units.count
            if remove {
                let at = strippedStart(text)
                let tail = String(utf16CodeUnits: Array(units[at...]), count: units.count - at)
                guard tail.lowercased().hasPrefix(token.lowercased()) else { continue }
                var cut = token.utf16Count
                if at + cut < units.count, units[at + cut] == 32 { cut += 1 }
                units.removeSubrange(at..<at + cut)
            } else {
                let at = Columns.offset(of: minIndent, in: text, tabWidth: ctx.tabWidth)
                units.insert(contentsOf: Array((token + " ").utf16), at: at)
            }
            lines[i].text = String(utf16CodeUnits: units, count: units.count)
            if lineStart == caretLine { caretShift = units.count - before }
        }
        let out = lines.joined
        if ctx.selection.length == 0 {
            let caret = max(caretLine, ctx.selection.location + caretShift)
            return TextChange(range: span, replacement: out, selection: NSRange(location: caret, length: 0))
        }
        return TextChange(range: span, selecting: out)
    }

    // MARK: Selecting

    /// Selects the word at the caret, the next word, or the line; with a
    /// selection already, the line without its indent. Notepad2's Ctrl+Space.
    public static func selectWordOrLine(_ text: NSString, _ selection: NSRange) -> NSRange {
        let lineStart = text.lineStart(at: selection.location)
        let lineEnd = text.lineContentEnd(at: selection.location)
        var indent = lineStart
        while indent < lineEnd, [9, 32].contains(text.character(at: indent)) { indent += 1 }
        let line = NSRange(location: indent, length: lineEnd - indent)
        guard selection.length == 0 else { return line }
        func isWord(_ i: Int) -> Bool { i >= 0 && i < text.length && text.character(at: i).isWord }
        var start = selection.location, end = selection.location
        if !isWord(start), !isWord(start - 1) {
            while end < lineEnd, !isWord(end) { end += 1 }
            start = end
        }
        while isWord(start - 1), start > lineStart { start -= 1 }
        while isWord(end), end < lineEnd { end += 1 }
        return end > start ? NSRange(location: start, length: end - start) : line
    }

    /// Extends the selection to whole lines; repeating it takes one more line.
    public static func selectLines(_ text: NSString, _ selection: NSRange) -> NSRange {
        let start = text.lineStart(at: selection.location)
        let end = text.lineBreakEnd(text.lineContentEnd(at: NSMaxRange(selection)))
        return NSRange(location: start, length: end - start)
    }

    /// The start of the next or previous block of lines, where blocks are
    /// separated by blank lines.
    public static func blockBoundary(_ text: NSString, from offset: Int, forward: Bool) -> Int {
        func blank(_ lineStart: Int) -> Bool {
            var i = lineStart
            while i < text.length, !text.isBreak(i) { if ![9, 32].contains(text.character(at: i)) { return false }; i += 1 }
            return true
        }
        var line = text.lineStart(at: offset)
        if forward {
            var sawBlank = false
            while true {
                let next = text.lineBreakEnd(text.lineContentEnd(at: line))
                if next == line || next >= text.length { return text.length }
                line = next
                if blank(line) { sawBlank = true } else if sawBlank { return line }
            }
        } else {
            var sawText = false
            if line == offset, line > 0 { line = text.lineStart(at: line - 1) }
            while line > 0 {
                let previous = text.lineStart(at: line - 1)
                if !blank(line) { sawText = true }
                if sawText, blank(previous) { return line }
                line = previous
            }
            return 0
        }
    }
}
