package com.codeuncode.pith.core

import java.nio.ByteBuffer
import java.nio.CharBuffer
import java.nio.charset.CharacterCodingException
import java.nio.charset.Charset
import java.nio.charset.CodingErrorAction
import java.util.regex.Pattern

/**
 * The encodings Pith reads and writes: Unicode, plus Notepad2's code pages
 * converted exactly as the Mac does. A byte order mark is part of the
 * identity, so an unedited file is always written back exactly as it was.
 * Port of the Mac version's `TextEncoding`.
 *
 * Single-byte code pages use tables taken from the Mac ([CodePageTables]), so
 * they are the same on every Java runtime. Multi-byte ones use this platform's
 * java.nio.charset where it converts as the Mac does. The code pages are in
 * [TABLE]; see android/docs/encodings.md for which are available where, and why.
 */
class TextEncoding private constructor(
    val rawValue: String,
    val label: String,
    /** The family it appears under in menus, such as "Cyrillic". */
    val group: String,
    private val kind: Kind,
    /** The name used in charset and encoding declarations. */
    val ianaName: String,
) {
    private sealed class Kind {
        data class Utf8(val bom: Boolean) : Kind()
        data class Utf16(val bigEndian: Boolean, val bom: Boolean) : Kind()
        sealed class Legacy(val codePage: CodePage) : Kind()

        /** A single-byte code page, converted with the Mac's own table (see [CodePageTables]). */
        class Table(codePage: CodePage, private val chars: String) : Legacy(codePage) {
            /** The byte for each character the Mac reads back as that character. */
            private val bytes: Map<Char, Byte> by lazy {
                HashMap<Char, Byte>(512).also { map ->
                    for (b in 0 until 256) if (chars[b] != CodePageTables.UNDEFINED) map[chars[b]] = b.toByte()
                }
            }

            /** Bytes 0 to 127 for ASCII characters the table maps to themselves, else -1. */
            private val ascii: IntArray by lazy {
                IntArray(128) { c -> bytes[c.toChar()]?.let { it.toInt() and 0xff } ?: -1 }
            }

            fun decode(data: ByteArray): String? {
                val out = CharArray(data.size)
                for (i in data.indices) {
                    val c = chars[data[i].toInt() and 0xff]
                    if (c == CodePageTables.UNDEFINED) return null
                    out[i] = c
                }
                return String(out)
            }

            fun encode(text: CharSequence): ByteArray? {
                val out = ByteArray(text.length)
                for (i in 0 until text.length) {
                    val c = text[i]
                    val fast = if (c.code < 128) ascii[c.code] else -1
                    out[i] = if (fast >= 0) fast.toByte() else bytes[c] ?: return null
                }
                return out
            }
        }

        /**
         * A multi-byte code page, converted with this platform's charset, put
         * right where the Mac's table is known to differ (see [CodePage.fixes]).
         */
        class Platform(codePage: CodePage, val charset: Charset) : Legacy(codePage) {
            private val fixes: CodePage.Fixes by lazy { codePage.fixes(charset) }

            fun decode(data: ByteArray): String? {
                val raw = strictDecode(charset, data, 0) ?: return null
                val text = fixes.read.let { if (it.isEmpty()) raw else substitute(raw, it) ?: return null }
                if (codePage.noPrivateUse && hasPrivateUse(text)) return null
                // Bytes the charset reads but writes differently fail, as on the Mac.
                val raw2 = fixes.write.let { if (it.isEmpty()) text else substitute(text, it) ?: return null }
                return if (strictEncode(charset, raw2)?.contentEquals(data) == true) text else null
            }

            fun encode(text: CharSequence): ByteArray? {
                if (codePage.noPrivateUse && hasPrivateUse(text)) return null
                val raw = fixes.write.let { if (it.isEmpty()) text else substitute(text, it) ?: return null }
                val bytes = strictEncode(charset, raw) ?: return null
                // Charsets write some characters as bytes they read as others (Java's
                // windows-31j writes ¥ as a backslash); those are refused.
                val back = strictDecode(charset, bytes, 0) ?: return null
                return if (back.contentEquals(raw)) bytes else null
            }

            /** [text] with characters replaced as [map] says; null if one maps to [CodePage.REFUSED]. */
            private fun substitute(text: CharSequence, map: Map<Int, Int>): String? {
                val out = StringBuilder(text.length)
                var i = 0
                while (i < text.length) {
                    val cp = Character.codePointAt(text, i)
                    val to = map[cp] ?: cp
                    if (to == CodePage.REFUSED) return null
                    out.appendCodePoint(to)
                    i += Character.charCount(cp)
                }
                return out.toString()
            }

            private fun hasPrivateUse(text: CharSequence): Boolean {
                var i = 0
                while (i < text.length) {
                    val cp = Character.codePointAt(text, i)
                    if (isPrivateUse(cp)) return true
                    i += Character.charCount(cp)
                }
                return false
            }
        }
    }

    override fun toString() = label
    override fun equals(other: Any?) = other is TextEncoding && other.rawValue == rawValue
    override fun hashCode() = rawValue.hashCode()

    /** Unicode encodings can hold any text, so saving in them never loses characters. */
    val isUnicode: Boolean get() = kind !is Kind.Legacy

    /** The Windows code page, for code pages. */
    val codePage: Int? get() = (kind as? Kind.Legacy)?.codePage?.page

    /** The Java charset used for a multi-byte code page; null for the others, which use the Mac's tables. */
    val charset: Charset? get() = (kind as? Kind.Platform)?.charset

    internal val bom: ByteArray
        get() = when (val k = kind) {
            is Kind.Utf8 -> if (k.bom) byteArrayOf(0xEF.toByte(), 0xBB.toByte(), 0xBF.toByte()) else EMPTY
            is Kind.Utf16 -> if (!k.bom) EMPTY else if (k.bigEndian) byteArrayOf(0xFE.toByte(), 0xFF.toByte()) else byteArrayOf(0xFF.toByte(), 0xFE.toByte())
            is Kind.Legacy -> EMPTY
        }

    // Decoding

    /** Returns null unless the text can be turned back into exactly the same bytes. */
    fun decode(data: ByteArray): String? {
        val bom = bom
        if (!startsWith(data, bom)) return null
        return when (val k = kind) {
            // Java's decoder is strict, as Swift's is: no overlong forms, surrogates or
            // values past U+10FFFF. A byte order mark stays in the text, as on the Mac.
            is Kind.Utf8 -> strictDecode(Charsets.UTF_8, data, bom.size)
            is Kind.Utf16 -> decodeUTF16(data, bom.size, k.bigEndian)
            is Kind.Table -> k.decode(data)
            is Kind.Platform -> k.decode(data)
        }
    }

    private fun decodeUTF16(data: ByteArray, offset: Int, bigEndian: Boolean): String? {
        val n = data.size - offset
        if (n % 2 != 0) return null
        val units = CharArray(n / 2)
        for (k in units.indices) {
            val a = data[offset + 2 * k].toInt() and 0xff; val b = data[offset + 2 * k + 1].toInt() and 0xff
            units[k] = (if (bigEndian) (a shl 8) or b else (b shl 8) or a).toChar()
        }
        // A lone surrogate would be silently replaced later on, so reject it here.
        var i = 0
        while (i < units.size) {
            if (Character.isHighSurrogate(units[i])) {
                if (i + 1 >= units.size || !Character.isLowSurrogate(units[i + 1])) return null
                i += 2
            } else if (Character.isLowSurrogate(units[i])) {
                return null
            } else {
                i++
            }
        }
        return String(units)
    }

    // Encoding

    /** Returns null if the encoding cannot represent every character. */
    fun encode(text: CharSequence): ByteArray? {
        return when (val k = kind) {
            is Kind.Table -> k.encode(text)
            is Kind.Platform -> k.encode(text)
            is Kind.Utf8 -> {
                // Swift strings can't hold a lone surrogate; a CharSequence can, and UTF-8 can't.
                val body = strictEncode(Charsets.UTF_8, text) ?: return null
                bom + body
            }
            is Kind.Utf16 -> {
                val bom = bom
                val out = ByteArray(bom.size + 2 * text.length)
                bom.copyInto(out)
                for (i in 0 until text.length) {
                    val u = text[i].code; val at = bom.size + 2 * i
                    if (k.bigEndian) { out[at] = (u shr 8).toByte(); out[at + 1] = u.toByte() }
                    else { out[at] = u.toByte(); out[at + 1] = (u shr 8).toByte() }
                }
                out
            }
        }
    }

    /**
     * The first character (grapheme cluster, as Swift counts them) that [encode]
     * cannot represent, for error messages. Null for Unicode, except that UTF-8
     * reports a lone surrogate.
     */
    fun firstUnsupportedCharacter(text: CharSequence): String? {
        val k = kind
        if (k is Kind.Utf8) {
            for (i in 0 until text.length) {
                val c = text[i]
                if (Character.isHighSurrogate(c) && i + 1 < text.length && Character.isLowSurrogate(text[i + 1])) continue
                if (Character.isLowSurrogate(c) && i > 0 && Character.isHighSurrogate(text[i - 1])) continue
                if (Character.isSurrogate(c)) return c.toString()
            }
            return null
        }
        if (k !is Kind.Legacy) return null
        if (encode(text) != null) return null
        val known = HashSet<String>()
        val m = CLUSTER.matcher(text)
        while (m.find()) {
            val c = text.subSequence(m.start(), m.end()).toString()
            if (SwiftText.isASCII(c) || !known.add(c)) continue
            if (encode(c) == null) return c
        }
        return null
    }

    companion object {
        private val EMPTY = ByteArray(0)
        private val CLUSTER = Pattern.compile("\\X")

        private fun startsWith(data: ByteArray, prefix: ByteArray): Boolean {
            if (data.size < prefix.size) return false
            for (i in prefix.indices) if (data[i] != prefix[i]) return false
            return true
        }

        private fun strictDecode(charset: Charset, data: ByteArray, offset: Int): String? = try {
            charset.newDecoder().onMalformedInput(CodingErrorAction.REPORT).onUnmappableCharacter(CodingErrorAction.REPORT)
                .decode(ByteBuffer.wrap(data, offset, data.size - offset)).toString()
        } catch (e: CharacterCodingException) { null }

        private fun strictEncode(charset: Charset, text: CharSequence): ByteArray? = try {
            val buffer = charset.newEncoder().onMalformedInput(CodingErrorAction.REPORT).onUnmappableCharacter(CodingErrorAction.REPORT)
                .encode(CharBuffer.wrap(text))
            ByteArray(buffer.remaining()).also { buffer.get(it) }
        } catch (e: CharacterCodingException) { null }

        val utf8 = TextEncoding("utf8", "UTF-8", "Unicode", Kind.Utf8(bom = false), "utf-8")
        val utf8BOM = TextEncoding("utf8BOM", "UTF-8 with BOM", "Unicode", Kind.Utf8(bom = true), "utf-8")
        val utf16LE = TextEncoding("utf16LE", "UTF-16 LE", "Unicode", Kind.Utf16(bigEndian = false, bom = true), "utf-16le")
        val utf16BE = TextEncoding("utf16BE", "UTF-16 BE", "Unicode", Kind.Utf16(bigEndian = true, bom = true), "utf-16be")
        val utf16LENoBOM = TextEncoding("utf16LENoBOM", "UTF-16 LE, no BOM", "Unicode", Kind.Utf16(bigEndian = false, bom = false), "utf-16le")
        val utf16BENoBOM = TextEncoding("utf16BENoBOM", "UTF-16 BE, no BOM", "Unicode", Kind.Utf16(bigEndian = true, bom = false), "utf-16be")

        /**
         * One of Notepad2's code pages: its Windows number, menu label, the IANA
         * name the Mac gives it, and Java charset names for it, in order: the
         * desktop JVM's name first, then the ICU name Android may know it by.
         *
         * A single-byte code page is converted with the Mac's own table
         * ([CodePageTables]); its Java names only serve to recognise Java's
         * aliases for it in [named]. A multi-byte one is converted with the
         * first of these charsets the platform has, put right where it is known
         * to differ from the Mac's table ([macDefines], [macUndefined],
         * [noPrivateUse]); with none, it isn't offered. So the port never shows
         * other text than the Mac would for the same bytes, and never writes
         * bytes the Mac would read differently.
         */
        class CodePage(
            val page: Int,
            val label: String,
            val iana: String,
            val java: List<String>,
            val raw: String = "cp$page",
            /** Multi-byte only: byte sequences, in hex, that the Mac leaves undefined. */
            val macUndefined: List<String> = emptyList(),
            /** Multi-byte only: byte sequences, in hex, and the character the Mac reads them as. */
            val macDefines: Map<String, String> = emptyMap(),
            /** Multi-byte only: the Mac doesn't map any of this code page to the Private Use Area. */
            val noPrivateUse: Boolean = false,
        ) {
            /** The Mac's table, for a single-byte code page that converts byte by byte on the Mac. */
            internal val table: String? get() = CodePageTables.table(page)

            /** The Java charsets named for this code page that the platform has. */
            internal val javaCharsets: List<Charset> by lazy {
                java.mapNotNull { name -> try { if (Charset.isSupported(name)) Charset.forName(name) else null } catch (e: IllegalArgumentException) { null } }
            }

            /** How to put a charset's characters right: [read] maps what it decodes, [write] what is to be encoded. */
            internal class Fixes(val read: Map<Int, Int>, val write: Map<Int, Int>)

            /**
             * Where [charset] differs from the Mac's table: for each byte sequence
             * in [macDefines] that the charset reads as another character, that
             * character is read as the Mac's, and the Mac's is written as it. The
             * charset's own way of writing the Mac's character, and the character
             * it reads from bytes in [macUndefined], are refused both ways.
             */
            internal fun fixes(charset: Charset): Fixes {
                val read = HashMap<Int, Int>(); val write = HashMap<Int, Int>()
                fun single(s: String?) = s?.takeIf { it.codePointCount(0, it.length) == 1 }?.codePointAt(0)
                /** The character the charset reads [bytes] as, if it writes it back the same. */
                fun platform(bytes: ByteArray) = single(strictDecode(charset, bytes, 0)?.takeIf { strictEncode(charset, it)?.contentEquals(bytes) == true })
                for ((hex, text) in macDefines) {
                    val mac = single(text) ?: error("cp$page: $hex must be one character")
                    val theirs = platform(hexBytes(hex)) ?: continue    // bytes it refuses stay refused
                    if (theirs != mac) { read[theirs] = mac; write[mac] = theirs }
                }
                for ((theirs, mac) in read.entries.toList()) {
                    read.putIfAbsent(mac, REFUSED)
                    write.putIfAbsent(theirs, REFUSED)
                }
                for (hex in macUndefined) {
                    val theirs = platform(hexBytes(hex)) ?: continue
                    read.putIfAbsent(theirs, REFUSED)
                    write.putIfAbsent(theirs, REFUSED)
                }
                return Fixes(read, write)
            }

            internal companion object {
                const val REFUSED = -1
            }
        }

        private fun hexBytes(hex: String) = ByteArray(hex.length / 2) { hex.substring(2 * it, 2 * it + 2).toInt(16).toByte() }

        /** Double-byte codes from [from] to [to], with trail bytes 0x40 to 0xFC but 0x7F, in hex. */
        private fun doubleBytes(from: Int, to: Int) =
            (from..to).filter { (it and 0xff) in 0x40..0xfc && (it and 0xff) != 0x7f }.map { "%04x".format(it) }

        private fun isPrivateUse(cp: Int) = cp in 0xE000..0xF8FF || cp >= 0xF0000

        /**
         * Every code page the Mac version offers, in its menu order (the Mac
         * sorts the labels with localizedStandardCompare). Notepad2's list, less
         * UTF-7 and the system "ANSI" and "OEM" code pages. See
         * android/docs/encodings.md for what is available where, and why.
         */
        val TABLE: List<CodePage> = listOf(
            CodePage(28596, "Arabic (ISO-8859-6)", "iso-8859-6", listOf("ISO-8859-6")),
            // Apple's table wraps runs of characters in bidi overrides, so bytes don't convert one by one: no table.
            CodePage(10004, "Arabic (Mac)", "x-mac-arabic", emptyList()),
            CodePage(1256, "Arabic (Windows-1256)", "windows-1256", listOf("windows-1256")),
            CodePage(775, "Baltic (DOS-775)", "cp775", listOf("IBM775")),
            CodePage(28594, "Baltic (ISO-8859-4)", "iso-8859-4", listOf("ISO-8859-4")),
            CodePage(1257, "Baltic (Windows-1257)", "windows-1257", listOf("windows-1257")),
            CodePage(852, "Central European (DOS-852)", "cp852", listOf("IBM852")),
            CodePage(28592, "Central European (ISO-8859-2)", "iso-8859-2", listOf("ISO-8859-2")),
            CodePage(10029, "Central European (Mac)", "x-mac-centraleurroman", listOf("x-MacCentralEurope", "x-mac-centraleurroman")),
            CodePage(1250, "Central European (Windows-1250)", "windows-1250", listOf("windows-1250")),
            // A3A0 is undefined on the Mac. The Mac writes the private-use characters GB18030-2005 moved out of
            // rows A6, A8 and FE in their old two-byte places, so it can't read the four-byte forms Java and ICU
            // write (nor U+FEFF, which it drops, and U+FFFE).
            CodePage(54936, "Chinese Simplified (GB18030)", "gb18030", listOf("GB18030"), macUndefined = listOf("a3a0",
                "84318236", "84318237", "84318238", "84318239", "84318330", "84318331", "84318332", "84318333", "84318334", "84318335",
                "82359037", "82359038", "82359039", "82359130", "82359131", "82359132", "82359133", "82359134", "84319533", "8431a438")),
            // The euro sign is A2E3, as in GB18030, where Microsoft's table (Android's GBK) has it at 80, and private
            // use at A2E3. A892 is ⊕ U+2295, not ♁ U+2641; A8BC and A8BF are ḿ and ǹ, not private use.
            // No user-defined areas.
            CodePage(936, "Chinese Simplified (GBK)", "cp936", listOf("GBK"), macUndefined = listOf("80"), noPrivateUse = true,
                macDefines = mapOf("a2e3" to "\u20AC", "a892" to "\u2295", "a8bc" to "\u1E3F", "a8bf" to "\u01F9")),
            // Apple's GB2312 has its own additions and differs from Java's (A1E9 is ¢, not ￠).
            CodePage(10008, "Chinese Simplified (Mac)", "x-mac-simp-chinese", emptyList()),
            // No euro sign at A3E1, no user-defined areas, nothing at 80. A1F3 is ☉ U+2609, not ⊙ U+2299. The Mac
            // reads F9E9 F9EA F9EB F9F9 as box drawing and U+F87F; Java and ICU without it, so they're refused.
            CodePage(950, "Chinese Traditional (Big5)", "cp950", listOf("x-windows-950", "windows-950"),
                macUndefined = listOf("80", "a3e1", "f9e9", "f9ea", "f9eb", "f9f9"), macDefines = mapOf("a1f3" to "\u2609"), noPrivateUse = true),
            // Apple's Big5 has its own additions and lacks the ETEN rows Java's has.
            CodePage(10002, "Chinese Traditional (Mac)", "x-mac-trad-chinese", emptyList()),
            CodePage(10082, "Croatian (Mac)", "x-mac-croatian", listOf("x-MacCroatian", "x-mac-croatian")),
            CodePage(866, "Cyrillic (DOS-866)", "cp866", listOf("IBM866")),
            CodePage(28595, "Cyrillic (ISO-8859-5)", "iso-8859-5", listOf("ISO-8859-5")),
            CodePage(20866, "Cyrillic (KOI8-R)", "koi8-r", listOf("KOI8-R")),
            CodePage(21866, "Cyrillic (KOI8-U)", "koi8-u", listOf("KOI8-U")),
            CodePage(10007, "Cyrillic (Mac)", "x-mac-cyrillic", listOf("x-MacCyrillic", "x-mac-cyrillic")),
            CodePage(1251, "Cyrillic (Windows-1251)", "windows-1251", listOf("windows-1251")),
            CodePage(28603, "Estonian (ISO-8859-13)", "iso-8859-13", listOf("ISO-8859-13")),
            CodePage(863, "French Canadian (DOS-863)", "cp863", listOf("IBM863")),
            CodePage(737, "Greek (DOS-737)", "cp737", listOf("x-IBM737", "IBM737")),
            CodePage(28597, "Greek (ISO-8859-7)", "iso-8859-7", listOf("ISO-8859-7")),
            CodePage(10006, "Greek (Mac)", "x-mac-greek", listOf("x-MacGreek", "x-mac-greek")),
            CodePage(1253, "Greek (Windows-1253)", "windows-1253", listOf("windows-1253")),
            CodePage(869, "Greek, Modern (DOS-869)", "cp869", listOf("IBM869")),
            CodePage(862, "Hebrew (DOS-862)", "cp862", listOf("IBM862")),
            CodePage(28598, "Hebrew (ISO-8859-8)", "iso-8859-8", listOf("ISO-8859-8")),
            // As Mac Arabic: no table.
            CodePage(10005, "Hebrew (Mac)", "x-mac-hebrew", emptyList()),
            CodePage(1255, "Hebrew (Windows-1255)", "windows-1255", listOf("windows-1255")),
            CodePage(37, "IBM EBCDIC (US-Canada)", "ibm037", listOf("IBM037")),
            CodePage(861, "Icelandic (DOS-861)", "cp861", listOf("IBM861")),
            CodePage(10079, "Icelandic (Mac)", "x-mac-icelandic", listOf("x-MacIceland", "x-mac-icelandic")),
            // Apple's Shift_JIS has its own additions in rows Java's tables use differently.
            CodePage(10001, "Japanese (Mac)", "x-mac-japanese", emptyList()),
            // No IBM extensions in rows FA to FC. ICU's table (Android's) swaps the controls at 1A, 1C and 7F.
            CodePage(932, "Japanese (Shift-JIS)", "cp932", listOf("windows-31j", "MS932"), macUndefined = doubleBytes(0xfa40, 0xfc4b),
                macDefines = mapOf("1a" to "\u001A", "1c" to "\u001C", "7f" to "\u007F")),
            // Apple's EUC-KR has its own additions and differs from Java's.
            CodePage(10003, "Korean (Mac)", "x-mac-korean", emptyList()),
            // No euro sign or registered sign (1998 additions), nothing at 80 or FF, and no user-defined row FE.
            CodePage(949, "Korean (Windows-949)", "cp949", listOf("x-windows-949", "windows-949"),
                macUndefined = listOf("80", "ff", "a2e6", "a2e7") + (0xfea1..0xfefe).map { "%04x".format(it) }),
            CodePage(28593, "Latin 3 (ISO-8859-3)", "iso-8859-3", listOf("ISO-8859-3")),
            CodePage(28605, "Latin 9 (ISO-8859-15)", "iso-8859-15", listOf("ISO-8859-15")),
            CodePage(865, "Nordic (DOS-865)", "cp865", listOf("IBM865")),
            CodePage(437, "OEM United States (DOS-437)", "cp437", listOf("IBM437")),
            CodePage(860, "Portuguese (DOS-860)", "cp860", listOf("IBM860")),
            CodePage(10010, "Romanian (Mac)", "x-mac-romanian", listOf("x-MacRomania", "x-mac-romanian")),
            CodePage(10021, "Thai (Mac)", "x-mac-thai", listOf("x-MacThai", "x-mac-thai")),
            CodePage(874, "Thai (Windows-874)", "cp874", listOf("x-windows-874", "windows-874")),
            CodePage(857, "Turkish (DOS-857)", "cp857", listOf("IBM857")),
            CodePage(28599, "Turkish (ISO-8859-9)", "iso-8859-9", listOf("ISO-8859-9")),
            CodePage(10081, "Turkish (Mac)", "x-mac-turkish", listOf("x-MacTurkish", "x-mac-turkish")),
            CodePage(1254, "Turkish (Windows-1254)", "windows-1254", listOf("windows-1254")),
            CodePage(10017, "Ukrainian (Mac)", "x-mac-ukrainian", listOf("x-MacUkraine", "x-mac-ukrainian")),
            CodePage(1258, "Vietnamese (Windows-1258)", "windows-1258", listOf("windows-1258")),
            CodePage(850, "Western European (DOS-850)", "cp850", listOf("IBM850")),
            CodePage(28591, "Western European (ISO-8859-1)", "iso-8859-1", listOf("ISO-8859-1"), raw = "latin1"),
            CodePage(10000, "Western European (Mac)", "macintosh", listOf("x-MacRoman", "macintosh"), raw = "macRoman"),
            CodePage(1252, "Western European (Windows-1252)", "windows-1252", listOf("windows-1252"), raw = "windows1252"),
        )

        private val legacy: List<TextEncoding> = TABLE.mapNotNull { p ->
            val kind = p.table?.let { Kind.Table(p, it) }
                ?: p.javaCharsets.firstOrNull()?.let { Kind.Platform(p, it) }
                ?: return@mapNotNull null
            TextEncoding(p.raw, p.label, p.label.substringBefore(" ("), kind, p.iana)
        }

        /** Every encoding this platform offers, Unicode first, then code pages in menu order. */
        val allCases: List<TextEncoding> = listOf(utf8, utf8BOM, utf16LE, utf16BE, utf16LENoBOM, utf16BENoBOM) + legacy

        /** Windows-1252 and ISO-8859-1 are in every Java runtime, so detection can rely on them. */
        val windows1252: TextEncoding = legacy.first { it.rawValue == "windows1252" }
        val latin1: TextEncoding = legacy.first { it.rawValue == "latin1" }
        val macRoman: TextEncoding? = legacy.firstOrNull { it.rawValue == "macRoman" }

        fun fromRaw(rawValue: String): TextEncoding? = allCases.firstOrNull { it.rawValue == rawValue }

        // Notepad2's alias lists: macOS gives these names different IDs from the
        // Windows code pages Notepad2 uses for them.
        private val aliases: Map<String, Int> = buildMap {
            for ((page, names) in listOf(
                932 to "shiftjis shiftjs csshiftjis cswindows31j mskanji xmscp932 xsjis sjis windows31j cp932",
                936 to "gb2312 chinese cngb csgb2312 csgb231280 gb231280 gbk cp936 windows936",
                950 to "big5 cnbig5 csbig5 xxbig5 cp950 windows950",
                949 to "windows949 ksc56011987 csksc5601 euckr isoir149 korean ksc56011989 cp949",
                54936 to "gb18030",
            )) for (name in names.split(" ")) put(name, page)
        }

        private val windowsPages = setOf(874, 932, 936, 949, 950, 1250, 1251, 1252, 1253, 1254, 1255, 1256, 1257, 1258)

        /**
         * The names the Mac (CFStringConvertIANACharSetNameToEncoding) knows for
         * each code page, as far as they can be written down: its IANA name and
         * the `cpNNN`, `windows-NNNN` and `ibmNNN` forms. Other names go through
         * Java's own aliases.
         */
        private fun knownNames(e: TextEncoding): List<String> {
            val page = e.codePage ?: return emptyList()
            val names = mutableListOf(e.ianaName)
            if (page < 1000 || page in windowsPages) names += "cp$page"
            if (page in windowsPages) names += "windows-$page"
            if (page < 1000 && page !in windowsPages) { names += "ibm$page"; names += "ibm-$page"; names += "ibm%03d".format(page) }
            return names
        }

        /**
         * Finds an encoding from a name such as "utf-8", "Shift_JIS" or "latin1",
         * as written in file variables and charset declarations.
         */
        fun named(name: String): TextEncoding? {
            val lower = name.trim { it == '\t' || Character.getType(it) == Character.SPACE_SEPARATOR.toInt() }.lowercase()
            when (lower) {
                "utf-8", "utf8" -> return utf8
                "utf-16", "utf16", "utf-16le", "unicode" -> return utf16LENoBOM
                "utf-16be", "unicodebe" -> return utf16BENoBOM
                "ascii", "us-ascii" -> return utf8
                "latin1", "latin-1", "iso8859-1" -> return latin1
            }
            val compact = SwiftText.characters(lower).filter { SwiftText.isLetter(it) || SwiftText.isNumber(it) }.joinToString("")
            aliases[compact]?.let { page -> fromRaw("cp$page")?.let { return it } }
            if (lower.isEmpty()) return null
            legacy.firstOrNull { e -> knownNames(e).any { it == lower } }?.let { return it }
            // Java's aliases, such as "latin2" or "csKOI8R".
            val charset = try { Charset.forName(lower) } catch (e: IllegalArgumentException) { return null }
            return legacy.firstOrNull { e -> e.charset?.let { it == charset } ?: (charset in (e.kind as Kind.Legacy).codePage.javaCharsets) }
        }

        /** An encoding and the text it gave. */
        data class Detected(val encoding: TextEncoding, val text: String)

        /**
         * Follows the order Notepad2 uses: marked Unicode, an encoding the file
         * declares (`coding:`, `charset=`, `<?xml encoding=…?>`), unmarked UTF-16,
         * valid UTF-8, then an 8-bit fallback. Latin-1 accepts any bytes at all,
         * so this always succeeds.
         */
        fun detect(data: ByteArray, declarations: Boolean = true): Detected {
            for (candidate in listOf(utf8BOM, utf16LE, utf16BE)) {
                if (!startsWith(data, candidate.bom)) continue
                candidate.decode(data)?.let { return Detected(candidate, it) }
            }
            // Only code pages: UTF-8 is found anyway, and a wrong UTF-16 claim would
            // garble the text. Text that is valid UTF-8 beyond ASCII keeps UTF-8, as
            // the declaration is then most likely out of date.
            if (declarations) {
                val declared = FileVariables.read(data).encoding?.let { named(it) }
                if (declared != null && !declared.isUnicode && (data.all { it >= 0 } || utf8.decode(data) == null)) {
                    declared.decode(data)?.let { return Detected(declared, it) }
                }
            }
            unmarkedUTF16(data)?.let { guess -> guess.decode(data)?.let { return Detected(guess, it) } }
            for (candidate in listOf(utf8, windows1252)) {
                candidate.decode(data)?.let { return Detected(candidate, it) }
            }
            return Detected(latin1, latin1.decode(data)!!)
        }

        /** Mostly-Latin UTF-16 has a zero in nearly every high byte and almost none in the low bytes. */
        private fun unmarkedUTF16(data: ByteArray): TextEncoding? {
            if (data.size < 4 || data.size % 2 != 0) return null
            val sample = minOf(data.size, 4096)
            val zeros = intArrayOf(0, 0)
            for (i in 0 until sample) if (data[i].toInt() == 0) zeros[i and 1]++
            val pairs = sample / 2
            if (zeros[1] * 10 >= pairs * 7 && zeros[0] * 20 <= pairs) return utf16LENoBOM
            if (zeros[0] * 10 >= pairs * 7 && zeros[1] * 20 <= pairs) return utf16BENoBOM
            return null
        }
    }
}

