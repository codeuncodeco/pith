package com.codeuncode.pith.core.commands

import com.codeuncode.pith.core.SwiftText
import com.codeuncode.pith.core.TextRange
import kotlin.random.Random

/** Notepad2's Block menu: commands on a selection or on the selected lines. Port of the Mac version's `BlockCommands`. */
object BlockCommands {

    /**
     * Rewrites each selected range, keeping the text between them. The new
     * pieces end up selected, or with an empty selection the caret follows the text.
     */
    fun mapSelections(ctx: EditContext, transform: (String) -> String?): TextChange? {
        val whole = ctx.selection
        val out = StringBuilder()
        val selections = ArrayList<TextRange>()
        var cursor = whole.location
        var changed = false
        for (range in ctx.selections) {
            out.append(ctx.text, cursor, range.location)
            val old = ctx.text.substring(range)
            val new = transform(old) ?: old
            if (!SwiftText.same(new, old)) changed = true
            val start = whole.location + out.length
            out.append(new)
            selections += TextRange(start, new.length)
            cursor = range.end
        }
        if (!changed) return null
        return TextChange(whole, out.toString(), selections)
    }

    // Enclose and duplicate

    /** Puts [open] before and [close] after each selection. With nothing selected the caret ends up between them. */
    fun enclose(ctx: EditContext, open: String, close: String): TextChange? {
        if (open.isEmpty() && close.isEmpty()) return null
        val change = mapSelections(ctx) { open + it + close } ?: return null
        val o = open.length; val c = close.length
        return change.copy(selections = change.selections.map { TextRange(it.location + o, it.length - o - c) })
    }

    /** Inserts a copy of the selection after it, or of the line when nothing is selected. */
    fun duplicateSelection(ctx: EditContext): TextChange? {
        if (!ctx.hasSelection) return LineCommands.duplicate(ctx)
        val change = mapSelections(ctx) { it + it } ?: return null
        return change.copy(selections = change.selections.map { TextRange(it.location, it.length / 2) })
    }

    // Lines in a block

    /**
     * Notepad2's rule for which lines a block command touches. Without a
     * selection that is the whole text. A partly selected first line is left
     * out when [skipPartialFirst], and the last when the selection ends at its start.
     */
    internal fun blockLines(ctx: EditContext, skipPartialFirst: Boolean): TextRange {
        if (!ctx.hasSelection) return TextRange(0, ctx.text.length)
        val text = ctx.text; val sel = ctx.selection
        var start = text.lineStart(sel.location)
        if (skipPartialFirst && sel.location > start) {
            start = text.lineBreakEnd(text.lineContentEnd(sel.location))
        }
        if (start > sel.end) return TextRange(start, 0)
        return text.lineSpan(TextRange(start, maxOf(0, sel.end - start)))
    }

    /** Replaces the lines in [range] with transformed ones and selects them all when something was selected. */
    internal fun rewriteLines(ctx: EditContext, range: TextRange, transform: (List<Line>) -> List<Line>): TextChange? {
        val old = ctx.text.lines(range)
        val new = transform(old)
        if (sameLines(new, old)) return null
        val out = new.joined
        if (ctx.hasSelection) return TextChange.selecting(range, out)
        return TextChange(range, out, TextRange(caret(ctx.selection.location, old, new, range.location), 0))
    }

    private fun sameLines(a: List<Line>, b: List<Line>): Boolean =
        a.size == b.size && a.indices.all { SwiftText.same(a[it].text, b[it].text) && SwiftText.same(a[it].ending, b[it].ending) }

    /** Keeps the caret on the same line number and column after lines are rewritten. */
    internal fun caret(offset: Int, old: List<Line>, new: List<Line>, start: Int): Int {
        val oldTotal = old.sumOf { it.text.length + it.ending.length }
        val newTotal = new.sumOf { it.text.length + it.ending.length }
        if (offset >= start + oldTotal) return start + newTotal + (offset - start - oldTotal)
        var position = start; var line = 0
        while (line < old.size - 1 && position + old[line].text.length + old[line].ending.length <= offset) {
            position += old[line].text.length + old[line].ending.length
            line++
        }
        val column = offset - position
        if (new.isEmpty()) return start
        val target = minOf(line, new.size - 1)
        val before = (0 until target).sumOf { new[it].text.length + new[it].ending.length }
        // A caret at the end of a line stays at the end.
        val atEnd = column >= old[line].text.length
        return start + before + (if (atEnd) new[target].text.length else minOf(column, new[target].text.length))
    }

