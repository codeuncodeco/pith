import Foundation

/// Notepad2's Block menu: commands on a selection or on the selected lines.
public enum BlockCommands {

    /// Rewrites each selected range, keeping the text between them. The new
    /// pieces end up selected, or with an empty selection the caret follows the text.
    public static func mapSelections(_ ctx: EditContext, _ transform: (String) -> String?) -> TextChange? {
        let whole = ctx.selection
        var out = "", selections = [NSRange](), cursor = whole.location, changed = false
        for range in ctx.selections {
            out += ctx.text.substring(with: NSRange(location: cursor, length: range.location - cursor))
            let old = ctx.text.substring(with: range)
            let new = transform(old) ?? old
            if new != old { changed = true }
            let start = whole.location + out.utf16Count
            out += new
            selections.append(NSRange(location: start, length: new.utf16Count))
            cursor = NSMaxRange(range)
        }
        guard changed else { return nil }
        return TextChange(range: whole, replacement: out, selections: selections)
    }

    // MARK: Enclose and duplicate

    /// Puts `open` before and `close` after each selection. With nothing selected
    /// the caret ends up between them.
    public static func enclose(_ ctx: EditContext, open: String, close: String) -> TextChange? {
        guard !open.isEmpty || !close.isEmpty else { return nil }
        guard var change = mapSelections(ctx, { open + $0 + close }) else { return nil }
        let o = open.utf16Count, c = close.utf16Count
        change.selections = change.selections.map { NSRange(location: $0.location + o, length: $0.length - o - c) }
        return change
    }

    /// Inserts a copy of the selection after it, or of the line when nothing is selected.
    public static func duplicateSelection(_ ctx: EditContext) -> TextChange? {
        guard ctx.hasSelection else { return LineCommands.duplicate(ctx) }
        guard var change = mapSelections(ctx, { $0 + $0 }) else { return nil }
        change.selections = change.selections.map { NSRange(location: $0.location, length: $0.length / 2) }
        return change
    }

    // MARK: Lines in a block

    /// Notepad2's rule for which lines a block command touches. Without a
    /// selection that is the whole text. A partly selected first line is left
    /// out when `skipPartialFirst`, and the last when the selection ends at its start.
    static func blockLines(_ ctx: EditContext, skipPartialFirst: Bool) -> NSRange {
        guard ctx.hasSelection else { return NSRange(location: 0, length: ctx.text.length) }
        let text = ctx.text, sel = ctx.selection
        var start = text.lineStart(at: sel.location)
        if skipPartialFirst, sel.location > start {
            start = text.lineBreakEnd(text.lineContentEnd(at: sel.location))
        }
        let span = text.lineSpan(for: NSRange(location: start, length: max(0, NSMaxRange(sel) - start)))
        return start > NSMaxRange(sel) ? NSRange(location: start, length: 0) : span
    }

    /// Replaces the lines in `range` with transformed ones and selects them all
    /// when something was selected.
    static func rewriteLines(_ ctx: EditContext, _ range: NSRange, _ transform: ([Line]) -> [Line]) -> TextChange? {
        let old = ctx.text.lines(in: range)
        let new = transform(old)
        guard new != old else { return nil }
        let out = new.joined
        if ctx.hasSelection { return TextChange(range: range, selecting: out) }
        return TextChange(range: range, replacement: out, selection: NSRange(location: caret(ctx.selection.location, from: old, to: new, at: range.location), length: 0))
    }

    /// Keeps the caret on the same line number and column after lines are rewritten.
    static func caret(_ offset: Int, from old: [Line], to new: [Line], at start: Int) -> Int {
        let oldTotal = old.reduce(0) { $0 + $1.text.utf16Count + $1.ending.utf16Count }
        let newTotal = new.reduce(0) { $0 + $1.text.utf16Count + $1.ending.utf16Count }
        if offset >= start + oldTotal { return start + newTotal + (offset - start - oldTotal) }
        var position = start, line = 0
        while line < old.count - 1, position + old[line].text.utf16Count + old[line].ending.utf16Count <= offset {
            position += old[line].text.utf16Count + old[line].ending.utf16Count
            line += 1
        }
        let column = offset - position
        guard !new.isEmpty else { return start }
        let target = min(line, new.count - 1)
        let before = new[..<target].reduce(0) { $0 + $1.text.utf16Count + $1.ending.utf16Count }
        // A caret at the end of a line stays at the end.
        let atEnd = column >= old[line].text.utf16Count
        return start + before + (atEnd ? new[target].text.utf16Count : min(column, new[target].text.utf16Count))
    }

