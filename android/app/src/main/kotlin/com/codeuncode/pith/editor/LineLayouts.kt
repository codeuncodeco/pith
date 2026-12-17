package com.codeuncode.pith.editor

import android.graphics.Paint

/**
 * One line, measured and broken into rows. Only lines near the screen are
 * ever laid out, so a 10 MB file costs no more than a small one.
 */
class LineLayout(
    val line: Int,
    /** Document offset of the line's first unit. */
    val start: Int,
    /** Units of content, without the line break. */
    val length: Int,
    val chars: CharArray,
    /** Index into the line where each row starts; rowStarts[rows] == length. */
    val rowStarts: IntArray,
    val rows: Int,
    /** x of each unit's left edge within its row, plus one past the end of each row. */
    val x: FloatArray,
    val width: Float,
) {
    /** Token colour of each unit, or null while colouring hasn't reached this line. */
    var colors: IntArray? = null

    fun rowOf(index: Int): Int {
        var r = 0
        while (r + 1 < rows && rowStarts[r + 1] <= index) r++
        return r
    }

    /** x of the caret before [index], on [row]. A caret at a row break sits at the end of the row above only if asked. */
    fun xAt(index: Int): Float = x[index]

    /** The index nearest to [px] on [row]. */
    fun indexAt(row: Int, px: Float): Int {
        val from = rowStarts[row]
        val to = rowStarts[row + 1]
        // The last unit of a wrapped row belongs to the next row's start.
        val last = if (row + 1 < rows) to - 1 else to
        var lo = from; var hi = last
        while (lo < hi) {
            val mid = (lo + hi) ushr 1
            val right = if (mid + 1 <= to) xEnd(mid) else x[mid]
            if ((x[mid] + right) / 2 < px) lo = mid + 1 else hi = mid
        }
        // Never land between the two halves of a surrogate pair.
        if (lo in 1 until length && Character.isLowSurrogate(chars[lo]) && Character.isHighSurrogate(chars[lo - 1])) lo--
        return lo
    }

    /** Right edge of unit [i] within its row. */
    fun xEnd(i: Int): Float = advanceEnd[i]

    internal lateinit var advanceEnd: FloatArray
}

class LineLayouts(private val buffer: EditorBuffer) {
    val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.SUBPIXEL_TEXT_FLAG)
    var tabWidth = 4
    /** Width rows break at, or 0 for no wrapping. */
    var wrapWidth = 0f
        set(value) { if (field != value) { field = value; clear() } }

    private val cache = LinkedHashMap<Int, LineLayout>(256, 0.75f, true)
    private var widths = FloatArray(256)
    var spaceWidth = 0f
        private set
    /** The widest line seen so far, for horizontal scrolling. */
    var widestSeen = 0f
        private set

    fun clear() { cache.clear(); widestSeen = 0f; spaceWidth = paint.measureText(" ") }

    /** Forget lines from [firstLine] on, after an edit there. */
    fun invalidateFrom(firstLine: Int) {
        cache.keys.removeAll { it >= firstLine }
    }

    fun invalidate(line: Int) { cache.remove(line) }

    fun get(line: Int): LineLayout = cache[line] ?: make(line).also {
        cache[line] = it
        if (cache.size > 400) cache.remove(cache.keys.first())
    }

    /** Height in rows, measured only if needed: without wrapping every line is one row. */
    fun rows(line: Int): Int = if (wrapWidth <= 0f) 1 else get(line).rows

    private fun make(line: Int): LineLayout {
        if (spaceWidth == 0f) spaceWidth = paint.measureText(" ")
        val text = buffer.text
        val lines = buffer.lines
        val start = lines.start(line)
        val end = lines.contentEnd(line, text)
        val n = end - start
        val chars = CharArray(n)
        text.getChars(start, end, chars, 0)
        if (widths.size < n + 1) widths = FloatArray(n + 64)
        if (n > 0) paint.getTextWidths(chars, 0, n, widths)
        val tab = spaceWidth * tabWidth

        // Break into rows: after the last space that fits, or anywhere if a word is too long.
        val rowStarts = IntArrayBuilder().apply { add(0) }
        val xs = FloatArray(n + 1)
        val ends = FloatArray(n + 1)
        var x = 0f
        var rowStart = 0
        var lastBreak = -1
        var i = 0
        while (i < n) {
            val c = chars[i]
            val w = if (c == '\t') tab - (x % tab) else widths[i]
            if (wrapWidth > 0f && x + w > wrapWidth && i > rowStart) {
                var at = if (lastBreak > rowStart) lastBreak else i
                if (at < n && Character.isLowSurrogate(chars[at]) && at > rowStart + 1) at--
                rowStarts.add(at)
                rowStart = at
                lastBreak = -1
                // Lay the carried-over units out again from the row's left edge.
                x = 0f
                i = at
                continue
            }
            xs[i] = x
            x += w
            ends[i] = x
            if (c == ' ' || c == '\t') lastBreak = i + 1
            i++
        }
        xs[n] = x
        ends[n] = x
        rowStarts.add(n)
        var widest = 0f
        for (r in 0 until rowStarts.size - 1) {
            val e = rowStarts[r + 1]
            val rowEnd = if (e > rowStarts[r]) ends[e - 1] else 0f
            if (rowEnd > widest) widest = rowEnd
        }
        if (widest > widestSeen) widestSeen = widest
        return LineLayout(line, start, n, chars, rowStarts.toArray(), rowStarts.size - 1, xs, widest).also { it.advanceEnd = ends }
    }
}

private class IntArrayBuilder {
    private var a = IntArray(4)
    var size = 0
        private set
    fun add(v: Int) { if (size == a.size) a = a.copyOf(size * 2); a[size++] = v }
    operator fun get(i: Int) = a[i]
    fun toArray(): IntArray = a.copyOf(size)
}
