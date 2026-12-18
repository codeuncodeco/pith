package com.codeuncode.pith.core

import org.junit.Assert.assertEquals
import org.junit.Test
import kotlin.random.Random

class GapBufferTest {
    @Test fun randomEditsMatchStringBuilder() {
        val random = Random(7)
        val pieces = listOf("a", "\n", "\r\n", "word ", "é", "👋", "", "x".repeat(5000))
        val buffer = GapBuffer("start\n")
        val expected = StringBuilder("start\n")
        repeat(5000) {
            val a = random.nextInt(expected.length + 1)
            val b = minOf(expected.length, a + random.nextInt(8))
            val text = pieces.random(random)
            buffer.replace(a, b, text)
            expected.replace(a, b, text)
            if (it % 97 == 0) {
                assertEquals(expected.toString(), buffer.toString())
                val s = random.nextInt(expected.length + 1); val e = s + random.nextInt(expected.length - s + 1)
                val out = CharArray(e - s + 3)
                buffer.getChars(s, e, out, 3)
                assertEquals(expected.substring(s, e), String(out, 3, e - s))
            }
        }
        assertEquals(expected.length, buffer.length)
        assertEquals(expected.toString(), buffer.toString())
        buffer.setText("short")
        assertEquals("short", buffer.toString())
        buffer.insert(5, "!")
        assertEquals("short!", buffer.toString())
    }
}
