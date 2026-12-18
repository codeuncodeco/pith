package com.codeuncode.pith.core

import com.codeuncode.pith.core.commands.BlockCommands
import com.codeuncode.pith.core.commands.BlockCommands.Alignment
import com.codeuncode.pith.core.commands.BlockCommands.Sort
import com.codeuncode.pith.core.commands.ConvertCommands
import com.codeuncode.pith.core.commands.ConvertCommands.Case
import com.codeuncode.pith.core.commands.EditContext
import com.codeuncode.pith.core.commands.LineCommands
import com.codeuncode.pith.core.commands.TextChange
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Date
import kotlin.random.Random

/** The Mac version's hand-written checks (Sources/CoreChecks/CommandChecks.swift), in Kotlin. */
class CommandChecksTest {
    private fun expect(marked: String, want: String?, tab: Int = 4, spaces: Boolean = true, eol: LineEnding = LineEnding.LF,
                       command: (EditContext) -> TextChange?) {
        assertEquals(marked.debug(), want, Marked.apply(marked, tab, spaces, eol, command = command))
    }

    @Test fun lines() {
        expect("[a\nb]\n", "[    a\n    b\n]") { LineCommands.shiftIndent(it, 1) }
        expect("    if|", "if|") { LineCommands.shiftIndent(it, -1) }
        expect("\tx|", "x|", spaces = false) { LineCommands.shiftIndent(it, -1) }
        expect("[a\n\nb]", "[\ta\n\n\tb]", spaces = false) { LineCommands.shiftIndent(it, 1) }

        expect("a\nb|\nc\n", "b|\na\nc\n") { LineCommands.move(it, up = true) }
        expect("a\nb|", "b|\na") { LineCommands.move(it, up = true) }
        expect("a|\nb", "b\na|") { LineCommands.move(it, up = false) }
        expect("a|\r\nb\r\n", "b\r\na|\r\n") { LineCommands.move(it, up = false) }
        expect("[a\nb\n]c\n", "c\n[a\nb\n]") { LineCommands.move(it, up = false) }
        expect("a|\nb", null) { LineCommands.move(it, up = true) }
        expect("a\nb|", null) { LineCommands.move(it, up = false) }
        expect("a|\nb", "a\na|\nb") { LineCommands.duplicate(it) }
        expect("a\nb|", "a\nb\nb|") { LineCommands.duplicate(it) }
        expect("a\nb|\nc", "a\n|c") { LineCommands.delete(it) }
        expect("a\nb|", "|a") { LineCommands.delete(it) }

        expect("a|\n  b\nc", "[a b]\nc") { LineCommands.join(it) }
        expect("[x\ny\nz]\n", "[x y z]\n") { LineCommands.join(it) }
        expect("one\ntwo\n\n\nthree\nfour|", "[one two\n\nthree four]") { LineCommands.joinParagraphs(it) }
        expect("aaa bbb ccc ddd|", "[aaa bbb\nccc ddd]") { LineCommands.wrap(it, 7) }
        expect("  aa bb cc|", "[  aa\n  bb\n  cc]") { LineCommands.wrap(it, 6) }
        expect("short|\n", null) { LineCommands.wrap(it, 70)?.trimmed("short\n") }

        expect("int a;|\n", "// int a;|\n") { LineCommands.toggleLineComment(it, "//", atStart = false) }
        expect("// int a;|\n", "int a;|\n") { LineCommands.toggleLineComment(it, "//", atStart = false) }
        expect("[  a\n    b]\n", "[  // a\n  //   b\n]") { LineCommands.toggleLineComment(it, "//", atStart = false) }
        expect("[  a\n\n  b]", "[#   a\n\n#   b]") { LineCommands.toggleLineComment(it, "#", atStart = true) }
        expect("[  -- x\n  y]", "[  x\n  y]") { LineCommands.toggleLineComment(it, "--", atStart = true) }
    }

    @Test fun selecting() {
        val words = "  hello world  "
        assertEquals(TextRange(2, 5), LineCommands.selectWordOrLine(words, TextRange(4, 0)))
        assertEquals(TextRange(2, 5), LineCommands.selectWordOrLine(words, TextRange(0, 0)))
        assertEquals(TextRange(2, 13), LineCommands.selectWordOrLine(words, TextRange(2, 5)))
        val lines = "a\nb\nc"
        assertEquals(TextRange(0, 2), LineCommands.selectLines(lines, TextRange(0, 0)))
        assertEquals(TextRange(0, 4), LineCommands.selectLines(lines, TextRange(0, 2)))
        val blocks = "a\nb\n\nc\nd\n\n\ne"
        assertEquals(5, LineCommands.blockBoundary(blocks, 0, forward = true))
        assertEquals(11, LineCommands.blockBoundary(blocks, 5, forward = true))
        assertEquals(5, LineCommands.blockBoundary(blocks, 11, forward = false))
        assertEquals(5, LineCommands.blockBoundary(blocks, 6, forward = false))
    }

