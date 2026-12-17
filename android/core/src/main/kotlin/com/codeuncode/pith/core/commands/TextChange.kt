package com.codeuncode.pith.core.commands

import com.codeuncode.pith.core.LineEnding
import com.codeuncode.pith.core.TextRange

/**
 * What a text command needs to know about the editor. Port of the Mac
 * version's `EditContext`; positions are UTF-16 units, as in NSString.
 */
class EditContext(
    val text: CharSequence,
    selections: List<TextRange>,
    tabWidth: Int = 4,
    indentWidth: Int = 0,
    val insertSpaces: Boolean = true,
    val lineEnding: LineEnding = LineEnding.LF,
) {
    /** Every selected range, in document order. More than one means a column selection. */
    val selections: List<TextRange> =
        if (selections.isEmpty()) listOf(TextRange(0, 0)) else selections.sortedBy { it.location }
    val tabWidth: Int = maxOf(1, tabWidth)
    val indentWidth: Int = if (indentWidth > 0) indentWidth else maxOf(1, tabWidth)

    constructor(text: CharSequence, selection: TextRange, tabWidth: Int = 4, insertSpaces: Boolean = true,
                lineEnding: LineEnding = LineEnding.LF) :
        this(text, listOf(selection), tabWidth, 0, insertSpaces, lineEnding)

    /** The same context with other selections. */
    fun withSelections(selections: List<TextRange>) =
        EditContext(text, selections, tabWidth, indentWidth, insertSpaces, lineEnding)

    /** From the start of the first selected range to the end of the last. */
    val selection: TextRange
        get() {
            val first = selections.first(); val last = selections.last()
            return TextRange(first.location, last.end - first.location)
        }

    val hasSelection: Boolean get() = selections.any { it.length > 0 }
    val isColumn: Boolean get() = selections.size > 1

    /** One unit of indentation, as typed. */
    val indentUnit: String get() = if (insertSpaces) " ".repeat(indentWidth) else "\t"

    /** The selected lines, or the current line. */
    val selectedLines: TextRange get() = text.lineSpan(selection)

    /** The selected lines, or every line when nothing is selected. */
    val selectedLinesOrAll: TextRange get() = if (hasSelection) selectedLines else TextRange(0, text.length)
}

/** One replacement and the selection to show afterwards, in the new text. */
data class TextChange(val range: TextRange, val replacement: String, val selections: List<TextRange>) {

    constructor(range: TextRange, replacement: String, selection: TextRange) : this(range, replacement, listOf(selection))

    /**
     * Shrinks the change to the part that really differs, so that undo, colouring
     * and layout only touch that. Returns null if nothing would change.
     */
    fun trimmed(text: CharSequence): TextChange? {
        val old = text.substring(range); val new = replacement
        var prefix = 0
        while (prefix < old.length && prefix < new.length && old[prefix] == new[prefix]) prefix++
        if (prefix == old.length && prefix == new.length) return null
        // Never split a surrogate pair.
        if (prefix > 0 && Character.isHighSurrogate(old[prefix - 1])) prefix--
        var suffix = 0
        while (suffix < old.length - prefix && suffix < new.length - prefix &&
            old[old.length - 1 - suffix] == new[new.length - 1 - suffix]) suffix++
        if (suffix > 0 && Character.isLowSurrogate(old[old.length - suffix])) suffix--
        return TextChange(TextRange(range.location + prefix, old.length - prefix - suffix),
            new.substring(prefix, new.length - suffix), selections)
    }

    companion object {
        /** Replaces [range] and selects the whole replacement. */
        fun selecting(range: TextRange, replacement: String) =
            TextChange(range, replacement, TextRange(range.location, replacement.length))
    }
}

/** A line's text and the break that ends it, which is empty for the last line. */
data class Line(val text: String, val ending: String = "")

val List<Line>.joined: String
    get() {
        val out = StringBuilder()
        for (l in this) out.append(l.text).append(l.ending)
        return out.toString()
    }

// Lines in a CharSequence.
//
// Line breaks are CR, LF and CRLF, as in `LineIndex`.

fun CharSequence.substring(range: TextRange): String = subSequence(range.location, range.end).toString()

fun CharSequence.isBreak(i: Int): Boolean { val c = this[i]; return c == '\n' || c == '\r' }

fun CharSequence.lineStart(offset: Int): Int {
    var i = minOf(offset, length)
    while (i > 0 && !isBreak(i - 1)) i--
    return i
}

