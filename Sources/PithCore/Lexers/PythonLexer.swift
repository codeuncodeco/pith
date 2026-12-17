enum PythonLexer {
    // 1 and 2: inside ''' or """. 3 and 4: ' or " continued with a backslash.
    private static let keywords = WordSet("""
        and as assert async await break case class continue def del elif else except False finally for from global if \
        import in is lambda match None nonlocal not or pass raise return True try while with yield
        """)
    private static let names = WordSet("""
        self cls print len range str int float bool bytes list dict set tuple object type super isinstance open \
        enumerate zip map filter sorted min max sum any all abs repr input iter next
        """)

    static func lex<S: TokenSink>(_ c: Units, _ range: Range<Int>, _ state: LineState, _ sink: inout S) -> LineState {
        var i = range.lowerBound
        let end = range.upperBound
        var state = state
        var atStart = true

        while i < end {
            let start = i
            if state == 1 || state == 2 {
                let quote = state == 1 ? ch("'") : ch("\"")
                while i < end, !(c[i] == quote && c.at(i + 1, end) == quote && c.at(i + 2, end) == quote) {
                    i += c[i] == ch("\\") ? 2 : 1
                }
                if i < end { i += 3; state = 0 }
                i = min(i, end)
                sink.token(start..<i, .string)
                continue
            }
            if state == 3 || state == 4 {
                let s = c.skipString(i, end, quote: state == 3 ? ch("'") : ch("\""))
                i = s.end
                sink.token(start..<i, .string)
                if s.escaped { return state }
                state = 0
                continue
            }

            let u = c[i]
            if u.isBlank || u.isNewline { i += 1; continue }
            defer { atStart = false }

            if u == ch("#") {
                i = end
                while i > start, c[i - 1].isNewline { i -= 1 }
                sink.token(start..<i, .comment)
                return 0
            }
            if u == ch("'") || u == ch("\"") {
                i = openString(c, start, i, end, &state, &sink)
                if state >= 3 { return state }
            } else if u.isDigit || (u == ch(".") && c.at(i + 1, end).isDigit) {
                i = c.skipNumber(i, end)
                sink.token(start..<i, .number)
            } else if u.isWord {
                i = c.skipWord(i, end)
                let next = c.at(i, end)
                if i - start <= 2, next == ch("'") || next == ch("\""), isPrefix(c, start..<i) {
                    i = openString(c, start, i, end, &state, &sink)
                    if state >= 3 { return state }
                } else if S.wantsTokens {
                    if keywords.contains(c, start..<i) { sink.token(start..<i, .keyword) }
                    else if names.contains(c, start..<i) { sink.token(start..<i, .type) }
                }
            } else if u == ch("@"), atStart {
                i += 1
                while i < end, c[i].isWord || c[i] == ch(".") { i += 1 }
                sink.token(start..<i, .attribute)
            } else {
                i += 1
            }
        }
        return state
    }

    private static func isPrefix(_ c: Units, _ range: Range<Int>) -> Bool {
        range.allSatisfy { [ch("r"), ch("b"), ch("u"), ch("f"), ch("t")].contains(c[$0] | 32) }
    }

    /// `quoteAt` is the opening quote; `start` includes any prefix such as `f` or `rb`.
    private static func openString<S: TokenSink>(_ c: Units, _ start: Int, _ quoteAt: Int, _ end: Int,
                                                 _ state: inout LineState, _ sink: inout S) -> Int {
        let quote = c[quoteAt]
        let isDouble = quote == ch("\"")
        if c.at(quoteAt + 1, end) == quote, c.at(quoteAt + 2, end) == quote {
            state = isDouble ? 2 : 1
            sink.token(start..<quoteAt + 3, .string)
            return quoteAt + 3
        }
        let s = c.skipString(quoteAt + 1, end, quote: quote)
        sink.token(start..<s.end, .string)
        if s.escaped { state = isDouble ? 4 : 3 }
        return s.end
    }
}