    @Test fun block() {
        expect("a[bc]d", "a([bc])d") { BlockCommands.enclose(it, "(", ")") }
        expect("a|d", "a<b>|</b>d") { BlockCommands.enclose(it, "<b>", "</b>") }
        expect("a[bc]d", "a[bc]bcd") { BlockCommands.duplicateSelection(it) }
        expect("[ab\nabcd\na]", "[ab  \nabcd\na   ]") { BlockCommands.padWithSpaces(it) }
        expect("ab\ncd\n|", "b\nd\n|") { BlockCommands.stripFirstCharacter(it) }
        expect("ab\ncd\n|", "a\nc\n|") { BlockCommands.stripLastCharacter(it) }
        expect("a  \nb\t\n|", "a\nb\n|") { BlockCommands.stripTrailingBlanks(it) }
        expect("  a   b \t c  \nd|", "a b c\nd|") { BlockCommands.compressWhitespace(it) }
        expect("a\n\n \nb\n\n|", "a\nb\n|") { BlockCommands.removeBlankLines(it, merge = false) }
        expect("a\n\n\nb\n|", "a\n\nb\n|") { BlockCommands.removeBlankLines(it, merge = true) }
        expect("[a\nb\nc]", "[1. a\n2. b\n3. c]") { BlockCommands.modifyLines(it, "$(N). ", "", 1) }
        expect("[" + (1..10).joinToString("\n") { "x$it" } + "]",
            "[" + (1..10).joinToString("\n") { "<%02d>x%d".format(it, it) } + "]") { BlockCommands.modifyLines(it, "<$(0N)>", "", 1) }
        expect("a|", "|a;  5") { BlockCommands.modifyLines(it, "", ";  $(L)", 5) }
        expect("[ab\nabcd]", "[  ab\nabcd]") { BlockCommands.align(it, Alignment.RIGHT) }
        expect("[ab\nabcd]", "[ ab\nabcd]") { BlockCommands.align(it, Alignment.CENTER) }
        expect("[  a  b\n  abcde]", "[  a   b\n  abcde]") { BlockCommands.align(it, Alignment.JUSTIFY) }
        expect("[   a b\n  cd]", "[  a b\n  cd]") { BlockCommands.align(it, Alignment.LEFT) }
    }

    @Test fun sort() {
        expect("c\na\nb\n|", "|a\nb\nc\n") { BlockCommands.sort(it, 0) }
        expect("[c\na\nb]", "[c\nb\na]") { BlockCommands.sort(it, Sort.DESCENDING) }
        expect("b\na\nb\n|", "|a\nb\n") { BlockCommands.sort(it, Sort.MERGE_DUPLICATES) }
        expect("b\na\nb\nc|", "|a\nc") { BlockCommands.sort(it, Sort.REMOVE_DUPLICATES) }
        expect("b\na\nb\n|", "|b\nb\n") { BlockCommands.sort(it, Sort.REMOVE_UNIQUE) }
        expect("10\n9\n|", "|9\n10\n") { BlockCommands.sort(it, Sort.NUMBERS) }
        expect("B\na\nc|", "|a\nB\nc") { BlockCommands.sort(it, Sort.IGNORE_CASE) }
        expect("x b\ny a\n|", "|y a\nx b\n") { BlockCommands.sort(it, Sort.BY_COLUMN, column = 2) }
        expect("b\r\na|", "|a\r\nb", eol = LineEnding.CRLF) { BlockCommands.sort(it, 0) }
        val shuffled = Marked.apply("1\n2\n3\n4\n5\n6\n7\n8|") { BlockCommands.sort(it, Sort.SHUFFLE, random = Random(7)) }
        assertEquals("shuffle keeps every line", (1..8).map { "$it" }.toSet(), shuffled!!.replace("|", "").split("\n").toSet())
    }

