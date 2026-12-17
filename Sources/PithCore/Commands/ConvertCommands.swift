import Foundation

/// Notepad2's Convert and Special menus.
public enum ConvertCommands {

    // MARK: Case

    public enum Case: Sendable { case upper, lower, invert, title, sentence }

    /// Changes the case of each selection, or of the word at the caret.
    public static func changeCase(_ ctx: EditContext, _ mode: Case) -> TextChange? {
        var ctx = ctx
        let caret = ctx.hasSelection ? nil : ctx.selection.location
        if !ctx.hasSelection {
            let word = LineCommands.selectWordOrLine(ctx.text, ctx.selection)
            guard word.length > 0, word.location <= ctx.selection.location, NSMaxRange(word) >= ctx.selection.location else { return nil }
            ctx.selections = [word]
        }
        guard var change = BlockCommands.mapSelections(ctx, { convert($0, mode) }) else { return nil }
        if let caret { change.selections = [NSRange(location: caret, length: 0)] }
        return change
    }

    static func convert(_ s: String, _ mode: Case) -> String {
        switch mode {
        case .upper: return s.uppercased()
        case .lower: return s.lowercased()
        case .invert:
            var out = ""
            for c in s {
                let one = String(c), up = one.uppercased(), low = one.lowercased()
                out += up == low ? one : one == up ? low : up
            }
            return out
        case .title:
            // Notepad2's rule: a word starts after anything but a letter or digit,
            // except that an apostrophe inside a word doesn't start a new one.
            var out = "", newWord = true, previousWasWordChar = false
            for c in s {
                let wordChar = c.isLetter || c.isNumber
                if !wordChar, !("'’`´".contains(c) && previousWasWordChar) { newWord = true; out.append(c) }
                else if !wordChar { out.append(c) }
                else {
                    out += newWord ? String(c).uppercased() : String(c).lowercased()
                    newWord = false
                }
                previousWasWordChar = wordChar
            }
            return out
        case .sentence:
            var out = "", newSentence = true
            for c in s {
                if ".;!?\r\n".contains(c) || c == "\r\n" { newSentence = true; out.append(c) }
                else if c.isLetter || c.isNumber {
                    out += newSentence ? String(c).uppercased() : String(c).lowercased()
                    newSentence = false
                } else { out.append(c) }
            }
            return out
        }
    }

    // MARK: Tabs and spaces

    /// Expands tabs to spaces, everywhere or only in indentation.
    public static func tabsToSpaces(_ ctx: EditContext, indentOnly: Bool) -> TextChange? {
        BlockCommands.rewriteLines(ctx, ctx.selectedLinesOrAll) { lines in
            lines.map { line in
                var out = [UInt16](), column = 0, leading = true
                for unit in line.text.utf16 {
                    if unit == 9, !indentOnly || leading {
                        let n = ctx.tabWidth - column % ctx.tabWidth
                        out += Array(repeating: 32, count: n); column += n
                    } else {
                        if unit != 32 && unit != 9 { leading = false }
                        if unit == 9 { column = (column / ctx.tabWidth + 1) * ctx.tabWidth }
                        else if !UTF16.isTrailSurrogate(unit) { column += 1 }
                        out.append(unit)
                    }
                }
                return Line(String(utf16CodeUnits: out, count: out.count), line.ending)
            }
        }
    }

    /// Turns runs of two or more spaces that end on a tab stop into tabs,
    /// everywhere or only in indentation.
    public static func spacesToTabs(_ ctx: EditContext, indentOnly: Bool) -> TextChange? {
        BlockCommands.rewriteLines(ctx, ctx.selectedLinesOrAll) { lines in
            lines.map { line in
                var out = [UInt16](), column = 0, run = 0, leading = true
                for unit in line.text.utf16 {
                    if unit == 32, !indentOnly || leading {
                        run += 1; column += 1
                        if column % ctx.tabWidth == 0 {
                            if run >= 2 || (leading && run >= 1 && ctx.tabWidth == 1) { out.append(9) } else { out += Array(repeating: 32, count: run) }
                            run = 0
                        }
                        continue
                    }
                    out += Array(repeating: 32, count: run); run = 0
                    if unit == 9 {
                        column = (column / ctx.tabWidth + 1) * ctx.tabWidth
                    } else {
                        leading = false
                        if !UTF16.isTrailSurrogate(unit) { column += 1 }
                    }
                    out.append(unit)
                }
                out += Array(repeating: 32, count: run)
                return Line(String(utf16CodeUnits: out, count: out.count), line.ending)
            }
        }
    }

