import Foundation

/// What a text command needs to know about the editor.
public struct EditContext {
    public var text: NSString
    /// Every selected range, in document order. More than one means a column selection.
    public var selections: [NSRange]
    public var tabWidth: Int
    public var indentWidth: Int
    public var insertSpaces: Bool
    public var lineEnding: LineEnding

    public init(text: NSString, selections: [NSRange], tabWidth: Int = 4, indentWidth: Int = 0,
                insertSpaces: Bool = true, lineEnding: LineEnding = .lf) {
        self.text = text
        self.selections = selections.isEmpty ? [NSRange(location: 0, length: 0)] : selections.sorted { $0.location < $1.location }
        self.tabWidth = max(1, tabWidth)
        self.indentWidth = indentWidth > 0 ? indentWidth : max(1, tabWidth)
        self.insertSpaces = insertSpaces
        self.lineEnding = lineEnding
    }

    public init(text: String, selection: NSRange, tabWidth: Int = 4, insertSpaces: Bool = true, lineEnding: LineEnding = .lf) {
        self.init(text: text as NSString, selections: [selection], tabWidth: tabWidth, insertSpaces: insertSpaces, lineEnding: lineEnding)
    }

    /// From the start of the first selected range to the end of the last.
    public var selection: NSRange {
        let first = selections.first!, last = selections.last!
        return NSRange(location: first.location, length: NSMaxRange(last) - first.location)
    }

    public var hasSelection: Bool { selections.contains { $0.length > 0 } }
    public var isColumn: Bool { selections.count > 1 }

    /// One unit of indentation, as typed.
    public var indentUnit: String { insertSpaces ? String(repeating: " ", count: indentWidth) : "\t" }

    /// The selected lines, or the current line.
    public var selectedLines: NSRange { text.lineSpan(for: selection) }

    /// The selected lines, or every line when nothing is selected.
    public var selectedLinesOrAll: NSRange {
        hasSelection ? selectedLines : NSRange(location: 0, length: text.length)
    }
}

/// One replacement and the selection to show afterwards, in the new text.
public struct TextChange: Equatable {
    public var range: NSRange
    public var replacement: String
    public var selections: [NSRange]

    public init(range: NSRange, replacement: String, selections: [NSRange]) {
        self.range = range
        self.replacement = replacement
        self.selections = selections
    }

    public init(range: NSRange, replacement: String, selection: NSRange) {
        self.init(range: range, replacement: replacement, selections: [selection])
    }

    /// Replaces `range` and selects the whole replacement.
    public init(range: NSRange, selecting replacement: String) {
        self.init(range: range, replacement: replacement,
                  selection: NSRange(location: range.location, length: replacement.utf16.count))
    }

    /// Shrinks the change to the part that really differs, so that undo, colouring
    /// and layout only touch that. Returns nil if nothing would change.
    public func trimmed(in text: NSString) -> TextChange? {
        let old = Array(text.substring(with: range).utf16), new = Array(replacement.utf16)
        var prefix = 0
        while prefix < old.count, prefix < new.count, old[prefix] == new[prefix] { prefix += 1 }
        if prefix == old.count, prefix == new.count { return nil }
        // Never split a surrogate pair.
        if prefix > 0, UTF16.isLeadSurrogate(old[prefix - 1]) { prefix -= 1 }
        var suffix = 0
        while suffix < old.count - prefix, suffix < new.count - prefix,
              old[old.count - 1 - suffix] == new[new.count - 1 - suffix] { suffix += 1 }
        if suffix > 0, UTF16.isTrailSurrogate(old[old.count - suffix]) { suffix -= 1 }
        let piece = new[prefix..<(new.count - suffix)]
        return TextChange(range: NSRange(location: range.location + prefix, length: old.count - prefix - suffix),
                          replacement: String(utf16CodeUnits: Array(piece), count: piece.count),
                          selections: selections)
    }
}

/// A line's text and the break that ends it, which is empty for the last line.
public struct Line: Equatable {
    public var text: String
    public var ending: String
    public init(_ text: String, _ ending: String = "") { self.text = text; self.ending = ending }
}

// MARK: Lines in an NSString

/// Line breaks are CR, LF and CRLF, as in `LineIndex`. NSString's own line
/// methods also break at U+2028 and friends, which would disagree with the
/// line numbers.
extension NSString {
    @inline(__always) func isBreak(_ i: Int) -> Bool {
        let c = character(at: i)
        return c == 10 || c == 13
    }