    // MARK: Padding and stripping

    /// Pads lines with spaces to the width of the widest. A selection within
    /// one line pads the whole text.
    public static func padWithSpaces(_ ctx: EditContext) -> TextChange? {
        let text = ctx.text, sel = ctx.selection
        let oneLine = text.lineStart(at: sel.location) == text.lineStart(at: NSMaxRange(sel)) && !ctx.isColumn
        let range = oneLine ? NSRange(location: 0, length: text.length) : text.lineSpan(for: sel)
        return rewriteLines(ctx, range) { lines in
            let widest = lines.map { Columns.width($0.text, tabWidth: ctx.tabWidth) }.max() ?? 0
            return lines.map { Line($0.text + String(repeating: " ", count: widest - Columns.width($0.text, tabWidth: ctx.tabWidth)), $0.ending) }
        }
    }

    public static func stripFirstCharacter(_ ctx: EditContext) -> TextChange? {
        rewriteLines(ctx, blockLines(ctx, skipPartialFirst: true)) { lines in
            lines.map { var l = $0; if !l.text.isEmpty { l.text.removeFirst() }; return l }
        }
    }

    public static func stripLastCharacter(_ ctx: EditContext) -> TextChange? {
        var range = blockLines(ctx, skipPartialFirst: false)
        if ctx.hasSelection {
            // Notepad2 leaves out a last line the selection doesn't reach the end of.
            let text = ctx.text, end = NSMaxRange(ctx.selection)
            if end < text.lineContentEnd(at: end), end > range.location {
                let lastStart = text.lineStart(at: end)
                range.length = lastStart - range.location
            }
            if ctx.selection.location >= text.lineContentEnd(at: ctx.selection.location), ctx.selection.location > range.location {
                let next = text.lineBreakEnd(text.lineContentEnd(at: ctx.selection.location))
                range = NSRange(location: next, length: max(0, NSMaxRange(range) - next))
            }
        }
        return rewriteLines(ctx, range) { lines in
            lines.map { var l = $0; if !l.text.isEmpty { l.text.removeLast() }; return l }
        }
    }

    /// Removes spaces and tabs at the ends of lines, in the selected lines or everywhere.
    public static func stripTrailingBlanks(_ ctx: EditContext) -> TextChange? {
        rewriteLines(ctx, ctx.selectedLinesOrAll) { lines in lines.map { Line($0.text.trimmingTrailingBlanks(), $0.ending) } }
    }

    /// Turns runs of spaces and tabs into one space and drops them at the
    /// start and end of lines. From Notepad2's `EditCompressSpaces`.
    public static func compressWhitespace(_ ctx: EditContext) -> TextChange? {
        let text = ctx.text
        let range = ctx.hasSelection ? ctx.selection : NSRange(location: 0, length: text.length)
        var atLineStart = range.location == text.lineStart(at: range.location)
        let atLineEnd = NSMaxRange(range) == text.lineContentEnd(at: NSMaxRange(range))
        let units = Array(text.substring(with: range).utf16)
        var out = [UInt16]()
        out.reserveCapacity(units.count)
        var i = 0
        while i < units.count {
            let u = units[i]
            if u == 32 || u == 9 {
                while i + 1 < units.count, units[i + 1] == 32 || units[i + 1] == 9 { i += 1 }
                let next = i + 1 < units.count ? units[i + 1] : 0
                if !atLineStart, next != 10, next != 13, !(next == 0 && atLineEnd) { out.append(32) }
            } else {
                atLineStart = u == 10 || u == 13
                out.append(u)
            }
            i += 1
        }
        let replacement = String(utf16CodeUnits: out, count: out.count)
        guard replacement != text.substring(with: range) else { return nil }
        if ctx.hasSelection { return TextChange(range: range, selecting: replacement) }
        return TextChange(range: range, replacement: replacement, selection: NSRange(location: min(ctx.selection.location, out.count), length: 0))
    }

    /// Removes blank lines, or with `merge` turns each run of them into one.
    /// Lines of only spaces and tabs count as blank.
    public static func removeBlankLines(_ ctx: EditContext, merge: Bool) -> TextChange? {
        rewriteLines(ctx, blockLines(ctx, skipPartialFirst: true)) { lines in
            var out = [Line](), previousBlank = false
            for (k, line) in lines.enumerated() {
                let blank = line.text.isBlank
                // A blank last line without a break is the end of the file, not a line to remove.
                if blank, k == lines.count - 1, line.ending.isEmpty, line.text.isEmpty { out.append(line); continue }
                if blank, !merge || previousBlank { continue }
                out.append(line)
                previousBlank = blank
            }
            return out
        }
    }

