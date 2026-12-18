package com.codeuncode.pith.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** A timing smoke test like the Mac checks' "10 MB of C". Prints times; asserts only that the work was done. */
class LexerSpeedTest {
    private inline fun time(name: String, body: () -> Unit): Double {
        val start = System.nanoTime()
        body()
        val ms = (System.nanoTime() - start) / 1e6
        println(String.format("  %-40s %8.1f ms", name, ms))
        return ms
    }

    @Test fun tenMegabytesOfC() {
        val line = "    for (int i = 0; i < count; i++) { total += values[i] / 2; } // sum \"all\" of them\n"
        val code = GapBuffer(line.repeat(122_000))
        println("10 MB of C (${code.length} UTF-16 units):")
        var index = LineIndex()
        var states = LineStates(Syntax.C, 1)
        repeat(4) { round ->
            val label = if (round < 3) "warm-up ${round + 1}: " else ""
            time("${label}build line index") { index = LineIndex(code) }
            states = LineStates(Syntax.C, index.count)
            time("${label}lex every line") { states.advance(Int.MAX_VALUE, code, index) }
        }
        assertTrue(states.isComplete)
        assertEquals(122_001, index.count)

        // Tokens too, as drawing the screen asks for them.
        val sink = ArraySink()
        val units = Units()
        val chars = CharArray(200)
        var tokens = 0L
        time("tokens for every line") {
            for (n in 0 until index.count - 1) {
                val from = index.start(n)
                val to = index.start(n + 1)
                copyChars(code, from, to, chars, 0)
                sink.clear()
                Syntax.C.lex(units.reset(chars, 0, to - from), states.stateAt(n), sink)
                tokens += sink.count
            }
        }
        assertEquals("for, int, 0, 2 and the comment on each line", 122_000L * 5, tokens)

        time("1000 edits in the middle, with lexing") {
            val at = code.length / 2
            repeat(1000) {
                code.insert(at, "x\n")
                states.edit(index.edit(at, at, 2, code))
                states.advance(Int.MAX_VALUE, code, index)
            }
        }
        assertTrue(states.isComplete)
    }
}
