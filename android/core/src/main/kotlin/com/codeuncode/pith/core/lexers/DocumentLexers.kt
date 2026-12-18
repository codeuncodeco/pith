package com.codeuncode.pith.core.lexers

import com.codeuncode.pith.core.LineState
import com.codeuncode.pith.core.TokenKind
import com.codeuncode.pith.core.TokenSink
import com.codeuncode.pith.core.Units

/** Markdown: headings, lists, quotes, code, links and emphasis. */
internal object MarkdownLexer {
    // 0 normal; 1 inside ``` fences; 2 inside ~~~ fences; 3 inside an HTML comment.
    fun lex(c: Units, rangeStart: Int, rangeEnd: Int, state: LineState, sink: TokenSink): LineState {
        var end = rangeEnd
        while (end > rangeStart && c[end - 1].isNewline) end--
        val lineStart = rangeStart
        val indent = c.skipBlanks(lineStart, end)
        var i = indent

        if (state == 1 || state == 2) {
            val fence = if (state == 1) '`'.code else '~'.code
            if (indent - lineStart < 4 && c.at(i, end) == fence && c.at(i + 1, end) == fence && c.at(i + 2, end) == fence) {
                sink.token(i, end, TokenKind.PREPROCESSOR)
                return 0
            }
            sink.token(lineStart, end, TokenKind.STRING)
            return state
        }
        if (state == 3) {
            val close = find(c, "-->", lineStart, end)
            if (close < 0) { sink.token(lineStart, end, TokenKind.COMMENT); return 3 }
            sink.token(lineStart, close + 3, TokenKind.COMMENT)
            i = close + 3
        } else {
            if (i >= end) return 0
            val u = c[i]
            val small = indent - lineStart < 4
            if (small && (u == '`'.code || u == '~'.code) && c.at(i + 1, end) == u && c.at(i + 2, end) == u) {
                sink.token(i, end, TokenKind.PREPROCESSOR)
                return if (u == '`'.code) 1 else 2
            }
            if (small && u == '#'.code) {
                var k = i
                while (k < end && c[k] == '#'.code) k++
                if (k - i <= 6 && (k == end || c[k].isBlank)) { sink.token(i, end, TokenKind.KEYWORD); return 0 }
            }
            if (small && u == '>'.code) { sink.token(i, end, TokenKind.COMMENT); return 0 }
            if (small && (u == '-'.code || u == '*'.code || u == '_'.code) && isBreak(c, i, end)) {
                sink.token(i, end, TokenKind.COMMENT); return 0
            }
            if ((u == '-'.code || u == '*'.code || u == '+'.code) && c.at(i + 1, end).isBlank) {
                sink.token(i, i + 1, TokenKind.KEYWORD)
                i += 2
                if (c.at(i, end) == '['.code && c.at(i + 2, end) == ']'.code && c.at(i + 3, end).isBlank) {
                    sink.token(i, i + 3, TokenKind.KEYWORD)    // a task list box
                    i += 3
                }
            } else if (u.isDigit) {
                var k = i
                while (k < end && c[k].isDigit) k++
                if (k - i <= 9 && (c.at(k, end) == '.'.code || c.at(k, end) == ')'.code) && (c.at(k + 1, end).isBlank || k + 1 == end)) {
                    sink.token(i, k + 1, TokenKind.KEYWORD)
                    i = k + 1
                }
            }
        }

        // Inline: `code`, [links](url), <autolinks>, **strong**, *emphasis*, <!-- comments -->.
        while (i < end) {
            val start = i
            val u = c[i]
            if (u == '\\'.code) { i += 2; continue }
            if (u == '`'.code) {
                var ticks = i
                while (ticks < end && c[ticks] == '`'.code) ticks++
                val n = ticks - i
                var k = ticks
                var close = -1
                while (k < end) {
                    if (c[k] == '`'.code) {
                        var m = k
                        while (m < end && c[m] == '`'.code) m++
                        if (m - k == n) { close = m; break }
                        k = m
                    } else {
                        k++
                    }
                }
                i = if (close >= 0) close else ticks
                if (close >= 0) sink.token(start, i, TokenKind.STRING)
                continue
            }
            if (u == '<'.code && c.matches("<!--", i, end)) {
                val close = find(c, "-->", i + 4, end)
                if (close < 0) { sink.token(i, end, TokenKind.COMMENT); return 3 }
                sink.token(i, close + 3, TokenKind.COMMENT)
                i = close + 3
                continue
            }
            if (u == '<'.code) {
                var close = i + 1
                while (close < end && c[close] != '>'.code && !c[close].isBlank) close++
                if (close < end && c[close] == '>'.code && (c.matches("http", i + 1, end) || c.matches("mailto:", i + 1, end))) {
                    sink.token(i, close + 1, TokenKind.STRING)
                    i = close + 1
                    continue
                }
            }
            if (u == '['.code || (u == '!'.code && c.at(i + 1, end) == '['.code)) {
                val open = if (u == '!'.code) i + 1 else i
                val close = matching(c, open, end, '['.code, ']'.code)
                if (close >= 0) {
                    if (c.at(close + 1, end) == '('.code) {
                        val paren = matching(c, close + 1, end, '('.code, ')'.code)
                        if (paren >= 0) {
                            sink.token(start, close + 1, TokenKind.TAG)
                            sink.token(close + 1, paren + 1, TokenKind.STRING)
                            i = paren + 1
                            continue
                        }
                    }
                    if (c.at(close + 1, end) == ':'.code) {     // [label]: url
                        sink.token(start, close + 2, TokenKind.TAG)
                        val url = c.skipBlanks(close + 2, end)
                        var stop = url
                        while (stop < end && !c[stop].isBlank) stop++
                        sink.token(url, stop, TokenKind.STRING)
                        i = stop
                        continue
                    }
                }
                i++
                continue
            }
            if (u == '*'.code || u == '_'.code) {
                var run = i
                while (run < end && c[run] == u && run - i < 3) run++
                val n = run - i
                // Underscores inside words aren't emphasis.
                val leftOK = run < end && !c[run].isBlank && (u == '*'.code || i == lineStart || !c[i - 1].isWord)
                if (leftOK) {
                    val close = closingRun(c, run, end, u, n)
                    if (close >= 0) {
                        sink.token(i, close + n, if (n >= 2) TokenKind.TYPE else TokenKind.ATTRIBUTE)
                        i = close + n
                        continue
                    }
                }
                i = run
                continue
            }
            i++
        }
        return 0
    }

