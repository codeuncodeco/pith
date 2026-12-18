package com.codeuncode.pith.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.random.Random

/** The line index and incremental colouring, against the Mac fixtures and full recalculation. */
class LineIndexTest {
    private fun starts(index: LineIndex) = (0 until index.count).map { index.start(it) }

    private fun naiveStarts(text: CharSequence): List<Int> {
        val starts = mutableListOf(0)
        for (i in text.indices) {
            val c = text[i]
            if (c == '\n' || (c == '\r' && !(i + 1 < text.length && text[i + 1] == '\n'))) starts += i + 1
        }
        return starts
    }

    @Test fun indexMatchesMac() {
        val m = Mismatches("line index")
        for (e in Fixtures.load("lines.json")["index"]!!.arr) {
            val o = e.obj
            val text = o["text"]!!.str
            val index = LineIndex(GapBuffer(text))
            m.check(starts(index) == o["starts"]!!.arr.map { it.int }) { "starts of ${o["text"]}: ${starts(index)}" }
            val endings = index.endings
            m.check(listOf(endings.lf, endings.crlf, endings.cr) == o["endings"]!!.arr.map { it.int }) { "endings of ${o["text"]}: $endings" }
            m.check(endings.dominant?.raw == o["dominant"]!!.strOrNull()) { "dominant of ${o["text"]}: ${endings.dominant}" }
        }
        m.assertNone()
    }

    @Test fun macLineChecks() {
        val mixed = LineIndex("a\r\nb\nc\rd\n")
        val e = mixed.endings
        assertTrue(e.isMixed && e.dominant == LineEnding.LF && e.lf == 2 && e.cr == 1 && e.crlf == 1)
        assertNull(LineIndex("abc").endings.dominant)

        val long = "0123456789abcde\r\n".repeat(20_000)      // crosses chunk boundaries
        assertEquals(naiveStarts(long), starts(LineIndex(long)))
        val index = LineIndex("")
        index.edit(0, 0, long.length, long)
        assertEquals(naiveStarts(long), starts(index))

        val naive = naiveStarts("a\r\nb\nc\rd\n")
        for (offset in 0..mixed.start(mixed.count - 1)) {
            assertEquals("line at $offset", naive.indexOfLast { it <= offset }, mixed.line(offset))
        }
    }

    private val pieces = listOf("a", "\n", "\r", "\r\n", "word", "/*", "*/", "\"", "`", "'''", "{", "}", ";", "<script>", "</script>", "<", ">",
        "<!--", "-->", "\\", " ", "x: y", "/", "#", "$", "@", "'", "\"\"\"", "--[[", "]]", "[[", "<?php ", "?>", "<#", "#>",
        "=begin", "=end", "=pod", "=cut", "```", "~~~", "  ", "- ", "key: |", "%", "@\"", "#[", "--", "rem ", ":", "1", "!", "*", "_", "[", "](", ")")

    /** Port of the Mac checks' "Incremental index and highlighting against full recalculation". */
    @Test fun incrementalMatchesFullRecalculation() {
        val random = Random(42)
        fun randomText(n: Int) = buildString { repeat(n) { append(pieces.random(random)) } }
        var edits = 0
        for (syntax in Syntax.entries) {
            for (round in 0 until 60) {
                val text = GapBuffer(randomText(random.nextInt(0, 61)))
                val index = LineIndex(text)
                val states = LineStates(syntax, index.count)
                if (round % 2 == 0) states.advance(Int.MAX_VALUE, text, index)
                for (step in 0 until 40) {
                    val a = random.nextInt(0, text.length + 1)
                    val b = minOf(text.length, a + if (random.nextBoolean()) 0 else random.nextInt(0, 13))
                    val new = if (random.nextInt(0, 4) == 0) "" else randomText(random.nextInt(1, 5))
                    text.replace(a, b, new)
                    states.edit(index.edit(a, b, new.length, text))
                    assertEquals("index after an edit ($syntax)", naiveStarts(text), starts(index))
                    // Sometimes leave work pending so edits pile up.
                    if (random.nextBoolean()) states.advance(random.nextInt(0, index.count + 1), text, index)
                    assertEquals(index.count, states.count)
                    val fresh = LineStates(syntax, index.count)
                    fresh.advance(Int.MAX_VALUE, text, index)
                    for (line in 0 until states.valid) {
                        assertEquals("state of line $line after an edit ($syntax, round $round, step $step)", fresh.state(line), states.state(line))
                    }
                    // And once caught up, every line agrees.
                    if (step % 8 == 7) {
                        states.advance(Int.MAX_VALUE, text, index)
                        assertTrue(states.isComplete)
                        for (line in 0 until index.count) assertEquals(fresh.state(line), states.state(line))
                    }
                    edits++
                }
            }
        }
        println("incremental colouring: $edits random edits match full recalculation")
    }

    @Test fun indexEditMatchesRebuildAfterRandomEdits() {
        val random = Random(7)
        val big = listOf("\r\n".repeat(40_000), "x\r".repeat(30_000) + "\n", "a\nb".repeat(25_000))
        val text = GapBuffer("start\r\n")
        val index = LineIndex(text)
        repeat(3000) {
            val a = random.nextInt(0, text.length + 1)
            val b = minOf(text.length, a + random.nextInt(0, if (it % 50 == 0) 70_000 else 20))
            val new = if (it % 97 == 0) big.random(random) else buildString { repeat(random.nextInt(0, 5)) { append(pieces.random(random)) } }
            text.replace(a, b, new)
            index.edit(a, b, new.length, text)
            if (it % 10 == 0) {
                val rebuilt = LineIndex(text)
                assertEquals(starts(rebuilt), starts(index))
                for (k in 0 until 20) {
                    val offset = random.nextInt(0, text.length + 1)
                    assertEquals(rebuilt.line(offset), index.line(offset))
                }
            }
        }
        assertEquals(naiveStarts(text), starts(index))
    }

    @Test fun deadlineStopsEarly() {
        val text = GapBuffer("/* a\n".repeat(200_000))
        val index = LineIndex(text)
        val states = LineStates(Syntax.C, index.count)
        val done = states.advance(Int.MAX_VALUE, text, index, deadlineNanos = System.nanoTime())
        assertTrue("one batch at most, got $done", done.last < 4097 && !states.isComplete)
        states.advance(Int.MAX_VALUE, text, index)
        assertTrue(states.isComplete)
        assertEquals(CLikeComment, states.state(index.count - 1))
    }

    private companion object {
        const val CLikeComment = 1
    }
}
