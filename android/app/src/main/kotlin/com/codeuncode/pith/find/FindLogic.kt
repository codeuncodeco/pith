package com.codeuncode.pith.find

import com.codeuncode.pith.core.BlockComment
import com.codeuncode.pith.core.LineEnding
import com.codeuncode.pith.core.TextRange
import com.codeuncode.pith.core.commands.EditContext
import com.codeuncode.pith.core.commands.TextChange
import com.codeuncode.pith.core.commands.lineContentEnd
import com.codeuncode.pith.core.commands.lineStart

/**
 * The parts of find, Go to Line and the Lines commands that don't need a
 * screen, kept apart so they can be tested on the desktop.
 */
object FindLogic {

    /** The context a core command needs, from the editor's selection and settings. */
    fun editContext(text: CharSequence, anchor: Int, caret: Int, tabWidth: Int, insertSpaces: Boolean,
                    lineEnding: LineEnding): EditContext =
        EditContext(text, TextRange.between(anchor.coerceIn(0, text.length), caret.coerceIn(0, text.length)),
            tabWidth, insertSpaces, lineEnding)

    // MARK: Matches

    /** Matches as the editor draws them: start and end offsets in pairs, in order. */
    fun highlights(ranges: List<TextRange>): IntArray {
        val out = IntArray(ranges.size * 2)
        for ((i, r) in ranges.withIndex()) { out[2 * i] = r.location; out[2 * i + 1] = r.end }
        return out
    }

    /** The index of the first pair in [pairs] that ends after [offset], or the pair count if none does. */
    fun firstEndingAfter(pairs: IntArray, offset: Int): Int {
        var lo = 0; var hi = pairs.size / 2
        while (lo < hi) {
            val mid = (lo + hi) ushr 1
            if (pairs[2 * mid + 1] <= offset) lo = mid + 1 else hi = mid
        }
        return lo
    }

    /** The index of the first pair that starts at or after [offset], or the pair count if none does. */
    fun firstStartingAtOrAfter(pairs: IntArray, offset: Int): Int {
        var lo = 0; var hi = pairs.size / 2
        while (lo < hi) {
            val mid = (lo + hi) ushr 1
            if (pairs[2 * mid] < offset) lo = mid + 1 else hi = mid
        }
        return lo
    }

    /** Which match the selection is exactly on, or -1. */
    fun indexOf(pairs: IntArray, start: Int, end: Int): Int {
        val i = firstStartingAtOrAfter(pairs, start)
        // Several empty matches can't share a start, but be safe about runs of equal starts.
        var k = i
        while (k < pairs.size / 2 && pairs[2 * k] == start) {
            if (pairs[2 * k + 1] == end) return k
            k++
        }
        return -1
    }

    /**
     * The match to go to from the selection `[start, end)`, from a full list
     * of matches: the first after it going forwards, the last before it going
     * backwards, wrapping round the ends. Returns the index and whether it wrapped, or null.
     */
    fun step(pairs: IntArray, start: Int, end: Int, backwards: Boolean): Pair<Int, Boolean>? {
        val n = pairs.size / 2
        if (n == 0) return null
        if (!backwards) {
            // The first match starting at or after the end of the selection, but not the selection itself.
            var i = firstStartingAtOrAfter(pairs, end)
            while (i < n && pairs[2 * i] == start && pairs[2 * i + 1] == end) i++
            if (i < n) return i to false
            return 0 to true
        }
        // The last match ending at or before the start of the selection.
        var i = firstEndingAfter(pairs, start) - 1
        while (i >= 0 && pairs[2 * i] == start && pairs[2 * i + 1] == end) i--
        if (i >= 0) return i to false
        return n - 1 to true
    }

    /** The text for the match count: "3 of 12", "12 matches", "No matches". */
    fun countLabel(index: Int, total: Int, limited: Boolean): String {
        if (total == 0) return "No matches"
        val all = "%,d".format(total) + if (limited) "+" else ""
        return when {
            index >= 0 -> "%,d of %s".format(index + 1, all)
            total == 1 -> "1 match"
            else -> "$all matches"
        }
    }

    // MARK: Go to Line

    /** Where Go to Line is going: a line and column, both counted from 1. */
    data class LineTarget(val line: Int, val column: Int)

    /**
     * Reads "12", or "12:5" (also "12,5" and "12.5", which number keyboards can type). Returns null for anything else or for a
     * line outside `1..lineCount`; a column past the end of the line is taken as its end.
     */
    fun parseLineTarget(input: String, lineCount: Int): LineTarget? {
        val parts = input.trim().split(':', ',', '.', ' ').filter { it.isNotEmpty() }
        if (parts.isEmpty() || parts.size > 2) return null
        val line = parts[0].toIntOrNull() ?: return null
        val column = if (parts.size == 2) parts[1].toIntOrNull() ?: return null else 1
        if (line < 1 || line > lineCount || column < 1) return null
        return LineTarget(line, column)
    }

    /** The offset for a [target], given where its line starts and where its content ends. */
    fun offsetOf(target: LineTarget, lineStart: Int, contentEnd: Int): Int =
        (lineStart + (target.column - 1).toLong()).coerceAtMost(contentEnd.toLong()).toInt()

    // MARK: Comments

    /**
     * Wraps the selection, or the current line without its indent, in a block
     * comment, or unwraps it if it is one already. For languages without line comments.
     */
    fun toggleBlockComment(ctx: EditContext, pair: BlockComment): TextChange? {
        val text = ctx.text
        val sel = ctx.selection
        val range = if (sel.length > 0) sel else {
            val start = text.lineStart(sel.location)
            val end = text.lineContentEnd(sel.location)
            var s = start
            while (s < end && (text[s] == ' ' || text[s] == '\t')) s++
            var e = end
            while (e > s && (text[e - 1] == ' ' || text[e - 1] == '\t')) e--
            TextRange(s, e - s)
        }
        val inner = text.subSequence(range.location, range.end).toString()
        if (inner.isEmpty() && sel.length == 0) {
            // An empty line: leave the caret between the markers.
            val out = pair.open + "  " + pair.close
            val caret = range.location + pair.open.length + 1
            return TextChange(range, out, TextRange(caret, 0))
        }
        val o = pair.open; val c = pair.close
        val out = if (inner.length >= o.length + c.length && inner.startsWith(o) && inner.endsWith(c)) {
            var body = inner.substring(o.length, inner.length - c.length)
            if (body.startsWith(" ")) body = body.substring(1)
            if (body.endsWith(" ")) body = body.substring(0, body.length - 1)
            body
        } else "$o $inner $c"
        val selection = if (sel.length > 0) TextRange(range.location, out.length)
            else TextRange((sel.location + out.length - inner.length).coerceIn(range.location, range.location + out.length), 0)
        return TextChange(range, out, selection)
    }
}