    private fun isBreak(c: Units, i: Int, end: Int): Boolean {
        val mark = c[i]
        var count = 0
        for (k in i until end) {
            if (c[k] == mark) count++ else if (!c[k].isBlank) return false
        }
        return count >= 3
    }

    private fun matching(c: Units, open: Int, end: Int, a: Int, b: Int): Int {
        var depth = 0
        var k = open
        while (k < end) {
            if (c[k] == '\\'.code) { k += 2; continue }
            if (c[k] == a) depth++
            if (c[k] == b) { depth--; if (depth == 0) return k }
            k++
        }
        return -1
    }

    private fun closingRun(c: Units, from: Int, end: Int, mark: Int, n: Int): Int {
        var k = from
        while (k < end) {
            if (c[k] == '`'.code) return -1
            if (c[k] == mark) {
                var m = k
                while (m < end && c[m] == mark) m++
                if (m - k == n && !c[k - 1].isBlank && (mark == '*'.code || m == end || !c[m].isWord)) return k
                k = m
            } else {
                k++
            }
        }
        return -1
    }

    /** Where [text] starts at or after [start], or -1. */
    fun find(c: Units, text: String, start: Int, end: Int): Int {
        var i = start
        while (i < end) {
            if (c.matches(text, i, end)) return i
            i++
        }
        return -1
    }
}

/** YAML: keys, values, anchors, comments and block scalars. */
internal object YAMLLexer {
    private val constants = WordSet("true false yes no on off null ~ True False TRUE FALSE Null NULL Yes No")

