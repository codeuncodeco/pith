package com.codeuncode.pith.core

import com.codeuncode.pith.core.commands.BlockCommands
import com.codeuncode.pith.core.commands.ConvertCommands
import com.codeuncode.pith.core.commands.EditContext
import com.codeuncode.pith.core.commands.LineCommands
import com.codeuncode.pith.core.commands.TextChange
import kotlinx.serialization.json.JsonObject
import org.junit.Assert.assertEquals
import org.junit.Test

/** The marking used by the Mac version's CommandChecks: `|` is a caret, `[` `]` a selection. */
object Marked {
    fun parse(marked: String): Pair<String, List<TextRange>> {
        val out = StringBuilder(); val ranges = ArrayList<TextRange>(); var start: Int? = null
        // Swift walks characters, so a marker followed by a combining mark is text.
        for (c in SwiftText.characters(marked)) {
            when (c) {
                "|" -> ranges += TextRange(out.length, 0)
                "[" -> start = out.length
                "]" -> { ranges += TextRange(start!!, out.length - start); start = null }
                else -> out.append(c)
            }
        }
        return out.toString() to (if (ranges.isEmpty()) listOf(TextRange(0, 0)) else ranges)
    }

    fun mark(text: String, ranges: List<TextRange>): String {
        val units = StringBuilder(text)
        for (r in ranges.sortedByDescending { it.location }) {
            if (r.length == 0) units.insert(r.location, '|')
            else { units.insert(r.end, ']'); units.insert(r.location, '[') }
        }
        return units.toString()
    }

    /** Runs [command] on [marked] text and marks the result; also checks that the trimmed change gives the same text. */
    fun apply(marked: String, tab: Int = 4, spaces: Boolean = true, eol: LineEnding = LineEnding.LF,
              trimmedDiffers: (String) -> Unit = { throw AssertionError(it) },
              command: (EditContext) -> TextChange?): String? {
        val (text, ranges) = parse(marked)
        // The editor passes its gap buffer, so the tests do too.
        val ctx = EditContext(GapBuffer(text), ranges, tabWidth = tab, insertSpaces = spaces, lineEnding = eol)
        val change = command(ctx) ?: return null
        val result = StringBuilder(text).replace(change.range.location, change.range.end, change.replacement).toString()
        val small = change.trimmed(text)
        if (small != null) {
            val again = StringBuilder(text).replace(small.range.location, small.range.end, small.replacement).toString()
            if (again != result) trimmedDiffers("trimmed change differs for ${marked.debug()}")
        }
        return mark(result, change.selections)
    }
}

fun String?.debug(): String = this?.let { "\"" + it.replace("\\", "\\\\").replace("\n", "\\n").replace("\r", "\\r").replace("\t", "\\t") + "\"" } ?: "null"

class CommandsTest {

    private fun sortOptions(names: String): Int = names.split(" ").filter { it.isNotEmpty() }.fold(0) { acc, name ->
        acc or when (name) {
            "descending" -> BlockCommands.Sort.DESCENDING
            "shuffle" -> BlockCommands.Sort.SHUFFLE
            "mergeDuplicates" -> BlockCommands.Sort.MERGE_DUPLICATES
            "removeDuplicates" -> BlockCommands.Sort.REMOVE_DUPLICATES
            "removeUnique" -> BlockCommands.Sort.REMOVE_UNIQUE
            "ignoreCase" -> BlockCommands.Sort.IGNORE_CASE
            "numbers" -> BlockCommands.Sort.NUMBERS
            "byColumn" -> BlockCommands.Sort.BY_COLUMN
            else -> error("unknown sort option $name")
        }
    }

