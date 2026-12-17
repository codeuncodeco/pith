package com.codeuncode.pith.core

import java.text.Normalizer
import java.util.Locale
import java.util.regex.Pattern

/**
 * What the Mac version gets from Swift's `String` and `Character`, for the
 * places where the port must agree with it: grapheme clusters ("characters"),
 * context-free case mapping and the letter and number tests.
 *
 * Grapheme clusters come from the regex `\X`, which follows the Unicode
 * extended grapheme cluster rules on both the desktop JVM and Android (ICU).
 * The JVM's Unicode version can be older than the Mac's, so clusters of
 * recently added characters, or Indic conjuncts (Unicode 15.1), can differ.
 */
object SwiftText {
    private val cluster: Pattern = Pattern.compile("\\X")

    /** The text split into Swift `Character`s. */
    fun characters(s: CharSequence): List<String> {
        if (s.isEmpty()) return emptyList()
        val out = ArrayList<String>(s.length)
        val m = cluster.matcher(s)
        var i = 0
        while (i < s.length) {
            if (!m.find(i)) break
            out += s.subSequence(m.start(), m.end()).toString()
            i = m.end()
        }
        return out
    }

    /** Whether a Swift `Character` boundary falls at UTF-16 offset [i] of [s]. */
    fun isBoundary(s: CharSequence, i: Int): Boolean {
        if (i <= 0 || i >= s.length) return true
        // Find a cluster that starts at or before i, counting from the line start.
        var start = i
        while (start > 0 && s[start - 1] != '\n') start--
        val m = cluster.matcher(s)
        var at = start
        while (at < i) {
            if (!m.find(at)) return true
            at = m.end()
        }
        return at == i
    }

    /** Swift's `hasPrefix`: a match of whole characters, so "#́" doesn't start with "#". */
    fun hasPrefix(s: String, prefix: String): Boolean =
        s.startsWith(prefix) && (prefix.isEmpty() || isBoundary(s, prefix.length))

    /**
     * Swift's `uppercased()`: the full Unicode mapping of each scalar, as
     * Locale.ROOT gives it (ß becomes SS).
     */
    fun upper(s: String): String = s.uppercase(Locale.ROOT)

    /**
     * Swift's `lowercased()`: the full Unicode mapping of each scalar. Java's
     * own lowercasing also turns a final Σ into ς, which Swift doesn't, so text
     * with Σ is mapped one scalar at a time.
     */
    fun lower(s: String): String {
        if (s.indexOf('Σ') < 0) return s.lowercase(Locale.ROOT)
        val out = StringBuilder(s.length)
        var i = 0
        while (i < s.length) {
            val cp = s.codePointAt(i)
            val n = Character.charCount(cp)
            if (cp == 0x03A3) out.append('σ') else out.append(s.substring(i, i + n).lowercase(Locale.ROOT))
            i += n
        }
        return out.toString()
    }

    /** Swift's `==` on strings, which compares canonical equivalents as equal. */
    fun same(a: String, b: String): Boolean =
        a == b || Normalizer.normalize(a, Normalizer.Form.NFD) == Normalizer.normalize(b, Normalizer.Form.NFD)

    /** Swift's `Character.isLetter`: the first scalar is Alphabetic. */
    fun isLetter(c: String): Boolean = c.isNotEmpty() && Character.isAlphabetic(c.codePointAt(0))

    /**
     * Swift's `Character.isNumber`: the first scalar has a numeric type. Java
     * has no Numeric_Type, so this uses the number categories; the
     * difference (CJK numerals such as 三) is Alphabetic anyway.
     */
    fun isNumber(c: String): Boolean {
        if (c.isEmpty()) return false
        return when (Character.getType(c.codePointAt(0)).toByte()) {
            Character.DECIMAL_DIGIT_NUMBER, Character.LETTER_NUMBER, Character.OTHER_NUMBER -> true
            else -> false
        }
    }

    /** Swift's `Character.isASCII`: one ASCII scalar, or CR LF. */
    fun isASCII(c: String): Boolean = (c.length == 1 && c[0].code < 0x80) || c == "\r\n"

    /** Swift's `Character.isUppercase`, near enough for ASCII hex digits. */
    fun isUppercase(c: String): Boolean = c.isNotEmpty() && Character.isUpperCase(c.codePointAt(0))

    /** The number of Unicode scalars. */
    fun scalarCount(s: String): Int = s.codePointCount(0, s.length)
}