/**
 * Settings a file can carry for itself, in Emacs style or as a charset
 * declaration: `-*- tab-width: 4; mode: python -*-`, `<?xml encoding="…"?>`.
 * Read from the first 512 bytes, or the last 512 if the start has none.
 * From Notepad2's FileVars_Init; port of the Mac version's `FileVariables`.
 */
data class FileVariables(
    val tabWidth: Int? = null,
    val indentWidth: Int? = null,
    val insertSpaces: Boolean? = null,
    val tabIndents: Boolean? = null,
    val wrap: Boolean? = null,
    val longLineColumn: Int? = null,
    val encoding: String? = null,
    val mode: String? = null,
) {
    val isEmpty: Boolean get() = this == FileVariables()

    companion object {
        private const val WINDOW = 511

        /** Bytes as ASCII, with anything else as U+FFFD, as Swift's `String(decoding:as: Unicode.ASCII.self)`. */
        private fun ascii(data: ByteArray, from: Int, to: Int): String {
            val out = CharArray(to - from)
            for (i in from until to) out[i - from] = data[i].let { if (it >= 0) it.toInt().toChar() else '�' }
            return String(out)
        }

        fun read(data: ByteArray): FileVariables {
            val allowEncoding = !(data.size >= 3 && data[0] == 0xEF.toByte() && data[1] == 0xBB.toByte() && data[2] == 0xBF.toByte())
            val first = parse(ascii(data, 0, minOf(data.size, WINDOW)), allowEncoding)
            if (first.isEmpty && data.size > WINDOW + 1) {
                return parse(ascii(data, data.size - WINDOW, data.size), allowEncoding)
            }
            return first
        }

        internal fun parse(text: String, allowEncoding: Boolean): FileVariables {
            val s = text.lowercase(java.util.Locale.ROOT)
            if (int(s, "enable-local-variables") == 0L) return FileVariables()
            return FileVariables(
                tabWidth = int(s, "tab-width")?.coerceIn(1, 256)?.toInt(),
                indentWidth = int(s, "c-basic-indent")?.coerceIn(0, 256)?.toInt(),
                insertSpaces = int(s, "indent-tabs-mode")?.let { it == 0L },
                tabIndents = int(s, "c-tab-always-indent")?.let { it != 0L },
                wrap = int(s, "truncate-lines")?.let { it == 0L },
                longLineColumn = int(s, "fill-column")?.coerceIn(0, 4096)?.toInt(),
                encoding = if (allowEncoding) string(s, "encoding") ?: string(s, "charset") ?: string(s, "coding") else null,
                mode = string(s, "mode"),
            )
        }

        // The text is ASCII and U+FFFD, so UTF-16 units are Swift characters,
        // except CR LF, which is one; it ends every token, so that doesn't matter.
        private fun isLetterOrNumber(c: Char) = c in 'a'..'z' || c in 'A'..'Z' || c in '0'..'9'

        /** Where the value after `name:` or `name=` starts, with `name` not part of a longer word. */
        private fun valueStart(s: String, name: String): Pair<Int, Boolean>? {
            var from = 0
            while (true) {
                val found = s.indexOf(name, from)
                if (found < 0) return null
                from = found + name.length
                if (found > 0) {
                    val before = s[found - 1]
                    if (isLetterOrNumber(before) || before == '-' || before == '_') continue
                }
                var i = found + name.length
                while (i < s.length && s[i] == ' ') i++
                if (i >= s.length || (s[i] != ':' && s[i] != '=')) continue
                var quoted = false
                while (i < s.length && ":=\"' \t".indexOf(s[i]) >= 0) {
                    if (s[i] == '"' || s[i] == '\'') quoted = true
                    i++
                }
                return i to quoted
            }
        }

        private fun int(s: String, name: String): Long? {
            val (start, _) = valueStart(s, name) ?: return null
            val token = s.substring(start, minOf(s.length, start + 31)).takeWhile { isLetterOrNumber(it) }
            if (token.isNotEmpty() && token.all { it in '0'..'9' }) token.toLongOrNull()?.let { return it }
            if (token.startsWith("t")) return 1
            if (token.startsWith("n") || token.startsWith("f")) return 0
            return null
        }

        private fun string(s: String, name: String): String? {
            val (start, quoted) = valueStart(s, name) ?: return null
            val token = s.substring(start, minOf(s.length, start + 31))
                .takeWhile { isLetterOrNumber(it) || "+-/_.".indexOf(it) >= 0 || (quoted && it == ' ') }
            val value = token.trim { " \t:=\"'".indexOf(it) >= 0 }
            return value.ifEmpty { null }
        }
    }
}
