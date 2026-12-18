package com.codeuncode.pith.find

import com.codeuncode.pith.core.BlockComment
import com.codeuncode.pith.core.LineEnding
import com.codeuncode.pith.core.SearchQuery
import com.codeuncode.pith.core.TextRange
import com.codeuncode.pith.core.TextSearch
import com.codeuncode.pith.core.commands.LineCommands
import com.codeuncode.pith.core.commands.TextChange
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class FindLogicTest {

    private fun apply(text: String, change: TextChange): String =
        text.substring(0, change.range.location) + change.replacement + text.substring(change.range.end)

    // MARK: EditContext

    @Test fun contextFromABackwardsSelection() {
        val ctx = FindLogic.editContext("one\ntwo\nthree", anchor = 7, caret = 2, tabWidth = 2, insertSpaces = false, lineEnding = LineEnding.CRLF)
        assertEquals(TextRange(2, 5), ctx.selection)
        assertEquals(2, ctx.tabWidth)
        assertEquals("\t", ctx.indentUnit)
        assertEquals(LineEnding.CRLF, ctx.lineEnding)
    }

    @Test fun contextClampsOffsets() {
        val ctx = FindLogic.editContext("abc", anchor = -3, caret = 99, tabWidth = 4, insertSpaces = true, lineEnding = LineEnding.LF)
        assertEquals(TextRange(0, 3), ctx.selection)
    }

    @Test fun commandsRunOnTheContext() {
        val text = "b\na\nc"
        val ctx = FindLogic.editContext(text, 2, 2, 4, true, LineEnding.LF)
        val moved = LineCommands.move(ctx, up = true)!!
        assertEquals("a\nb\nc", apply(text, moved))
        val dup = LineCommands.duplicate(ctx)!!
        assertEquals("b\na\na\nc", apply(text, dup))
        val indented = LineCommands.shiftIndent(ctx, 1)!!
        assertEquals("b\n    a\nc", apply(text, indented))
    }

    // MARK: Matches and highlights

    @Test fun highlightsArePairsInOrder() {
        val text = "cat concat Cat"
        val ranges = TextSearch.all(SearchQuery("cat").expression(), text)
        assertArrayEquals(intArrayOf(0, 3, 7, 10, 11, 14), FindLogic.highlights(ranges))
        val whole = TextSearch.all(SearchQuery("cat", wholeWord = true, caseSensitive = true).expression(), text)
        assertArrayEquals(intArrayOf(0, 3), FindLogic.highlights(whole))
    }

    @Test fun findingPairsForALine() {
        val pairs = intArrayOf(0, 3, 7, 10, 11, 14)
        assertEquals(0, FindLogic.firstEndingAfter(pairs, 0))
        assertEquals(1, FindLogic.firstEndingAfter(pairs, 3))
        assertEquals(1, FindLogic.firstEndingAfter(pairs, 5))
        assertEquals(3, FindLogic.firstEndingAfter(pairs, 14))
        assertEquals(1, FindLogic.firstStartingAtOrAfter(pairs, 4))
        assertEquals(3, FindLogic.firstStartingAtOrAfter(pairs, 12))
    }

    @Test fun indexOfTheSelection() {
        val pairs = intArrayOf(0, 3, 7, 10, 11, 14)
        assertEquals(1, FindLogic.indexOf(pairs, 7, 10))
        assertEquals(-1, FindLogic.indexOf(pairs, 7, 9))
        assertEquals(-1, FindLogic.indexOf(pairs, 5, 5))
    }

    @Test fun steppingWrapsRound() {
        val pairs = intArrayOf(0, 3, 7, 10, 11, 14)
        assertEquals(1 to false, FindLogic.step(pairs, 0, 3, backwards = false))
        assertEquals(2 to false, FindLogic.step(pairs, 7, 10, backwards = false))
        assertEquals(0 to true, FindLogic.step(pairs, 11, 14, backwards = false))
        assertEquals(1 to false, FindLogic.step(pairs, 11, 14, backwards = true))
        assertEquals(2 to true, FindLogic.step(pairs, 0, 3, backwards = true))
        // From a caret between matches.
        assertEquals(1 to false, FindLogic.step(pairs, 5, 5, backwards = false))
        assertEquals(0 to false, FindLogic.step(pairs, 5, 5, backwards = true))
        assertNull(FindLogic.step(IntArray(0), 0, 0, backwards = false))
    }

    @Test fun countLabels() {
        assertEquals("No matches", FindLogic.countLabel(-1, 0, false))
        assertEquals("1 match", FindLogic.countLabel(-1, 1, false))
        assertEquals("3 of 12", FindLogic.countLabel(2, 12, false))
        assertEquals("1,200 matches", FindLogic.countLabel(-1, 1200, false))
        assertEquals("5 of 100,000+", FindLogic.countLabel(4, 100_000, true))
    }

    @Test fun replaceAllWithTemplatesIsOneChange() {
        val text = "x=1, y=22"
        val q = SearchQuery("(\\w)=(\\d+)", replacement = "$2:$1", regex = true)
        val result = TextSearch.replaceAll(q.expression(), text, TextRange(0, text.length), q.template(), keepSelection = false)!!
        assertEquals(2, result.count)
        assertEquals("1:x, 22:y", apply(text, result.change))
    }

    // MARK: Go to Line

    @Test fun lineTargets() {
        assertEquals(FindLogic.LineTarget(12, 1), FindLogic.parseLineTarget("12", 100))
        assertEquals(FindLogic.LineTarget(12, 5), FindLogic.parseLineTarget(" 12:5 ", 100))
        assertEquals(FindLogic.LineTarget(12, 5), FindLogic.parseLineTarget("12,5", 100))
        assertEquals(FindLogic.LineTarget(12, 5), FindLogic.parseLineTarget("12.5", 100))
        assertNull(FindLogic.parseLineTarget("", 100))
        assertNull(FindLogic.parseLineTarget("0", 100))
        assertNull(FindLogic.parseLineTarget("101", 100))
        assertNull(FindLogic.parseLineTarget("3:0", 100))
        assertNull(FindLogic.parseLineTarget("abc", 100))
        assertNull(FindLogic.parseLineTarget("99999999999", 100))
    }

    @Test fun columnsStopAtTheEndOfTheLine() {
        assertEquals(14, FindLogic.offsetOf(FindLogic.LineTarget(2, 5), 10, 20))
        assertEquals(20, FindLogic.offsetOf(FindLogic.LineTarget(2, 50), 10, 20))
        assertEquals(20, FindLogic.offsetOf(FindLogic.LineTarget(2, Int.MAX_VALUE), 10, 20))
    }

    // MARK: Block comments

    private val html = BlockComment("<!--", "-->")

    @Test fun blockCommentWrapsTheLineWithoutItsIndent() {
        val text = "<ul>\n  <li>One</li>\n</ul>"
        val ctx = FindLogic.editContext(text, 10, 10, 4, true, LineEnding.LF)
        val change = FindLogic.toggleBlockComment(ctx, html)!!
        val out = apply(text, change)
        assertEquals("<ul>\n  <!-- <li>One</li> -->\n</ul>", out)
        // And back again.
        val ctx2 = FindLogic.editContext(out, change.selections[0].location, change.selections[0].location, 4, true, LineEnding.LF)
        assertEquals(text, apply(out, FindLogic.toggleBlockComment(ctx2, html)!!))
    }

    @Test fun blockCommentWrapsASelection() {
        val text = "a b c"
        val ctx = FindLogic.editContext(text, 2, 3, 4, true, LineEnding.LF)
        val change = FindLogic.toggleBlockComment(ctx, BlockComment("/*", "*/"))!!
        assertEquals("a /* b */ c", apply(text, change))
        assertEquals(TextRange(2, 7), change.selections[0])
    }

    @Test fun blockCommentOnAnEmptyLine() {
        val text = "a\n\nb"
        val ctx = FindLogic.editContext(text, 2, 2, 4, true, LineEnding.LF)
        val change = FindLogic.toggleBlockComment(ctx, html)!!
        assertEquals("a\n<!--  -->\nb", apply(text, change))
        assertEquals(TextRange(7, 0), change.selections[0])
    }
}