    public func lineStart(at offset: Int) -> Int {
        var i = min(offset, length)
        while i > 0, !isBreak(i - 1) { i -= 1 }
        return i
    }

    /// Where the line containing `offset` ends, before its line break.
    public func lineContentEnd(at offset: Int) -> Int {
        var i = max(0, offset)
        while i < length, !isBreak(i) { i += 1 }
        return i
    }

    /// Where the next line starts, after the break, given where content ends.
    public func lineBreakEnd(_ contentEnd: Int) -> Int {
        guard contentEnd < length else { return contentEnd }
        if character(at: contentEnd) == 13, contentEnd + 1 < length, character(at: contentEnd + 1) == 10 { return contentEnd + 2 }
        return contentEnd + 1
    }

    /// The whole line containing `offset`, including its break.
    public func fullLineRange(at offset: Int) -> NSRange {
        let start = lineStart(at: offset)
        return NSRange(location: start, length: lineBreakEnd(lineContentEnd(at: offset)) - start)
    }

    /// The whole lines touched by `range`, including the last line's break.
    /// A selection that ends at the start of a line doesn't take that line too.
    public func lineSpan(for range: NSRange) -> NSRange {
        let start = lineStart(at: range.location)
        var end = NSMaxRange(range)
        if range.length > 0, end > start, end == lineStart(at: end) { end -= 1 }
        let last = lineBreakEnd(lineContentEnd(at: max(start, end)))
        return NSRange(location: start, length: last - start)
    }

    /// Splits whole lines into their text and breaks.
    public func lines(in range: NSRange) -> [Line] {
        var result = [Line]()
        var i = range.location
        let end = NSMaxRange(range)
        while i < end {
            var j = i
            while j < end, !isBreak(j) { j += 1 }
            let k = j < end ? min(end, lineBreakEnd(j)) : j
            result.append(Line(substring(with: NSRange(location: i, length: j - i)), substring(with: NSRange(location: j, length: k - j))))
            i = k
        }
        if result.isEmpty { result.append(Line("")) }
        return result
    }
}

extension Array where Element == Line {
    public var joined: String { map { $0.text + $0.ending }.joined() }
}

// MARK: Columns

public enum Columns {
    /// The visual width of `text` with tabs expanded, starting at column `from`.
    public static func width<S: StringProtocol>(_ text: S, tabWidth: Int, from: Int = 0) -> Int {
        var column = from
        for unit in text.utf16 {
            if unit == 9 { column = (column / tabWidth + 1) * tabWidth }
            else if !UTF16.isTrailSurrogate(unit) { column += 1 }
        }
        return column
    }

    /// The UTF-16 offset in `text` where visual column `target` starts, or the end.
    public static func offset(of target: Int, in text: String, tabWidth: Int) -> Int {
        var column = 0, offset = 0
        for unit in text.utf16 {
            if column >= target, !UTF16.isTrailSurrogate(unit) { return offset }
            if unit == 9 { column = (column / tabWidth + 1) * tabWidth }
            else if !UTF16.isTrailSurrogate(unit) { column += 1 }
            offset += 1
        }
        return offset
    }

    /// Leading blanks: their length in UTF-16 units and their visual width.
    public static func indent(of text: String, tabWidth: Int) -> (length: Int, width: Int) {
        var length = 0
        for unit in text.utf16 { if unit == 32 || unit == 9 { length += 1 } else { break } }
        let prefix = String(text.utf16.prefix(length))!
        return (length, width(prefix, tabWidth: tabWidth))
    }

    /// Blanks that fill `width` columns.
    public static func blanks(_ width: Int, tabWidth: Int, useTabs: Bool) -> String {
        guard useTabs else { return String(repeating: " ", count: max(0, width)) }
        return String(repeating: "\t", count: max(0, width) / tabWidth) + String(repeating: " ", count: max(0, width) % tabWidth)
    }
}

extension String {
    var utf16Count: Int { utf16.count }
    var isBlank: Bool { utf16.allSatisfy { $0 == 32 || $0 == 9 } }
    func trimmingTrailingBlanks() -> String {
        var units = Array(utf16)
        while let last = units.last, last == 32 || last == 9 { units.removeLast() }
        return String(utf16CodeUnits: units, count: units.count)
    }
    func trimmingBlanks() -> String {
        var units = Array(utf16)[...]
        while let first = units.first, first == 32 || first == 9 { units.removeFirst() }
        while let last = units.last, last == 32 || last == 9 { units.removeLast() }
        return String(utf16CodeUnits: Array(units), count: units.count)
    }
}
