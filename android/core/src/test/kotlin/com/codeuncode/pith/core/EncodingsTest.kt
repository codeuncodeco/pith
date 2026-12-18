package com.codeuncode.pith.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class EncodingsTest {
    private val fixtures = Fixtures.load("encodings.json")

    /**
     * Mac encodings this port leaves out on the desktop JVM, because no Java
     * charset converts them exactly as the Mac does. Each is explained in
     * android/docs/encodings.md. Nothing else may be missing.
     */
    private val unavailableOnJvm = mapOf(
        "cp10004" to "Mac Arabic: Apple wraps directional characters in bidi overrides",
        "cp10005" to "Mac Hebrew: Apple wraps directional characters in bidi overrides",
        "cp10001" to "Mac Japanese: Apple's additions to Shift_JIS",
        "cp10002" to "Mac Chinese Traditional: Apple's additions to Big5",
        "cp10003" to "Mac Korean: Apple's additions to EUC-KR",
        "cp10008" to "Mac Chinese Simplified: Apple's additions to GB2312, and A1E9 is ¢",
        "cp861" to "DOS-861: the Mac refuses bytes the fixtures can't pin down",
        "cp37" to "EBCDIC 037: Java's IBM037 swaps LF (0x25) and NEL (0x15)",
    )

    /**
     * Where the Mac converts something this port refuses: bytes the Mac reads
     * as a character the platform's charset has elsewhere or not at all (see
     * `macDefines` in TextEncoding.TABLE), and the characters it then can't
     * write. Only a refusal is allowed here, never other text or other bytes.
     * Each is explained in android/docs/encodings.md.
     */
    private class KnownDifference(bytes: String, val characters: String = "") {
        val bytes: Set<Int> = bytes.split(" ").filter { it.isNotEmpty() }.map { it.toInt(16) }.toSet()
    }

    private val knownDifferences = mapOf(
        "cp10082" to KnownDifference("bd db", "€"),           // Mac Croatian: Ω U+03A9 and € where Java has U+2126 and ¤
        "cp10079" to KnownDifference("bd db", "€"),           // Mac Icelandic: the same
        "cp10010" to KnownDifference("af bf bd db de df", "€"), // Mac Romanian: the same, and Ș ș Ț ț with commas below
        "cp10081" to KnownDifference("bd f5"),                // Mac Turkish: Ω U+03A9, and U+F8A0 which Java lacks
        "cp10017" to KnownDifference("ff", "€"),              // Mac Ukrainian: € where Java has ¤
        "cp10007" to KnownDifference("a2 b6 ff", "€"),        // Mac Cyrillic: Ґ ґ € where Java has ¢ ∂ ¤
        "cp10006" to KnownDifference("9c af ff", "€"),        // Mac Greek: € · and a soft hyphen where Java has a soft hyphen, ΄ and nothing
        "cp20866" to KnownDifference("95"),                   // KOI8-R: • U+2022 where Java has ∙ U+2219
        "cp28603" to KnownDifference("ff"),                   // ISO-8859-13: ´ U+00B4 where Java has ’ U+2019
        "cp863" to KnownDifference("e6"),                     // DOS-863: μ U+03BC where Java has µ U+00B5
        "cp862" to KnownDifference("e6"),                     // DOS-862: the same
    )

    private val onAndroid = System.getProperty("java.vendor", "").contains("Android")

    private fun available(raw: String) = TextEncoding.fromRaw(raw) != null

    @Test fun listMatchesMac() {
        val want = fixtures["list"]!!.arr.map { it.obj }
        val m = Mismatches("encoding list")
        val ours = TextEncoding.allCases.map { listOf(it.rawValue, it.label, it.group, it.ianaName, it.isUnicode.toString()) }
        val theirs = want.filter { available(it["raw"]!!.str) }.map {
            listOf(it["raw"]!!.str, it["label"]!!.str, it["group"]!!.str, it["iana"]!!.str, it["unicode"]!!.bool.toString())
        }
        m.check(ours == theirs) { "list differs:\n   ours   $ours\n   theirs $theirs" }
        for (e in want) {
            val raw = e["raw"]!!.str
            if (!onAndroid) m.check(available(raw) || raw in unavailableOnJvm) { "$raw is missing without a reason" }
            m.check(!(available(raw) && raw in unavailableOnJvm)) { "$raw is available, but listed as unavailable" }
        }
        // Every code page in the table is one the Mac offers.
        m.check(TextEncoding.TABLE.map { it.raw }.toSet() == want.filter { !it["unicode"]!!.bool }.map { it["raw"]!!.str }.toSet()) { "table differs" }
        m.assertNone()
    }

    @Test fun detectMatchesMac() {
        val m = Mismatches("encoding detection")
        for (case in fixtures["detect"]!!.arr) {
            val o = case.obj
            val got = TextEncoding.detect(hexToBytes(o["bytes"]!!.str))
            val want = o["encoding"]!!.str
            m.check(got.encoding.rawValue == want && got.text == o["text"]!!.str) {
                "${o["bytes"]!!.str}: ${got.encoding.rawValue} ${got.text.debug()}, want $want ${o["text"]!!.str.debug()}"
            }
        }
        m.assertNone()
    }

    /** Which known differences the fixtures showed, so none is listed without cause. */
    private val seenBytes = HashSet<String>()
    private val seenCharacters = HashSet<String>()

    private fun knownDecode(raw: String, hex: String, got: String?, want: String?): Boolean {
        val bytes = knownDifferences[raw]?.bytes ?: return false
        val hit = hexToBytes(hex).map { it.toInt() and 0xff }.filter { it in bytes }
        if (got != null || want == null || hit.isEmpty()) return false
        hit.forEach { seenBytes += "$raw %02x".format(it) }
        return true
    }

    private fun knownEncode(raw: String, text: String, got: String?, want: String?): Boolean {
        val characters = knownDifferences[raw]?.characters ?: return false
        if (got != null || want == null || text.none { it in characters }) return false
        seenCharacters += raw
        return true
    }

    private fun knownUnsupported(raw: String, got: String?, want: String?) =
        want == null && got != null && got in (knownDifferences[raw]?.characters ?: "")

    @Test fun decodeMatchesMac() {
        val m = Mismatches("decoding", limit = 60)
        for (entry in fixtures["decode"]!!.arr) {
            val raw = entry.obj["encoding"]!!.str
            val encoding = TextEncoding.fromRaw(raw) ?: continue
            for (case in entry.obj["cases"]!!.arr) {
                val hex = case.arr[0].str
                val want = case.arr[1].strOrNull()
                val got = encoding.decode(hexToBytes(hex))
                if (got != want && knownDecode(raw, hex, got, want)) continue
                m.check(got == want) { "$raw decode $hex: ${got.debug()}, want ${want.debug()}" }
            }
        }
        m.assertNone()
        val listed = knownDifferences.flatMap { (raw, d) -> d.bytes.map { "$raw %02x".format(it) } }.toSet()
        assertEquals("known byte differences the fixtures show", listed, seenBytes)
    }

    @Test fun encodeMatchesMac() {
        val m = Mismatches("encoding", limit = 60)
        for (entry in fixtures["encode"]!!.arr) {
            val raw = entry.obj["encoding"]!!.str
            val encoding = TextEncoding.fromRaw(raw) ?: continue
            for (case in entry.obj["cases"]!!.arr) {
                val text = case.arr[0].str
                val want = case.arr[1].strOrNull()
                val got = encoding.encode(text)?.toHex()
                if (got != want && knownEncode(raw, text, got, want)) continue
                m.check(got == want) { "$raw encode ${text.debug()}: $got, want $want" }
                val unsupported = encoding.firstUnsupportedCharacter(text)
                val wantUnsupported = case.arr[2].strOrNull()
                if (unsupported != wantUnsupported && knownUnsupported(raw, unsupported, wantUnsupported)) continue
                m.check(unsupported == wantUnsupported) { "$raw first unsupported in ${text.debug()}: ${unsupported.debug()}, want ${wantUnsupported.debug()}" }
            }
        }
        m.assertNone()
        assertEquals("known character differences the fixtures show",
            knownDifferences.filter { it.value.characters.isNotEmpty() }.keys, seenCharacters)
    }

    @Test fun byNameMatchesMac() {
        val m = Mismatches("encoding names")
        for (case in fixtures["byName"]!!.arr) {
            val name = case.arr[0].str
            val want = case.arr[1].strOrNull()?.takeIf { available(it) }
            val got = TextEncoding.named(name)?.rawValue
            m.check(got == want) { "${name.debug()}: $got, want $want" }
        }
        m.assertNone()
    }

    @Test fun fileVariablesMatchMac() {
        val m = Mismatches("file variables")
        for (case in fixtures["fileVariables"]!!.arr) {
            val o = case.obj
            val v = FileVariables.read(hexToBytes(o["bytes"]!!.str))
            val want = FileVariables(
                tabWidth = o["tabWidth"]!!.intOrNull(), indentWidth = o["indentWidth"]!!.intOrNull(),
                insertSpaces = o["insertSpaces"]!!.let { if (it.isNull) null else it.bool },
                tabIndents = o["tabIndents"]!!.let { if (it.isNull) null else it.bool },
                wrap = o["wrap"]!!.let { if (it.isNull) null else it.bool },
                longLineColumn = o["longLineColumn"]!!.intOrNull(),
                encoding = o["encoding"]!!.strOrNull(), mode = o["mode"]!!.strOrNull(),
            )
            m.check(v == want) { "${o["bytes"]!!.str}: $v, want $want" }
        }
        m.assertNone()
    }

    @Test fun unicodeAndWesternAreAlwaysThere() {
        for (raw in listOf("utf8", "utf8BOM", "utf16LE", "utf16BE", "utf16LENoBOM", "utf16BENoBOM", "windows1252", "latin1")) {
            assertTrue(raw, available(raw))
        }
        assertEquals(TextEncoding.utf8, TextEncoding.named(" UTF-8 "))
    }
}