    // Padding and stripping

    /** Pads lines with spaces to the width of the widest. A selection within one line pads the whole text. */
    fun padWithSpaces(ctx: EditContext): TextChange? {
        val text = ctx.text; val sel = ctx.selection
        val oneLine = text.lineStart(sel.location) == text.lineStart(sel.end) && !ctx.isColumn
        val range = if (oneLine) TextRange(0, text.length) else text.lineSpan(sel)
        return rewriteLines(ctx, range) { lines ->
            val widest = lines.maxOfOrNull { Columns.width(it.text, ctx.tabWidth) } ?: 0
            lines.map { Line(it.text + " ".repeat(maxOf(0, widest - Columns.width(it.text, ctx.tabWidth))), it.ending) }
        }
    }

    fun stripFirstCharacter(ctx: EditContext): TextChange? =
        rewriteLines(ctx, blockLines(ctx, skipPartialFirst = true)) { lines ->
            lines.map { l ->
                if (l.text.isEmpty()) l else l.copy(text = l.text.substring(SwiftText.characters(l.text).first().length))
            }
        }

    fun stripLastCharacter(ctx: EditContext): TextChange? {
        var range = blockLines(ctx, skipPartialFirst = false)
        if (ctx.hasSelection) {
            // Notepad2 leaves out a last line the selection doesn't reach the end of.
            val text = ctx.text; val end = ctx.selection.end
            if (end < text.lineContentEnd(end) && end > range.location) {
                val lastStart = text.lineStart(end)
                range = TextRange(range.location, lastStart - range.location)
            }
            if (ctx.selection.location >= text.lineContentEnd(ctx.selection.location) && ctx.selection.location > range.location) {
                val next = text.lineBreakEnd(text.lineContentEnd(ctx.selection.location))
                range = TextRange(next, maxOf(0, range.end - next))
            }
        }
        return rewriteLines(ctx, range) { lines ->
            lines.map { l ->
                if (l.text.isEmpty()) l else l.copy(text = l.text.substring(0, l.text.length - SwiftText.characters(l.text).last().length))
            }
        }
    }

    /** Removes spaces and tabs at the ends of lines, in the selected lines or everywhere. */
    fun stripTrailingBlanks(ctx: EditContext): TextChange? =
        rewriteLines(ctx, ctx.selectedLinesOrAll) { lines -> lines.map { Line(it.text.trimmingTrailingBlanks(), it.ending) } }

    /**
     * Turns runs of spaces and tabs into one space and drops them at the
     * start and end of lines. From Notepad2's `EditCompressSpaces`.
     */
    fun compressWhitespace(ctx: EditContext): TextChange? {
        val text = ctx.text
        val range = if (ctx.hasSelection) ctx.selection else TextRange(0, text.length)
        var atLineStart = range.location == text.lineStart(range.location)
        val atLineEnd = range.end == text.lineContentEnd(range.end)
        val units = text.substring(range)
        val out = StringBuilder(units.length)
        var i = 0
        while (i < units.length) {
            val u = units[i]
            if (u == ' ' || u == '\t') {
                while (i + 1 < units.length && (units[i + 1] == ' ' || units[i + 1] == '\t')) i++
                val next = if (i + 1 < units.length) units[i + 1] else '\u0000'
                if (!atLineStart && next != '\n' && next != '\r' && !(next == '\u0000' && atLineEnd)) out.append(' ')
            } else {
                atLineStart = u == '\n' || u == '\r'
                out.append(u)
            }
            i++
        }
        val replacement = out.toString()
        if (SwiftText.same(replacement, units)) return null
        if (ctx.hasSelection) return TextChange.selecting(range, replacement)
        return TextChange(range, replacement, TextRange(minOf(ctx.selection.location, out.length), 0))
    }

    /**
     * Removes blank lines, or with [merge] turns each run of them into one.
     * Lines of only spaces and tabs count as blank.
     */
    fun removeBlankLines(ctx: EditContext, merge: Boolean): TextChange? =
        rewriteLines(ctx, blockLines(ctx, skipPartialFirst = true)) { lines ->
            val out = ArrayList<Line>()
            var previousBlank = false
            for ((k, line) in lines.withIndex()) {
                val blank = line.text.isBlankLine
                // A blank last line without a break is the end of the file, not a line to remove.
                if (blank && k == lines.size - 1 && line.ending.isEmpty() && line.text.isEmpty()) { out += line; continue }
                if (blank && (!merge || previousBlank)) continue
                out += line
                previousBlank = blank
            }
            out
        }

