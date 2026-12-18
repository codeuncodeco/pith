package com.codeuncode.pith.core

import com.codeuncode.pith.core.commands.ConvertCommands
import com.codeuncode.pith.core.commands.TextChange
import java.util.regex.Matcher
import java.util.regex.Pattern
import java.util.regex.PatternSyntaxException

/**
 * What to look for. Plain text and regular expressions both run on the regex
 * engine, so they behave the same way at line ends. Port of the Mac version's
 * `SearchQuery`, which uses NSRegularExpression (ICU).
 *
 * The desktop JVM has its own regex engine and Android's java.util.regex is
 * ICU, so patterns are compiled with the flags and small translations that
 * make both behave like ICU (see [IcuRegex]).
 */
data class SearchQuery(
    val text: String,
    val replacement: String = "",
    val regex: Boolean = false,
    val caseSensitive: Boolean = false,
    val wholeWord: Boolean = false,
    val wordStart: Boolean = false,
    /** In plain text, `\n`, `\t`, `\xHH` and friends stand for those characters. */
    val backslashes: Boolean = false,
) {
    /** The compiled search. Throws [PatternSyntaxException] for a pattern that isn't valid. */
    fun expression(): Pattern {
        var pattern = if (regex) {
            // Notepad2's word anchors.
            text.replace("\\<", "\\b(?=\\w)").replace("\\>", "\\b(?<=\\w)")
        } else {
            IcuRegex.escapedPattern(if (backslashes) ConvertCommands.transformBackslashes(text) else text)
        }
        if (wholeWord) pattern = "(?<!\\w)(?:$pattern)(?!\\w)"
        else if (wordStart) pattern = "(?<!\\w)(?:$pattern)"
        return IcuRegex.compile(pattern, caseInsensitive = !caseSensitive)
    }

    /**
     * The replacement as an NSRegularExpression-style template (see
     * [TextSearch.expand]). With regular expressions, `\1` and `$1` both mean
     * the first group, and `\n` and `\t` a line break and a tab.
     */
    fun template(clipboard: String? = null): String {
        if (replacement == "^c" && clipboard != null) return IcuRegex.escapedTemplate(clipboard)
        if (!regex) {
            return IcuRegex.escapedTemplate(if (backslashes) ConvertCommands.transformBackslashes(replacement) else replacement)
        }
        val out = StringBuilder()
        val chars = SwiftText.characters(replacement)
        var i = 0
        while (i < chars.size) {
            val c = chars[i]
            if (c == "\\" && i + 1 < chars.size) {
                val n = chars[i + 1]
                when {
                    n >= "0" && n <= "9" -> out.append('$').append(n)
                    n == "n" -> out.append('\n')
                    n == "r" -> out.append('\r')
                    n == "t" -> out.append('\t')
                    else -> out.append('\\').append(n)
                }
                i += 2
            } else {
                out.append(c)
                i++
            }
        }
        return out.toString()
    }
}

/** Compiling patterns so they match as NSRegularExpression does on the Mac. */
object IcuRegex {
    /**
     * Unicode `\w`, `\d`, `\s` and `\b`, as ICU has them. Android's ICU-based
     * java.util.regex is Unicode-aware already and may reject the flag, so it is
     * only used where it compiles.
     */
    private val unicodeClasses: Int = try {
        Pattern.compile("\\w", Pattern.UNICODE_CHARACTER_CLASS); Pattern.UNICODE_CHARACTER_CLASS
    } catch (e: IllegalArgumentException) { 0 }

    /**
     * Compiles [pattern] with NSRegularExpression's `anchorsMatchLines` and,
     * if asked, `caseInsensitive`. Throws [PatternSyntaxException].
     */
    fun compile(pattern: String, caseInsensitive: Boolean): Pattern {
        var flags = Pattern.MULTILINE or unicodeClasses
        if (caseInsensitive) flags = flags or Pattern.CASE_INSENSITIVE or Pattern.UNICODE_CASE
        return Pattern.compile(translate(pattern), flags)
    }

