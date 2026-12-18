package com.codeuncode.pith.core

import org.junit.Assert.assertEquals
import org.junit.Test
import java.util.regex.Matcher
import java.util.regex.Pattern

/**
 * TextSearch walks matches with find() rather than setting the region for
 * each one (which on Android copies the whole text every time). These check
 * that it still finds what the region-per-match loop found. The speed itself
 * only shows on Android, where Matcher hands its input to ICU on every reset.
 */
class SearchLoopTest {

    private fun sameAsRegionLoop(pattern: Pattern, text: String): List<TextRange> {
        // The old way, a region per match, as the reference.
        val m: Matcher = pattern.matcher(text).useTransparentBounds(true).useAnchoringBounds(false)
        val out = ArrayList<TextRange>()
        var from = 0
        while (from <= text.length) {
            m.region(from, text.length)
            if (!m.find()) break
            out += TextRange(m.start(), m.end() - m.start())
            from = if (m.start() < m.end()) m.end() else m.end() + 1
        }
        return out
    }

    @Test fun manyMatches() {
        val text = "alpha beta ".repeat(20_000)
        val regex = SearchQuery("a").expression()
        assertEquals(sameAsRegionLoop(regex, text), TextSearch.all(regex, text))
        assertEquals(60_000, TextSearch.all(regex, text).size)
        assertEquals(100, TextSearch.all(regex, text, limit = 100).size)
    }

    @Test fun sameMatchesAsBefore() {
        val text = "ab\nc\n\nd 12 x😀y éé ab"
        for (p in listOf("", "^", "$", "\\b", "a|", "\\w*", ".", "(?m)^\\s*$", "b?")) {
            val regex = SearchQuery(p, regex = true).expression()
            val want = sameAsRegionLoop(regex, text).filter {
                // The region loop doesn't know about surrogate pairs; the core skips matches inside them.
                !(it.location > 0 && it.location < text.length && Character.isLowSurrogate(text[it.location]))
            }
            assertEquals("pattern ${p}", want, TextSearch.all(regex, text))
        }
    }

    @Test fun replaceAllOnBigText() {
        val text = "x=1;".repeat(50_000)
        val q = SearchQuery("(\\w)=(\\d)", replacement = "$2=$1", regex = true)
        val result = TextSearch.replaceAll(q.expression(), text, TextRange(0, text.length), q.template(), keepSelection = false)!!
        assertEquals(50_000, result.count)
        assertEquals("1=x;".repeat(50_000), result.change.replacement)
    }
}
