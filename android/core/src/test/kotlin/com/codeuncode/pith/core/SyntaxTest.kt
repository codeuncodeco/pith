package com.codeuncode.pith.core

import kotlinx.serialization.json.JsonNull
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SyntaxTest {
    private val fixtures = Fixtures.load("syntax.json")

    @Test fun listMatchesMac() {
        val m = Mismatches("syntax list")
        val list = fixtures["list"]!!.arr
        assertEquals(Syntax.entries.map { it.raw }, list.map { it.obj["raw"]!!.str })
        for ((k, e) in list.withIndex()) {
            val o = e.obj
            val s = Syntax.entries[k]
            m.check(s.label == o["label"]!!.str) { "$s label ${s.label}" }
            m.check(s.isMarkup == o["isMarkup"]!!.bool) { "$s isMarkup ${s.isMarkup}" }
            m.check(s.extensions == o["extensions"]!!.arr.map { it.str }) { "$s extensions ${s.extensions}" }
            val line = o["lineComment"]!!
            m.check(s.lineComment == (if (line is JsonNull) null else LineComment(line.arr[0].str, line.arr[1].bool))) { "$s line comment ${s.lineComment}" }
            val block = o["blockComment"]!!
            m.check(s.blockComment == (if (block is JsonNull) null else BlockComment(block.arr[0].str, block.arr[1].str))) { "$s block comment ${s.blockComment}" }
        }
        m.assertNone()
    }

    @Test fun detectMatchesMac() {
        val m = Mismatches("syntax detect")
        for (e in fixtures["detect"]!!.arr) {
            val a = e.arr
            val got = Syntax.detect(a[0].strOrNull(), a[1].str)
            m.check(got.raw == a[2].str) { "${a[0]} / ${a[1]}: $got, want ${a[2]}" }
        }
        m.assertNone()
    }

    @Test fun namedMatchesMac() {
        val m = Mismatches("syntax named")
        for (e in fixtures["named"]!!.arr) {
            val a = e.arr
            val got = Syntax.named(a[0].str)
            m.check(got?.raw == a[1].strOrNull()) { "${a[0]}: $got, want ${a[1]}" }
        }
        m.assertNone()
    }

    @Test fun macChecks() {
        // The same as Sources/CoreChecks/main.swift.
        assertEquals(Syntax.PYTHON, Syntax.detect("a.PY", ""))
        assertEquals(Syntax.CONFIG, Syntax.detect(".gitconfig", ""))
        assertEquals(Syntax.PYTHON, Syntax.detect("run", "#!/usr/bin/env python3"))
        assertEquals(Syntax.PLAIN, Syntax.detect("notes", "hello"))
        assertEquals(Syntax.DOCKERFILE, Syntax.detect("Dockerfile.dev", ""))
        assertEquals(Syntax.RUBY, Syntax.detect("Gemfile", ""))
        assertEquals(Syntax.SHELL, Syntax.detect("run", "#!/bin/sh\necho"))
        assertEquals(Syntax.TYPESCRIPT, Syntax.detect("run", "#!/usr/bin/env -S deno run"))
        assertEquals(Syntax.TYPESCRIPT, Syntax.detect("a.ts", ""))
        assertEquals(Syntax.JAVASCRIPT, Syntax.detect("a.ts", "", mapOf("ts" to Syntax.JAVASCRIPT)))
        val all = Syntax.entries.flatMap { it.extensions }
        assertEquals("no extension claimed twice", all.size, all.toSet().size)
        assertTrue(Syntax.named("python") == Syntax.PYTHON && Syntax.named("C++") == Syntax.C &&
            Syntax.named("sh") == Syntax.SHELL && Syntax.named("Shell Script") == Syntax.SHELL)
        // NSString's pathExtension, checked on a Mac.
        val ext = mapOf(".env" to "", "noext." to "", "a.tar.gz" to "gz", ".x.y" to "y", ".." to "", "a..b" to "b", "a. b" to "",
            "x." to "", "." to "", "a/b.c" to "c", "a.b/" to "b", "x.c++" to "c++", "a b.c" to "c", "a.b-c" to "b-c", "a//b.c//" to "c",
            "/" to "", "a.b." to "", "a.b c" to "")
        for ((name, want) in ext) assertEquals(name, want, Syntax.pathExtension(name))
        // Swift reads CRLF as one Character, so a shebang line runs on past it.
        assertEquals(Syntax.PYTHON, Syntax.detect(null, "#!/bin/x\r\npython"))
    }
}