    // Modify Lines

    /**
     * Adds text before and after each selected line. `$(L)` is the line number,
     * `$(N)` counts from 1 and `$(I)` from 0; `$(0L)`, `$(0N)` and `$(0I)` pad
     * with zeros. From Notepad2's `EditModifyLines`.
     */
    fun modifyLines(ctx: EditContext, prefix: String, append: String, firstLineNumber: Int): TextChange? {
        if (prefix.isEmpty() && append.isEmpty()) return null
        val span = ctx.selectedLines
        val count = ctx.text.lines(span).size
        fun expand(template: String, k: Int): String {
            if (!template.contains("$(")) return template
            var s = template
            val values = listOf(
                Triple("L", firstLineNumber + k, firstLineNumber + count - 1), Triple("N", k + 1, count), Triple("I", k, count - 1),
            )
            for ((name, value, largest) in values) {
                val width = maxOf(0, largest).toString().length
                val digits = value.toString()
                s = s.replace("$(0$name)", "0".repeat(maxOf(0, width - digits.length)) + digits)
                s = s.replace("$($name)", " ".repeat(maxOf(0, width - digits.length)) + digits)
            }
            return s
        }
        val change = rewriteLines(ctx, span) { lines ->
            lines.mapIndexed { k, line -> Line(expand(prefix, k) + line.text + expand(append, k), line.ending) }
        }
        if (change != null && !ctx.hasSelection) return change.copy(selections = listOf(TextRange(span.location, 0)))
        return change
    }

    // Align

    enum class Alignment { LEFT, RIGHT, CENTER, JUSTIFY, JUSTIFY_PARAGRAPHS }

    /**
     * Aligns the words of the selected lines between the shallowest indent and
     * the end of the longest line. From Notepad2's `EditAlignText`.
     */
    fun align(ctx: EditContext, mode: Alignment): TextChange? {
        val span = ctx.selectedLines
        val tab = ctx.tabWidth
        return rewriteLines(ctx, span) { lines ->
            val content = lines.filter { !it.text.isBlankLine }
            if (content.isEmpty()) return@rewriteLines lines.map { Line("", it.ending) }
            val minIndent = content.minOf { Columns.indent(it.text, tab).width }
            val maxLength = content.maxOf { Columns.width(it.text.trimmingTrailingBlanks(), tab) }
            val indent = Columns.blanks(minIndent, tab, useTabs = !ctx.insertSpaces)
            val room = maxLength - minIndent
            lines.mapIndexed { k, line ->
                if (line.text.isBlankLine) return@mapIndexed Line("", line.ending)
                val words = LineCommands.words(line.text)
                // Swift counts characters here, not UTF-16 units.
                val wordsLength = words.sumOf { SwiftText.characters(it).size }
                when (mode) {
                    Alignment.JUSTIFY, Alignment.JUSTIFY_PARAGRAPHS -> {
                        val nextBlank = k + 1 >= lines.size || lines[k + 1].text.isBlankLine
                        val stretch = words.size > 1 && wordsLength >= 2 &&
                            (mode == Alignment.JUSTIFY || !nextBlank || lines.size == 1 || wordsLength.toDouble() > room.toDouble() * 0.75)
                        if (!stretch) return@mapIndexed Line(indent + words.joinToString(" "), line.ending)
                        val gaps = words.size - 1
                        val each = maxOf(1, (room - wordsLength) / gaps)
                        val extra = maxOf(0, (room - wordsLength) % gaps)
                        val out = StringBuilder(words[0])
                        for (i in 1 until words.size) {
                            out.append(" ".repeat(each + (if (i > gaps - extra) 1 else 0))).append(words[i])
                        }
                        Line(indent + out, line.ending)
                    }
                    Alignment.LEFT -> Line(indent + words.joinToString(" "), line.ending)
                    Alignment.RIGHT, Alignment.CENTER -> {
                        val spare = maxOf(0, room - wordsLength - words.size + 1)
                        var odd = spare % 2
                        val out = StringBuilder(" ".repeat(if (mode == Alignment.RIGHT) spare else (spare - odd) / 2))
                        for ((i, word) in words.withIndex()) {
                            out.append(word)
                            if (i < words.size - 1) out.append(' ')
                            if (mode == Alignment.CENTER && words.size > 1 && odd > 0 && i + 1 >= words.size / 2 && i < words.size - 1) {
                                out.append(' '); odd--
                            }
                        }
                        Line(indent + out, line.ending)
                    }
                }
            }
        }
    }

