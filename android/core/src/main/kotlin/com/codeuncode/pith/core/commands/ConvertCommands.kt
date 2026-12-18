package com.codeuncode.pith.core.commands

import com.codeuncode.pith.core.SwiftText
import com.codeuncode.pith.core.TextRange
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.regex.Pattern

/** Notepad2's Convert and Special menus. Port of the Mac version's `ConvertCommands`. */
object ConvertCommands {

    // Case

    enum class Case { UPPER, LOWER, INVERT, TITLE, SENTENCE }

    /** Changes the case of each selection, or of the word at the caret. */
    fun changeCase(ctx: EditContext, mode: Case): TextChange? {
        var c = ctx
        val caret = if (ctx.hasSelection) null else ctx.selection.location
        if (!ctx.hasSelection) {
            val word = LineCommands.selectWordOrLine(ctx.text, ctx.selection)
            if (word.length <= 0 || word.location > ctx.selection.location || word.end < ctx.selection.location) return null
            c = ctx.withSelections(listOf(word))
        }
        val change = BlockCommands.mapSelections(c) { convert(it, mode) } ?: return null
        if (caret != null) return change.copy(selections = listOf(TextRange(caret, 0)))
        return change
    }

    internal fun convert(s: String, mode: Case): String = when (mode) {
        Case.UPPER -> SwiftText.upper(s)
        Case.LOWER -> SwiftText.lower(s)
        Case.INVERT -> {
            val out = StringBuilder()
            for (one in SwiftText.characters(s)) {
                val up = SwiftText.upper(one); val low = SwiftText.lower(one)
                out.append(if (SwiftText.same(up, low)) one else if (SwiftText.same(one, up)) low else up)
            }
            out.toString()
        }
        Case.TITLE -> {
            // Notepad2's rule: a word starts after anything but a letter or digit,
            // except that an apostrophe inside a word doesn't start a new one.
            val out = StringBuilder()
            var newWord = true; var previousWasWordChar = false
            for (c in SwiftText.characters(s)) {
                val wordChar = SwiftText.isLetter(c) || SwiftText.isNumber(c)
                if (!wordChar && !(c in APOSTROPHES && previousWasWordChar)) { newWord = true; out.append(c) }
                else if (!wordChar) out.append(c)
                else {
                    out.append(if (newWord) SwiftText.upper(c) else SwiftText.lower(c))
                    newWord = false
                }
                previousWasWordChar = wordChar
            }
            out.toString()
        }
        Case.SENTENCE -> {
            // Swift compares whole characters here, so a lone LF or CR doesn't
            // end a sentence but CR LF does.
            val out = StringBuilder()
            var newSentence = true
            for (c in SwiftText.characters(s)) {
                if (c in SENTENCE_ENDS) { newSentence = true; out.append(c) }
                else if (SwiftText.isLetter(c) || SwiftText.isNumber(c)) {
                    out.append(if (newSentence) SwiftText.upper(c) else SwiftText.lower(c))
                    newSentence = false
                } else out.append(c)
            }
            out.toString()
        }
    }

    private val APOSTROPHES = setOf("'", "’", "`", "´")
    private val SENTENCE_ENDS = setOf(".", ";", "!", "?", "\r\n")

    // Tabs and spaces

    /** Expands tabs to spaces, everywhere or only in indentation. */
    fun tabsToSpaces(ctx: EditContext, indentOnly: Boolean): TextChange? =
        BlockCommands.rewriteLines(ctx, ctx.selectedLinesOrAll) { lines ->
            lines.map { line ->
                val out = StringBuilder(); var column = 0; var leading = true
                for (unit in line.text) {
                    if (unit == '\t' && (!indentOnly || leading)) {
                        val n = ctx.tabWidth - column % ctx.tabWidth
                        repeat(n) { out.append(' ') }; column += n
                    } else {
                        if (unit != ' ' && unit != '\t') leading = false
                        if (unit == '\t') column = (column / ctx.tabWidth + 1) * ctx.tabWidth
                        else if (!Character.isLowSurrogate(unit)) column++
                        out.append(unit)
                    }
                }
                Line(out.toString(), line.ending)
            }
        }

