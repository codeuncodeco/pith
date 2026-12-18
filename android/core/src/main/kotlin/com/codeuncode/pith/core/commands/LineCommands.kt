package com.codeuncode.pith.core.commands

import com.codeuncode.pith.core.SwiftText
import com.codeuncode.pith.core.TextRange

/**
 * Commands that work on whole lines: indenting, moving, duplicating, deleting,
 * joining, wrapping and commenting. Each returns one replacement, or null when
 * there is nothing to do. Port of the Mac version's `LineCommands`.
 */
object LineCommands {

    // Indent

    /**
     * Indents or unindents the selected lines by one level. Empty lines are left
     * alone unless they are all that is selected.
     */
    fun shiftIndent(ctx: EditContext, direction: Int): TextChange? {
        val span = ctx.selectedLines
        val lines = ctx.text.lines(span).toMutableList()
        var firstShift = 0
        for (i in lines.indices) {
            val text = lines[i].text
            val before = text.length
            val after = if (direction > 0) {
                if (text.isNotEmpty() || lines.size == 1) ctx.indentUnit + text else text
            } else if (text.startsWith("\t")) {
                // A tab is always a character of its own.
                text.substring(1)
            } else {
                text.substring(minOf(ctx.indentWidth, leadingSpaceCharacters(text)))
            }
            lines[i] = lines[i].copy(text = after)
            if (i == 0) firstShift = after.length - before
        }
        val out = lines.joined
        val selection = ctx.selection
        if (selection.length == 0) {
            val caret = maxOf(span.location, selection.location + firstShift)
            return TextChange(span, out, TextRange(caret, 0))
        }
        return TextChange.selecting(span, out)
    }

    /** How many leading characters are plain spaces; a space carrying a combining mark isn't one. */
    private fun leadingSpaceCharacters(text: String): Int {
        var n = 0
        while (n < text.length && text[n] == ' ') n++
        while (n > 0 && !SwiftText.isBoundary(text, n)) n--
        return n
    }

    // Moving lines

    /**
     * Swaps the selected lines with the line above or below. Line breaks stay
     * where they are, so the last line of a file never gains or loses one.
     */
    fun move(ctx: EditContext, up: Boolean): TextChange? {
        val text = ctx.text; val span = ctx.selectedLines
        val union: TextRange
        if (up) {
            if (span.location <= 0) return null
            val above = text.fullLineRange(span.location - 1)
            union = TextRange(above.location, span.end - above.location)
        } else {
            if (span.end >= text.length) return null
            val below = text.fullLineRange(span.end)
            if (below.length <= 0) return null
            union = TextRange(span.location, below.end - span.location)
        }
        val lines = text.lines(union)
        val endings = lines.map { it.ending }
        val texts = lines.map { it.text }.toMutableList()
        if (up) texts.add(texts.removeAt(0)) else texts.add(0, texts.removeAt(texts.size - 1))
        val out = lines.indices.map { Line(texts[it], endings[it]) }.joined
        // Where the moved block starts now.
        val blockStart = if (up) union.location else union.location + texts[0].length + endings[0].length
        val shift = blockStart - span.location
        val moved = ctx.selections.map { TextRange(minOf(union.location + out.length, maxOf(0, it.location + shift)), it.length) }
        return TextChange(union, out, moved)
    }

    /** Copies the selected lines below themselves and moves the selection onto the copy. */
    fun duplicate(ctx: EditContext): TextChange? {
        val text = ctx.text; val span = ctx.selectedLines
        val block = text.substring(span)
        val endsWithBreak = span.length > 0 && text.isBreak(span.end - 1)
        val insert = if (endsWithBreak) block else ctx.lineEnding.string + block
        val at = TextRange(span.end, 0)
        val shift = if (endsWithBreak) span.length else span.length + ctx.lineEnding.string.length
        return TextChange(at, insert, ctx.selections.map { TextRange(it.location + shift, it.length) })
    }

    /** Removes the selected lines. At the end of a file, the break before them goes too. */
    fun delete(ctx: EditContext): TextChange? {
        val text = ctx.text
        var span = ctx.selectedLines
        if (span.end == text.length && span.location > 0 && (span.length == 0 || !text.isBreak(span.end - 1))) {
            val previous = text.lineStart(span.location - 1)
            val breakStart = text.lineContentEnd(previous)
            span = TextRange(breakStart, span.end - breakStart)
        }
        if (span.length <= 0) return null
        val caret = if (span.location == text.lineStart(span.location)) span.location else text.lineStart(span.location)
        return TextChange(span, "", TextRange(caret, 0))
    }