    /** NSRegularExpression's `escapedPattern(for:)`: [s] as a pattern that matches it literally. */
    fun escapedPattern(s: String): String {
        val out = StringBuilder(s.length + 8)
        for (c in s) {
            if ("\\^$.|?*+()[]{}".indexOf(c) >= 0) out.append('\\')
            out.append(c)
        }
        return out.toString()
    }

    /** NSRegularExpression's `escapedTemplate(for:)`: [s] as a template that gives it literally. */
    fun escapedTemplate(s: String): String {
        val out = StringBuilder(s.length + 8)
        for (c in s) {
            if (c == '\\' || c == '$') out.append('\\')
            out.append(c)
        }
        return out.toString()
    }

    private val posixClasses = mapOf(
        "alpha" to "\\p{Alpha}", "digit" to "\\p{Nd}", "alnum" to "[\\p{Alpha}\\p{Nd}]", "upper" to "\\p{Upper}",
        "lower" to "\\p{Lower}", "space" to "\\s", "punct" to "\\p{P}", "xdigit" to "\\p{XDigit}", "blank" to "\\p{Blank}",
        "cntrl" to "\\p{Cntrl}", "graph" to "\\p{Graph}", "print" to "\\p{Print}", "word" to "\\w",
    )

    /** What `^` outside a class becomes; see [translate]. */
    private const val LINE_START = "(?:^|\\A)(?!(?<=\\r)\\n)"

    /**
     * Rewrites what java.util.regex on the desktop JVM, or Android's ICU, takes
     * differently from NSRegularExpression on the Mac:
     *  - `^` outside a class becomes [LINE_START]: in multi-line mode Java's `^`
     *    never matches at the end of the text, not even in empty text, where the
     *    Mac's does; and Android's matches between the CR and LF of a CR LF,
     *    where the Mac's and Java's don't;
     *  - POSIX classes such as `[[:alpha:]]`, and `[:alpha:]` alone (an ICU set);
     *  - `\UHHHHHHHH`, which becomes `\x{H…}` without leading zeros, as
     *    Android's ICU allows at most six digits there.
     * Everything else is left as it is. The result means the same to both
     * engines, so the desktop and Android get the Mac's answers.
     */
    internal fun translate(pattern: String): String {
        if (pattern.indexOf('^') < 0 && pattern.indexOf("[:") < 0 && pattern.indexOf("\\U") < 0) return pattern
        val out = StringBuilder(pattern.length + 8)
        var i = 0
        var quoted = false
        var depth = 0                       // how deep in character classes
        while (i < pattern.length) {
            val c = pattern[i]
            if (quoted) {
                if (pattern.startsWith("\\E", i)) { quoted = false; out.append("\\E"); i += 2 } else { out.append(c); i++ }
                continue
            }
            if (c == '\\' && i + 1 < pattern.length) {
                val n = pattern[i + 1]
                if (n == 'Q') { quoted = true; out.append("\\Q"); i += 2; continue }
                if (n == 'U' && i + 10 <= pattern.length && (i + 2 until i + 10).all { pattern[it].code < 128 && Character.digit(pattern[it], 16) >= 0 }) {
                    val digits = pattern.substring(i + 2, i + 10).trimStart('0').ifEmpty { "0" }
                    out.append("\\x{").append(digits).append('}')
                    i += 10
                    continue
                }
                out.append(c).append(n); i += 2
                continue
            }
            if (c == '[' && i + 1 < pattern.length && pattern[i + 1] == ':') {
                val close = pattern.indexOf(":]", i + 2)
                if (close > 0) {
                    var name = pattern.substring(i + 2, close)
                    val negated = name.startsWith("^")
                    if (negated) name = name.substring(1)
                    val property = posixClasses[name.lowercase()]
                    if (property != null) {
                        out.append(if (negated) "[^$property]" else property)
                        i = close + 2
                        continue
                    }
                }
            }
            when (c) {
                '[' -> {
                    depth++
                    out.append(c); i++
                    // A leading ^ negates, and a ] straight after the opening is literal.
                    if (i < pattern.length && pattern[i] == '^') { out.append('^'); i++ }
                    if (i < pattern.length && pattern[i] == ']') { out.append(']'); i++ }
                }
                ']' -> { if (depth > 0) depth--; out.append(c); i++ }
                '^' -> { out.append(if (depth == 0) LINE_START else "^"); i++ }
                else -> { out.append(c); i++ }
            }
        }
        return out.toString()
    }
}

