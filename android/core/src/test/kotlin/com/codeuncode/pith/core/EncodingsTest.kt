package com.codeuncode.pith.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class EncodingsTest {
    private val fixtures = Fixtures.load("encodings.json")

    /**
     * Mac encodings this port leaves out, on every Java runtime, because
     * nothing converts them exactly as the Mac does. Each is explained in
     * android/docs/encodings.md. Nothing else may be missing.
     */
    private val unavailable = mapOf(
        "cp10004" to "Mac Arabic: Apple wraps runs of characters in bidi overrides, so bytes don't convert one by one",
        "cp10005" to "Mac Hebrew: the same",
        "cp10001" to "Mac Japanese: Apple's additions to Shift_JIS",
        "cp10002" to "Mac Chinese Traditional: Apple's additions to Big5",
        "cp10003" to "Mac Korean: Apple's additions to EUC-KR",
        "cp10008" to "Mac Chinese Simplified: Apple's additions to GB2312, and A1E9 is ¢",
    )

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
            m.check(available(raw) || raw in unavailable) { "$raw is missing without a reason" }
            m.check(!(available(raw) && raw in unavailable)) { "$raw is available, but listed as unavailable" }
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

    @Test fun decodeMatchesMac() {
        val m = Mismatches("decoding", limit = 60)
        for (entry in fixtures["decode"]!!.arr) {
            val raw = entry.obj["encoding"]!!.str
            val encoding = TextEncoding.fromRaw(raw) ?: continue
            for (case in entry.obj["cases"]!!.arr) {
                val hex = case.arr[0].str
                val want = case.arr[1].strOrNull()
                val got = encoding.decode(hexToBytes(hex))
                m.check(got == want) { "$raw decode $hex: ${got.debug()}, want ${want.debug()}" }
            }
        }
        m.assertNone()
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
                m.check(got == want) { "$raw encode ${text.debug()}: $got, want $want" }
                val unsupported = encoding.firstUnsupportedCharacter(text)
                val wantUnsupported = case.arr[2].strOrNull()
                m.check(unsupported == wantUnsupported) { "$raw first unsupported in ${text.debug()}: ${unsupported.debug()}, want ${wantUnsupported.debug()}" }
            }
        }
        m.assertNone()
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

    /**
     * Conversions the Mac does that the fixtures don't reach, found with
     * Scripts/make-codepage-tables.swift and by comparing every one- and
     * two-byte code of the multi-byte pages with the Mac.
     */
    @Test fun tablesAreTheMacs() {
        fun encode(raw: String, text: String) = TextEncoding.fromRaw(raw)!!.encode(text)?.toHex()
        fun decode(raw: String, hex: String) = TextEncoding.fromRaw(raw)!!.decode(hexToBytes(hex))
        // Where Java's or ICU's tables differ from the Mac's.
        assertEquals("25", encode("cp37", "\n"))
        assertEquals("15", encode("cp37", "\u0085"))
        assertEquals("\u20AC", decode("cp10007", "ff"))
        assertEquals("\u2022", decode("cp20866", "95"))
        assertEquals(null, decode("cp863", "1a"))
        assertEquals(null, decode("cp1250", "81"))
        // The Mac writes these, but reads the bytes back as something else
        // (IJ, €, a control character, an undefined byte), so the port refuses them.
        assertEquals(null, encode("cp28594", "\u0132"))
        assertEquals("\u0132", TextEncoding.fromRaw("cp28594")!!.firstUnsupportedCharacter("a\u0132"))
        assertEquals(null, encode("cp1255", "\u0080"))
        assertEquals(null, encode("cp863", "\u001A"))
        assertEquals(null, encode("cp861", "\u00D3"))
        // Multi-byte code pages, where Java's or ICU's charsets differ from the Mac's tables.
        assertEquals("\u20AC", decode("cp936", "a2e3"))
        assertEquals("a2e3", encode("cp936", "\u20AC"))
        assertEquals(null, decode("cp936", "80"))
        assertEquals("\u2295", decode("cp936", "a892"))
        assertEquals("a8bc", encode("cp936", "\u1E3F"))
        assertEquals("\u001A\u001C\u007F", decode("cp932", "1a1c7f"))
        assertEquals(null, encode("cp932", "\u00A5"))   // Java writes ¥ as a backslash
        assertEquals("\u2609", decode("cp950", "a1f3"))
        assertEquals(null, decode("cp950", "80"))
        assertEquals(null, decode("cp949", "fea1"))
        assertEquals(null, decode("cp54936", "a3a0"))
        assertEquals(null, encode("cp54936", "\uE78D"))  // the Mac writes it as A6D9, which it reads as U+FE10
        // Every table is a one-to-one mapping of the bytes it defines.
        for (e in TextEncoding.allCases) {
            if (e.isUnicode || e.charset != null) continue
            val bytes = ByteArray(256) { it.toByte() }.filter { e.decode(byteArrayOf(it)) != null }.toByteArray()
            val text = e.decode(bytes)!!
            assertEquals(e.rawValue, bytes.toHex(), e.encode(text)!!.toHex())
        }
    }

    @Test fun unicodeAndWesternAreAlwaysThere() {
        for (raw in listOf("utf8", "utf8BOM", "utf16LE", "utf16BE", "utf16LENoBOM", "utf16BENoBOM", "windows1252", "latin1")) {
            assertTrue(raw, available(raw))
        }
        assertEquals(TextEncoding.utf8, TextEncoding.named(" UTF-8 "))
    }
}
