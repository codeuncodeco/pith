package com.codeuncode.pith.core

import org.junit.Assert.assertEquals
import org.junit.Test

class LexerTest {
    /** Lexes [text] line by line as the Mac fixtures do: tokens in document offsets, and each line's end state. */
    private fun lexed(syntax: Syntax, text: String, sink: TokenSink): Pair<List<String>, List<Long>> {
        val index = LineIndex(text)
        val chars = text.toCharArray()
        val units = Units()
        var state: LineState = 0
        val tokens = mutableListOf<String>()
        val states = mutableListOf<Long>()
        for (line in 0 until index.count) {
            val from = index.start(line)
            val to = if (line + 1 < index.count) index.start(line + 1) else text.length
            if (sink is ArraySink) sink.clear()
            state = syntax.lex(units.reset(chars, from, to - from), state, sink)
            if (sink is ArraySink) {
                var last = 0
                for (k in 0 until sink.count) {
                    check(sink.start(k) >= last && sink.end(k) <= to - from) { "$syntax tokens overlap or overrun" }
                    last = sink.end(k)
                    tokens += "[${from + sink.start(k)}, ${from + sink.end(k)}, ${sink.kind(k).raw}]"
                }
            }
            states += state.toLong() and 0xFFFFFFFFL
        }
        return tokens to states
    }

    @Test fun lexersMatchMac() {
        val tokens = Mismatches("lexer tokens")
        val states = Mismatches("lexer states")
        val quiet = Mismatches("lexer states without tokens")
        val cases = Fixtures.load("lexers.json")["cases"]!!.arr
        val seen = mutableSetOf<Syntax>()
        for (c in cases) {
            val o = c.obj
            val syntax = Syntax.fromRaw(o["syntax"]!!.str)!!
            seen += syntax
            val text = o["text"]!!.str
            val want = o["tokens"]!!.arr.map { t -> val a = t.arr; "[${a[0].int}, ${a[1].int}, ${a[2].str}]" }
            val wantStates = o["states"]!!.arr.map { it.str.toLong() }
            val (got, gotStates) = lexed(syntax, text, ArraySink())
            tokens.check(got == want) {
                val k = got.indices.firstOrNull { it >= want.size || got[it] != want[it] } ?: want.size
                "$syntax ${text.take(80)}: first difference at token $k: got ${got.getOrNull(k)}, want ${want.getOrNull(k)}"
            }
            states.check(gotStates == wantStates) { "$syntax ${text.take(80)}: states $gotStates, want $wantStates" }
            val (_, quietStates) = lexed(syntax, text, NullSink)
            quiet.check(quietStates == wantStates) { "$syntax ${text.take(80)}: states $quietStates, want $wantStates" }
        }
        assertEquals("every syntax has fixtures", Syntax.entries.toSet(), seen)
        tokens.assertNone()
        states.assertNone()
        quiet.assertNone()
    }
}
