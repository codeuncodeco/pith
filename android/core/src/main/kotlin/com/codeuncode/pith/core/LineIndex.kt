package com.codeuncode.pith.core

/**
 * Start offset (UTF-16) of every line, kept up to date as the text changes.
 *
 * An edit moves every later line, so rather than rewriting millions of offsets
 * per keystroke, one pending shift is remembered: entries from `stepIndex` on
 * are stored without `stepDelta` added. Edits close together only touch the
 * entries between them. Scintilla uses the same idea.
 */
class LineIndex(text: CharSequence = "") {
    private var starts = IntArray(16)
    private var size = 1
    private var stepIndex = 0
    private var stepDelta = 0
    var endings = LineEndingCounts()
        private set
    private var chunk = CharArray(0)

    /** Lines `first until first + removed` were replaced by `inserted` new ones. */
    data class Change(val first: Int, val removed: Int, val inserted: Int)

    init { rebuild(text) }

    val count: Int get() = size

    fun start(line: Int): Int {
        if (line >= size) throw IndexOutOfBoundsException("line $line of $size")
        return starts[line] + if (line >= stepIndex) stepDelta else 0
    }

    /** The line containing [offset], counting from zero. */
    fun line(offset: Int): Int = maxOf(0, firstLine { it > offset } - 1)

    private inline fun firstLine(test: (Int) -> Boolean): Int {
        var low = 0
        var high = size
        while (low < high) {
            val mid = (low + high) ushr 1
            if (test(start(mid))) high = mid else low = mid + 1
        }
        return low
    }

    private fun append(value: Int) {
        if (size == starts.size) starts = starts.copyOf(starts.size * 2)
        starts[size++] = value
    }

    fun rebuild(text: CharSequence) {
        size = 1
        starts[0] = 0
        stepIndex = 0
        stepDelta = 0
        var lf = 0
        var crlf = 0
        var cr = 0
        var previous = 0
        val length = text.length
        ensureChunk(length)
        var base = 0
        while (base < length) {
            val n = minOf(CHUNK_SIZE, length - base)
            copyChars(text, base, base + n, chunk, 0)
            for (i in 0 until n) {
                val unit = chunk[i].code
                if (unit == 10) {
                    if (previous == 13) {           // second half of CRLF
                        cr--
                        crlf++
                        starts[size - 1] = base + i + 1
                    } else {
                        lf++
                        append(base + i + 1)
                    }
                } else if (unit == 13) {
                    cr++
                    append(base + i + 1)
                }
                previous = unit
            }
            base += n
        }
        endings = LineEndingCounts(lf, crlf, cr)
    }

    /**
     * Updates the index after `[oldStart, oldEnd)` (in previous coordinates) was
     * replaced by [newLength] units. [text] is the text after the edit.
     */
    fun edit(oldStart: Int, oldEnd: Int, newLength: Int, text: CharSequence): Change {
        // Whether a line starts at p depends only on the units either side of p.
        val from = maxOf(1, oldStart)
        val first = firstLine { it >= from }
        val end = maxOf(first, firstLine { it > oldEnd })

        var fresh = IntArray(0)
        var freshCount = 0
        val last = oldStart + newLength
        if (from <= last) {
            // Positions from...last, copied in chunks that overlap by one unit.
            val windowStart = from - 1
            val windowEnd = minOf(text.length, last + 1)
            var position = windowStart
            ensureChunk(windowEnd - windowStart)
            while (true) {
                val n = minOf(CHUNK_SIZE, windowEnd - position)
                val isLast = position + n == windowEnd
                copyChars(text, position, position + n, chunk, 0)
                // Each chunk decides positions base+1 ... base+n-1, the last one also its end.
                val top = n + if (isLast) 1 else 0
                for (i in 1 until top) {
                    if (position + i > last) break
                    val before = chunk[i - 1].code
                    if (before == 10 || (before == 13 && !(i < n && chunk[i].code == 10))) {
                        if (freshCount == fresh.size) fresh = fresh.copyOf(maxOf(8, fresh.size * 2))
                        fresh[freshCount++] = position + i
                    }
                }
                if (isLast) break
                position += n - 1
            }
        }

        moveStep(end)
        replace(first, end, fresh, freshCount)
        stepIndex = first + freshCount
        stepDelta += newLength - (oldEnd - oldStart)
        return Change(first, end - first, freshCount)
    }

    /** Grows the scratch buffer to hold [needed] units, up to one chunk. */
    private fun ensureChunk(needed: Int) {
        val n = minOf(needed, CHUNK_SIZE)
        if (chunk.size < n) chunk = CharArray(maxOf(n, minOf(chunk.size * 2, CHUNK_SIZE)))
    }

    private fun replace(from: Int, to: Int, values: IntArray, n: Int) {
        val newSize = size - (to - from) + n
        if (newSize > starts.size) starts = starts.copyOf(maxOf(newSize, starts.size * 2))
        System.arraycopy(starts, to, starts, from + n, size - to)
        System.arraycopy(values, 0, starts, from, n)
        size = newSize
    }

    private fun moveStep(target: Int) {
        if (stepDelta != 0) {
            if (target > stepIndex) for (i in stepIndex until target) starts[i] += stepDelta
            else for (i in target until stepIndex) starts[i] -= stepDelta
        }
        stepIndex = target
    }

    private companion object {
        const val CHUNK_SIZE = 1 shl 16
    }
}