/** Finding and replacing. Port of the Mac version's `TextSearch`. */
object TextSearch {

    /** A match, and whether finding it wrapped around the end of the text. */
    data class Found(val range: TextRange, val wrapped: Boolean)

    /** A Replace All: the change, and how many matches it replaced. */
    data class Replaced(val change: TextChange, val count: Int)

    /**
     * Runs a pattern over text the way NSRegularExpression does, with
     * transparent, non-anchoring bounds. ICU never starts a match between the
     * halves of a surrogate pair, and after an empty match it moves on by a
     * whole character; java.util.regex on the desktop does neither, so both are
     * done here.
     */
    private class Search(pattern: Pattern, val text: CharSequence) {
        val m: Matcher = pattern.matcher(text).useTransparentBounds(true).useAnchoringBounds(false)

        private fun insidePair(i: Int) =
            i > 0 && i < text.length && Character.isHighSurrogate(text[i - 1]) && Character.isLowSurrogate(text[i])

        /** The first match within `[start, end)`, left in [m]. */
        fun first(start: Int, end: Int): Boolean {
            var from = start
            while (from <= end) {
                m.region(from, end)
                if (!m.find()) return false
                if (!insidePair(m.start()) || m.start() == from && from == start) return true
                from = m.start() + 1
            }
            return false
        }

        /**
         * Every match within `[start, end)`, until [each] returns false.
         *
         * Matches are found one after another with `find()`, setting the region
         * again only where ICU and java.util.regex would differ (around surrogate
         * pairs). Setting the region hands the whole text to the regex engine
         * again, which on Android copies it: once per match made counting the
         * matches in a 10 MB file take minutes.
         */
        fun forEach(start: Int, end: Int, each: (Matcher) -> Boolean) {
            var from = start
            if (from > end) return
            m.region(from, end)
            while (true) {
                if (!m.find()) return
                if (insidePair(m.start()) && m.start() != from) {
                    // ICU never starts a match there (unless asked to search from there): look again from the next unit.
                    from = m.start() + 1
                    if (from > end || !first(from, end)) return
                }
                if (!each(m)) return
                val s = m.start(); val e = m.end()
                if (s < e) { from = e; continue }
                // After an empty match find() moves on by one unit; ICU by a whole character.
                if (e + 1 < text.length && Character.isHighSurrogate(text[e]) && Character.isLowSurrogate(text[e + 1])) {
                    from = e + 2
                    if (from > end) return
                    m.region(from, end)
                } else {
                    from = e + 1
                    if (from > end) return
                }
            }
        }

        fun range() = TextRange(m.start(), m.end() - m.start())
    }

    /**
     * The next match after [selection], or before it going backwards. Wraps
     * around the ends when [wrap] is true; [Found.wrapped] reports whether it did.
     */
    fun next(regex: Pattern, text: CharSequence, selection: TextRange, backwards: Boolean, wrap: Boolean): Found? {
        val search = Search(regex, text)
        if (backwards) {
            last(search, selection.location, selection)?.let { return Found(it, false) }
            if (!wrap) return null
            return last(search, text.length, selection)?.let { Found(it, true) }
        }
        var start = selection.end
        // An empty match where the caret already is would be found forever.
        if (selection.length == 0 && search.first(start, text.length) && search.m.start() == search.m.end() && search.m.start() == start) {
            start++
        }
        if (start <= text.length && search.first(start, text.length)) return Found(search.range(), false)
        if (!wrap || !search.first(0, minOf(text.length, selection.end))) return null
        return Found(search.range(), true)
    }

