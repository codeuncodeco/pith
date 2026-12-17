import Foundation

/// What to look for. Plain text and regular expressions both run on
/// NSRegularExpression, so they behave the same way at line ends.
public struct SearchQuery: Equatable, Sendable {
    public var text: String
    public var replacement: String
    public var regex: Bool
    public var caseSensitive: Bool
    public var wholeWord: Bool
    public var wordStart: Bool
    /// In plain text, `\n`, `\t`, `\xHH` and friends stand for those characters.
    public var backslashes: Bool

    public init(_ text: String, replacement: String = "", regex: Bool = false, caseSensitive: Bool = false,
                wholeWord: Bool = false, wordStart: Bool = false, backslashes: Bool = false) {
        self.text = text
        self.replacement = replacement
        self.regex = regex
        self.caseSensitive = caseSensitive
        self.wholeWord = wholeWord
        self.wordStart = wordStart
        self.backslashes = backslashes
    }

    public func expression() throws -> NSRegularExpression {
        var pattern: String
        if regex {
            // Notepad2's word anchors.
            pattern = text.replacingOccurrences(of: "\\<", with: "\\b(?=\\w)").replacingOccurrences(of: "\\>", with: "\\b(?<=\\w)")
        } else {
            pattern = NSRegularExpression.escapedPattern(for: backslashes ? ConvertCommands.transformBackslashes(text) : text)
        }
        if wholeWord { pattern = "(?<!\\w)(?:\(pattern))(?!\\w)" }
        else if wordStart { pattern = "(?<!\\w)(?:\(pattern))" }
        var options: NSRegularExpression.Options = [.anchorsMatchLines]
        if !caseSensitive { options.insert(.caseInsensitive) }
        return try NSRegularExpression(pattern: pattern, options: options)
    }

    /// The replacement as an NSRegularExpression template. With regular
    /// expressions, `\1` and `$1` both mean the first group, and `\n` and `\t`
    /// a line break and a tab.
    public func template(clipboard: String? = nil) -> String {
        if replacement == "^c", let clipboard { return NSRegularExpression.escapedTemplate(for: clipboard) }
        guard regex else {
            return NSRegularExpression.escapedTemplate(for: backslashes ? ConvertCommands.transformBackslashes(replacement) : replacement)
        }
        var out = "", chars = Array(replacement), i = 0
        while i < chars.count {
            let c = chars[i]
            if c == "\\", i + 1 < chars.count {
                let n = chars[i + 1]
                switch n {
                case "0"..."9": out += "$\(n)"
                case "n": out += "\n"
                case "r": out += "\r"
                case "t": out += "\t"
                default: out += "\\\(n)"
                }
                i += 2
            } else {
                out.append(c)
                i += 1
            }
        }
        return out
    }
}

public enum TextSearch {
    private static let bounds: NSRegularExpression.MatchingOptions = [.withTransparentBounds, .withoutAnchoringBounds]

    /// The next match after `selection`, or before it going backwards. Wraps
    /// around the ends when `wrap` is true; `wrapped` reports whether it did.
    public static func next(_ regex: NSRegularExpression, in text: NSString, from selection: NSRange,
                            backwards: Bool, wrap: Bool) -> (range: NSRange, wrapped: Bool)? {
        // Bridging copies a mutable string, so do it once.
        let string = text as String
        if backwards {
            if let r = last(regex, in: string, length: text.length, before: selection.location, excluding: selection) { return (r, false) }
            guard wrap, let r = last(regex, in: string, length: text.length, before: text.length, excluding: selection) else { return nil }
            return (r, true)
        }
        var start = NSMaxRange(selection)
        // An empty match where the caret already is would be found forever.
        if selection.length == 0, let m = regex.firstMatch(in: string, options: bounds, range: NSRange(location: start, length: text.length - start)),
           m.range.length == 0, m.range.location == start {
            start += 1
        }
        if start <= text.length, let m = regex.firstMatch(in: string, options: bounds, range: NSRange(location: start, length: text.length - start)) {
            return (m.range, false)
        }
        guard wrap, let m = regex.firstMatch(in: string, options: bounds, range: NSRange(location: 0, length: min(text.length, NSMaxRange(selection)))) else { return nil }
        return (m.range, true)
    }

    /// The last match that ends at or before `limit`, searching back in growing pieces.
    private static func last(_ regex: NSRegularExpression, in string: String, length: Int, before limit: Int, excluding: NSRange) -> NSRange? {
        var chunk = 1 << 16
        while true {
            let low = max(0, limit - chunk)
            var found: NSRange?
            regex.enumerateMatches(in: string, options: bounds, range: NSRange(location: low, length: limit - low)) { m, _, _ in
                if let m, m.range != excluding { found = m.range }
            }
            if found != nil || low == 0 { return found }
            chunk *= 4
        }
    }

    /// Every match in `range`, stopping early if `cancelled` says so.
    public static func all(_ regex: NSRegularExpression, in text: NSString, range: NSRange? = nil, limit: Int = .max,
                           cancelled: () -> Bool = { false }) -> [NSRange] {
        var out = [NSRange]()
        regex.enumerateMatches(in: text as String, options: bounds, range: range ?? NSRange(location: 0, length: text.length)) { m, _, stop in
            if let m { out.append(m.range) }
            if out.count >= limit || (out.count % 4096 == 0 && cancelled()) { stop.pointee = true }
        }
        return out
    }

    /// The text that replaces one match.
    public static func replacement(_ regex: NSRegularExpression, in text: NSString, match: NSRange, template: String) -> String? {
        let string = text as String
        guard let m = regex.firstMatch(in: string, options: bounds, range: match), m.range == match else { return nil }
        return regex.replacementString(for: m, in: string, offset: 0, template: template)
    }

    /// Replaces every match in `range` as one change. Returns nil when there are none.
    public static func replaceAll(_ regex: NSRegularExpression, in text: NSString, range: NSRange, template: String,
                                  keepSelection: Bool) -> (change: TextChange, count: Int)? {
        var out = "", cursor = range.location, count = 0
        let string = text as String
        regex.enumerateMatches(in: string, options: bounds, range: range) { m, _, _ in
            guard let m else { return }
            out += text.substring(with: NSRange(location: cursor, length: m.range.location - cursor))
            out += regex.replacementString(for: m, in: string, offset: 0, template: template)
            cursor = NSMaxRange(m.range)
            count += 1
        }
        guard count > 0 else { return nil }
        out += text.substring(with: NSRange(location: cursor, length: NSMaxRange(range) - cursor))
        let selection = keepSelection ? NSRange(location: range.location, length: out.utf16.count) : NSRange(location: range.location + out.utf16.count, length: 0)
        return (TextChange(range: range, replacement: out, selection: selection), count)
    }
}