    @Test fun convert() {
        expect("[hello world]", "[HELLO WORLD]") { ConvertCommands.changeCase(it, Case.UPPER) }
        expect("hel|lo x", "HEL|LO x") { ConvertCommands.changeCase(it, Case.UPPER) }
        expect("[hELLO wORLD's]", "[Hello World's]") { ConvertCommands.changeCase(it, Case.TITLE) }
        expect("[hello. WORLD]", "[Hello. World]") { ConvertCommands.changeCase(it, Case.SENTENCE) }
        expect("[aB ß]", "[Ab SS]") { ConvertCommands.changeCase(it, Case.INVERT) }
        expect("\ta\tb|", "    a   b|") { ConvertCommands.tabsToSpaces(it, indentOnly = false) }
        expect("\ta\tb|", "    a\tb|") { ConvertCommands.tabsToSpaces(it, indentOnly = true) }
        expect("        a|", "\t\ta|") { ConvertCommands.spacesToTabs(it, indentOnly = false) }
        expect("a       b|", "a\t\tb|") { ConvertCommands.spacesToTabs(it, indentOnly = false) }
        expect("a       b|", "a\tb|", tab = 8) { ConvertCommands.spacesToTabs(it, indentOnly = false) }
        expect("a       b|", null) { ConvertCommands.spacesToTabs(it, indentOnly = true) }
        expect("😀\ta|", "😀   a|") { ConvertCommands.tabsToSpaces(it, indentOnly = false) }
    }

    @Test fun special() {
        expect("[a b/c]", "[a%20b%2Fc]") { ConvertCommands.urlEncode(it) }
        expect("[a%20b%2Fc]", "[a b/c]") { ConvertCommands.urlDecode(it) }
        expect("[a\"b\\c]", "[a\\\"b\\\\c]") { ConvertCommands.escapeC(it) }
        expect("[a\\\"b\\\\c\\n]", "[a\"b\\c\\n]") { ConvertCommands.unescapeC(it) }
        expect("[é]", "[\\xE9]") { ConvertCommands.characterToHex(it) }
        expect("|€", "[\\u20AC]") { ConvertCommands.characterToHex(it) }
        expect("|😀", "[\\U0001F600]") { ConvertCommands.characterToHex(it) }
        expect("[\\x41]", "[A]") { ConvertCommands.hexToCharacter(it) }
        expect("\\[u00e9]", "[é]") { ConvertCommands.hexToCharacter(it) }
        expect("[0x1F600]", "[😀]") { ConvertCommands.hexToCharacter(it) }
        expect("[009]", "[010]") { ConvertCommands.step(it, 1) }
        expect("[0x0F]", "[0x10]") { ConvertCommands.step(it, 1) }
        expect("[0xAB]", "[0xAA]") { ConvertCommands.step(it, -1) }
        expect("v12| px", "v13| px") { ConvertCommands.step(it, 1) }
        expect("x = 0x1|f;", "x = 0x20|;") { ConvertCommands.step(it, 1) }
        expect("[0]", null) { ConvertCommands.step(it, -1) }
        expect("[-3]", null) { ConvertCommands.step(it, 1) }
        val braces = "a(b[c]d)"
        assertEquals(ConvertCommands.BraceMatch(7, 1), ConvertCommands.matchingBrace(braces, 8))
        assertEquals(ConvertCommands.BraceMatch(3, 5), ConvertCommands.matchingBrace(braces, 3))
        assertNull(ConvertCommands.matchingBrace("((", 0)!!.match)
        assertNull(ConvertCommands.matchingBrace("abc", 1))
        val stamp = Marked.apply("x \$Date: 2001/01/01 \$|") { ConvertCommands.updateTimestamps(it, Date(0)) }
        assertTrue("timestamp updated: $stamp", stamp!!.contains("\$Date: 19") || stamp.contains("\$Date: 1970"))
        assertEquals("a\tbAé\\n", ConvertCommands.transformBackslashes("a\\tb\\x41\\u00e9\\\\n"))
    }