    // 0 normal. 1 + n: inside a block scalar (| or >) belonging to a key indented n.
    fun lex(c: Units, rangeStart: Int, rangeEnd: Int, state: LineState, sink: TokenSink): LineState {
        var end = rangeEnd
        while (end > rangeStart && c[end - 1].isNewline) end--
        val lineStart = rangeStart
        var i = c.skipBlanks(lineStart, end)
        val indent = i - lineStart

        if (state != 0) {
            if (i == end) return state                       // blank lines stay inside
            if (indent > state - 1) { sink.token(lineStart, end, TokenKind.STRING); return state }
        }
        if (i >= end) return 0
        if (c[i] == '#'.code) { sink.token(i, end, TokenKind.COMMENT); return 0 }
        if (indent == 0 && (c.matches("---", i, end) || c.matches("...", i, end)) && (i + 3 == end || c[i + 3].isBlank)) {
            sink.token(i, i + 3, TokenKind.PREPROCESSOR)
            i += 3
        }
        // A block scalar's text is indented past its key, or past the dash of "- |".
        var keyIndent = indent
        // List markers, possibly several: "- - item".
        while (c.at(i, end) == '-'.code && (i + 1 == end || c[i + 1].isBlank)) {
            sink.token(i, i + 1, TokenKind.KEYWORD)
            keyIndent = i - lineStart
            i = c.skipBlanks(i + 1, end)
        }
        val colon = keyEnd(c, i, end)
        if (colon >= 0) {
            sink.token(i, colon, TokenKind.PROPERTY)
            keyIndent = i - lineStart
            i = colon + 1
        }
        // The value.
        i = c.skipBlanks(i, end)
        if (c.at(i, end) == '|'.code || c.at(i, end) == '>'.code) {
            var k = i + 1
            while (k < end && (c[k] == '-'.code || c[k] == '+'.code || c[k].isDigit)) k++
            val rest = c.skipBlanks(k, end)
            if (rest == end || c[rest] == '#'.code) {
                sink.token(i, k, TokenKind.KEYWORD)
                if (rest < end) sink.token(rest, end, TokenKind.COMMENT)
                return 1 + minOf(keyIndent, 0xFFFFF)
            }
        }
        val valueStart = i
        val wantsTokens = sink.wantsTokens
        while (i < end) {
            val start = i
            val u = c[i]
            if (u == '#'.code && i > lineStart && c[i - 1].isBlank) { sink.token(i, end, TokenKind.COMMENT); return 0 }
            if (u == '"'.code || u == '\''.code) {
                i = if (u == '\''.code) singleQuoteEnd(c, i + 1, end) else c.skipString(i + 1, end, u)
                sink.token(start, i, TokenKind.STRING)
            } else if ((u == '&'.code || u == '*'.code || u == '!'.code) && c.at(i + 1, end) != ' '.code &&
                (i == valueStart || c[i - 1].isBlank || c[i - 1] == '['.code || c[i - 1] == '{'.code)) {
                i++
                while (i < end && !c[i].isBlank && c[i] != ','.code && c[i] != ']'.code && c[i] != '}'.code) i++
                sink.token(start, i, TokenKind.ATTRIBUTE)
            } else if (u.isWord || u == '-'.code || u == '~'.code || u == '.'.code) {
                var k = i
                while (k < end && !c[k].isBlank && c[k] != ','.code && c[k] != ']'.code && c[k] != '}'.code && c[k] != '#'.code) k++
                var isNumber = u.isDigit || ((u == '-'.code || u == '.'.code) && c.at(i + 1, end).isDigit)
                if (isNumber) {
                    for (m in i until k) {
                        val x = c[m]
                        val lower = x or 32
                        if (!(x.isDigit || x == '.'.code || x == '_'.code || x == '-'.code || x == '+'.code || x == ':'.code ||
                                lower == 'e'.code || lower == 'x'.code || (lower >= 'a'.code && lower <= 'f'.code))) {
                            isNumber = false
                            break
                        }
                    }
                }
                if (isNumber) sink.token(i, k, TokenKind.NUMBER)
                else if (wantsTokens && constants.contains(c, i, k)) sink.token(i, k, TokenKind.KEYWORD)
                i = maxOf(k, i + 1)
            } else {
                i++
            }
        }
        return 0
    }

    /** The colon after a key, if the line starts with one: `name:`, `"a b":`, `? `. Otherwise -1. */
    private fun keyEnd(c: Units, start: Int, end: Int): Int {
        var i = start
        if (c.at(i, end) == '"'.code || c.at(i, end) == '\''.code) {
            i = if (c.at(i, end) == '\''.code) singleQuoteEnd(c, i + 1, end) else c.skipString(i + 1, end, c[i])
            i = c.skipBlanks(i, end)
            return if (c.at(i, end) == ':'.code && (i + 1 == end || c[i + 1].isBlank)) i else -1
        }
        if (c.at(i, end) == '{'.code || c.at(i, end) == '['.code || c.at(i, end) == '#'.code) return -1
        while (i < end) {
            if (c[i] == ':'.code && (i + 1 == end || c[i + 1].isBlank)) return if (i > start) i else -1
            if (c[i] == '#'.code && i > start && c[i - 1].isBlank) return -1
            i++
        }
        return -1
    }

    private fun singleQuoteEnd(c: Units, start: Int, end: Int): Int {
        var i = start
        while (i < end) {
            if (c[i] == '\''.code) {
                if (c.at(i + 1, end) == '\''.code) { i += 2; continue }
                return i + 1
            }
            i++
        }
        return end
    }
}

/** Unified and context diffs. Every line stands alone. */
internal object DiffLexer {
    fun lex(c: Units, rangeStart: Int, rangeEnd: Int, @Suppress("UNUSED_PARAMETER") state: LineState, sink: TokenSink): LineState {
        var end = rangeEnd
        while (end > rangeStart && c[end - 1].isNewline) end--
        val i = rangeStart
        if (i >= end) return 0
        val kind: TokenKind? =
            if (c.matches("+++", i, end) || c.matches("---", i, end) || c.matches("diff ", i, end) ||
                c.matches("index ", i, end) || c.matches("***", i, end)) {
                TokenKind.KEYWORD
            } else if (c.matches("@@", i, end)) {
                TokenKind.TAG
            } else if (c[i] == '+'.code || c[i] == '>'.code) {
                TokenKind.STRING
            } else if (c[i] == '-'.code || c[i] == '<'.code) {
                TokenKind.PREPROCESSOR
            } else if (c[i] == '!'.code) {
                TokenKind.NUMBER
            } else if (c[i] == '\\'.code || c.matches("new file", i, end) || c.matches("deleted file", i, end) ||
                c.matches("similarity", i, end) || c.matches("rename ", i, end) || c.matches("old mode", i, end) ||
                c.matches("new mode", i, end) || c.matches("binary files", i, end)) {
                TokenKind.COMMENT
            } else {
                null
            }
        if (kind != null) sink.token(i, end, kind)
        return 0
    }
}
