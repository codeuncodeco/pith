package com.codeuncode.pith.core.lexers

import com.codeuncode.pith.core.LineState
import com.codeuncode.pith.core.TokenKind
import com.codeuncode.pith.core.TokenSink
import com.codeuncode.pith.core.Units

/**
 * CSS, including nested rules, and SCSS and Less with `//` comments.
 * Properties are recognised by position, not from a list, so new ones never
 * look like mistakes.
 */
internal object CSSLexer {
    // Bit 0: inside a comment. Bit 1: inside a value. Bits 8 and up: brace depth.
    private const val COMMENT: LineState = 1
    private const val VALUE: LineState = 2

    // inDeclaration is Swift's Bool?: nil until the current statement has been looked at.
    private const val UNKNOWN = -1
    private const val NO = 0
    private const val YES = 1

    fun lex(c: Units, rangeStart: Int, rangeEnd: Int, state: LineState, sink: TokenSink, lineComments: Boolean = false): LineState {
        var i = rangeStart
        val end = rangeEnd
        var inComment = (state and COMMENT) != 0
        var inValue = (state and VALUE) != 0
        var depth = state ushr 8
        var inDeclaration = UNKNOWN

        while (i < end) {
            val start = i
            if (inComment) {
                while (i < end && !(c[i] == '*'.code && c.at(i + 1, end) == '/'.code)) i++
                if (i < end) { i += 2; inComment = false }
                sink.token(start, i, TokenKind.COMMENT)
                continue
            }
            val u = c[i]
            if (u.isBlank || u.isNewline) { i++; continue }
            // `//` but not the one in url(http://…).
            if (lineComments && u == '/'.code && c.at(i + 1, end) == '/'.code &&
                (i == rangeStart || (c[i - 1] != ':'.code && c[i - 1] != '('.code))) {
                var stop = end
                while (stop > i && c[stop - 1].isNewline) stop--
                sink.token(i, stop, TokenKind.COMMENT)
                i = end
                continue
            }
            if (u == '/'.code && c.at(i + 1, end) == '*'.code) {
                sink.token(i, i + 2, TokenKind.COMMENT)
                i += 2
                inComment = true
                continue
            }
            if (!inValue && inDeclaration == UNKNOWN && u != '{'.code && u != '}'.code) {
                // SCSS and Less variables are declarations even outside rules.
                val declaration = (lineComments && (u == '$'.code || u == '@'.code) && variableDeclaration(c, i, end)) ||
                    isDeclaration(c, i, end, depth)
                inDeclaration = if (declaration) YES else NO
            }
            if (lineComments && u == '$'.code && c.at(i + 1, end).isWord) {
                i = skipName(c, i + 1, end)
                sink.token(start, i, TokenKind.PROPERTY)
                continue
            }

            when {
                u == '{'.code -> {
                    depth = minOf(depth + 1, 0xFFFFFF); inValue = false; inDeclaration = UNKNOWN; i++
                }
                u == '}'.code -> {
                    depth = if (depth > 0) depth - 1 else 0; inValue = false; inDeclaration = UNKNOWN; i++
                }
                u == ';'.code -> {
                    inValue = false; inDeclaration = UNKNOWN; i++
                }
                u == '"'.code || u == '\''.code -> {
                    i = c.skipString(i + 1, end, u)
                    sink.token(start, i, TokenKind.STRING)
                }
                u == '@'.code -> {
                    i = skipName(c, i + 1, end)
                    sink.token(start, i, TokenKind.KEYWORD)
                }
                u == '!'.code && inValue -> {
                    i = skipName(c, c.skipBlanks(i + 1, end), end)
                    sink.token(start, i, TokenKind.KEYWORD)
                }
                u == ':'.code && inDeclaration == YES && !inValue -> {
                    inValue = true; i++
                }
                u == '#'.code || u == '.'.code -> {
                    i = if (u == '.'.code && c.at(i + 1, end).isDigit) c.skipNumber(i, end) else skipName(c, i + 1, end)
                    val isNumber = inValue || (u == '.'.code && c.at(start + 1, end).isDigit)
                    sink.token(start, i, if (isNumber) TokenKind.NUMBER else TokenKind.ATTRIBUTE)
                }
                u == ':'.code -> {
                    while (i < end && c[i] == ':'.code) i++
                    i = skipName(c, i, end)
                    if (i > start + 1 && inDeclaration == NO) sink.token(start, i, TokenKind.TYPE)
                }
                else -> {
                    val signed = (u == '-'.code || u == '+'.code) && (c.at(i + 1, end).isDigit || c.at(i + 1, end) == '.'.code)
                    if (u.isDigit || signed) {
                        i = c.skipNumber(if (signed) i + 1 else i, end)
                        sink.token(start, i, TokenKind.NUMBER)
                    } else if (u.isWord || u == '-'.code) {
                        i = skipName(c, i, end)
                        if (!inValue) sink.token(start, i, if (inDeclaration == YES) TokenKind.PROPERTY else TokenKind.TAG)
                    } else {
                        i++
                    }
                }
            }
        }
        return (if (inComment) COMMENT else 0) or (if (inValue) VALUE else 0) or (depth shl 8)
    }

    /** `$name:` or `@name:`. */
    private fun variableDeclaration(c: Units, start: Int, end: Int): Boolean {
        val stop = skipName(c, start + 1, end)
        return stop > start + 1 && c.at(c.skipBlanks(stop, end), end) == ':'.code
    }

    /** Looks ahead on the line: `a:hover {` is a selector, `color: red;` a declaration. */
    private fun isDeclaration(c: Units, start: Int, end: Int, depth: Int): Boolean {
        for (i in start until end) {
            if (c[i] == '{'.code) return false
            if (c[i] == ';'.code || c[i] == '}'.code) break
        }
        return depth > 0
    }

    private fun skipName(c: Units, from: Int, end: Int): Int {
        var i = from
        while (i < end && (c[i].isWord || c[i] == '-'.code)) i++
        return i
    }
}