    // MARK: URLs and C strings

    private static let unreserved = CharacterSet(charactersIn: "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789-._~")

    public static func urlEncode(_ ctx: EditContext) -> TextChange? {
        guard ctx.hasSelection else { return nil }
        return BlockCommands.mapSelections(ctx) { $0.addingPercentEncoding(withAllowedCharacters: unreserved) }
    }

    public static func urlDecode(_ ctx: EditContext) -> TextChange? {
        guard ctx.hasSelection else { return nil }
        return BlockCommands.mapSelections(ctx) { $0.removingPercentEncoding }
    }

    public static func escapeC(_ ctx: EditContext) -> TextChange? {
        guard ctx.hasSelection else { return nil }
        return BlockCommands.mapSelections(ctx) {
            $0.replacingOccurrences(of: "\\", with: "\\\\").replacingOccurrences(of: "\"", with: "\\\"").replacingOccurrences(of: "'", with: "\\'")
        }
    }

    public static func unescapeC(_ ctx: EditContext) -> TextChange? {
        guard ctx.hasSelection else { return nil }
        return BlockCommands.mapSelections(ctx) { s in
            var out = "", chars = Array(s), i = 0
            while i < chars.count {
                if chars[i] == "\\", i + 1 < chars.count, "\\\"'".contains(chars[i + 1]) { out.append(chars[i + 1]); i += 2 }
                else { out.append(chars[i]); i += 1 }
            }
            return out
        }
    }

    // MARK: Hex codes

    /// Replaces the selected character, or the one after the caret, with
    /// `\xHH`, `\uHHHH` or `\UHHHHHHHH`.
    public static func characterToHex(_ ctx: EditContext) -> TextChange? {
        let text = ctx.text, sel = ctx.selection
        guard !ctx.isColumn, sel.location < text.length else { return nil }
        let range = sel.length > 0 ? sel : text.rangeOfComposedCharacterSequence(at: sel.location)
        let s = text.substring(with: range)
        guard s.unicodeScalars.count == 1, let scalar = s.unicodeScalars.first, !s.contains("\n"), !s.contains("\r") else { return nil }
        let v = scalar.value
        let code = v <= 0xFF ? String(format: "\\x%02X", v) : v <= 0xFFFF ? String(format: "\\u%04X", v) : String(format: "\\U%08X", v)
        return TextChange(range: range, selecting: code)
    }

    /// Replaces a selected code such as `\x41`, `é`, `x41` or `0x41` with its character.
    public static func hexToCharacter(_ ctx: EditContext) -> TextChange? {
        var range = ctx.selection
        guard !ctx.isColumn, range.length > 0, range.length <= 32 else { return nil }
        var s = ctx.text.substring(with: range)
        guard !s.contains(where: { " \t\r\n-".contains($0) }) else { return nil }
        let lower = s.lowercased()
        if lower.hasPrefix("\\x") || lower.hasPrefix("\\u") || lower.hasPrefix("0x") { s = String(s.dropFirst(2)) }
        else if lower.hasPrefix("x") || lower.hasPrefix("u") {
            s = String(s.dropFirst())
            if range.location > 0, ctx.text.character(at: range.location - 1) == 92 { range = NSRange(location: range.location - 1, length: range.length + 1) }
        }
        guard let value = UInt32(s, radix: 16), let scalar = Unicode.Scalar(value) else { return nil }
        return TextChange(range: range, selecting: String(Character(scalar)))
    }

    // MARK: Numbers

