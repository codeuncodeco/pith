/// INI, .env, TOML, .properties and friends. Every line stands alone.
enum ConfigLexer {
    static func lex<S: TokenSink>(_ c: Units, _ range: Range<Int>, _ state: LineState, _ sink: inout S) -> LineState {
        guard S.wantsTokens else { return 0 }
        var end = range.upperBound
        while end > range.lowerBound, c[end - 1].isNewline { end -= 1 }
        var i = c.skipBlanks(range.lowerBound, end)
        guard i < end else { return 0 }

        if c[i] == ch("#") || c[i] == ch(";") || c[i] == ch("!") { sink.token(i..<end, .comment); return 0 }
        if c[i] == ch("[") {
            let close = (i..<end).last { c[$0] == ch("]") } ?? end - 1
            sink.token(i..<close + 1, .tag)
            return 0
        }
        guard let separator = (i..<end).first(where: { c[$0] == ch("=") || c[$0] == ch(":") }) else { return 0 }
        var key = separator
        while key > i, c[key - 1].isBlank { key -= 1 }
        sink.token(i..<key, .property)

        i = separator + 1
        while i < end {
            let start = i, u = c[i]
            if u == ch("\"") || u == ch("'") {
                i = c.skipString(i + 1, end, quote: u).end
                sink.token(start..<i, .string)
            } else if (u == ch("#") || u == ch(";")), c[i - 1].isBlank {
                sink.token(i..<end, .comment)
                return 0
            } else if u.isDigit {
                i = c.skipNumber(i, end)
                sink.token(start..<i, .number)
            } else if u.isWord {
                i = c.skipWord(i, end)
            } else {
                i += 1
            }
        }
        return 0
    }
}
