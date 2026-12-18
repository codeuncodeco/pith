package com.codeuncode.pith.core

import org.junit.Test

class LineEndingTest {
    @Test fun normalizeMatchesMac() {
        val m = Mismatches("line ending normalize")
        for (c in Fixtures.load("lines.json")["normalize"]!!.arr) {
            val o = c.obj
            val got = LineEnding.fromRaw(o["ending"]!!.str)!!.normalize(o["text"]!!.str)
            m.check(got == o["result"]!!.str) { "${o["text"]} to ${o["ending"]}: $got" }
        }
        m.assertNone()
    }
}