    // MARK: Modify Lines

    /// Adds text before and after each selected line. `$(L)` is the line number,
    /// `$(N)` counts from 1 and `$(I)` from 0; `$(0L)`, `$(0N)` and `$(0I)` pad
    /// with zeros. From Notepad2's `EditModifyLines`.
    public static func modifyLines(_ ctx: EditContext, prefix: String, append: String, firstLineNumber: Int) -> TextChange? {
        guard !prefix.isEmpty || !append.isEmpty else { return nil }
        let span = ctx.selectedLines
        let count = ctx.text.lines(in: span).count
        func expand(_ template: String, _ k: Int) -> String {
            guard template.contains("$(") else { return template }
            var s = template
            let values: [(String, Int, Int)] = [
                ("L", firstLineNumber + k, firstLineNumber + count - 1), ("N", k + 1, count), ("I", k, count - 1),
            ]
            for (name, value, largest) in values {
                let width = String(max(0, largest)).count
                s = s.replacingOccurrences(of: "$(0\(name))", with: String(repeating: "0", count: max(0, width - String(value).count)) + String(value))
                s = s.replacingOccurrences(of: "$(\(name))", with: String(repeating: " ", count: max(0, width - String(value).count)) + String(value))
            }
            return s
        }
        var change = rewriteLines(ctx, span) { lines in
            lines.enumerated().map { k, line in Line(expand(prefix, k) + line.text + expand(append, k), line.ending) }
        }
        if change != nil, !ctx.hasSelection { change!.selections = [NSRange(location: span.location, length: 0)] }
        return change
    }

    // MARK: Align

    public enum Alignment: Int, CaseIterable, Sendable { case left, right, center, justify, justifyParagraphs }

    /// Aligns the words of the selected lines between the shallowest indent and
    /// the end of the longest line. From Notepad2's `EditAlignText`.
    public static func align(_ ctx: EditContext, _ mode: Alignment) -> TextChange? {
        let span = ctx.selectedLines
        let tab = ctx.tabWidth
        return rewriteLines(ctx, span) { lines in
            let content = lines.filter { !$0.text.isBlank }
            guard !content.isEmpty else { return lines.map { Line("", $0.ending) } }
            let minIndent = content.map { Columns.indent(of: $0.text, tabWidth: tab).width }.min()!
            let maxLength = content.map { Columns.width($0.text.trimmingTrailingBlanks(), tabWidth: tab) }.max()!
            let indent = Columns.blanks(minIndent, tabWidth: tab, useTabs: !ctx.insertSpaces)
            let room = maxLength - minIndent
            return lines.enumerated().map { k, line in
                guard !line.text.isBlank else { return Line("", line.ending) }
                let words = line.text.split(whereSeparator: { $0 == " " || $0 == "\t" }).map(String.init)
                let wordsLength = words.reduce(0) { $0 + $1.count }
                switch mode {
                case .justify, .justifyParagraphs:
                    let nextBlank = k + 1 >= lines.count || lines[k + 1].text.isBlank
                    let stretch = words.count > 1 && wordsLength >= 2 &&
                        (mode == .justify || !nextBlank || lines.count == 1 || Double(wordsLength) > Double(room) * 0.75)
                    guard stretch else { return Line(indent + words.joined(separator: " "), line.ending) }
                    let gaps = words.count - 1
                    let each = max(1, (room - wordsLength) / gaps), extra = max(0, (room - wordsLength) % gaps)
                    var out = words[0]
                    for i in 1..<words.count {
                        out += String(repeating: " ", count: each + (i > gaps - extra ? 1 : 0)) + words[i]
                    }
                    return Line(indent + out, line.ending)
                case .left:
                    return Line(indent + words.joined(separator: " "), line.ending)
                case .right, .center:
                    let spare = max(0, room - wordsLength - words.count + 1)
                    var odd = spare % 2
                    var out = String(repeating: " ", count: mode == .right ? spare : (spare - odd) / 2)
                    for (i, word) in words.enumerated() {
                        out += word
                        if i < words.count - 1 { out += " " }
                        if mode == .center, words.count > 1, odd > 0, i + 1 >= words.count / 2, i < words.count - 1 { out += " "; odd -= 1 }
                    }
                    return Line(indent + out, line.ending)
                }
            }
        }
    }

    // MARK: Sort

