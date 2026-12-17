package com.codeuncode.pith.core

import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.regex.PatternSyntaxException

class SearchTest {
    @Test fun searchMatchesMac() {
        val all = Mismatches("search: all matches")
        val next = Mismatches("search: next and previous")
        val replace = Mismatches("search: replace all")
        val errors = Mismatches("search: invalid patterns")
        var errorCases = 0
        for (case in Fixtures.load("search.json")["cases"]!!.arr) {
            val o = case.obj
            val base = SearchQuery(o["text"]!!.str, regex = o["regex"]!!.bool, caseSensitive = o["caseSensitive"]!!.bool,
                wholeWord = o["wholeWord"]!!.bool, wordStart = o["wordStart"]!!.bool, backslashes = o["backslashes"]!!.bool)
            if (o["error"]?.bool == true) {
                errorCases++
                val failed = try { base.expression(); false } catch (e: PatternSyntaxException) { true }
                errors.check(failed) { "${base.text.debug()} should not compile" }
                continue
            }
            val regex = try { base.expression() } catch (e: PatternSyntaxException) {
                all.check(false) { "${base.text.debug()} does not compile: ${e.description}" }; continue
            }
            val text = o["in"]!!.str
            val ns = GapBuffer(text)
            val what = "$base in ${text.debug()}"

            val got = TextSearch.all(regex, ns).map { listOf(it.location, it.length) }
            val want = o["all"]!!.arr.map { r -> r.arr.map { it.int } }
            all.check(got == want) { "$what\n   got  $got\n   want $want" }

            for (step in o["next"]!!.arr) {
                val s = step.arr
                val sel = TextRange(s[0].int, s[1].int)
                val backwards = s[2].bool; val wrap = s[3].bool
                val found = TextSearch.next(regex, ns, sel, backwards, wrap)
                val ok = if (s[4].isNull) found == null else {
                    val w = s[4].arr
                    found != null && found.range == TextRange(w[0].int, w[1].int) && found.wrapped == w[2].bool
                }
                next.check(ok) { "$what from $sel backwards $backwards wrap $wrap: $found, want ${s[4]}" }
            }

            for (r in o["replaceAll"]!!.arr) {
                val a = r.arr
                val q = base.copy(replacement = a[0].str)
                val template = q.template(clipboard = "clip\$1\\")
                replace.check(template == a[1].str) { "$what template for ${a[0].str.debug()}: ${template.debug()}, want ${a[1].str.debug()}" }
                val range = TextRange(a[2].int, a[3].int)
                val result = TextSearch.replaceAll(regex, ns, range, template, a[4].bool)
                val ok = if (a[5].isNull) result == null else {
                    val w = a[5].arr
                    val after = result?.let { StringBuilder(text).replace(it.change.range.location, it.change.range.end, it.change.replacement).toString() }
                    result != null && after == w[0].str && result.count == w[1].int &&
                        result.change.selections[0] == TextRange(w[2].int, w[3].int)
                }
                replace.check(ok) { "$what replace ${a[0].str.debug()} in $range keep ${a[4]}: ${result?.let { "${it.count} ${it.change.replacement.debug()} ${it.change.selections}" }}, want ${a[5]}" }
            }
        }
        all.assertNone(); next.assertNone(); replace.assertNone(); errors.assertNone()
        assertTrue("the fixtures have invalid patterns", errorCases >= 2)
    }

    @Test fun replacementOfOneMatch() {
        val regex = SearchQuery("(\\w+)@(\\w+)", regex = true).expression()
        val text = "mail me@example now"
        val template = SearchQuery("", replacement = "\\2 at \\1", regex = true).template()
        assertTrue(TextSearch.replacement(regex, text, TextRange(5, 10), template) == "example at me")
        assertTrue(TextSearch.replacement(regex, text, TextRange(4, 11), template) == null)
    }
}