    /** The last match that ends at or before [limit], searching back in growing pieces. */
    private fun last(search: Search, limit: Int, excluding: TextRange): TextRange? {
        var chunk = 1L shl 16
        while (true) {
            val low = maxOf(0L, limit - chunk).toInt()
            var found: TextRange? = null
            search.forEach(low, limit) { val r = search.range(); if (r != excluding) found = r; true }
            if (found != null || low == 0) return found
            chunk *= 4
        }
    }

    /** Every match in [range], stopping early if [cancelled] says so. */
    fun all(regex: Pattern, text: CharSequence, range: TextRange? = null, limit: Int = Int.MAX_VALUE,
            cancelled: () -> Boolean = { false }): List<TextRange> {
        val out = ArrayList<TextRange>()
        val search = Search(regex, text)
        val r = range ?: TextRange(0, text.length)
        search.forEach(r.location, r.end) {
            out += search.range()
            !(out.size >= limit || (out.size % 4096 == 0 && cancelled()))
        }
        return out
    }

    /** The text that replaces one match, or null if [match] isn't one. */
    fun replacement(regex: Pattern, text: CharSequence, match: TextRange, template: String): String? {
        val search = Search(regex, text)
        if (!search.first(match.location, match.end) || search.range() != match) return null
        return expand(search.m, text, template)
    }

    /** Replaces every match in [range] as one change. Returns null when there are none. */
    fun replaceAll(regex: Pattern, text: CharSequence, range: TextRange, template: String, keepSelection: Boolean): Replaced? {
        val out = StringBuilder()
        var cursor = range.location
        var count = 0
        val search = Search(regex, text)
        search.forEach(range.location, range.end) { m ->
            out.append(text, cursor, m.start())
            out.append(expand(m, text, template))
            cursor = m.end()
            count++
            true
        }
        if (count == 0) return null
        out.append(text, cursor, range.end)
        val selection = if (keepSelection) TextRange(range.location, out.length) else TextRange(range.location + out.length, 0)
        return Replaced(TextChange(range, out.toString(), selection), count)
    }

    /**
     * NSRegularExpression's template rules, which differ from
     * java.util.regex's: `\` takes the next character literally (and a `\` at
     * the end is dropped); `$` and digits name a group, taking as many digits
     * as the group count has; a group that doesn't exist or didn't take part
     * gives nothing; a `$` without digits is itself.
     */
    fun expand(m: Matcher, text: CharSequence, template: String): String {
        if (template.indexOf('\\') < 0 && template.indexOf('$') < 0) return template
        val ranges = m.groupCount() + 1
        var digitsAllowed = 1; var magnitude = 10
        while (magnitude < ranges && digitsAllowed < 20) { digitsAllowed++; magnitude *= 10 }
        val out = StringBuilder()
        var i = 0
        while (i < template.length) {
            val c = template[i]
            if (c == '\\') {
                if (i + 1 < template.length) out.append(template[i + 1])
                i += 2
            } else if (c == '$') {
                var j = i + 1; var group = -1
                while (j < template.length && j < i + 1 + digitsAllowed && template[j] in '0'..'9') {
                    group = maxOf(group, 0) * 10 + (template[j] - '0')
                    j++
                }
                if (group < 0) { out.append('$'); i++; continue }
                if (group < ranges) {
                    val s = m.start(group)
                    if (s >= 0) out.append(text, s, m.end(group))
                }
                i = j
            } else {
                out.append(c); i++
            }
        }
        return out.toString()
    }
}