    /** The command a fixture case names, with its arguments. */
    private fun command(name: String, args: JsonObject): (EditContext) -> TextChange? = when (name) {
        "shiftIndent" -> { c -> LineCommands.shiftIndent(c, args["by"]!!.int) }
        "move" -> { c -> LineCommands.move(c, up = args["up"]!!.bool) }
        "duplicate" -> LineCommands::duplicate
        "delete" -> LineCommands::delete
        "join" -> LineCommands::join
        "joinParagraphs" -> LineCommands::joinParagraphs
        "wrap" -> { c -> LineCommands.wrap(c, args["column"]!!.int) }
        "toggleLineComment" -> { c -> LineCommands.toggleLineComment(c, args["token"]!!.str, args["atStart"]!!.bool) }
        "enclose" -> { c -> BlockCommands.enclose(c, args["open"]!!.str, args["close"]!!.str) }
        "duplicateSelection" -> BlockCommands::duplicateSelection
        "padWithSpaces" -> BlockCommands::padWithSpaces
        "stripFirstCharacter" -> BlockCommands::stripFirstCharacter
        "stripLastCharacter" -> BlockCommands::stripLastCharacter
        "stripTrailingBlanks" -> BlockCommands::stripTrailingBlanks
        "compressWhitespace" -> BlockCommands::compressWhitespace
        "removeBlankLines" -> { c -> BlockCommands.removeBlankLines(c, args["merge"]!!.bool) }
        "modifyLines" -> { c -> BlockCommands.modifyLines(c, args["prefix"]!!.str, args["append"]!!.str, args["first"]!!.int) }
        "urlEncode" -> ConvertCommands::urlEncode
        "urlDecode" -> ConvertCommands::urlDecode
        "escapeC" -> ConvertCommands::escapeC
        "unescapeC" -> ConvertCommands::unescapeC
        "characterToHex" -> ConvertCommands::characterToHex
        "hexToCharacter" -> ConvertCommands::hexToCharacter
        "step" -> { c -> ConvertCommands.step(c, args["by"]!!.int) }
        "align" -> {
            val mode = when (args["mode"]!!.str) {
                "left" -> BlockCommands.Alignment.LEFT
                "right" -> BlockCommands.Alignment.RIGHT
                "center" -> BlockCommands.Alignment.CENTER
                "justify" -> BlockCommands.Alignment.JUSTIFY
                "justifyParagraphs" -> BlockCommands.Alignment.JUSTIFY_PARAGRAPHS
                else -> error("unknown alignment ${args["mode"]}")
            };
            { c -> BlockCommands.align(c, mode) }
        }
        "sort" -> { c -> BlockCommands.sort(c, sortOptions(args["options"]!!.str), args["column"]!!.int) }
        "changeCase" -> {
            val mode = ConvertCommands.Case.valueOf(args["mode"]!!.str.uppercase());
            { c -> ConvertCommands.changeCase(c, mode) }
        }
        "tabsToSpaces" -> { c -> ConvertCommands.tabsToSpaces(c, args["indentOnly"]!!.bool) }
        "spacesToTabs" -> { c -> ConvertCommands.spacesToTabs(c, args["indentOnly"]!!.bool) }
        else -> error("unknown command $name")
    }

    @Test fun commandsMatchMac() {
        val cases = Fixtures.load("commands.json")["cases"]!!.arr
        val m = Mismatches("commands")
        val trimmed = Mismatches("trimmed changes")
        val seen = HashSet<String>()
        for (case in cases) {
            val o = case.obj
            val name = o["command"]!!.str
            seen += name
            val input = o["input"]!!.str
            val got = Marked.apply(input, o["tab"]!!.int, o["spaces"]!!.bool, LineEnding.fromRaw(o["eol"]!!.str)!!,
                trimmedDiffers = { trimmed.check(false) { it } }, command = command(name, o["args"]!!.obj))
            trimmed.check(true) { "" }
            val want = o["output"]!!.strOrNull()
            m.check(got == want) { "$name ${o["args"]} ${input.debug()} tab ${o["tab"]} spaces ${o["spaces"]}\n   got  ${got.debug()}\n   want ${want.debug()}" }
        }
        m.assertNone()
        trimmed.assertNone()
        assertEquals("every command in the fixtures", 29, seen.size)
    }

    @Test fun rangesMatchMac() {
        val m = Mismatches("positions")
        for (entry in Fixtures.load("commands.json")["ranges"]!!.arr) {
            val o = entry.obj
            if (o.containsKey("input")) {
                val (text, selections) = Marked.parse(o["input"]!!.str)
                val ns = GapBuffer(text); val sel = selections[0]
                val word = LineCommands.selectWordOrLine(ns, sel); val lines = LineCommands.selectLines(ns, sel)
                val want = o["selectWordOrLine"]!!.arr.map { it.int }
                m.check(listOf(word.location, word.length) == want) { "selectWordOrLine ${o["input"]}: $word, want $want" }
                val wantLines = o["selectLines"]!!.arr.map { it.int }
                m.check(listOf(lines.location, lines.length) == wantLines) { "selectLines ${o["input"]}: $lines, want $wantLines" }
                val forward = LineCommands.blockBoundary(ns, sel.location, forward = true)
                m.check(forward == o["blockForward"]!!.int) { "blockForward ${o["input"]}: $forward" }
                val backward = LineCommands.blockBoundary(ns, sel.location, forward = false)
                m.check(backward == o["blockBackward"]!!.int) { "blockBackward ${o["input"]}: $backward" }
                checkBrace(m, ns, sel.location, o["brace"]!!, o["input"]!!.str)
            } else {
                checkBrace(m, o["text"]!!.str, o["caret"]!!.int, o["brace"]!!, o["text"]!!.str)
            }
        }
        m.assertNone()
    }

    private fun checkBrace(m: Mismatches, text: CharSequence, caret: Int, want: kotlinx.serialization.json.JsonElement, what: String) {
        val got = ConvertCommands.matchingBrace(text, caret)
        val ok = if (want.isNull) got == null else {
            val w = want.arr
            got != null && got.brace == w[0].int && got.match == w[1].intOrNull()
        }
        m.check(ok) { "matchingBrace $what at $caret: $got, want $want" }
    }

    @Test fun backslashesMatchMac() {
        val m = Mismatches("backslashes")
        for (entry in Fixtures.load("commands.json")["backslashes"]!!.arr) {
            val o = entry.obj
            val got = ConvertCommands.transformBackslashes(o["input"]!!.str)
            m.check(got == o["output"]!!.str) { "${o["input"]}: ${got.debug()}" }
        }
        m.assertNone()
    }
}