/** Where the line containing [offset] ends, before its line break. */
fun CharSequence.lineContentEnd(offset: Int): Int {
    var i = maxOf(0, offset)
    while (i < length && !isBreak(i)) i++
    return i
}

/** Where the next line starts, after the break, given where content ends. */
fun CharSequence.lineBreakEnd(contentEnd: Int): Int {
    if (contentEnd >= length) return contentEnd
    if (this[contentEnd] == '\r' && contentEnd + 1 < length && this[contentEnd + 1] == '\n') return contentEnd + 2
    return contentEnd + 1
}

/** The whole line containing [offset], including its break. */
fun CharSequence.fullLineRange(offset: Int): TextRange {
    val start = lineStart(offset)
    return TextRange(start, lineBreakEnd(lineContentEnd(offset)) - start)
}

/**
 * The whole lines touched by [range], including the last line's break.
 * A selection that ends at the start of a line doesn't take that line too.
 */
fun CharSequence.lineSpan(range: TextRange): TextRange {
    val start = lineStart(range.location)
    var end = range.end
    if (range.length > 0 && end > start && end == lineStart(end)) end--
    val last = lineBreakEnd(lineContentEnd(maxOf(start, end)))
    return TextRange(start, last - start)
}

/** Splits whole lines into their text and breaks. */
fun CharSequence.lines(range: TextRange): List<Line> {
    val result = ArrayList<Line>()
    var i = range.location
    val end = range.end
    while (i < end) {
        var j = i
        while (j < end && !isBreak(j)) j++
        val k = if (j < end) minOf(end, lineBreakEnd(j)) else j
        result += Line(subSequence(i, j).toString(), subSequence(j, k).toString())
        i = k
    }
    if (result.isEmpty()) result += Line("")
    return result
}

/** Visual columns, with tabs expanded. */
object Columns {
    /** The visual width of [text] with tabs expanded, starting at column [from]. */
    fun width(text: CharSequence, tabWidth: Int, from: Int = 0): Int {
        var column = from
        for (unit in text) {
            if (unit == '\t') column = (column / tabWidth + 1) * tabWidth
            else if (!Character.isLowSurrogate(unit)) column++
        }
        return column
    }

    /** The UTF-16 offset in [text] where visual column [target] starts, or the end. */
    fun offset(target: Int, text: CharSequence, tabWidth: Int): Int {
        var column = 0; var offset = 0
        for (unit in text) {
            if (column >= target && !Character.isLowSurrogate(unit)) return offset
            if (unit == '\t') column = (column / tabWidth + 1) * tabWidth
            else if (!Character.isLowSurrogate(unit)) column++
            offset++
        }
        return offset
    }

    /** Leading blanks: their length in UTF-16 units and their visual width. */
    data class Indent(val length: Int, val width: Int)

    fun indent(text: CharSequence, tabWidth: Int): Indent {
        var length = 0
        for (unit in text) { if (unit == ' ' || unit == '\t') length++ else break }
        return Indent(length, width(text.subSequence(0, length), tabWidth))
    }

    /** Blanks that fill [width] columns. */
    fun blanks(width: Int, tabWidth: Int, useTabs: Boolean): String {
        if (!useTabs) return " ".repeat(maxOf(0, width))
        return "\t".repeat(maxOf(0, width) / tabWidth) + " ".repeat(maxOf(0, width) % tabWidth)
    }
}

internal val String.isBlankLine: Boolean get() = all { it == ' ' || it == '\t' }

internal fun String.trimmingTrailingBlanks(): String {
    var end = length
    while (end > 0 && (this[end - 1] == ' ' || this[end - 1] == '\t')) end--
    return substring(0, end)
}

internal fun String.trimmingBlanks(): String {
    var start = 0; var end = length
    while (start < end && (this[start] == ' ' || this[start] == '\t')) start++
    while (end > start && (this[end - 1] == ' ' || this[end - 1] == '\t')) end--
    return substring(start, end)
}

/** The lexers' word characters: ASCII letters and digits, `_`, `$` and anything outside ASCII. */
internal fun Char.isWordUnit(): Boolean =
    (code or 32) in 97..122 || this in '0'..'9' || this == '_' || this == '$' || code >= 128

internal fun Char.isDigitUnit(): Boolean = this in '0'..'9'