    /** Turns runs of two or more spaces that end on a tab stop into tabs, everywhere or only in indentation. */
    fun spacesToTabs(ctx: EditContext, indentOnly: Boolean): TextChange? =
        BlockCommands.rewriteLines(ctx, ctx.selectedLinesOrAll) { lines ->
            lines.map { line ->
                val out = StringBuilder(); var column = 0; var run = 0; var leading = true
                for (unit in line.text) {
                    if (unit == ' ' && (!indentOnly || leading)) {
                        run++; column++
                        if (column % ctx.tabWidth == 0) {
                            if (run >= 2 || (leading && run >= 1 && ctx.tabWidth == 1)) out.append('\t') else repeat(run) { out.append(' ') }
                            run = 0
                        }
                        continue
                    }
                    repeat(run) { out.append(' ') }; run = 0
                    if (unit == '\t') {
                        column = (column / ctx.tabWidth + 1) * ctx.tabWidth
                    } else {
                        leading = false
                        if (!Character.isLowSurrogate(unit)) column++
                    }
                    out.append(unit)
                }
                repeat(run) { out.append(' ') }
                Line(out.toString(), line.ending)
            }
        }

    // URLs and C strings

    private const val UNRESERVED = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789-._~"

    /** Foundation's `addingPercentEncoding`: UTF-8 bytes of everything but the unreserved characters; nil for a lone surrogate. */
    private fun percentEncode(s: String): String? {
        val out = StringBuilder()
        var i = 0
        while (i < s.length) {
            val c = s[i]
            if (c.code < 128 && UNRESERVED.indexOf(c) >= 0) { out.append(c); i++; continue }
            val cp = s.codePointAt(i)
            val n = Character.charCount(cp)
            if (Character.isSurrogate(c) && n == 1) return null
            for (b in s.substring(i, i + n).toByteArray(Charsets.UTF_8)) out.append('%').append("%02X".format(b.toInt() and 0xff))
            i += n
        }
        return out.toString()
    }

    /** Foundation's `removingPercentEncoding`: nil when a `%` isn't followed by two hex digits or the bytes aren't UTF-8. */
    private fun percentDecode(s: String): String? {
        if (s.indexOf('%') < 0) return s
        val bytes = java.io.ByteArrayOutputStream()
        val out = StringBuilder()
        fun flush(): Boolean {
            if (bytes.size() == 0) return true
            val decoder = Charsets.UTF_8.newDecoder()
            val text = try { decoder.decode(java.nio.ByteBuffer.wrap(bytes.toByteArray())) } catch (e: java.nio.charset.CharacterCodingException) { return false }
            out.append(text); bytes.reset()
            return true
        }
        var i = 0
        while (i < s.length) {
            val c = s[i]
            if (c == '%') {
                if (i + 2 >= s.length) return null
                val h = Character.digit(s[i + 1], 16); val l = Character.digit(s[i + 2], 16)
                if (h < 0 || l < 0 || s[i + 1].code > 127 || s[i + 2].code > 127) return null
                bytes.write(h * 16 + l)
                i += 3
            } else {
                if (!flush()) return null
                out.append(c); i++
            }
        }
        if (!flush()) return null
        return out.toString()
    }

    fun urlEncode(ctx: EditContext): TextChange? {
        if (!ctx.hasSelection) return null
        return BlockCommands.mapSelections(ctx) { percentEncode(it) }
    }

    fun urlDecode(ctx: EditContext): TextChange? {
        if (!ctx.hasSelection) return null
        return BlockCommands.mapSelections(ctx) { percentDecode(it) }
    }

    fun escapeC(ctx: EditContext): TextChange? {
        if (!ctx.hasSelection) return null
        return BlockCommands.mapSelections(ctx) { it.replace("\\", "\\\\").replace("\"", "\\\"").replace("'", "\\'") }
    }

    fun unescapeC(ctx: EditContext): TextChange? {
        if (!ctx.hasSelection) return null
        return BlockCommands.mapSelections(ctx) { s ->
            val out = StringBuilder(); val chars = SwiftText.characters(s); var i = 0
            while (i < chars.size) {
                if (chars[i] == "\\" && i + 1 < chars.size && chars[i + 1] in UNESCAPED) { out.append(chars[i + 1]); i += 2 }
                else { out.append(chars[i]); i++ }
            }
            out.toString()
        }
    }

    private val UNESCAPED = setOf("\\", "\"", "'")

    // Hex codes

    /** The range of the character (grapheme cluster) at [offset], as NSString's `rangeOfComposedCharacterSequence`. */
    private fun composedRange(text: CharSequence, offset: Int): TextRange {
        var start = offset
        while (start > 0 && text[start - 1] != '\n') start--
        val m = CLUSTER.matcher(text)
        var at = start
        while (m.find(at)) {
            if (m.end() > offset) return TextRange(m.start(), m.end() - m.start())
            at = m.end()
        }
        return TextRange(offset, 1)
    }

    private val CLUSTER = Pattern.compile("\\X")

