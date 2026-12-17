/// Markdown: headings, lists, quotes, code, links and emphasis.
enum MarkdownLexer {
    // 0 normal; 1 inside ``` fences; 2 inside ~~~ fences; 3 inside an HTML comment.
    static func lex<S: TokenSink>(_ c: Units, _ range: Range<Int>, _ state: LineState, _ sink: inout S) -> LineState {
        var end = range.upperBound
        while end > range.lowerBound, c[end - 1].isNewline { end -= 1 }
        let lineStart = range.lowerBound
        let indent = c.skipBlanks(lineStart, end)
        var i = indent

        if state == 1 || state == 2 {
            let fence = state == 1 ? ch("`") : ch("~")
            if indent - lineStart < 4, c.at(i, end) == fence, c.at(i + 1, end) == fence, c.at(i + 2, end) == fence {
                sink.token(i..<end, .preprocessor)
                return 0
            }
            sink.token(lineStart..<end, .string)
            return state
        }
        if state == 3 {
            guard let close = find(c, "-->", lineStart, end) else { sink.token(lineStart..<end, .comment); return 3 }
            sink.token(lineStart..<close + 3, .comment)
            i = close + 3
        } else {
            guard i < end else { return 0 }
            let u = c[i]
            let small = indent - lineStart < 4
            if small, (u == ch("`") || u == ch("~")), c.at(i + 1, end) == u, c.at(i + 2, end) == u {
                sink.token(i..<end, .preprocessor)
                return u == ch("`") ? 1 : 2
            }
            if small, u == ch("#") {
                var k = i
                while k < end, c[k] == ch("#") { k += 1 }
                if k - i <= 6, k == end || c[k].isBlank { sink.token(i..<end, .keyword); return 0 }
            }
            if small, u == ch(">") { sink.token(i..<end, .comment); return 0 }
            if small, (u == ch("-") || u == ch("*") || u == ch("_")), isBreak(c, i, end) { sink.token(i..<end, .comment); return 0 }
            if (u == ch("-") || u == ch("*") || u == ch("+")), c.at(i + 1, end).isBlank {
                sink.token(i..<i + 1, .keyword)
                i += 2
                if c.at(i, end) == ch("["), c.at(i + 2, end) == ch("]"), c.at(i + 3, end).isBlank {
                    sink.token(i..<i + 3, .keyword)    // a task list box
                    i += 3
                }
            } else if u.isDigit {
                var k = i
                while k < end, c[k].isDigit { k += 1 }
                if k - i <= 9, c.at(k, end) == ch(".") || c.at(k, end) == ch(")"), c.at(k + 1, end).isBlank || k + 1 == end {
                    sink.token(i..<k + 1, .keyword)
                    i = k + 1
                }
            }
        }

        // Inline: `code`, [links](url), <autolinks>, **strong**, *emphasis*, <!-- comments -->.
        while i < end {
            let start = i, u = c[i]
            if u == ch("\\") { i += 2; continue }
            if u == ch("`") {
                var ticks = i
                while ticks < end, c[ticks] == ch("`") { ticks += 1 }
                let n = ticks - i
                var k = ticks, close: Int?
                while k < end {
                    if c[k] == ch("`") {
                        var m = k
                        while m < end, c[m] == ch("`") { m += 1 }
                        if m - k == n { close = m; break }
                        k = m
                    } else { k += 1 }
                }
                i = close ?? ticks
                if close != nil { sink.token(start..<i, .string) }
                continue
            }
            if u == ch("<"), c.matches("<!--", at: i, end) {
                guard let close = find(c, "-->", i + 4, end) else { sink.token(i..<end, .comment); return 3 }
                sink.token(i..<close + 3, .comment)
                i = close + 3
                continue
            }
            if u == ch("<"), let close = (i + 1..<end).first(where: { c[$0] == ch(">") || c[$0].isBlank }), c[close] == ch(">"),
               c.matches("http", at: i + 1, end) || c.matches("mailto:", at: i + 1, end) {
                sink.token(i..<close + 1, .string)
                i = close + 1
                continue
            }
            if u == ch("[") || (u == ch("!") && c.at(i + 1, end) == ch("[")) {
                let open = u == ch("!") ? i + 1 : i
                if let close = matching(c, open, end, ch("["), ch("]")) {
                    if c.at(close + 1, end) == ch("("), let paren = matching(c, close + 1, end, ch("("), ch(")")) {
                        sink.token(start..<close + 1, .tag)
                        sink.token(close + 1..<paren + 1, .string)
                        i = paren + 1
                        continue
                    }
                    if c.at(close + 1, end) == ch(":") {     // [label]: url
                        sink.token(start..<close + 2, .tag)
                        let url = c.skipBlanks(close + 2, end)
                        var stop = url
                        while stop < end, !c[stop].isBlank { stop += 1 }
                        sink.token(url..<stop, .string)
                        i = stop
                        continue
                    }
                }
                i += 1
                continue
            }
            if u == ch("*") || u == ch("_") {
                var run = i
                while run < end, c[run] == u, run - i < 3 { run += 1 }
                let n = run - i
                // Underscores inside words aren't emphasis.
                let leftOK = run < end && !c[run].isBlank && (u == ch("*") || i == lineStart || !c[i - 1].isWord)
                if leftOK, let close = closingRun(c, run, end, u, n) {
                    sink.token(i..<close + n, n >= 2 ? .type : .attribute)
                    i = close + n
                    continue
                }
                i = run
                continue
            }
            i += 1
        }
        return 0
    }

