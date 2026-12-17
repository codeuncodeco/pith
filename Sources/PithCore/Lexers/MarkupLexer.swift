/// HTML, with embedded CSS and JavaScript, XML, and PHP.
struct MarkupLexer {
    var isHTML: Bool
    var php = false

    private enum Mode: UInt32 { case text, comment, tag, doubleQuoted, singleQuoted, script, style, cdata, declaration, php }

    // Bits 0-3: mode. Bits 4-5: what follows the current tag (1 script, 2 style).
    // Bits 6 and up: state of the embedded language. CSS depth survives up to 2^18 levels.

    func lex<S: TokenSink>(_ c: Units, _ state: LineState, _ sink: inout S) -> LineState {
        var mode = Mode(rawValue: state & 15) ?? .text
        var pending = state >> 4 & 3
        var inner = state >> 6
        var i = 0
        let end = c.count

        while i < end {
            let start = i
            switch mode {
            case .text:
                while i < end, c[i] != ch("<"), c[i] != ch("&") { i += 1 }
                guard i < end else { break }
                if c[i] == ch("&") {
                    let name = c.at(i + 1, end) == ch("#") ? i + 2 : i + 1
                    let stop = c.skipWord(name, end)
                    if stop > name, c.at(stop, end) == ch(";") { sink.token(i..<stop + 1, .escape); i = stop + 1 }
                    else { i += 1 }
                } else if php, c.matches("<?", at: i, end), c.matches("<?php", at: i, end) || c.at(i + 2, end) == ch("=") || c.at(i + 2, end).isBlank || c.at(i + 2, end).isNewline || i + 2 == end {
                    let length = c.matches("<?php", at: i, end) ? 5 : c.at(i + 2, end) == ch("=") ? 3 : 2
                    sink.token(i..<i + length, .preprocessor)
                    i += length
                    mode = .php
                    inner = 0
                } else if c.matches("<!--", at: i, end) {
                    sink.token(i..<i + 4, .comment); i += 4; mode = .comment
                } else if c.matches("<![cdata[", at: i, end) {
                    sink.token(i..<i + 9, .preprocessor); i += 9; mode = .cdata
                } else if c.at(i + 1, end) == ch("!") || c.at(i + 1, end) == ch("?") {
                    mode = .declaration
                } else {
                    let open = i
                    i += c.at(i + 1, end) == ch("/") ? 2 : 1
                    let isClosing = i == open + 2
                    let name = i
                    i = skipName(c, i, end)
                    guard i > name else { break }      // a lone "<"
                    sink.token(open..<i, .tag)
                    mode = .tag
                    pending = 0
                    if isHTML, !isClosing {
                        if i - name == 6, c.matches("script", at: name, end) { pending = 1 }
                        if i - name == 5, c.matches("style", at: name, end) { pending = 2 }
                    }
                }
            case .comment:
                i = find("-->", c, i, end) ?? end
                if i < end { i += 3; mode = .text }
                sink.token(start..<i, .comment)
            case .cdata:
                i = find("]]>", c, i, end) ?? end
                if i < end { sink.token(i..<i + 3, .preprocessor); i += 3; mode = .text }
            case .declaration:
                while i < end, c[i] != ch(">") { i += 1 }
                if i < end { i += 1; mode = .text }
                sink.token(start..<i, .preprocessor)
            case .tag:
                let u = c[i]
                if u == ch(">") {
                    sink.token(i..<i + 1, .tag)
                    i += 1
                    mode = pending == 1 ? .script : pending == 2 ? .style : .text
                    pending = 0
                    inner = 0
                } else if u == ch("/"), c.at(i + 1, end) == ch(">") {
                    sink.token(i..<i + 2, .tag)
                    i += 2
                    mode = .text
                    pending = 0
                } else if u == ch("\"") || u == ch("'") {
                    sink.token(i..<i + 1, .string)
                    i += 1
                    mode = u == ch("\"") ? .doubleQuoted : .singleQuoted
                } else if u == ch("=") {
                    i = c.skipBlanks(i + 1, end)
                    let value = i                       // unquoted value
                    while i < end, !c[i].isBlank, !c[i].isNewline, c[i] != ch(">"), c[i] != ch("\""), c[i] != ch("'") { i += 1 }
                    sink.token(value..<i, .string)
                } else {
                    let stop = skipName(c, i, end)
                    if stop > i { sink.token(i..<stop, .attribute); i = stop } else { i += 1 }
                }
            case .doubleQuoted, .singleQuoted:
                let quote = mode == .doubleQuoted ? ch("\"") : ch("'")
                while i < end, c[i] != quote { i += 1 }
                if i < end { i += 1; mode = .tag }
                sink.token(start..<i, .string)
            case .php:
                let close = find("?>", c, i, end)
                let stop = close ?? end
                inner = CLikeLexer.php.lex(c, i..<stop, inner, &sink)
                i = stop
                if let close {
                    sink.token(close..<close + 2, .preprocessor)
                    i = close + 2
                    mode = .text
                    inner = 0
                }
            case .script, .style:
                let close = find(mode == .script ? "</script" : "</style", c, i, end)
                let stop = close ?? end
                inner = mode == .script
                    ? CLikeLexer.javascript.lex(c, i..<stop, inner, &sink)
                    : CSSLexer.lex(c, i..<stop, inner, &sink)
                i = stop
                if close != nil { mode = .text; inner = 0 }
            }
        }
        return mode.rawValue | pending << 4 | inner << 6
    }

    private func skipName(_ c: Units, _ i: Int, _ end: Int) -> Int {
        var i = i
        while i < end, c[i].isWord || c[i] == ch("-") || c[i] == ch(":") || c[i] == ch(".") || c[i] == ch("@") { i += 1 }
        return i
    }

    private func find(_ text: StaticString, _ c: Units, _ start: Int, _ end: Int) -> Int? {
        let first = UInt16(text.utf8Start[0])
        var i = start
        while i < end {
            if c[i] == first, c.matches(text, at: i, end) { return i }
            i += 1
        }
        return nil
    }
}