    // Sort

    /** Notepad2's sort options; combine them with `or`. */
    object Sort {
        const val DESCENDING = 1
        const val SHUFFLE = 2
        const val MERGE_DUPLICATES = 4
        const val REMOVE_DUPLICATES = 8
        const val REMOVE_UNIQUE = 16
        const val IGNORE_CASE = 32
        const val NUMBERS = 64
        const val BY_COLUMN = 128
    }

    /**
     * Sorts the selected lines, or every line. Line breaks are made consistent,
     * and a last line without a break stays without one. From Notepad2's `EditSortLines`.
     * [options] combines the [Sort] flags.
     */
    fun sort(ctx: EditContext, options: Int, column: Int = 0, random: Random = Random.Default): TextChange? {
        fun has(flag: Int) = options and flag != 0
        val range = if (ctx.hasSelection) ctx.text.lineSpan(ctx.selection) else TextRange(0, ctx.text.length)
        val lines = ctx.text.lines(range).toMutableList()
        // A final empty line after the last break isn't a line to sort.
        val trailingEmpty = lines.size > 1 && lines.last().text.isEmpty() && lines.last().ending.isEmpty()
        if (trailingEmpty) lines.removeAt(lines.size - 1)
        if (lines.size < 2) return null
        val lastHadBreak = lines.last().ending.isNotEmpty()
        var texts = lines.map { it.text }

        fun key(s: String): String {
            if (!has(Sort.BY_COLUMN) || column <= 0) return s
            return s.substring(Columns.offset(column, s, ctx.tabWidth))
        }
        if (has(Sort.SHUFFLE)) {
            texts = texts.shuffled(random)
        } else {
            val compare: (Int, Int) -> Int
            if (has(Sort.NUMBERS)) {
                val keys = texts.map { key(it) }
                compare = if (has(Sort.IGNORE_CASE)) { i, j -> StringOrder.localizedStandard(keys[i], keys[j]) }
                else { i, j -> StringOrder.numeric(keys[i], keys[j]) }
            } else {
                // Code unit order, as Notepad2's StrCmp and StrCmpI.
                val keys = texts.map { if (has(Sort.IGNORE_CASE)) SwiftText.lower(key(it)) else key(it) }
                compare = { i, j -> keys[i].compareTo(keys[j]).coerceIn(-1, 1) }
            }
            val descending = has(Sort.DESCENDING)
            val order = texts.indices.sortedWith { i, j ->
                val c = compare(i, j)
                when {
                    c == 0 -> i.compareTo(j)
                    descending -> -c
                    else -> c
                }
            }
            texts = order.map { texts[it] }

            if (has(Sort.MERGE_DUPLICATES) || has(Sort.REMOVE_DUPLICATES) || has(Sort.REMOVE_UNIQUE)) {
                fun same(a: String, b: String) =
                    if (has(Sort.IGNORE_CASE)) StringOrder.caseInsensitiveEqual(a, b) else SwiftText.same(a, b)
                val kept = ArrayList<String>()
                var i = 0
                while (i < texts.size) {
                    var j = i + 1
                    while (j < texts.size && same(texts[i], texts[j])) j++
                    val group = texts.subList(i, j)
                    val duplicated = group.size > 1
                    when {
                        duplicated && has(Sort.REMOVE_DUPLICATES) -> {}
                        !duplicated && has(Sort.REMOVE_UNIQUE) -> {}
                        duplicated && has(Sort.MERGE_DUPLICATES) -> kept += group.last()
                        else -> kept += group
                    }
                    i = j
                }
                texts = kept
            }
        }
        val eol = ctx.lineEnding.string
        val sb = StringBuilder()
        for ((k, t) in texts.withIndex()) { sb.append(t); if (k < texts.size - 1 || lastHadBreak) sb.append(eol) }
        val out = sb.toString()
        if (SwiftText.same(out, ctx.text.substring(range))) return null
        if (ctx.hasSelection) return TextChange.selecting(range, out)
        return TextChange(range, out, TextRange(range.location, 0))
    }
}