    public struct SortOptions: OptionSet, Sendable {
        public let rawValue: Int
        public init(rawValue: Int) { self.rawValue = rawValue }
        public static let descending = SortOptions(rawValue: 1)
        public static let shuffle = SortOptions(rawValue: 2)
        public static let mergeDuplicates = SortOptions(rawValue: 4)
        public static let removeDuplicates = SortOptions(rawValue: 8)
        public static let removeUnique = SortOptions(rawValue: 16)
        public static let ignoreCase = SortOptions(rawValue: 32)
        public static let numbers = SortOptions(rawValue: 64)
        public static let byColumn = SortOptions(rawValue: 128)
    }

    /// Sorts the selected lines, or every line. Line breaks are made consistent,
    /// and a last line without a break stays without one. From Notepad2's `EditSortLines`.
    public static func sort<R: RandomNumberGenerator>(_ ctx: EditContext, _ options: SortOptions, column: Int, random: inout R) -> TextChange? {
        let range = ctx.hasSelection ? ctx.text.lineSpan(for: ctx.selection) : NSRange(location: 0, length: ctx.text.length)
        var lines = ctx.text.lines(in: range)
        // A final empty line after the last break isn't a line to sort.
        let trailingEmpty = lines.count > 1 && lines.last!.text.isEmpty && lines.last!.ending.isEmpty
        if trailingEmpty { lines.removeLast() }
        guard lines.count >= 2 else { return nil }
        let lastHadBreak = !lines.last!.ending.isEmpty
        var texts = lines.map(\.text)

        func key(_ s: String) -> String {
            guard options.contains(.byColumn), column > 0 else { return s }
            return String(s.utf16.dropFirst(Columns.offset(of: column, in: s, tabWidth: ctx.tabWidth))) ?? ""
        }
        if options.contains(.shuffle) {
            texts.shuffle(using: &random)
        } else {
            // Keys are worked out once. Comparing Strings through Foundation
            // converts both on every call, which is several times slower.
            let compare: (Int, Int) -> ComparisonResult
            if options.contains(.numbers) {
                let keys = texts.map { key($0) as NSString }
                let ignoreCase = options.contains(.ignoreCase)
                compare = { i, j in
                    ignoreCase ? keys[i].localizedStandardCompare(keys[j] as String) : keys[i].compare(keys[j] as String, options: [.numeric])
                }
            } else {
                // Code unit order, as Notepad2's StrCmp and StrCmpI.
                let keys = texts.map { Array((options.contains(.ignoreCase) ? key($0).lowercased() : key($0)).utf16) }
                compare = { i, j in
                    let a = keys[i], b = keys[j]
                    for k in 0..<min(a.count, b.count) where a[k] != b[k] { return a[k] < b[k] ? .orderedAscending : .orderedDescending }
                    return a.count == b.count ? .orderedSame : a.count < b.count ? .orderedAscending : .orderedDescending
                }
            }
            let descending = options.contains(.descending)
            let order = texts.indices.sorted { i, j in
                let c = compare(i, j)
                if c == .orderedSame { return i < j }
                return descending ? c == .orderedDescending : c == .orderedAscending
            }
            texts = order.map { texts[$0] }

            if !options.isDisjoint(with: [.mergeDuplicates, .removeDuplicates, .removeUnique]) {
                func same(_ a: String, _ b: String) -> Bool {
                    options.contains(.ignoreCase) ? a.compare(b, options: [.caseInsensitive]) == .orderedSame : a == b
                }
                var kept = [String](), i = 0
                while i < texts.count {
                    var j = i + 1
                    while j < texts.count, same(texts[i], texts[j]) { j += 1 }
                    let group = texts[i..<j]
                    let duplicated = group.count > 1
                    if duplicated && options.contains(.removeDuplicates) {}
                    else if !duplicated && options.contains(.removeUnique) {}
                    else if duplicated && options.contains(.mergeDuplicates) { kept.append(group.last!) }
                    else { kept += group }
                    i = j
                }
                texts = kept
            }
        }
        let eol = ctx.lineEnding.string
        var out = texts.enumerated().map { k, t in t + (k < texts.count - 1 || lastHadBreak ? eol : "") }.joined()
        if texts.isEmpty { out = "" }
        let replaced = NSRange(location: range.location, length: range.length)
        guard out != ctx.text.substring(with: replaced) else { return nil }
        if ctx.hasSelection { return TextChange(range: replaced, selecting: out) }
        return TextChange(range: replaced, replacement: out, selection: NSRange(location: range.location, length: 0))
    }

    public static func sort(_ ctx: EditContext, _ options: SortOptions, column: Int = 0) -> TextChange? {
        var random = SystemRandomNumberGenerator()
        return sort(ctx, options, column: column, random: &random)
    }
}
