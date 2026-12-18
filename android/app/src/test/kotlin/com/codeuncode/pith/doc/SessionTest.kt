package com.codeuncode.pith.doc

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File

class SessionTest {
    private fun roundTrip(s: Session): Session? {
        val out = ByteArrayOutputStream()
        s.write(out)
        return Session.read(ByteArrayInputStream(out.toByteArray()))
    }

    private val sample = Session(
        uri = "content://com.android.externalstorage.documents/document/primary%3ADownload%2Fa.txt",
        name = "a.txt", encoding = "windows1252", lineEnding = "crlf", syntax = "python",
        anchor = 3, caret = 7, readOnly = false, stamp = FileStamp(1234, 1_700_000_000_000), hash = 0xFFFF_FFFFL, text = "a\r\nb\rc\n😀 lone \uD800 é",
    )

    @Test fun everythingComesBack() = assertEquals(sample, roundTrip(sample))

    @Test fun withoutTextOrUri() {
        val s = sample.copy(uri = null, text = null, stamp = null, hash = null, name = "Untitled")
        assertEquals(s, roundTrip(s))
    }

    @Test fun emptyText() {
        val s = sample.copy(text = "")
        assertEquals(s, roundTrip(s))
    }

    @Test fun cutOffOrForeignDataIsRefused() {
        val out = ByteArrayOutputStream()
        sample.write(out)
        val bytes = out.toByteArray()
        assertNull(Session.read(ByteArrayInputStream(bytes.copyOf(bytes.size - 3))))
        assertNull(Session.read(ByteArrayInputStream(bytes.copyOf(bytes.size / 2))))
        assertNull(Session.read(ByteArrayInputStream("hello".toByteArray())))
        assertNull(Session.read(ByteArrayInputStream(ByteArray(0))))
    }

    @Test fun bigTextAndAtomicFile() {
        val text = buildString { repeat(200_000) { append("line ").append(it).append("\r\n") } }
        val s = sample.copy(text = text)
        val file = File.createTempFile("session", null).also { it.deleteOnExit() }
        file.writeAtomically { s.write(it) }
        assertEquals(s, Session.read(file))
        assertNull(Session.read(File(file.parentFile, "missing-${System.nanoTime()}")))
    }
}