    /// Adds or subtracts one from the selected number, or the number at the caret,
    /// keeping its width and, for hex, its case.
    public static func step(_ ctx: EditContext, by delta: Int) -> TextChange? {
        let text = ctx.text
        guard !ctx.isColumn else { return nil }
        var range = ctx.selection
        if range.length == 0 {
            // A hex number such as 0x1F around the caret, or else a decimal one.
            func expand(_ test: (UInt16) -> Bool) -> NSRange {
                var start = range.location, end = range.location
                while start > 0, test(text.character(at: start - 1)) { start -= 1 }
                while end < text.length, test(text.character(at: end)) { end += 1 }
                return NSRange(location: start, length: end - start)
            }
            let hex = expand { $0.isDigit || (($0 | 32) >= 97 && ($0 | 32) <= 102) || ($0 | 32) == 120 }
            let candidate = text.substring(with: hex)
            if candidate.range(of: "^0[xX][0-9a-fA-F]+$", options: .regularExpression) != nil { range = hex }
            else { range = expand { $0.isDigit } }
        }
        guard range.length > 0, range.length <= 30 else { return nil }
        let s = text.substring(with: range)
        guard !s.contains("-") else { return nil }
        if s.lowercased().hasPrefix("0x"), let value = UInt64(s.dropFirst(2), radix: 16) {
            guard delta > 0 || value > 0 else { return nil }
            let new = delta > 0 ? value + 1 : value - 1
            let upper = s.dropFirst(2).last(where: { $0.isLetter })?.isUppercase ?? false
            var digits = String(new, radix: 16, uppercase: upper)
            digits = String(repeating: "0", count: max(0, s.count - 2 - digits.count)) + digits
            return finish(String(s.prefix(2)) + digits)
        }
        guard s.allSatisfy(\.isASCII), s.allSatisfy(\.isNumber), let value = UInt64(s) else { return nil }
        guard delta > 0 || value > 0 else { return nil }
        let new = String(delta > 0 ? value + 1 : value - 1)
        return finish(String(repeating: "0", count: max(0, s.count - new.count)) + new)
        func finish(_ out: String) -> TextChange {
            ctx.selection.length > 0 ? TextChange(range: range, selecting: out)
                : TextChange(range: range, replacement: out, selection: NSRange(location: range.location + out.utf16Count, length: 0))
        }
    }

    // MARK: Braces

    private static let pairs: [UInt16: (UInt16, Bool)] = [40: (41, true), 91: (93, true), 123: (125, true), 41: (40, false), 93: (91, false), 125: (123, false)]

    /// The bracket at `offset`, or just before it, and its partner. Stops after
    /// `limit` characters so a huge file can't stall typing.
    public static func matchingBrace(_ text: NSString, near offset: Int, limit: Int = 1_000_000) -> (brace: Int, match: Int?)? {
        for at in [offset, offset - 1] where at >= 0 && at < text.length {
            let c = text.character(at: at)
            guard let (partner, forward) = pairs[c] else { continue }
            var depth = 0, i = at, steps = 0
            while i >= 0, i < text.length, steps < limit {
                let u = text.character(at: i)
                if u == c { depth += 1 } else if u == partner { depth -= 1; if depth == 0 { return (at, i) } }
                i += forward ? 1 : -1
                steps += 1
            }
            return (at, nil)
        }
        return nil
    }

    // MARK: Timestamps

    /// Updates `$Date: … $` stamps to now, in the selection or everywhere.
    public static func updateTimestamps(_ ctx: EditContext, now: Date = Date()) -> TextChange? {
        let format = DateFormatter()
        format.locale = Locale(identifier: "en_US_POSIX")
        format.dateFormat = "yyyy/MM/dd HH:mm:ss"
        let stamp = "$Date: \(format.string(from: now)) $"
        let range = ctx.hasSelection ? ctx.selection : NSRange(location: 0, length: ctx.text.length)
        let regex = try! NSRegularExpression(pattern: "\\$Date:[^$\\r\\n]+\\$")
        let original = ctx.text.substring(with: range)
        let out = regex.stringByReplacingMatches(in: original, range: NSRange(location: 0, length: (original as NSString).length),
                                                 withTemplate: NSRegularExpression.escapedTemplate(for: stamp))
        guard out != original else { return nil }
        return TextChange(range: range, replacement: out, selection: ctx.hasSelection ? NSRange(location: range.location, length: out.utf16Count) : ctx.selection)
    }

    // MARK: Backslash escapes

    /// Turns `\n`, `\r`, `\t`, `\\`, `\xHH` and `\uHHHH` into the characters they name.
    public static func transformBackslashes(_ s: String) -> String {
        var out = "", chars = Array(s), i = 0
        while i < chars.count {
            let c = chars[i]
            guard c == "\\", i + 1 < chars.count else { out.append(c); i += 1; continue }
            let n = chars[i + 1]
            switch n {
            case "n": out += "\n"; i += 2
            case "r": out += "\r"; i += 2
            case "t": out += "\t"; i += 2
            case "\\": out += "\\"; i += 2
            case "x", "u":
                let want = n == "x" ? 2 : 4
                let digits = String(chars[(i + 2)..<min(chars.count, i + 2 + want)])
                if digits.count == want, let v = UInt32(digits, radix: 16), let scalar = Unicode.Scalar(v) {
                    out.append(Character(scalar)); i += 2 + want
                } else { out.append(c); i += 1 }
            default: out.append(c); i += 1
            }
        }
        return out
    }
}
