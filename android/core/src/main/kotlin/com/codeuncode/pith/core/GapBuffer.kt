package com.codeuncode.pith.core

/** Text that can copy a run of its UTF-16 units out in one go, without making a String. */
interface CharsSource : CharSequence {
    fun getChars(start: Int, end: Int, dest: CharArray, destOffset: Int)
}

/** Copies `text[start, end)` into [dest] at [destOffset], quickly for the common text types. */
fun copyChars(text: CharSequence, start: Int, end: Int, dest: CharArray, destOffset: Int = 0) {
    when (text) {
        is CharsSource -> text.getChars(start, end, dest, destOffset)
        is String -> text.toCharArray(dest, destOffset, start, end)
        is java.lang.StringBuilder -> text.getChars(start, end, dest, destOffset)
        else -> for (i in start until end) dest[destOffset + i - start] = text[i]
    }
}

/**
 * The document's text: a gap buffer, so typing costs about one copied character
 * however big the file is. Moving the gap far away copies the text between.
 *
 * Positions are UTF-16 units, like Kotlin strings and the Mac version's NSString.
 */
class GapBuffer(initial: CharSequence = "", capacity: Int = 0) : CharsSource {
    private var buf = CharArray(maxOf(capacity, initial.length + MIN_GAP))
    private var gapStart = initial.length
    private var gapEnd = buf.size

    init { copyChars(initial, 0, initial.length, buf, 0) }

    override val length: Int get() = buf.size - (gapEnd - gapStart)

    override fun get(index: Int): Char {
        if (index < 0 || index >= length) throw IndexOutOfBoundsException("index $index, length $length")
        return if (index < gapStart) buf[index] else buf[index + gapEnd - gapStart]
    }

    override fun getChars(start: Int, end: Int, dest: CharArray, destOffset: Int) {
        checkRange(start, end)
        if (end <= gapStart) {
            System.arraycopy(buf, start, dest, destOffset, end - start)
        } else if (start >= gapStart) {
            System.arraycopy(buf, start + gapEnd - gapStart, dest, destOffset, end - start)
        } else {
            val before = gapStart - start
            System.arraycopy(buf, start, dest, destOffset, before)
            System.arraycopy(buf, gapEnd, dest, destOffset + before, end - gapStart)
        }
    }

    override fun subSequence(startIndex: Int, endIndex: Int): CharSequence = substring(startIndex, endIndex)

    fun substring(start: Int, end: Int): String {
        checkRange(start, end)
        val out = CharArray(end - start)
        getChars(start, end, out, 0)
        return String(out)
    }

    override fun toString(): String = substring(0, length)

    /** Replaces `[start, end)` with [text]. */
    fun replace(start: Int, end: Int, text: CharSequence) {
        checkRange(start, end)
        moveGap(start)
        gapEnd += end - start                     // the removed text joins the gap
        val n = text.length
        if (n > gapEnd - gapStart) grow(n)
        copyChars(text, 0, n, buf, gapStart)
        gapStart += n
    }

    fun insert(at: Int, text: CharSequence) = replace(at, at, text)
    fun delete(start: Int, end: Int) = replace(start, end, "")

    /** Replaces everything, keeping a gap for the typing that usually follows. */
    fun setText(text: CharSequence) {
        if (buf.size < text.length + MIN_GAP || buf.size > 4 * (text.length + MIN_GAP)) buf = CharArray(text.length + MIN_GAP + text.length / 8)
        copyChars(text, 0, text.length, buf, 0)
        gapStart = text.length
        gapEnd = buf.size
    }

    private fun moveGap(to: Int) {
        if (to < gapStart) {
            val n = gapStart - to
            System.arraycopy(buf, to, buf, gapEnd - n, n)
            gapStart -= n; gapEnd -= n
        } else if (to > gapStart) {
            val n = to - gapStart
            System.arraycopy(buf, gapEnd, buf, gapStart, n)
            gapStart += n; gapEnd += n
        }
    }

    private fun grow(needed: Int) {
        val tail = buf.size - gapEnd
        val size = maxOf(buf.size + needed + MIN_GAP, buf.size + buf.size / 2)
        val bigger = CharArray(size)
        System.arraycopy(buf, 0, bigger, 0, gapStart)
        System.arraycopy(buf, gapEnd, bigger, size - tail, tail)
        buf = bigger
        gapEnd = size - tail
    }

    private fun checkRange(start: Int, end: Int) {
        if (start < 0 || end > length || start > end) throw IndexOutOfBoundsException("range $start..$end, length $length")
    }

    private companion object { const val MIN_GAP = 4096 }
}