    @Test fun search() {
        fun regex(q: SearchQuery) = q.expression()
        val hay = "abcb"
        val b = regex(SearchQuery("b"))
        assertEquals(TextSearch.Found(TextRange(1, 1), false), TextSearch.next(b, hay, TextRange(0, 0), backwards = false, wrap = true))
        assertEquals(TextSearch.Found(TextRange(3, 1), false), TextSearch.next(b, hay, TextRange(1, 1), backwards = false, wrap = true))
        assertEquals(TextSearch.Found(TextRange(1, 1), true), TextSearch.next(b, hay, TextRange(3, 1), backwards = false, wrap = true))
        assertNull(TextSearch.next(b, hay, TextRange(3, 1), backwards = false, wrap = false))
        assertEquals(TextSearch.Found(TextRange(1, 1), false), TextSearch.next(b, hay, TextRange(3, 1), backwards = true, wrap = true))
        assertEquals(TextSearch.Found(TextRange(3, 1), true), TextSearch.next(b, hay, TextRange(1, 1), backwards = true, wrap = true))
        val long = GapBuffer("x".repeat(300_000) + "needle" + "y".repeat(300_000))
        assertEquals(300_000, TextSearch.next(regex(SearchQuery("needle")), long, TextRange(long.length, 0), backwards = true, wrap = false)?.range?.location)
        val caret = regex(SearchQuery("^", regex = true))
        assertEquals(2, TextSearch.next(caret, "a\nb", TextRange(0, 0), backwards = false, wrap = false)?.range?.location)
        assertEquals(2, TextSearch.all(regex(SearchQuery("cat", wholeWord = true)), "cat concat cat.").size)
        assertEquals(2, TextSearch.all(regex(SearchQuery("cat", wordStart = true)), "cat concat catalog").size)
        assertEquals(1, TextSearch.all(regex(SearchQuery("CAT", caseSensitive = true)), "cat CAT").size)
        assertEquals(1, TextSearch.all(regex(SearchQuery("a.c")), "abc a.c").size)
        assertEquals(1, TextSearch.all(regex(SearchQuery("a\\tb", backslashes = true)), "a\tb").size)
        assertEquals(listOf(TextRange(3, 1)), TextSearch.all(regex(SearchQuery("\\<b", regex = true)), "ab b"))
        fun replaced(text: String, q: SearchQuery, clipboard: String? = null): String? {
            val r = TextSearch.replaceAll(q.expression(), text, TextRange(0, text.length), q.template(clipboard), keepSelection = false) ?: return null
            return StringBuilder(text).replace(r.change.range.location, r.change.range.end, r.change.replacement).toString()
        }
        assertEquals("axcx", replaced("abcb", SearchQuery("b", replacement = "x")))
        assertEquals("ba", replaced("ab", SearchQuery("(a)(b)", replacement = "\\2\\1", regex = true)))
        assertEquals("b-a", replaced("ab", SearchQuery("(a)(b)", replacement = "$2-$1", regex = true)))
        assertEquals("a\nb", replaced("a,b", SearchQuery(",", replacement = "\\n", regex = true)))
        assertEquals("a\\b", replaced("a\$b", SearchQuery("$", replacement = "\\", regex = false)))
        assertEquals("$1\\", replaced("x", SearchQuery("x", replacement = "^c"), clipboard = "$1\\"))
        assertNull(replaced("abc", SearchQuery("z")))
    }

    /** ICU syntax that the desktop JVM's java.util.regex needs translated. */
    @Test fun icuSyntax() {
        fun all(pattern: String, text: String) = TextSearch.all(SearchQuery(pattern, regex = true, caseSensitive = true).expression(), text)
        assertEquals(listOf(TextRange(0, 2), TextRange(6, 2)), all("[[:alpha:]]+", "ab 12 cd"))
        assertEquals(listOf(TextRange(3, 2)), all("[:digit:]+", "ab 12 cd"))
        assertEquals(listOf(TextRange(2, 1), TextRange(5, 1)), all("[[:^alnum:]]", "ab 12 cd"))
        assertEquals(listOf(TextRange(1, 2)), all("\\U0001F44B", "a👋b"))
        assertEquals(listOf(TextRange(0, 0)), all("^", ""))
        // Never between the CR and LF of a CR LF (Android's ICU would match there).
        assertEquals(listOf(TextRange(0, 0), TextRange(3, 0), TextRange(5, 0)), all("^", "a\r\nb\nc"))
        assertEquals(listOf(TextRange(1, 1)), all("[^a]", "ab"))
        assertEquals(listOf(TextRange(0, 1)), all("[]a]", "]"))
        assertEquals(listOf(TextRange(0, 2)), all("\\Q^[\\E", "^["))
        // An empty match never splits a surrogate pair.
        assertEquals(listOf(TextRange(0, 0), TextRange(2, 0)), all("x*", "👋"))
        // Unicode word characters, as in ICU.
        assertEquals(listOf(TextRange(0, 5)), all("\\w+", "naïve"))
    }

    @Test fun trimmedNeverSplitsSurrogates() {
        val change = TextChange(TextRange(0, 2), "😁", TextRange(0, 0))
        val small = change.trimmed("😀")!!
        assertEquals(TextRange(0, 2), small.range)
        assertEquals("😁", small.replacement)
    }
}
