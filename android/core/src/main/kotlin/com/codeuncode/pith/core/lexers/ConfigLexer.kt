package com.codeuncode.pith.core.lexers

import com.codeuncode.pith.core.LineState
import com.codeuncode.pith.core.TokenKind
import com.codeuncode.pith.core.TokenSink
import com.codeuncode.pith.core.Units

/** INI, .env, TOML, .properties and friends. Every line stands alone. */
internal object ConfigLexer {
    fun lex(c: Units, rangeStart: Int, rangeEnd: Int, @Suppress("UNUSED_PARAMETER") state: LineState, sink: TokenSink): LineState {
        if (!sink.wantsTokens) return 0
        var end = rangeEnd
        while (end > rangeStart && c[end - 1].isNewline) end--
        var i = c.skipBlanks(rangeStart, end)
        if (i >= end) return 0

        if (c[i] == '#'.code || c[i] == ';'.code || c[i] == '!'.code) { sink.token(i, end, TokenKind.COMMENT); return 0 }
        if (c[i] == '['.code) {
            var close = end - 1
            while (close >= i && c[close] != ']'.code) close--
            if (close < i) close = end - 1
            sink.token(i, close + 1, TokenKind.TAG)
            return 0
        }
        var separator = i
        while (separator < end && c[separator] != '='.code && c[separator] != ':'.code) separator++
        if (separator == end) return 0
        var key = separator
        while (key > i && c[key - 1].isBlank) key--
        sink.token(i, key, TokenKind.PROPERTY)

        i = separator + 1
        while (i < end) {
            val start = i
            val u = c[i]
            if (u == '"'.code || u == '\''.code) {
                i = c.skipString(i + 1, end, u)
                sink.token(start, i, TokenKind.STRING)
            } else if ((u == '#'.code || u == ';'.code) && c[i - 1].isBlank) {
                sink.token(i, end, TokenKind.COMMENT)
                return 0
            } else if (u.isDigit) {
                i = c.skipNumber(i, end)
                sink.token(start, i, TokenKind.NUMBER)
            } else if (u.isWord) {
                i = c.skipWord(i, end)
            } else {
                i++
            }
        }
        return 0
    }
}
