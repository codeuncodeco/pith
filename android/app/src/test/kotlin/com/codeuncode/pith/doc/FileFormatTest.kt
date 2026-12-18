package com.codeuncode.pith.doc

import com.codeuncode.pith.core.LineEnding
import com.codeuncode.pith.core.Syntax
import com.codeuncode.pith.core.TextEncoding
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class FileFormatTest {
    private fun cp1252() = TextEncoding.fromRaw("windows1252") ?: TextEncoding.allCases.first { it.label.contains("1252") }

    @Test fun lineEndingIsTheMostCommonOne() {
        assertEquals(LineEnding.CRLF, FileFormat.lineEnding("a\r\nb\r\nc\nd"))
        assertEquals(LineEnding.LF, FileFormat.lineEnding("a\nb\r\nc\n"))
        assertEquals(LineEnding.CR, FileFormat.lineEnding("a\rb\r"))
    }

    @Test fun singleLineKeepsTheFallback() {
        assertEquals(LineEnding.CRLF, FileFormat.lineEnding("no breaks", LineEnding.CRLF))
        assertEquals(LineEnding.LF, FileFormat.lineEnding(""))
    }

    @Test fun readKeepsMixedEndingsAsTheyAre() {
        val bytes = "one\r\ntwo\nthree\r\n".toByteArray()
        val loaded = FileFormat.read(bytes, "notes.txt")
        assertEquals("one\r\ntwo\nthree\r\n", loaded.text)
        assertEquals(TextEncoding.utf8, loaded.encoding)
        assertArrayEquals(bytes, (FileFormat.bytes(loaded.text, loaded.encoding) as FileFormat.Bytes.Ready).bytes)
    }

    @Test fun utf16WithBomRoundTrips() {
        val bytes = byteArrayOf(0xFF.toByte(), 0xFE.toByte()) + "héllo\r\nwörld".toByteArray(Charsets.UTF_16LE)
        val loaded = FileFormat.read(bytes, "a.txt")
        assertEquals("héllo\r\nwörld", loaded.text)
        assertTrue(loaded.encoding.isUnicode)
        assertArrayEquals(bytes, (FileFormat.bytes(loaded.text, loaded.encoding) as FileFormat.Bytes.Ready).bytes)
    }

    @Test fun windows1252RoundTripsAndRefusesWhatItCantStore() {
        val bytes = "café €5\r\n".toByteArray(charset("windows-1252"))
        val loaded = FileFormat.read(bytes, "prices.txt")
        assertEquals(cp1252(), loaded.encoding)
        assertEquals("café €5\r\n", loaded.text)
        assertArrayEquals(bytes, (FileFormat.bytes(loaded.text, loaded.encoding) as FileFormat.Bytes.Ready).bytes)

        val refused = FileFormat.bytes(loaded.text + "😀", loaded.encoding)
        assertTrue(refused is FileFormat.Bytes.Unencodable)
        assertEquals("😀", (refused as FileFormat.Bytes.Unencodable).character)
        assertEquals("${loaded.encoding.label} can’t store “😀”.", FileFormat.unencodableMessage(loaded.encoding, refused.character))
    }

    @Test fun declaredEncodingIsHonoured() {
        val bytes = "# -*- coding: latin-1 -*-\nnaïve\n".toByteArray(Charsets.ISO_8859_1)
        val loaded = FileFormat.read(bytes, "x.py")
        assertEquals("naïve", loaded.text.lines()[1])
        assertEquals(Syntax.PYTHON, loaded.syntax)
    }

    @Test fun syntaxFromModeThenNameThenFirstLine() {
        assertEquals(Syntax.RUBY, FileFormat.read("# -*- mode: ruby -*-\n".toByteArray(), "build.txt").syntax)
        assertEquals(Syntax.JSON, FileFormat.read("{}".toByteArray(), "a.json").syntax)
        assertEquals(Syntax.SHELL, FileFormat.read("#!/bin/bash\necho".toByteArray(), "run").syntax)
        assertEquals(Syntax.PLAIN, FileFormat.read("hello".toByteArray(), "readme").syntax)
    }

    @Test fun utf8BomIsKept() {
        val bytes = byteArrayOf(0xEF.toByte(), 0xBB.toByte(), 0xBF.toByte()) + "x\n".toByteArray()
        val loaded = FileFormat.read(bytes, "a.txt")
        assertEquals("x\n", loaded.text)
        assertArrayEquals(bytes, (FileFormat.bytes(loaded.text, loaded.encoding) as FileFormat.Bytes.Ready).bytes)
    }

    @Test fun memoryCheck() {
        assertTrue(FileFormat.fits(10L shl 20, 256L shl 20))
        assertFalse(FileFormat.fits(100L shl 20, 256L shl 20))
        assertEquals("12.5 MB", FileFormat.size((12.5 * (1 shl 20)).toLong()))
        assertEquals("3 KB", FileFormat.size(3000))
    }
}
