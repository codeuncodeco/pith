package com.codeuncode.pith.core.lexers

import com.codeuncode.pith.core.LineState
import com.codeuncode.pith.core.TokenKind
import com.codeuncode.pith.core.TokenSink
import com.codeuncode.pith.core.Units

/**
 * Shell, Ruby, Perl, Lua, SQL, PowerShell, batch files, makefiles,
 * Dockerfiles, Terraform and Apache config: languages that differ mostly in
 * their comments, quotes and variables, so one lexer reads a table of them.
 */
internal class ScriptLexer(
    val keywords: WordSet,
    val builtins: WordSet = WordSet(""),
    val lineComments: Array<String> = arrayOf("#"),
    /** `#` and `--` only start comments at the start of a word, so `a#b` isn't one. */
    val commentAfterWord: Boolean = false,
    /** Comments only at the start of a line, as in batch files and Dockerfiles. */
    val commentAtLineStart: Boolean = false,
    val blockOpen: String? = null,
    val blockClose: String? = null,
    /** Ruby's =begin and Perl's =pod blocks, which start and end at the margin. */
    val marginOpen: String? = null,
    val marginClose: String? = null,
    val quotes: Array<Quote> = arrayOf(Quote('"'.code), Quote('\''.code, escape = -1)),
    /** Characters that start a variable: `$name`, `${name}`, `@name`. */
    val sigils: IntArray = intArrayOf('$'.code),
    val percentVariables: Boolean = false,   // batch: %name% and %%i
    val longBrackets: Boolean = false,       // Lua: [[ … ]]
    val rubySymbols: Boolean = false,        // :name
    val firstWordIsKeyword: Boolean = false, // Dockerfile instructions, Apache directives
    val sectionTags: Boolean = false,        // Apache: <Directory …>
    val labels: Boolean = false,             // batch: :label
    val makeTargets: Boolean = false,        // make: target: prerequisites
    val keysBeforeEquals: Boolean = false,   // Terraform: name = value
) {
    class Quote(
        val mark: Int,
        val kind: TokenKind = TokenKind.STRING,
        /** The escape character, or -1 for none. */
        val escape: Int = '\\'.code,
        /** Two marks in a row stand for one, as in SQL's 'it''s'. */
        val doubled: Boolean = false,
        val multiLine: Boolean = true,
    )

    fun lex(c: Units, rangeStart: Int, rangeEnd: Int, initial: LineState, sink: TokenSink): LineState {
        var i = rangeStart
        var end = rangeEnd
        while (end > i && c[end - 1].isNewline) end--
        var state = initial
        val lineStart = c.skipBlanks(i, end)
        val wantsTokens = sink.wantsTokens

        // Blocks that open and close at the left margin.
        if (marginOpen != null && marginClose != null) {
            if (state == MARGIN) {
                if (c.matches(marginClose, rangeStart, end)) state = 0
                sink.token(rangeStart, end, TokenKind.COMMENT)
                return state
            }
            if (state == 0 && c.matches(marginOpen, rangeStart, end)) {
                sink.token(rangeStart, end, TokenKind.COMMENT)
                return MARGIN
            }
        }

        var atLineStart = true
        var firstWord = true
        while (i < end) {
            val start = i
            if (state == BLOCK && blockOpen != null && blockClose != null) {
                val close = find(blockClose, c, i, end)
                if (close >= 0) { i = close + blockClose.length; state = 0 } else i = end
                sink.token(start, i, TokenKind.COMMENT)
                continue
            }
            if (state == LONG) {
                val close = find("]]", c, i, end)
                if (close >= 0) { i = close + 2; state = 0 } else i = end
                sink.token(start, i, TokenKind.STRING)
                continue
            }
            if (state >= QUOTE) {
                val quote = quotes[state - QUOTE]
                i = closeQuote(quote, c, i, end)
                sink.token(start, i, quote.kind)
                state = if (c.closed || !quote.multiLine) 0 else state
                continue
            }

            val u = c[i]
            if (u.isBlank) { i++; continue }
            // Swift's `defer { atLineStart = false }`: reads below see the value from before.
            val atLine = atLineStart
            atLineStart = false

            if (commentStarts(c, i, end, i == lineStart)) {
                if (blockOpen != null && c.matches(blockOpen, i, end)) {
                    // Lua's --[[ is a line comment's start too, so test the block first.
                    sink.token(i, i + blockOpen.length, TokenKind.COMMENT)
                    i += blockOpen.length
                    state = BLOCK
                    continue
                }
                sink.token(i, end, TokenKind.COMMENT)
                return 0
            }
            if (blockOpen != null && c.matches(blockOpen, i, end)) {
                sink.token(i, i + blockOpen.length, TokenKind.COMMENT)
                i += blockOpen.length
                state = BLOCK
                continue
            }
            if (longBrackets && u == '['.code && c.at(i + 1, end) == '['.code) {
                sink.token(i, i + 2, TokenKind.STRING)
                i += 2
                state = LONG
                continue
            }
            val n = quoteIndex(u)
            if (n >= 0) {
                val quote = quotes[n]
                i = closeQuote(quote, c, i + 1, end)
                sink.token(start, i, quote.kind)
                if (!c.closed && quote.multiLine) state = QUOTE + n
                firstWord = false
                continue
            }
            if (sectionTags && u == '<'.code && atLine) {
                var close = i
                while (close < end && c[close] != '>'.code) close++
                i = if (close < end) close + 1 else end
                sink.token(start, i, TokenKind.TAG)
                continue
            }
            if (labels && u == ':'.code && atLine && c.at(i + 1, end).isWord) {
                sink.token(i, end, TokenKind.TAG)
                return 0
            }
            if (u in sigils) {
                val stop = variableEnd(c, i, end)
                if (stop >= 0) {
                    sink.token(start, stop, TokenKind.PROPERTY)
                    i = stop
                    firstWord = false
                    continue
                }
            }
            if (percentVariables && u == '%'.code) {
                if (c.at(i + 1, end) == '%'.code && c.at(i + 2, end).isWord) {
                    i += 3
                    sink.token(start, i, TokenKind.PROPERTY)
                    continue
                }
                var close = i + 1
                while (close < end && c[close] != '%'.code && !c[close].isBlank) close++
                if (close < end && c[close] == '%'.code && close > i + 1) {
                    i = close + 1
                    sink.token(start, i, TokenKind.PROPERTY)
                    continue
                }
            }
            if (rubySymbols && u == ':'.code && (c.at(i + 1, end).isLetter || c.at(i + 1, end) == '_'.code) &&
                (i == rangeStart || !(c[i - 1].isWord || c[i - 1] == ':'.code))) {
                i = c.skipWord(i + 1, end)
                sink.token(start, i, TokenKind.ATTRIBUTE)
                continue
            }
            if (u.isDigit && (i == rangeStart || !c[i - 1].isWord)) {
                i = c.skipNumber(i, end)
                sink.token(start, i, TokenKind.NUMBER)
                firstWord = false
                continue
            }
            if (u.isWord) {
                i = c.skipWord(i, end)
                while ((u.isLetter || u == '_'.code) && i < end && c[i] == '-'.code && c.at(i + 1, end).isWord) i = c.skipWord(i + 1, end)
                if (firstWord && firstWordIsKeyword) {
                    sink.token(start, i, TokenKind.KEYWORD)
                } else if (makeTargets && atLine && isTarget(c, i, end)) {
                    var colon = i
                    while (c[colon] != ':'.code) colon++
                    sink.token(start, colon, TokenKind.TAG)
                    i = colon
                } else if (keysBeforeEquals && c.at(c.skipBlanks(i, end), end) == '='.code &&
                    c.at(c.skipBlanks(i, end) + 1, end) != '='.code) {
                    sink.token(start, i, TokenKind.PROPERTY)
                } else if (wantsTokens) {
                    if (keywords.contains(c, start, i)) sink.token(start, i, TokenKind.KEYWORD)
                    else if (builtins.contains(c, start, i)) sink.token(start, i, TokenKind.TYPE)
                }
                firstWord = false
                continue
            }
            if (makeTargets && atLine && isTarget(c, i, end)) {
                var colon = i
                while (c[colon] != ':'.code) colon++
                sink.token(start, colon, TokenKind.TAG)
                i = colon
                continue
            }
            i++
        }
        return state
    }

    private fun quoteIndex(u: Int): Int {
        for (n in quotes.indices) if (quotes[n].mark == u) return n
        return -1
    }

    private fun commentStarts(c: Units, i: Int, end: Int, lineStart: Boolean): Boolean {
        if (commentAtLineStart && !lineStart) return false
        if (commentAfterWord && i > 0 && !(c[i - 1].isBlank || c[i - 1] == ';'.code || c[i - 1] == '('.code)) return false
        for (marker in lineComments) {
            if (!c.matches(marker, i, end)) continue
            // A word marker such as rem must be followed by a space or the line's end.
            val after = i + marker.length
            if (marker[0].code.isLetter && after < end && c[after].isWord) continue
            return true
        }
        return false
    }

    /** Returns the end, and sets [Units.closed]. */
    private fun closeQuote(quote: Quote, c: Units, start: Int, end: Int): Int {
        var i = start
        while (i < end) {
            val u = c[i]
            if (quote.escape >= 0 && u == quote.escape) { i += 2; continue }
            if (u == quote.mark) {
                if (quote.doubled && c.at(i + 1, end) == quote.mark) { i += 2; continue }
                c.closed = true
                return i + 1
            }
            i++
        }
        c.closed = false
        return end
    }

    /** `$name`, `${…}`, `$(…)` in make, and one-character specials such as `$@` and `$1`. Otherwise -1. */
    private fun variableEnd(c: Units, i: Int, end: Int): Int {
        val next = c.at(i + 1, end)
        if (next == '{'.code || (makeTargets && next == '('.code)) {
            val close = if (next == '{'.code) '}'.code else ')'.code
            var k = i + 2
            while (k < end && c[k] != close) k++
            return if (k < end) k + 1 else end
        }
        if (next.isWord) return c.skipWord(i + 1, end)
        if (c[i] == '$'.code && (next == '@'.code || next == '#'.code || next == '?'.code || next == '*'.code || next == '!'.code ||
                next == '$'.code || next == '<'.code || next == '^'.code || next == '_'.code)) return i + 2
        return -1
    }

    /** `name other: deps` at the start of a line, but not `name := value`. */
    private fun isTarget(c: Units, i: Int, end: Int): Boolean {
        var k = i
        while (k < end) {
            val u = c[k]
            if (u == ':'.code) return c.at(k + 1, end) != '='.code
            if (u == '='.code || u == '#'.code) return false
            k++
        }
        return false
    }

    private fun find(text: String, c: Units, start: Int, end: Int): Int {
        val first = text[0].code
        var i = start
        while (i < end) {
            if (c[i] == first && c.matches(text, i, end)) return i
            i++
        }
        return -1
    }

    companion object {
        // States: 0 normal; 1 block comment; 2 margin block; 3 long bracket; 16 + n inside quotes[n].
        private const val BLOCK: LineState = 1
        private const val MARGIN: LineState = 2
        private const val LONG: LineState = 3
        private const val QUOTE: LineState = 16

        private fun q(mark: Char, kind: TokenKind = TokenKind.STRING, escape: Int = '\\'.code, doubled: Boolean = false, multiLine: Boolean = true) =
            Quote(mark.code, kind, escape, doubled, multiLine)

        val shell = ScriptLexer(
            keywords = WordSet(
                "if then else elif fi for while until do done case esac in function select time return local export " +
                    "declare readonly typeset unset shift break continue exit source alias trap eval exec set"
            ),
            builtins = WordSet(
                "echo printf cd pwd read test true false let wait kill jobs bg fg umask getopts command builtin type " +
                    "hash ulimit mkdir rm cp mv ls cat grep sed awk find xargs sort uniq head tail chmod chown curl git"
            ),
            commentAfterWord = true,
            quotes = arrayOf(q('"'), q('\'', escape = -1), q('`')),
        )

        val ruby = ScriptLexer(
            keywords = WordSet(
                "alias and begin break case class def defined? do else elsif end ensure false for if in module next nil " +
                    "not or redo rescue retry return self super then true undef unless until when while yield __method__ " +
                    "require require_relative attr_reader attr_writer attr_accessor include extend private protected public " +
                    "raise lambda proc loop puts"
            ),
            builtins = WordSet("Array Hash String Integer Float Symbol Proc Struct Comparable Enumerable Kernel Object"),
            marginOpen = "=begin", marginClose = "=end",
            quotes = arrayOf(q('"'), q('\''), q('`')),
            sigils = intArrayOf('$'.code, '@'.code),
            rubySymbols = true,
        )

        val perl = ScriptLexer(
            keywords = WordSet(
                "my our local sub if elsif else unless while until for foreach do last next redo return use no require " +
                    "package BEGIN END and or not eq ne lt gt le ge cmp undef defined wantarray die eval print printf say " +
                    "open close chomp split join push pop shift unshift keys values each exists delete map grep sort reverse"
            ),
            marginOpen = "=", marginClose = "=cut",
            quotes = arrayOf(q('"'), q('\''), q('`')),
            sigils = intArrayOf('$'.code, '@'.code),
        )

        val lua = ScriptLexer(
            keywords = WordSet("and break do else elseif end false for function goto if in local nil not or repeat return then true until while"),
            builtins = WordSet(
                "assert error ipairs next pairs pcall print rawequal rawget rawlen rawset require select setmetatable " +
                    "getmetatable tonumber tostring type xpcall string table math io os coroutine utf8 self"
            ),
            lineComments = arrayOf("--"),
            blockOpen = "--[[", blockClose = "]]",
            quotes = arrayOf(q('"', multiLine = false), q('\'', multiLine = false)),
            sigils = intArrayOf(),
            longBrackets = true,
        )

        val sql = ScriptLexer(
            keywords = WordSet(
                "add all alter and any as asc begin between by case cascade check column commit constraint create cross " +
                    "database default delete desc distinct drop else end exists explain foreign from full grant group having " +
                    "if in index inner insert intersect into is join key left like limit merge natural not null offset on or " +
                    "order outer over partition primary procedure references replace returning revoke right rollback select " +
                    "set table then to transaction trigger truncate union unique update using values view when where window " +
                    "with true false function returns language declare",
                ignoreCase = true,
            ),
            builtins = WordSet(
                "bigint binary bit blob boolean char date datetime decimal double float int integer interval json jsonb " +
                    "money nchar numeric nvarchar real serial smallint text time timestamp tinyint uuid varchar count sum avg " +
                    "min max coalesce nullif cast now",
                ignoreCase = true,
            ),
            lineComments = arrayOf("--"),
            blockOpen = "/*", blockClose = "*/",
            quotes = arrayOf(
                q('\'', escape = -1, doubled = true), q('"', kind = TokenKind.PROPERTY, escape = -1, doubled = true),
                q('`', kind = TokenKind.PROPERTY, escape = -1, multiLine = false),
            ),
            sigils = intArrayOf('@'.code),
        )

        val powershell = ScriptLexer(
            keywords = WordSet(
                "begin break catch class continue data define do dynamicparam else elseif end enum exit filter finally " +
                    "for foreach from function hidden if in param process return static switch throw trap try until using " +
                    "var while",
                ignoreCase = true,
            ),
            builtins = WordSet("Write-Host Write-Output Get-Item Set-Item Get-ChildItem Get-Content Set-Content", ignoreCase = true),
            commentAfterWord = true,
            blockOpen = "<#", blockClose = "#>",
            quotes = arrayOf(q('"', escape = '`'.code, doubled = true), q('\'', escape = -1, doubled = true)),
        )

        val batch = ScriptLexer(
            keywords = WordSet(
                "if else for in do goto call exit set setlocal endlocal echo off on not exist defined errorlevel equ neq " +
                    "lss leq gtr geq shift pause cls cd chdir md mkdir rd rmdir del erase copy move ren rename type start " +
                    "pushd popd title color choice timeout",
                ignoreCase = true,
            ),
            lineComments = arrayOf("rem", "::", "@rem"),
            commentAtLineStart = true,
            quotes = arrayOf(q('"', escape = -1, multiLine = false)),
            sigils = intArrayOf('!'.code),
            percentVariables = true,
            labels = true,
        )

        val makefile = ScriptLexer(
            keywords = WordSet(
                "ifeq ifneq ifdef ifndef else endif include -include sinclude define endef export unexport override " +
                    "private vpath .PHONY .DEFAULT .SUFFIXES"
            ),
            builtins = WordSet(
                "subst patsubst strip findstring filter filter-out sort word wordlist words firstword lastword dir notdir " +
                    "suffix basename addsuffix addprefix join wildcard realpath abspath if or and foreach call value eval " +
                    "origin flavor shell error warning info"
            ),
            makeTargets = true,
        )

        val dockerfile = ScriptLexer(
            keywords = WordSet("as", ignoreCase = true),
            commentAtLineStart = true,
            firstWordIsKeyword = true,
        )

        val terraform = ScriptLexer(
            keywords = WordSet(
                "resource data variable output module provider locals terraform for in if true false null each count " +
                    "for_each dynamic content lifecycle depends_on import moved removed check"
            ),
            builtins = WordSet("string number bool list map set object any tuple"),
            lineComments = arrayOf("#", "//"),
            blockOpen = "/*", blockClose = "*/",
            quotes = arrayOf(q('"', multiLine = false)),
            sigils = intArrayOf(),
            keysBeforeEquals = true,
        )

        val apache = ScriptLexer(
            keywords = WordSet(""),
            commentAtLineStart = true,
            quotes = arrayOf(q('"', multiLine = false)),
            sigils = intArrayOf('$'.code, '%'.code),
            firstWordIsKeyword = true,
            sectionTags = true,
        )
    }
}
