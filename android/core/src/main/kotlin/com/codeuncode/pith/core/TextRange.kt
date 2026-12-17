package com.codeuncode.pith.core

/**
 * A range of UTF-16 units, like NSRange on the Mac: [location] and [length].
 * Kotlin strings are UTF-16 too, so positions match the Mac version exactly.
 */
data class TextRange(val location: Int, val length: Int) {
    init { require(location >= 0 && length >= 0) { "bad range $location, $length" } }

    val end: Int get() = location + length
    val isEmpty: Boolean get() = length == 0
    operator fun contains(offset: Int): Boolean = offset >= location && offset < end

    override fun toString() = "{$location, $length}"

    companion object {
        fun caret(at: Int) = TextRange(at, 0)
        fun between(start: Int, end: Int) = TextRange(minOf(start, end), kotlin.math.abs(end - start))
    }
}