    /** Replaces the selected character, or the one after the caret, with `\xHH`, `\uHHHH` or `\UHHHHHHHH`. */
    fun characterToHex(ctx: EditContext): TextChange? {
        val text = ctx.text; val sel = ctx.selection
        if (ctx.isColumn || sel.location >= text.length) return null
        val range = if (sel.length > 0) sel else composedRange(text, sel.location)
        val s = text.substring(range)
        if (SwiftText.scalarCount(s) != 1 || s == "\n" || s == "\r") return null
        val v = s.codePointAt(0)
        val code = when {
            v <= 0xFF -> "\\x%02X".format(v)
            v <= 0xFFFF -> "\\u%04X".format(v)
            else -> "\\U%08X".format(v)
        }
        return TextChange.selecting(range, code)
    }

    /** Swift's `UInt32(s, radix: 16)`: an optional `+`, then hex digits only ("-0" is zero too). */
    private fun parseHex32(s: String): Long? {
        if (s.length > 1 && s.startsWith("-") && s.substring(1).all { it == '0' }) return 0
        val digits = if (s.startsWith("+")) s.substring(1) else s
        if (digits.isEmpty() || digits.any { it.code > 127 || Character.digit(it, 16) < 0 }) return null
        var v = 0L
        for (c in digits) { v = v * 16 + Character.digit(c, 16); if (v > 0xFFFFFFFFL) return null }
        return v
    }

    private fun scalar(v: Long): String? =
        if (v > 0x10FFFF || v in 0xD800..0xDFFF) null else String(Character.toChars(v.toInt()))

    /** Drops the first [n] Swift characters. */
    private fun dropCharacters(s: String, n: Int): String = SwiftText.characters(s).drop(n).joinToString("")

    /** Replaces a selected code such as `\x41`, `é`, `x41` or `0x41` with its character. */
    fun hexToCharacter(ctx: EditContext): TextChange? {
        var range = ctx.selection
        if (ctx.isColumn || range.length <= 0 || range.length > 32) return null
        var s = ctx.text.substring(range)
        if (SwiftText.characters(s).any { it in HEX_STOPS }) return null
        val lower = SwiftText.lower(s)
        if (SwiftText.hasPrefix(lower, "\\x") || SwiftText.hasPrefix(lower, "\\u") || SwiftText.hasPrefix(lower, "0x")) s = dropCharacters(s, 2)
        else if (SwiftText.hasPrefix(lower, "x") || SwiftText.hasPrefix(lower, "u")) {
            s = dropCharacters(s, 1)
            if (range.location > 0 && ctx.text[range.location - 1] == '\\') range = TextRange(range.location - 1, range.length + 1)
        }
        val value = parseHex32(s) ?: return null
        val character = scalar(value) ?: return null
        return TextChange.selecting(range, character)
    }

    // Swift compares characters, so CR LF is one and a lone CR or LF isn't in this set.
    private val HEX_STOPS = setOf(" ", "\t", "\r\n", "-")

    // Numbers

    /**
     * Adds or subtracts one from the selected number, or the number at the caret,
     * keeping its width and, for hex, its case.
     */
    fun step(ctx: EditContext, delta: Int): TextChange? {
        val text = ctx.text
        if (ctx.isColumn) return null
        var range = ctx.selection
        if (range.length == 0) {
            // A hex number such as 0x1F around the caret, or else a decimal one.
            fun expand(test: (Char) -> Boolean): TextRange {
                var start = range.location; var end = range.location
                while (start > 0 && test(text[start - 1])) start--
                while (end < text.length && test(text[end])) end++
                return TextRange(start, end - start)
            }
            val hex = expand { it.isDigitUnit() || (it.code or 32) in 97..102 || (it.code or 32) == 120 }
            val candidate = text.substring(hex)
            range = if (HEX_NUMBER.matcher(candidate).matches()) hex else expand { it.isDigitUnit() }
        }
        if (range.length <= 0 || range.length > 30) return null
        val s = text.substring(range)
        if (s.contains("-")) return null
        fun finish(out: String): TextChange =
            if (ctx.selection.length > 0) TextChange.selecting(range, out)
            else TextChange(range, out, TextRange(range.location + out.length, 0))
        val chars = SwiftText.characters(s)
        if (SwiftText.hasPrefix(SwiftText.lower(s), "0x")) {
            val body = chars.drop(2).joinToString("")
            val value = parseHex64(body)
            if (value != null) {
                if (!(delta > 0 || value > 0uL)) return null
                val new = if (delta > 0) value + 1uL else value - 1uL
                val upper = chars.drop(2).lastOrNull { SwiftText.isLetter(it) }?.let { SwiftText.isUppercase(it) } ?: false
                var digits = new.toString(16).let { if (upper) it.uppercase(Locale.ROOT) else it }
                digits = "0".repeat(maxOf(0, chars.size - 2 - digits.length)) + digits
                return finish(chars.take(2).joinToString("") + digits)
            }
        }
        if (!chars.all { SwiftText.isASCII(it) } || !chars.all { SwiftText.isNumber(it) }) return null
        val value = s.toULongOrNull() ?: return null
        if (!(delta > 0 || value > 0uL)) return null
        val new = (if (delta > 0) value + 1uL else value - 1uL).toString()
        return finish("0".repeat(maxOf(0, chars.size - new.length)) + new)
    }

