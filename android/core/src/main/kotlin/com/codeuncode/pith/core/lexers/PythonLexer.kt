package com.codeuncode.pith.core.lexers

import com.codeuncode.pith.core.LineState
import com.codeuncode.pith.core.TokenKind
import com.codeuncode.pith.core.TokenSink
import com.codeuncode.pith.core.Units

internal object PythonLexer {
    // 1 and 2: inside ''' or """. 3 and 4: ' or " continued with a backslash.
    private val keywords = WordSet(
        "and as assert async await break case class continue def del elif else except False finally for from global if " +
            "import in is lambda match None nonlocal not or pass raise return True try while with yield"
    )
    private val names = WordSet(
        "self cls print len range str int float bool bytes list dict set tuple object type super isinstance open " +
            "enumerate zip map filter sorted min max sum any all abs repr input iter next"
    )

    fun lex(c: Units, rangeStart: Int, rangeEnd: Int, initial: LineState, sink: TokenSink): LineState {
        var i = rangeStart
        val end = rangeEnd
        var state = initial
        var atStart = true
        val wantsTokens = sink.wantsTokens

        while (i < end) {
            val start = i
            if (state == 1 || state == 2) {
                val quote = if (state == 1) '\''.code else '"'.code
                while (i < end && !(c[i] == quote && c.at(i + 1, end) == quote && c.at(i + 2, end) == quote)) {
                    i += if (c[i] == '\\'.code) 2 else 1
                }
                if (i < end) { i += 3; state = 0 }
                i = minOf(i, end)
                sink.token(start, i, TokenKind.STRING)
                continue
            }
            if (state == 3 || state == 4) {
                i = c.skipString(i, end, if (state == 3) '\''.code else '"'.code)
                sink.token(start, i, TokenKind.STRING)
                if (c.escaped) return state
                state = 0
                continue
            }

            val u = c[i]
            if (u.isBlank || u.isNewline) { i++; continue }
            // Swift's `defer { atStart = false }`.
            val atStartBefore = atStart
            atStart = false

            if (u == '#'.code) {
                i = end
                while (i > start && c[i - 1].isNewline) i--
                sink.token(start, i, TokenKind.COMMENT)
                return 0
            }
            if (u == '\''.code || u == '"'.code) {
                val r = openString(c, start, i, end, state, sink)
                i = r.end; state = r.state
                if (state >= 3) return state
            } else if (u.isDigit || (u == '.'.code && c.at(i + 1, end).isDigit)) {
                i = c.skipNumber(i, end)
                sink.token(start, i, TokenKind.NUMBER)
            } else if (u.isWord) {
                i = c.skipWord(i, end)
                val next = c.at(i, end)
                if (i - start <= 2 && (next == '\''.code || next == '"'.code) && isPrefix(c, start, i)) {
                    val r = openString(c, start, i, end, state, sink)
                    i = r.end; state = r.state
                    if (state >= 3) return state
                } else if (wantsTokens) {
                    if (keywords.contains(c, start, i)) sink.token(start, i, TokenKind.KEYWORD)
                    else if (names.contains(c, start, i)) sink.token(start, i, TokenKind.TYPE)
                }
            } else if (u == '@'.code && atStartBefore) {
                i++
                while (i < end && (c[i].isWord || c[i] == '.'.code)) i++
                sink.token(start, i, TokenKind.ATTRIBUTE)
            } else {
                i++
            }
        }
        return state
    }

    private fun isPrefix(c: Units, start: Int, end: Int): Boolean {
        for (k in start until end) {
            val x = c[k] or 32
            if (x != 'r'.code && x != 'b'.code && x != 'u'.code && x != 'f'.code && x != 't'.code) return false
        }
        return true
    }

    /** Position and state packed in a Long, Swift's inout state without allocating. */
    @JvmInline
    private value class Opened(val packed: Long) {
        val end: Int get() = (packed ushr 32).toInt()
        val state: LineState get() = packed.toInt()
    }

    private fun opened(end: Int, state: LineState) = Opened((end.toLong() shl 32) or (state.toLong() and 0xFFFFFFFFL))

    /** `quoteAt` is the opening quote; `start` includes any prefix such as `f` or `rb`. */
    private fun openString(c: Units, start: Int, quoteAt: Int, end: Int, state: LineState, sink: TokenSink): Opened {
        val quote = c[quoteAt]
        val isDouble = quote == '"'.code
        if (c.at(quoteAt + 1, end) == quote && c.at(quoteAt + 2, end) == quote) {
            sink.token(start, quoteAt + 3, TokenKind.STRING)
            return opened(quoteAt + 3, if (isDouble) 2 else 1)
        }
        val stop = c.skipString(quoteAt + 1, end, quote)
        sink.token(start, stop, TokenKind.STRING)
        return opened(stop, if (c.escaped) (if (isDouble) 4 else 3) else state)
    }
}
