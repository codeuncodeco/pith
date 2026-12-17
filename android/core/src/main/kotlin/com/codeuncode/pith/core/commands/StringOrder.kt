package com.codeuncode.pith.core.commands

import com.codeuncode.pith.core.SwiftText
import java.text.Normalizer

/**
 * The string orders the Mac version's sort borrows from Foundation, written
 * out so the JVM and Android (whose java.text.Collator differ) agree with it.
 */
internal object StringOrder {

    /** A run of decimal digits starting at [i]: where it ends. */
    private fun digitRunEnd(s: String, i: Int): Int {
        var j = i
        while (j < s.length && Character.isDigit(s[j])) j++
        return j
    }

    /** Compares two digit runs by value: -1, 0 or 1. */
    private fun compareNumbers(a: String, b: String): Int {
        val x = a.map { Character.digit(it, 10) }.dropWhile { it == 0 }
        val y = b.map { Character.digit(it, 10) }.dropWhile { it == 0 }
        if (x.size != y.size) return if (x.size < y.size) -1 else 1
        for (k in x.indices) if (x[k] != y[k]) return if (x[k] < y[k]) -1 else 1
        return 0
    }

    /**
     * NSString's `compare(_:options: .numeric)`: UTF-16 order of the decomposed
     * text (it isn't a literal comparison, so "é" sorts as "e" plus an accent),
     * except that runs of digits compare by their value, so "9" comes before "10".
     */
    fun numeric(x: String, y: String): Int {
        val a = Normalizer.normalize(x, Normalizer.Form.NFD); val b = Normalizer.normalize(y, Normalizer.Form.NFD)
        var i = 0; var j = 0
        while (i < a.length && j < b.length) {
            if (Character.isDigit(a[i]) && Character.isDigit(b[j])) {
                val ie = digitRunEnd(a, i); val je = digitRunEnd(b, j)
                val c = compareNumbers(a.substring(i, ie), b.substring(j, je))
                if (c != 0) return c
                i = ie; j = je
                continue
            }
            if (a[i] != b[j]) return if (a[i] < b[j]) -1 else 1
            i++; j++
        }
        val ra = a.length - i; val rb = b.length - j
        return if (ra == rb) 0 else if (ra < rb) -1 else 1
    }

    // localizedStandardCompare

    /*
     * Finder's order, as ICU's root collation gives it with numeric sorting:
     * whitespace, then punctuation, then symbols, then currency signs, then
     * numbers by value, then letters regardless of case and accents. Accents
     * then break ties, then case (lower case first), then the code units.
     */

    private const val WHITESPACE = 0
    private const val PUNCTUATION = 1
    private const val SYMBOL = 2
    private const val CURRENCY = 3
    private const val NUMBER = 4
    private const val LETTER = 5

    /** ASCII punctuation and symbols in the root collation's order. */
    private const val ASCII_ORDER = "_-,;:!?.'\"()[]{}@*/\\&#%`^+<=>|~$"

    private class Element(val group: Int, val primary: String, val secondary: String, val tertiary: Int)

    private fun elements(s: String): List<Element> {
        val out = ArrayList<Element>()
        val chars = SwiftText.characters(s)
        var k = 0
        while (k < chars.size) {
            val c = chars[k]
            val cp = c.codePointAt(0)
            if (c.length == 1 && Character.isDigit(c[0])) {
                val run = StringBuilder()
                while (k < chars.size && chars[k].length == 1 && Character.isDigit(chars[k][0])) { run.append(chars[k]); k++ }
                val digits = run.map { Character.digit(it, 10) }.dropWhile { it == 0 }.joinToString("")
                // Longer numbers are larger; equal lengths compare digit by digit.
                out += Element(NUMBER, digits.length.toString().padStart(10, '0') + digits, "", 0)
                continue
            }
            k++
            if (Character.isAlphabetic(cp) || Character.isLetter(cp)) {
                val base = Normalizer.normalize(c, Normalizer.Form.NFD)
                val letters = base.filter { Character.getType(it) != Character.NON_SPACING_MARK.toInt() }
                val marks = base.filter { Character.getType(it) == Character.NON_SPACING_MARK.toInt() }
                val folded = SwiftText.lower(SwiftText.upper(letters))
                out += Element(LETTER, folded, marks, if (letters == SwiftText.lower(letters)) 0 else 1)
                continue
            }
            val type = Character.getType(cp)
            val group = when {
                Character.isWhitespace(cp) || Character.isSpaceChar(cp) -> WHITESPACE
                type == Character.CURRENCY_SYMBOL.toInt() -> CURRENCY
                type == Character.MATH_SYMBOL.toInt() || type == Character.MODIFIER_SYMBOL.toInt() ||
                    type == Character.OTHER_SYMBOL.toInt() -> SYMBOL
                else -> PUNCTUATION
            }
            val index = ASCII_ORDER.indexOf(c)
            val primary = if (index >= 0 && c.length == 1) "%04x".format(index) else "1" + "%06x".format(cp)
            out += Element(group, primary, "", 0)
        }
        return out
    }

    /** NSString's `localizedStandardCompare`: -1, 0 or 1. */
    fun localizedStandard(a: String, b: String): Int {
        val x = elements(a); val y = elements(b)
        for (k in 0 until minOf(x.size, y.size)) {
            if (x[k].group != y[k].group) return if (x[k].group < y[k].group) -1 else 1
            val c = x[k].primary.compareTo(y[k].primary)
            if (c != 0) return if (c < 0) -1 else 1
        }
        if (x.size != y.size) return if (x.size < y.size) -1 else 1
        for (k in x.indices) {
            val c = x[k].secondary.compareTo(y[k].secondary)
            if (c != 0) return if (c < 0) -1 else 1
        }
        for (k in x.indices) {
            if (x[k].tertiary != y[k].tertiary) return if (x[k].tertiary < y[k].tertiary) -1 else 1
        }
        return a.compareTo(b).coerceIn(-1, 1)
    }

    /** NSString's case-insensitive equality, with full case folding and canonical equivalence. */
    fun caseInsensitiveEqual(a: String, b: String): Boolean {
        if (a == b) return true
        fun fold(s: String) = SwiftText.lower(SwiftText.upper(Normalizer.normalize(s, Normalizer.Form.NFD)))
        return Normalizer.normalize(fold(a), Normalizer.Form.NFD) == Normalizer.normalize(fold(b), Normalizer.Form.NFD)
    }
}
