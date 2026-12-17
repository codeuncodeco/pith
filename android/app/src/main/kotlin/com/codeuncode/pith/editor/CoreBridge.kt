package com.codeuncode.pith.editor

/**
 * Everything the editor needs from the text engine, in one place.
 *
 * TEMPORARY: a plain stand-in until the ported core (LineIndex, LineStates,
 * Syntax) is merged; then only this file changes.
 */
class LineMap(text: CharSequence) {
    private var starts = IntArray(16)
    var count = 0
        private set

    init { rebuild(text) }

    fun start(line: Int): Int = starts[line]
    fun end(line: Int, text: CharSequence): Int = if (line + 1 < count) starts[line + 1] else text.length

    /** The end of the line's content, before its line break. */
    fun contentEnd(line: Int, text: CharSequence): Int {
        var e = end(line, text)
        if (e > start(line) && text[e - 1] == '\n') e--
        if (e > start(line) && text[e - 1] == '\r') e--
        return e
    }

    fun lineAt(offset: Int): Int {
        var lo = 0; var hi = count - 1
        while (lo < hi) {
            val mid = (lo + hi + 1) ushr 1
            if (starts[mid] <= offset) lo = mid else hi = mid - 1
        }
        return lo
    }

    fun rebuild(text: CharSequence) {
        count = 0
        add(0)
        var i = 0
        val n = text.length
        while (i < n) {
            val c = text[i]
            if (c == '\n') add(i + 1)
            else if (c == '\r') { if (i + 1 < n && text[i + 1] == '\n') i++; add(i + 1) }
            i++
        }
    }

    /** Called after `[start, oldEnd)` became `newLength` units of new text. Returns the first changed line. */
    fun edit(start: Int, oldEnd: Int, newLength: Int, text: CharSequence): Int {
        val first = lineAt(maxOf(0, start - 1))
        rebuild(text)
        return first
    }

    private fun add(start: Int) {
        if (count == starts.size) starts = starts.copyOf(count * 2)
        starts[count++] = start
    }
}

/** Colours lines. TEMPORARY stand-in: no colours until the core lexers arrive. */
class Colorer {
    /** Fills [colors] (one per UTF-16 unit of the line) with token colours, or leaves them. Returns false if not ready. */
    fun color(line: Int, chars: CharArray, length: Int, colors: IntArray, theme: EditorTheme): Boolean = true
    fun edited(firstLine: Int) {}
    fun prepare(upTo: Int, deadlineNanos: Long): Boolean = true
}