    // Joining and splitting

    /** Joins the selected lines with single spaces, or the current line with the next. */
    fun join(ctx: EditContext): TextChange? {
        val text = ctx.text
        var span = ctx.selectedLines
        var lines = text.lines(span)
        if (lines.size < 2 || (lines.size == 2 && lines[1].text.isEmpty() && lines[1].ending.isEmpty())) {
            // One line: take the next one too.
            val next = span.end
            if (next >= text.length) return null
            span = TextRange(span.location, text.fullLineRange(next).end - span.location)
            lines = text.lines(span)
        }
        if (lines.size < 2) return null
        val out = StringBuilder(lines[0].text.trimmingTrailingBlanks())
        for (line in lines.drop(1)) {
            val piece = line.text.trimmingBlanks()
            if (piece.isEmpty()) continue
            if (out.isNotEmpty()) out.append(' ')
            out.append(piece)
        }
        val ending = lines.last().ending
        return TextChange(span, out.toString() + ending, TextRange(span.location, out.length))
    }

    /**
     * Joins the lines of each paragraph, keeping one blank line between paragraphs.
     * From Notepad2's `EditJoinLinesEx`.
     */
    fun joinParagraphs(ctx: EditContext): TextChange? {
        val range = if (ctx.hasSelection) {
            val start = ctx.text.lineStart(ctx.selection.location)
            TextRange(start, ctx.selection.end - start)
        } else TextRange(0, ctx.text.length)
        val units = ctx.text.substring(range)
        val eol = ctx.lineEnding.string
        val out = StringBuilder(units.length)
        fun isBreak(k: Int) = k < units.length && (units[k] == '\n' || units[k] == '\r')
        var i = 0
        while (i < units.length) {
            val u = units[i]
            if (u == '\n' || u == '\r') {
                if (u == '\r' && i + 1 < units.length && units[i + 1] == '\n') i++
                if (!isBreak(i + 1) && i + 1 < units.length) {
                    out.append(' ')
                } else {
                    while (isBreak(i + 1)) i++
                    if (i + 1 < units.length) {
                        out.append(eol)
                        if (out.length > eol.length) out.append(eol)
                    }
                }
            } else {
                out.append(u)
            }
            i++
        }
        return TextChange.selecting(range, out.toString())
    }

    /** Splits [s] into words at spaces and tabs that are characters of their own, as Swift's `split` does. */
    internal fun words(s: String): List<String> {
        val out = ArrayList<String>()
        val piece = StringBuilder()
        for (c in SwiftText.characters(s)) {
            if (c == " " || c == "\t") {
                if (piece.isNotEmpty()) { out += piece.toString(); piece.setLength(0) }
            } else piece.append(c)
        }
        if (piece.isNotEmpty()) out += piece.toString()
        return out
    }

    /**
     * Wraps long lines at word boundaries so none is wider than [column],
     * keeping each line's indentation. From Notepad2's `EditWrapToColumn`.
     */
    fun wrap(ctx: EditContext, column: Int): TextChange? {
        val column = maxOf(1, column)
        val span = ctx.selectedLinesOrAll
        val out = ArrayList<Line>()
        for (line in ctx.text.lines(span)) {
            val indent = Columns.indent(line.text, ctx.tabWidth)
            val lead = line.text.substring(0, indent.length)
            val words = words(line.text.substring(indent.length))
            if (words.isEmpty() || Columns.width(line.text, ctx.tabWidth) <= column) { out += line; continue }
            var current = lead; var width = indent.width
            val pieces = ArrayList<String>()
            for (word in words) {
                val w = Columns.width(word, ctx.tabWidth)
                if (width > indent.width && width + 1 + w > column) {
                    pieces += current
                    current = lead + word
                    width = indent.width + w
                } else {
                    current += (if (width > indent.width) " " else "") + word
                    width += (if (width > indent.width) 1 else 0) + w
                }
            }
            pieces += current
            for ((k, piece) in pieces.withIndex()) {
                out += Line(piece, if (k == pieces.size - 1) line.ending else ctx.lineEnding.string)
            }
        }
        return TextChange.selecting(span, out.joined)
    }

    // Comments