    /** Swift's `UInt64(s, radix: 16)`. */
    private fun parseHex64(s: String): ULong? {
        val digits = if (s.startsWith("+")) s.substring(1) else s
        if (digits.isEmpty() || digits.any { it.code > 127 || Character.digit(it, 16) < 0 }) return null
        return digits.toULongOrNull(16)
    }

    private val HEX_NUMBER = Pattern.compile("^0[xX][0-9a-fA-F]+$")

    // Braces

    /** The bracket at a position and its partner, if found. */
    data class BraceMatch(val brace: Int, val match: Int?)

    private fun partner(c: Char): Pair<Char, Boolean>? = when (c) {
        '(' -> ')' to true; '[' -> ']' to true; '{' -> '}' to true
        ')' -> '(' to false; ']' -> '[' to false; '}' -> '{' to false
        else -> null
    }

    /**
     * The bracket at [offset], or just before it, and its partner. Stops after
     * [limit] characters so a huge file can't stall typing.
     */
    fun matchingBrace(text: CharSequence, offset: Int, limit: Int = 1_000_000): BraceMatch? {
        for (at in intArrayOf(offset, offset - 1)) {
            if (at < 0 || at >= text.length) continue
            val c = text[at]
            val (other, forward) = partner(c) ?: continue
            var depth = 0; var i = at; var steps = 0
            while (i >= 0 && i < text.length && steps < limit) {
                val u = text[i]
                if (u == c) depth++ else if (u == other) { depth--; if (depth == 0) return BraceMatch(at, i) }
                i += if (forward) 1 else -1
                steps++
            }
            return BraceMatch(at, null)
        }
        return null
    }

    // Timestamps

    private val DATE_STAMP = Pattern.compile("\\\$Date:[^\$\\r\\n]+\\\$")

    /** Updates `$Date: … $` stamps to now, in the selection or everywhere. */
    fun updateTimestamps(ctx: EditContext, now: Date = Date()): TextChange? {
        val format = SimpleDateFormat("yyyy/MM/dd HH:mm:ss", Locale.US)
        val stamp = "\$Date: ${format.format(now)} \$"
        val range = if (ctx.hasSelection) ctx.selection else TextRange(0, ctx.text.length)
        val original = ctx.text.substring(range)
        val m = DATE_STAMP.matcher(original)
        val out = StringBuilder()
        var cursor = 0
        while (m.find()) {
            out.append(original, cursor, m.start()).append(stamp)
            cursor = m.end()
        }
        out.append(original, cursor, original.length)
        val result = out.toString()
        if (result == original) return null
        return TextChange(range, result, if (ctx.hasSelection) TextRange(range.location, result.length) else ctx.selection)
    }

    // Backslash escapes

    /** Turns `\n`, `\r`, `\t`, `\\`, `\xHH` and `\uHHHH` into the characters they name. */
    fun transformBackslashes(s: String): String {
        val out = StringBuilder(); val chars = SwiftText.characters(s); var i = 0
        while (i < chars.size) {
            val c = chars[i]
            if (c != "\\" || i + 1 >= chars.size) { out.append(c); i++; continue }
            when (val n = chars[i + 1]) {
                "n" -> { out.append('\n'); i += 2 }
                "r" -> { out.append('\r'); i += 2 }
                "t" -> { out.append('\t'); i += 2 }
                "\\" -> { out.append('\\'); i += 2 }
                "x", "u" -> {
                    val want = if (n == "x") 2 else 4
                    val digits = chars.subList(i + 2, minOf(chars.size, i + 2 + want)).joinToString("")
                    val v = if (SwiftText.characters(digits).size == want) parseHex32(digits) else null
                    val scalar = v?.let { scalar(it) }
                    if (scalar != null) { out.append(scalar); i += 2 + want }
                    else { out.append(c); i++ }
                }
                else -> { out.append(c); i++ }
            }
        }
        return out.toString()
    }
}
