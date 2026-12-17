package com.codeuncode.pith.core.lexers

import com.codeuncode.pith.core.LineState
import com.codeuncode.pith.core.TokenKind
import com.codeuncode.pith.core.TokenSink
import com.codeuncode.pith.core.Units

/** HTML, with embedded CSS and JavaScript, XML, and PHP. */
internal class MarkupLexer(val isHTML: Boolean, val php: Boolean = false) {

    // Bits 0-3: mode. Bits 4-5: what follows the current tag (1 script, 2 style).
    // Bits 6 and up: state of the embedded language. CSS depth survives up to 2^18 levels.

    fun lex(c: Units, state: LineState, sink: TokenSink): LineState {
        var mode = state and 15
        if (mode > PHP) mode = TEXT
        var pending = (state ushr 4) and 3
        var inner = state ushr 6
        var i = 0
        val end = c.count

        while (i < end) {
            val start = i
            when (mode) {
                TEXT -> {
                    while (i < end && c[i] != '<'.code && c[i] != '&'.code) i++
                    if (i >= end) continue
                    if (c[i] == '&'.code) {
                        val name = if (c.at(i + 1, end) == '#'.code) i + 2 else i + 1
                        val stop = c.skipWord(name, end)
                        if (stop > name && c.at(stop, end) == ';'.code) { sink.token(i, stop + 1, TokenKind.ESCAPE); i = stop + 1 }
                        else i++
                    } else if (php && c.matches("<?", i, end) && (c.matches("<?php", i, end) || c.at(i + 2, end) == '='.code ||
                            c.at(i + 2, end).isBlank || c.at(i + 2, end).isNewline || i + 2 == end)) {
                        val length = if (c.matches("<?php", i, end)) 5 else if (c.at(i + 2, end) == '='.code) 3 else 2
                        sink.token(i, i + length, TokenKind.PREPROCESSOR)
                        i += length
                        mode = PHP
                        inner = 0
                    } else if (c.matches("<!--", i, end)) {
                        sink.token(i, i + 4, TokenKind.COMMENT); i += 4; mode = COMMENT
                    } else if (c.matches("<![cdata[", i, end)) {
                        sink.token(i, i + 9, TokenKind.PREPROCESSOR); i += 9; mode = CDATA
                    } else if (c.at(i + 1, end) == '!'.code || c.at(i + 1, end) == '?'.code) {
                        mode = DECLARATION
                    } else {
                        val open = i
                        i += if (c.at(i + 1, end) == '/'.code) 2 else 1
                        val isClosing = i == open + 2
                        val name = i
                        i = skipName(c, i, end)
                        if (i <= name) continue      // a lone "<"
                        sink.token(open, i, TokenKind.TAG)
                        mode = TAG
                        pending = 0
                        if (isHTML && !isClosing) {
                            if (i - name == 6 && c.matches("script", name, end)) pending = 1
                            if (i - name == 5 && c.matches("style", name, end)) pending = 2
                        }
                    }
                }
                COMMENT -> {
                    i = find("-->", c, i, end).let { if (it < 0) end else it }
                    if (i < end) { i += 3; mode = TEXT }
                    sink.token(start, i, TokenKind.COMMENT)
                }
                CDATA -> {
                    i = find("]]>", c, i, end).let { if (it < 0) end else it }
                    if (i < end) { sink.token(i, i + 3, TokenKind.PREPROCESSOR); i += 3; mode = TEXT }
                }
                DECLARATION -> {
                    while (i < end && c[i] != '>'.code) i++
                    if (i < end) { i++; mode = TEXT }
                    sink.token(start, i, TokenKind.PREPROCESSOR)
                }
                TAG -> {
                    val u = c[i]
                    if (u == '>'.code) {
                        sink.token(i, i + 1, TokenKind.TAG)
                        i++
                        mode = if (pending == 1) SCRIPT else if (pending == 2) STYLE else TEXT
                        pending = 0
                        inner = 0
                    } else if (u == '/'.code && c.at(i + 1, end) == '>'.code) {
                        sink.token(i, i + 2, TokenKind.TAG)
                        i += 2
                        mode = TEXT
                        pending = 0
                    } else if (u == '"'.code || u == '\''.code) {
                        sink.token(i, i + 1, TokenKind.STRING)
                        i++
                        mode = if (u == '"'.code) DOUBLE_QUOTED else SINGLE_QUOTED
                    } else if (u == '='.code) {
                        i = c.skipBlanks(i + 1, end)
                        val value = i                       // unquoted value
                        while (i < end && !c[i].isBlank && !c[i].isNewline && c[i] != '>'.code && c[i] != '"'.code && c[i] != '\''.code) i++
                        sink.token(value, i, TokenKind.STRING)
                    } else {
                        val stop = skipName(c, i, end)
                        if (stop > i) { sink.token(i, stop, TokenKind.ATTRIBUTE); i = stop } else i++
                    }
                }
                DOUBLE_QUOTED, SINGLE_QUOTED -> {
                    val quote = if (mode == DOUBLE_QUOTED) '"'.code else '\''.code
                    while (i < end && c[i] != quote) i++
                    if (i < end) { i++; mode = TAG }
                    sink.token(start, i, TokenKind.STRING)
                }
                PHP -> {
                    val close = find("?>", c, i, end)
                    val stop = if (close < 0) end else close
                    inner = CLikeLexer.php.lex(c, i, stop, inner, sink)
                    i = stop
                    if (close >= 0) {
                        sink.token(close, close + 2, TokenKind.PREPROCESSOR)
                        i = close + 2
                        mode = TEXT
                        inner = 0
                    }
                }
                SCRIPT, STYLE -> {
                    val close = find(if (mode == SCRIPT) "</script" else "</style", c, i, end)
                    val stop = if (close < 0) end else close
                    inner = if (mode == SCRIPT) CLikeLexer.javascript.lex(c, i, stop, inner, sink)
                    else CSSLexer.lex(c, i, stop, inner, sink)
                    i = stop
                    if (close >= 0) { mode = TEXT; inner = 0 }
                }
            }
        }
        return mode or (pending shl 4) or (inner shl 6)
    }

    private fun skipName(c: Units, from: Int, end: Int): Int {
        var i = from
        while (i < end) {
            val u = c[i]
            if (!(u.isWord || u == '-'.code || u == ':'.code || u == '.'.code || u == '@'.code)) break
            i++
        }
        return i
    }

    private fun find(text: String, c: Units, start: Int, end: Int): Int {
        val first = text[0].code
        var i = start
        while (i < end) {
            if (c[i] == first && c.matches(text, i, end)) return i
            i++
        }
        return -1
    }

    companion object {
        // Swift's Mode raw values.
        private const val TEXT = 0
        private const val COMMENT = 1
        private const val TAG = 2
        private const val DOUBLE_QUOTED = 3
        private const val SINGLE_QUOTED = 4
        private const val SCRIPT = 5
        private const val STYLE = 6
        private const val CDATA = 7
        private const val DECLARATION = 8
        private const val PHP = 9

        val html = MarkupLexer(isHTML = true)
        val php = MarkupLexer(isHTML = true, php = true)
        val xml = MarkupLexer(isHTML = false)
    }
}