    /**
     * Adds or removes a line comment such as `//` on the selected lines, decided
     * by the first non-blank line. With [atStart], comments go at the very start
     * of the line, as Notepad2 does for `#`; otherwise at the shallowest indent.
     */
    fun toggleLineComment(ctx: EditContext, token: String, atStart: Boolean): TextChange? {
        val span = ctx.selectedLines
        val lines = ctx.text.lines(span).toMutableList()
        val content = lines.filter { !it.text.isBlankLine }
        if (content.isEmpty()) return null
        val minIndent = if (atStart) 0 else content.minOf { Columns.indent(it.text, ctx.tabWidth).width }
        fun strippedStart(text: String) = Columns.indent(text, ctx.tabWidth).length
        val lowerToken = SwiftText.lower(token)
        val first = content[0].text
        val remove = SwiftText.hasPrefix(SwiftText.lower(first.substring(strippedStart(first))), lowerToken)
        var caretShift = 0
        val caretLine = ctx.text.lineStart(ctx.selection.location)
        var lineStart = span.location
        for (i in lines.indices) {
            val text = lines[i].text
            val thisStart = lineStart
            lineStart += text.length + lines[i].ending.length
            if (text.isBlankLine) continue
            val units = StringBuilder(text)
            val before = units.length
            if (remove) {
                val at = strippedStart(text)
                if (!SwiftText.hasPrefix(SwiftText.lower(text.substring(at)), lowerToken)) continue
                var cut = token.length
                if (at + cut < units.length && units[at + cut] == ' ') cut++
                units.delete(at, at + cut)
            } else {
                val at = Columns.offset(minIndent, text, ctx.tabWidth)
                units.insert(at, "$token ")
            }
            lines[i] = lines[i].copy(text = units.toString())
            if (thisStart == caretLine) caretShift = units.length - before
        }
        val out = lines.joined
        if (ctx.selection.length == 0) {
            val caret = maxOf(caretLine, ctx.selection.location + caretShift)
            return TextChange(span, out, TextRange(caret, 0))
        }
        return TextChange.selecting(span, out)
    }

    // Selecting

    /**
     * Selects the word at the caret, the next word, or the line; with a
     * selection already, the line without its indent. Notepad2's Ctrl+Space.
     */
    fun selectWordOrLine(text: CharSequence, selection: TextRange): TextRange {
        val lineStart = text.lineStart(selection.location)
        val lineEnd = text.lineContentEnd(selection.location)
        var indent = lineStart
        while (indent < lineEnd && (text[indent] == '\t' || text[indent] == ' ')) indent++
        val line = TextRange(indent, lineEnd - indent)
        if (selection.length != 0) return line
        fun isWord(i: Int) = i >= 0 && i < text.length && text[i].isWordUnit()
        var start = selection.location; var end = selection.location
        if (!isWord(start) && !isWord(start - 1)) {
            while (end < lineEnd && !isWord(end)) end++
            start = end
        }
        while (isWord(start - 1) && start > lineStart) start--
        while (isWord(end) && end < lineEnd) end++
        return if (end > start) TextRange(start, end - start) else line
    }

    /** Extends the selection to whole lines; repeating it takes one more line. */
    fun selectLines(text: CharSequence, selection: TextRange): TextRange {
        val start = text.lineStart(selection.location)
        val end = text.lineBreakEnd(text.lineContentEnd(selection.end))
        return TextRange(start, end - start)
    }

    /**
     * The start of the next or previous block of lines, where blocks are
     * separated by blank lines.
     */
    fun blockBoundary(text: CharSequence, offset: Int, forward: Boolean): Int {
        fun blank(lineStart: Int): Boolean {
            var i = lineStart
            while (i < text.length && !text.isBreak(i)) {
                if (text[i] != '\t' && text[i] != ' ') return false
                i++
            }
            return true
        }
        var line = text.lineStart(offset)
        if (forward) {
            var sawBlank = false
            while (true) {
                val next = text.lineBreakEnd(text.lineContentEnd(line))
                if (next == line || next >= text.length) return text.length
                line = next
                if (blank(line)) sawBlank = true else if (sawBlank) return line
            }
        } else {
            var sawText = false
            if (line == offset && line > 0) line = text.lineStart(line - 1)
            while (line > 0) {
                val previous = text.lineStart(line - 1)
                if (!blank(line)) sawText = true
                if (sawText && blank(previous)) return line
                line = previous
            }
            return 0
        }
    }
}
