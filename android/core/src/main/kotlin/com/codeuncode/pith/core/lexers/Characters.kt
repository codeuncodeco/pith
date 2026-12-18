package com.codeuncode.pith.core.lexers

import com.codeuncode.pith.core.Units

// Small ASCII helpers shared by the lexers. Units are UTF-16 code units as Ints.

internal inline val Int.isDigit: Boolean get() = this in 48..57
internal inline val Int.isLetter: Boolean get() = (this or 32) in 97..122

/** Letters, digits, underscore, dollar and anything outside ASCII. */
internal inline val Int.isWord: Boolean get() = isLetter || isDigit || this == 95 || this == 36 || this >= 128
internal inline val Int.isBlank: Boolean get() = this == 32 || this == 9
internal inline val Int.isNewline: Boolean get() = this == 10 || this == 13

internal fun Units.at(i: Int, end: Int): Int = if (i < end) this[i] else 0

/** Case-insensitive match of a lowercase ASCII string. */
internal fun Units.matches(lowercase: String, i: Int, end: Int): Boolean {
    val n = lowercase.length
    if (i < 0 || i + n > end) return false
    for (k in 0 until n) {
        val u = this[i + k]
        val want = lowercase[k].code
        if (u != want && !(u.isLetter && (u or 32) == want)) return false
    }
    return true
}

internal fun Units.skipWord(from: Int, end: Int): Int {
    var i = from
    while (i < end && this[i].isWord) i++
    return i
}

internal fun Units.skipBlanks(from: Int, end: Int): Int {
    var i = from
    while (i < end && this[i].isBlank) i++
    return i
}

/** Returns the end of the number starting at [from]: 42, 0xFF, 1.5e-3, 10px, 1_000. */
internal fun Units.skipNumber(from: Int, end: Int): Int {
    val isHex = this[from] == 48 && (at(from + 1, end) or 32) == 120
    var i = from
    while (i < end) {
        val c = this[i]
        if (c.isWord || c == 46 || c == 37) i++
        else if ((c == 43 || c == 45) && !isHex && (this[i - 1] or 32) == 101 && at(i + 1, end).isDigit) i++
        else break
    }
    return i
}

/**
 * Returns the position after the closing quote. Sets [Units.closed] false if the
 * line ran out first, and [Units.escaped] true if it ended in a backslash.
 */
internal fun Units.skipString(start: Int, end: Int, quote: Int): Int {
    var i = start
    while (i < end) {
        val c = this[i]
        if (c == quote) { closed = true; escaped = false; return i + 1 }
        if (c == 92) {
            if (at(i + 1, end).isNewline || i + 1 == end) { closed = false; escaped = true; return end }
            i += 2
        } else if (c.isNewline) {
            closed = false; escaped = false; return i
        } else {
            i++
        }
    }
    closed = false
    escaped = false
    return end
}

/**
 * A set of ASCII words that can be tested without creating strings: the same
 * 64-bit FNV-1a hashes as the Mac version, in an open-addressing table.
 * With [ignoreCase], ASCII letters match in either case, as SQL and batch keywords do.
 */
internal class WordSet(words: String, private val ignoreCase: Boolean = false) {
    private val table: LongArray
    private val mask: Int
    private var hasZero = false

    init {
        val hashes = words.split(' ', '\n', '\t', '\r').filter { it.isNotEmpty() }.map { word ->
            var h = OFFSET
            for (ch in word) h = step(h, ch.code)
            h
        }.toSet()
        var size = 16
        while (size < hashes.size * 3) size *= 2
        table = LongArray(size)
        mask = size - 1
        for (h in hashes) {
            if (h == 0L) { hasZero = true; continue }
            var slot = slot(h)
            while (table[slot] != 0L) slot = (slot + 1) and mask
            table[slot] = h
        }
    }

    private fun step(h: Long, u: Int): Long = (h xor (if (ignoreCase && u.isLetter) u or 32 else u).toLong()) * PRIME

    private fun slot(h: Long): Int = (h xor (h ushr 29) xor (h ushr 47)).toInt() and mask

    fun contains(c: Units, start: Int, end: Int): Boolean {
        if (end - start > 24) return false
        var h = OFFSET
        for (i in start until end) h = step(h, c[i])
        if (h == 0L) return hasZero
        var slot = slot(h)
        while (true) {
            val v = table[slot]
            if (v == h) return true
            if (v == 0L) return false
            slot = (slot + 1) and mask
        }
    }

    private companion object {
        const val OFFSET = -0x340d631b7bdddcdbL   // 0xcbf29ce484222325
        const val PRIME = 0x100000001b3L
    }
}
