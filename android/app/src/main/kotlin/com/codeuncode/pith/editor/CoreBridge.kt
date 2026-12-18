package com.codeuncode.pith.editor

import com.codeuncode.pith.core.ArraySink
import com.codeuncode.pith.core.LineIndex
import com.codeuncode.pith.core.LineStates
import com.codeuncode.pith.core.Syntax
import com.codeuncode.pith.core.Units

/** The line index, with the few extras the editor needs. */
class LineMap(text: CharSequence) {
    val index = LineIndex(text)

    val count get() = index.count
    fun start(line: Int): Int = index.start(line)
    fun lineAt(offset: Int): Int = index.line(offset)
    fun end(line: Int, text: CharSequence): Int = if (line + 1 < count) start(line + 1) else text.length

    /** The end of the line's content, before its line break. */
    fun contentEnd(line: Int, text: CharSequence): Int {
        var e = end(line, text)
        if (e > start(line) && text[e - 1] == '\n') e--
        if (e > start(line) && text[e - 1] == '\r') e--
        return e
    }

    fun rebuild(text: CharSequence) = index.rebuild(text)

    /** Called after `[start, oldEnd)` became [newLength] units of new text. */
    fun edit(start: Int, oldEnd: Int, newLength: Int, text: CharSequence): LineIndex.Change = index.edit(start, oldEnd, newLength, text)
}

/**
 * Colours lines with the ported Mac lexers. Lines are lexed ahead in order
 * only as far as the screen, a few milliseconds at a time, so opening a big
 * file never waits for colouring.
 */
class Colorer(private val text: CharSequence, private val lines: LineMap) {
    var syntax: Syntax = Syntax.PLAIN
        set(value) { field = value; reset() }

    private var states = LineStates(Syntax.PLAIN, lines.count)
    private val units = Units()
    private val sink = ArraySink()

    /** Start again, as after opening a file. */
    fun reset() {
        states = LineStates(if (text.length > SIZE_LIMIT) Syntax.PLAIN else syntax, lines.count)
    }

    fun edited(change: LineIndex.Change) {
        if (states.syntax != Syntax.PLAIN && text.length > SIZE_LIMIT) return reset()
        states.edit(change)
    }

    /** Lexes ahead so lines up to [upTo] can be coloured. Returns false if time ran out first. */
    fun prepare(upTo: Int, deadlineNanos: Long): Boolean {
        if (states.syntax == Syntax.PLAIN) return true
        val target = minOf(upTo + 1, lines.count)
        if (states.valid >= target) return true
        states.advance(target, text, lines.index, deadlineNanos)
        return states.valid >= target
    }

    /** Fills [colors] (one per UTF-16 unit of the line) with token colours. Returns false if the line isn't ready. */
    fun color(line: Int, chars: CharArray, length: Int, colors: IntArray, theme: EditorTheme): Boolean {
        if (states.syntax == Syntax.PLAIN) return true
        if (line >= states.valid) return false
        sink.clear()
        states.syntax.lex(units.reset(chars, 0, minOf(length, LINE_LIMIT)), states.stateAt(line), sink)
        for (i in 0 until sink.count) {
            val color = theme.tokens[sink.kind(i).ordinal]
            val end = minOf(sink.end(i), length)
            for (j in sink.start(i) until end) colors[j] = color
        }
        return true
    }

    companion object {
        /** Beyond this many UTF-16 units, files are shown as plain text, as on the Mac. */
        const val SIZE_LIMIT = 20 shl 20
        /** Very long lines, as in minified files, are only coloured up to here. */
        const val LINE_LIMIT = 20_000
    }
}
