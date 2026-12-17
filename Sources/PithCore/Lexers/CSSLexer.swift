/// CSS, including nested rules, and SCSS and Less with `//` comments.
/// Properties are recognised by position, not from a list, so new ones never
/// look like mistakes.
enum CSSLexer {
    // Bit 0: inside a comment. Bit 1: inside a value. Bits 8 and up: brace depth.
    private static let comment: LineState = 1, value: LineState = 2

    static func lex<S: TokenSink>(_ c: Units, _ range: Range<Int>, _ state: LineState, _ sink: inout S, lineComments: Bool = false) -> LineState {
        var i = range.lowerBound
        let end = range.upperBound
        var inComment = state & comment != 0
        var inValue = state & value != 0
        var depth = state >> 8
        var inDeclaration: Bool? = nil     // nil until the current statement has been looked at

        while i < end {
            let start = i
            if inComment {
                while i < end, !(c[i] == ch("*") && c.at(i + 1, end) == ch("/")) { i += 1 }
                if i < end { i += 2; inComment = false }
                sink.token(start..<i, .comment)
                continue
            }
            let u = c[i]
            if u.isBlank || u.isNewline { i += 1; continue }
            // `//` but not the one in url(http://…).
            if lineComments, u == ch("/"), c.at(i + 1, end) == ch("/"), i == range.lowerBound || (c[i - 1] != ch(":") && c[i - 1] != ch("(")) {
                var stop = end
                while stop > i, c[stop - 1].isNewline { stop -= 1 }
                sink.token(i..<stop, .comment)
                i = end
                continue
            }
            if u == ch("/"), c.at(i + 1, end) == ch("*") {
                sink.token(i..<i + 2, .comment)
                i += 2
                inComment = true
                continue
            }
            if !inValue, inDeclaration == nil, u != ch("{"), u != ch("}") {
                // SCSS and Less variables are declarations even outside rules.
                inDeclaration = (lineComments && (u == ch("$") || u == ch("@")) && variableDeclaration(c, i, end)) || isDeclaration(c, i, end, depth)
            }
            if lineComments, u == ch("$"), c.at(i + 1, end).isWord {
                i = skipName(c, i + 1, end)
                sink.token(start..<i, .property)
                continue
            }

            switch u {
            case ch("{"):
                depth = min(depth + 1, 0xFFFFFF); inValue = false; inDeclaration = nil; i += 1
            case ch("}"):
                depth = depth > 0 ? depth - 1 : 0; inValue = false; inDeclaration = nil; i += 1
            case ch(";"):
                inValue = false; inDeclaration = nil; i += 1
            case ch("\""), ch("'"):
                i = c.skipString(i + 1, end, quote: u).end
                sink.token(start..<i, .string)
            case ch("@"):
                i = skipName(c, i + 1, end)
                sink.token(start..<i, .keyword)
            case ch("!") where inValue:
                i = skipName(c, c.skipBlanks(i + 1, end), end)
                sink.token(start..<i, .keyword)
            case ch(":") where inDeclaration == true && !inValue:
                inValue = true; i += 1
            case ch("#"), ch("."):
                if u == ch("."), c.at(i + 1, end).isDigit { i = c.skipNumber(i, end) } else { i = skipName(c, i + 1, end) }
                let isNumber = inValue || (u == ch(".") && c.at(start + 1, end).isDigit)
                sink.token(start..<i, isNumber ? .number : .attribute)
            case ch(":"):
                while i < end, c[i] == ch(":") { i += 1 }
                i = skipName(c, i, end)
                if i > start + 1, inDeclaration == false { sink.token(start..<i, .type) }
            default:
                let signed = (u == ch("-") || u == ch("+")) && (c.at(i + 1, end).isDigit || c.at(i + 1, end) == ch("."))
                if u.isDigit || signed {
                    i = c.skipNumber(signed ? i + 1 : i, end)
                    sink.token(start..<i, .number)
                } else if u.isWord || u == ch("-") {
                    i = skipName(c, i, end)
                    if !inValue { sink.token(start..<i, inDeclaration == true ? .property : .tag) }
                } else {
                    i += 1
                }
            }
        }
        return (inComment ? comment : 0) | (inValue ? value : 0) | depth << 8
    }

    /// `$name:` or `@name:`.
    private static func variableDeclaration(_ c: Units, _ start: Int, _ end: Int) -> Bool {
        let stop = skipName(c, start + 1, end)
        return stop > start + 1 && c.at(c.skipBlanks(stop, end), end) == ch(":")
    }

    /// Looks ahead on the line: `a:hover {` is a selector, `color: red;` a declaration.
    private static func isDeclaration(_ c: Units, _ start: Int, _ end: Int, _ depth: UInt32) -> Bool {
        for i in start..<end {
            if c[i] == ch("{") { return false }
            if c[i] == ch(";") || c[i] == ch("}") { break }
        }
        return depth > 0
    }

    private static func skipName(_ c: Units, _ i: Int, _ end: Int) -> Int {
        var i = i
        while i < end, c[i].isWord || c[i] == ch("-") { i += 1 }
        return i
    }
}