    private static func isBreak(_ c: Units, _ i: Int, _ end: Int) -> Bool {
        let mark = c[i]
        var count = 0
        for k in i..<end {
            if c[k] == mark { count += 1 } else if !c[k].isBlank { return false }
        }
        return count >= 3
    }

    private static func matching(_ c: Units, _ open: Int, _ end: Int, _ a: UInt16, _ b: UInt16) -> Int? {
        var depth = 0, k = open
        while k < end {
            if c[k] == ch("\\") { k += 2; continue }
            if c[k] == a { depth += 1 }
            if c[k] == b { depth -= 1; if depth == 0 { return k } }
            k += 1
        }
        return nil
    }

    private static func closingRun(_ c: Units, _ from: Int, _ end: Int, _ mark: UInt16, _ n: Int) -> Int? {
        var k = from
        while k < end {
            if c[k] == ch("`") { return nil }
            if c[k] == mark {
                var m = k
                while m < end, c[m] == mark { m += 1 }
                if m - k == n, !c[k - 1].isBlank, mark == ch("*") || m == end || !c[m].isWord { return k }
                k = m
            } else { k += 1 }
        }
        return nil
    }

    static func find(_ c: Units, _ text: StaticString, _ start: Int, _ end: Int) -> Int? {
        var i = start
        while i < end {
            if c.matches(text, at: i, end) { return i }
            i += 1
        }
        return nil
    }
}

/// YAML: keys, values, anchors, comments and block scalars.
enum YAMLLexer {
    private static let constants = WordSet("true false yes no on off null ~ True False TRUE FALSE Null NULL Yes No")

    // 0 normal. 1 + n: inside a block scalar (| or >) belonging to a key indented n.
    static func lex<S: TokenSink>(_ c: Units, _ range: Range<Int>, _ state: LineState, _ sink: inout S) -> LineState {
        var end = range.upperBound
        while end > range.lowerBound, c[end - 1].isNewline { end -= 1 }
        let lineStart = range.lowerBound
        var i = c.skipBlanks(lineStart, end)
        let indent = i - lineStart

        if state > 0 {
            if i == end { return state }                       // blank lines stay inside
            if indent > Int(state - 1) { sink.token(lineStart..<end, .string); return state }
        }
        guard i < end else { return 0 }
        if c[i] == ch("#") { sink.token(i..<end, .comment); return 0 }
        if indent == 0, c.matches("---", at: i, end) || c.matches("...", at: i, end), i + 3 == end || c[i + 3].isBlank {
            sink.token(i..<i + 3, .preprocessor)
            i += 3
        }
        // A block scalar's text is indented past its key, or past the dash of "- |".
        var keyIndent = indent
        // List markers, possibly several: "- - item".
        while c.at(i, end) == ch("-"), i + 1 == end || c[i + 1].isBlank {
            sink.token(i..<i + 1, .keyword)
            keyIndent = i - lineStart
            i = c.skipBlanks(i + 1, end)
        }
        if let colon = keyEnd(c, i, end) {
            sink.token(i..<colon, .property)
            keyIndent = i - lineStart
            i = colon + 1
        }
        // The value.
        i = c.skipBlanks(i, end)
        if c.at(i, end) == ch("|") || c.at(i, end) == ch(">") {
            var k = i + 1
            while k < end, c[k] == ch("-") || c[k] == ch("+") || c[k].isDigit { k += 1 }
            let rest = c.skipBlanks(k, end)
            if rest == end || c[rest] == ch("#") {
                sink.token(i..<k, .keyword)
                if rest < end { sink.token(rest..<end, .comment) }
                return 1 + LineState(min(keyIndent, 0xFFFFF))
            }
        }
        let valueStart = i
        while i < end {
            let start = i, u = c[i]
            if u == ch("#"), i > lineStart, c[i - 1].isBlank { sink.token(i..<end, .comment); return 0 }
            if u == ch("\"") || u == ch("'") {
                i = u == ch("'") ? singleQuoteEnd(c, i + 1, end) : c.skipString(i + 1, end, quote: u).end
                sink.token(start..<i, .string)
            } else if (u == ch("&") || u == ch("*") || u == ch("!")), c.at(i + 1, end) != ch(" "), i == valueStart || c[i - 1].isBlank || c[i - 1] == ch("[") || c[i - 1] == ch("{") {
                i += 1
                while i < end, !c[i].isBlank, c[i] != ch(","), c[i] != ch("]"), c[i] != ch("}") { i += 1 }
                sink.token(start..<i, .attribute)
            } else if u.isWord || u == ch("-") || u == ch("~") || u == ch(".") {
                var k = i
                while k < end, !c[k].isBlank, c[k] != ch(","), c[k] != ch("]"), c[k] != ch("}"), c[k] != ch("#") { k += 1 }
                let isNumber = (u.isDigit || ((u == ch("-") || u == ch(".")) && c.at(i + 1, end).isDigit)) && (i..<k).allSatisfy {
                    c[$0].isDigit || c[$0] == ch(".") || c[$0] == ch("_") || c[$0] == ch("-") || c[$0] == ch("+") || c[$0] == ch(":") || (c[$0] | 32) == ch("e") || (c[$0] | 32) == ch("x") || ((c[$0] | 32) >= ch("a") && (c[$0] | 32) <= ch("f"))
                }
                if isNumber { sink.token(i..<k, .number) }
                else if S.wantsTokens, constants.contains(c, i..<k) { sink.token(i..<k, .keyword) }
                i = max(k, i + 1)
            } else {
                i += 1
            }
        }
        return 0
    }

    /// The colon after a key, if the line starts with one: `name:`, `"a b":`, `? `.
    private static func keyEnd(_ c: Units, _ start: Int, _ end: Int) -> Int? {
        var i = start
        if c.at(i, end) == ch("\"") || c.at(i, end) == ch("'") {
            i = c.at(i, end) == ch("'") ? singleQuoteEnd(c, i + 1, end) : c.skipString(i + 1, end, quote: c[i]).end
            i = c.skipBlanks(i, end)
            return c.at(i, end) == ch(":") && (i + 1 == end || c[i + 1].isBlank) ? i : nil
        }
        if c.at(i, end) == ch("{") || c.at(i, end) == ch("[") || c.at(i, end) == ch("#") { return nil }
        while i < end {
            if c[i] == ch(":"), i + 1 == end || c[i + 1].isBlank { return i > start ? i : nil }
            if c[i] == ch("#"), i > start, c[i - 1].isBlank { return nil }
            i += 1
        }
        return nil
    }

    private static func singleQuoteEnd(_ c: Units, _ start: Int, _ end: Int) -> Int {
        var i = start
        while i < end {
            if c[i] == ch("'") {
                if c.at(i + 1, end) == ch("'") { i += 2; continue }
                return i + 1
            }
            i += 1
        }
        return end
    }
}

/// Unified and context diffs. Every line stands alone.
enum DiffLexer {
    static func lex<S: TokenSink>(_ c: Units, _ range: Range<Int>, _ state: LineState, _ sink: inout S) -> LineState {
        var end = range.upperBound
        while end > range.lowerBound, c[end - 1].isNewline { end -= 1 }
        let i = range.lowerBound
        guard i < end else { return 0 }
        let kind: TokenKind?
        if c.matches("+++", at: i, end) || c.matches("---", at: i, end) || c.matches("diff ", at: i, end)
            || c.matches("index ", at: i, end) || c.matches("***", at: i, end) {
            kind = .keyword
        } else if c.matches("@@", at: i, end) {
            kind = .tag
        } else if c[i] == ch("+") || c[i] == ch(">") {
            kind = .string
        } else if c[i] == ch("-") || c[i] == ch("<") {
            kind = .preprocessor
        } else if c[i] == ch("!") {
            kind = .number
        } else if c[i] == ch("\\") || c.matches("new file", at: i, end) || c.matches("deleted file", at: i, end)
                    || c.matches("similarity", at: i, end) || c.matches("rename ", at: i, end) || c.matches("old mode", at: i, end)
                    || c.matches("new mode", at: i, end) || c.matches("binary files", at: i, end) {
            kind = .comment
        } else {
            kind = nil
        }
        if let kind { sink.token(i..<end, kind) }
        return 0
    }
}
