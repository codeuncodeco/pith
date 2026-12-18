package com.codeuncode.pith.core.lexers

import com.codeuncode.pith.core.LineState
import com.codeuncode.pith.core.TokenKind
import com.codeuncode.pith.core.TokenSink
import com.codeuncode.pith.core.Units

/**
 * The curly-brace family: C, C++, Objective-C, JavaScript, TypeScript, JSON,
 * Java, C#, Kotlin, Swift, Go, Rust, Dart and PHP. Options switch on each
 * language's kinds of strings and markers.
 */
internal class CLikeLexer(
    val keywords: WordSet,
    val types: WordSet = WordSet(""),
    val hasPreprocessor: Boolean = false,
    val hasTemplates: Boolean = false,      // JavaScript `template literals`, and regular expressions
    val hasSingleQuotes: Boolean = true,
    val stringKeys: Boolean = false,        // "key": value
    val rawBackticks: Boolean = false,      // Go: `raw strings` with no escapes, across lines
    val tripleQuotes: Boolean = false,      // """text blocks""" across lines
    val tripleSingleQuotes: Boolean = false, // Dart's '''…'''
    val verbatimStrings: Boolean = false,   // C#'s @"…" with "" for a quote, across lines
    val annotations: Boolean = false,       // @Override, @MainActor
    val charLiterals: Boolean = false,      // Rust: 'a' is a character, 'a alone a lifetime
    val hashAttributes: Boolean = false,    // Rust and PHP: #[…]
    val bangMacros: Boolean = false,        // Rust: println!
    val hashComments: Boolean = false,      // PHP: # comments
    val dollarVariables: Boolean = false,   // PHP: $name
) {
    fun lex(c: Units, rangeStart: Int, rangeEnd: Int, initial: LineState, sink: TokenSink): LineState {
        var i = rangeStart
        val end = rangeEnd
        var state = initial
        val wantsTokens = sink.wantsTokens
        // The last thing seen, for telling a regular expression from a division.
        var operandBefore = false
        var sawCode = false

        while (i < end) {
            val start = i
            when (state) {
                COMMENT -> {
                    while (i < end && !(c[i] == '*'.code && c.at(i + 1, end) == '/'.code)) i++
                    if (i < end) { i += 2; state = NORMAL }
                    sink.token(start, i, TokenKind.COMMENT)
                    continue
                }
                TEMPLATE -> {
                    while (i < end && c[i] != '`'.code) i += if (c[i] == '\\'.code && !rawBackticks) 2 else 1
                    if (i < end) { i++; state = NORMAL }
                    i = minOf(i, end)
                    sink.token(start, i, TokenKind.STRING)
                    operandBefore = true
                    continue
                }
                DOUBLE, SINGLE -> {
                    i = c.skipString(i, end, if (state == DOUBLE) '"'.code else '\''.code)
                    val escaped = c.escaped
                    if (!escaped) state = NORMAL
                    sink.token(start, i, TokenKind.STRING)
                    operandBefore = true
                    if (escaped) return state
                    continue
                }
                TRIPLE_DOUBLE, TRIPLE_SINGLE -> {
                    val quote = if (state == TRIPLE_DOUBLE) '"'.code else '\''.code
                    while (i < end && !(c[i] == quote && c.at(i + 1, end) == quote && c.at(i + 2, end) == quote)) {
                        i += if (c[i] == '\\'.code) 2 else 1
                    }
                    if (i < end) { i += 3; state = NORMAL }
                    i = minOf(i, end)
                    sink.token(start, i, TokenKind.STRING)
                    operandBefore = true
                    continue
                }
                VERBATIM -> {
                    while (i < end) {
                        if (c[i] == '"'.code) {
                            if (c.at(i + 1, end) == '"'.code) { i += 2; continue }
                            i++
                            state = NORMAL
                            break
                        }
                        i++
                    }
                    sink.token(start, i, TokenKind.STRING)
                    operandBefore = true
                    continue
                }
                else -> {}
            }

            val u = c[i]
            if (u.isBlank || u.isNewline) { i++; continue }
            // Swift's `defer { sawCode = true }`: reads below see the value from before this token.
            val sawCodeBefore = sawCode
            sawCode = true

            if ((u == '/'.code && c.at(i + 1, end) == '/'.code) || (u == '#'.code && hashComments && c.at(i + 1, end) != '['.code)) {
                i = end
                while (i > start && c[i - 1].isNewline) i--
                sink.token(start, i, TokenKind.COMMENT)
                return NORMAL
            }
            if (u == '/'.code && c.at(i + 1, end) == '*'.code) {
                state = COMMENT
                sink.token(start, i + 2, TokenKind.COMMENT)
                i += 2
            } else if (u == '"'.code && tripleQuotes && c.at(i + 1, end) == u && c.at(i + 2, end) == u) {
                sink.token(i, i + 3, TokenKind.STRING)
                i += 3
                state = TRIPLE_DOUBLE
            } else if (u == '\''.code && tripleSingleQuotes && c.at(i + 1, end) == u && c.at(i + 2, end) == u) {
                sink.token(i, i + 3, TokenKind.STRING)
                i += 3
                state = TRIPLE_SINGLE
            } else if (u == '@'.code && verbatimStrings && c.at(i + 1, end) == '"'.code) {
                sink.token(i, i + 2, TokenKind.STRING)
                i += 2
                state = VERBATIM
            } else if (u == '\''.code && charLiterals) {
                val close = charLiteralEnd(c, i, end)
                if (close >= 0) {
                    sink.token(start, close, TokenKind.STRING)
                    i = close
                } else {
                    i = c.skipWord(i + 1, end)       // a lifetime such as 'a
                    sink.token(start, i, TokenKind.ATTRIBUTE)
                }
                operandBefore = true
            } else if (u == '"'.code || (u == '\''.code && hasSingleQuotes)) {
                i = c.skipString(i + 1, end, u)
                val escaped = c.escaped
                val isKey = stringKeys && c.closed && c.at(c.skipBlanks(i, end), end) == ':'.code
                sink.token(start, i, if (isKey) TokenKind.PROPERTY else TokenKind.STRING)
                if (escaped) return if (u == '"'.code) DOUBLE else SINGLE
                operandBefore = true
            } else if (u == '`'.code && (hasTemplates || rawBackticks)) {
                sink.token(i, i + 1, TokenKind.STRING)
                i++
                state = TEMPLATE
            } else if (u == '/'.code && hasTemplates && !operandBefore && regexEnd(c, i, end) >= 0) {
                i = regexEnd(c, i, end)
                sink.token(start, i, TokenKind.STRING)
                operandBefore = true
            } else if (u.isDigit || (u == '.'.code && c.at(i + 1, end).isDigit)) {
                i = c.skipNumber(i, end)
                sink.token(start, i, TokenKind.NUMBER)
                operandBefore = true
            } else if (u == '$'.code && dollarVariables && c.at(i + 1, end).isWord) {
                i = c.skipWord(i + 1, end)
                sink.token(start, i, TokenKind.PROPERTY)
                operandBefore = true
            } else if (u == '@'.code && annotations && c.at(i + 1, end).isWord) {
                i = c.skipWord(i + 1, end)
                while (c.at(i, end) == '.'.code && c.at(i + 1, end).isWord) i = c.skipWord(i + 1, end)
                sink.token(start, i, TokenKind.ATTRIBUTE)
            } else if (u == '#'.code && hashAttributes &&
                (c.at(i + 1, end) == '['.code || (c.at(i + 1, end) == '!'.code && c.at(i + 2, end) == '['.code))) {
                var depth = 0
                while (i < end && !c[i].isNewline) {
                    if (c[i] == '['.code) depth++
                    if (c[i] == ']'.code) { depth--; if (depth == 0) { i++; break } }
                    i++
                }
                sink.token(start, i, TokenKind.ATTRIBUTE)
            } else if (u.isWord) {
                i = c.skipWord(i, end)
                if (bangMacros && c.at(i, end) == '!'.code && c.at(i + 1, end) != '='.code) {
                    i++
                    sink.token(start, i, TokenKind.PREPROCESSOR)
                } else if (wantsTokens) {
                    if (keywords.contains(c, start, i)) sink.token(start, i, TokenKind.KEYWORD)
                    else if (types.contains(c, start, i)) sink.token(start, i, TokenKind.TYPE)
                }
                operandBefore = !(hasTemplates && beforeRegex.contains(c, start, i))
            } else if (u == '#'.code && hasPreprocessor && !sawCodeBefore) {
                i = c.skipWord(c.skipBlanks(i + 1, end), end)
                sink.token(start, i, TokenKind.PREPROCESSOR)
                val angle = c.skipBlanks(i, end)
                if (c.at(angle, end) == '<'.code && c.matches("include", i - 7, end)) {
                    var close = angle
                    while (close < end && c[close] != '>'.code) close++
                    if (close < end) {
                        sink.token(angle, close + 1, TokenKind.STRING)
                        i = close + 1
                    }
                }
            } else {
                operandBefore = u == ')'.code || u == ']'.code || u == '}'.code
                i++
            }
        }
        return state
    }

    /** The end of the regular expression starting at [start], or -1. */
    private fun regexEnd(c: Units, start: Int, end: Int): Int {
        var i = start + 1
        var inClass = false
        while (i < end && !c[i].isNewline) {
            when (c[i]) {
                '\\'.code -> i++
                '['.code -> inClass = true
                ']'.code -> inClass = false
                '/'.code -> if (!inClass) return c.skipWord(i + 1, end)
            }
            i++
        }
        return -1
    }

    /**
     * The end of a character literal such as 'a', '\n' or '\u{1F600}', or -1
     * if the quote starts a lifetime instead.
     */
    private fun charLiteralEnd(c: Units, start: Int, end: Int): Int {
        var i = start + 1
        if (i >= end || c[i].isNewline) return -1
        if (c[i] == '\\'.code) {
            i += 2
            while (i < end && i < start + 12 && c[i] != '\''.code && !c[i].isNewline) i++
        } else {
            i += if (c[i] in 0xD800..0xDBFF) 2 else 1
        }
        return if (c.at(i, end) == '\''.code) i + 1 else -1
    }

    // Keyword lists started from Notepad2 4.2.25 (see NOTICE), brought up to date:
    // Microsoft-only C++ extensions and unused JavaScript reserved words are gone,
    // and everything added to the languages since 2011 is in.
    companion object {
        const val NORMAL: LineState = 0
        const val COMMENT: LineState = 1
        const val TEMPLATE: LineState = 2
        const val DOUBLE: LineState = 3
        const val SINGLE: LineState = 4
        const val TRIPLE_DOUBLE: LineState = 5
        const val TRIPLE_SINGLE: LineState = 6
        const val VERBATIM: LineState = 7

        /** Words after which a slash starts a regular expression, not a division. */
        private val beforeRegex = WordSet("return typeof case in of delete void throw new do else yield await instanceof")

        val c = CLikeLexer(
            keywords = WordSet(
                "alignas alignof asm auto break case catch class concept const const_cast consteval constexpr constinit " +
                    "continue co_await co_return co_yield decltype default delete do dynamic_cast else enum explicit export " +
                    "extern false final for friend goto if import inline module mutable namespace new noexcept nullptr operator " +
                    "override private protected public register reinterpret_cast requires restrict return sizeof static " +
                    "static_assert static_cast struct switch template this thread_local throw true try typedef typeid typename " +
                    "typeof union using virtual volatile while _Alignas _Alignof _Atomic _Generic _Noreturn _Static_assert " +
                    "nil YES NO self super"
            ),
            types = WordSet(
                "bool char char8_t char16_t char32_t double float int long short signed unsigned void wchar_t size_t " +
                    "ssize_t ptrdiff_t intptr_t uintptr_t int8_t int16_t int32_t int64_t uint8_t uint16_t uint32_t uint64_t " +
                    "BOOL id instancetype SEL"
            ),
            hasPreprocessor = true,
        )

        private val javascriptKeywords = WordSet(
            "abstract any as async await break case catch class const continue debugger declare default delete do else " +
                "enum export extends false finally for from function get if implements import in instanceof interface is " +
                "keyof let namespace new null of private protected public readonly return satisfies set static super switch " +
                "this throw true try type typeof undefined var void while with yield accessor infer override unique using"
        )

        val javascript = CLikeLexer(keywords = javascriptKeywords, hasTemplates = true)

        val typescript = CLikeLexer(
            keywords = javascriptKeywords,
            types = WordSet("string number boolean bigint symbol object never unknown Record Partial Readonly Promise Array"),
            hasTemplates = true, annotations = true,
        )

        val json = CLikeLexer(keywords = WordSet("true false null"), hasSingleQuotes = false, stringKeys = true)

        val java = CLikeLexer(
            keywords = WordSet(
                "abstract assert break case catch class const continue default do else enum exports extends final finally " +
                    "for goto if implements import instanceof interface module native new non-sealed open opens package permits " +
                    "private protected provides public record requires return sealed static strictfp super switch synchronized " +
                    "this throw throws to transient transitive try uses var when while with yield true false null " +
                    "def in as trait"
            ),
            types = WordSet(
                "boolean byte char double float int long short void String Object Integer Long Double Boolean Character " +
                    "List Map Set Optional"
            ),
            tripleQuotes = true, annotations = true,
        )

        val csharp = CLikeLexer(
            keywords = WordSet(
                "abstract add as async await base break case catch checked class const continue default delegate do else " +
                    "enum event explicit extern false file finally fixed for foreach get global goto if implicit in init " +
                    "interface internal is lock managed nameof namespace new not null operator or out override params partial " +
                    "private protected public readonly record ref remove required return scoped sealed set sizeof stackalloc " +
                    "static struct switch this throw true try typeof unchecked unsafe using value var virtual volatile when " +
                    "where while with yield and"
            ),
            types = WordSet(
                "bool byte char decimal double dynamic float int long nint nuint object sbyte short string uint ulong ushort " +
                    "void Task List Dictionary"
            ),
            hasPreprocessor = true, tripleQuotes = true, verbatimStrings = true,
        )

        val kotlin = CLikeLexer(
            keywords = WordSet(
                "abstract actual annotation as break by catch class companion const constructor continue crossinline data " +
                    "delegate do dynamic else enum expect external false field final finally for fun get if import in infix init " +
                    "inline inner interface internal is lateinit noinline null object open operator out override package private " +
                    "protected public reified return sealed set super suspend tailrec this throw true try typealias typeof val " +
                    "value var vararg when where while it"
            ),
            types = WordSet("Any Boolean Byte Char Double Float Int Long Nothing Short String Unit Array List Map Set MutableList MutableMap"),
            tripleQuotes = true, annotations = true,
        )

        val swift = CLikeLexer(
            keywords = WordSet(
                "actor any as associatedtype async await borrowing break case catch class consume consuming continue " +
                    "convenience default defer deinit didSet do dynamic else enum extension fallthrough false fileprivate final " +
                    "for func get guard if import in indirect init inout internal is lazy let macro mutating nil nonisolated " +
                    "nonmutating open operator optional override package precedencegroup private protocol public repeat " +
                    "required rethrows return self Self sending set some static struct subscript super switch throw throws " +
                    "true try typealias unowned var weak where while willSet"
            ),
            types = WordSet(
                "Int Int8 Int16 Int32 Int64 UInt UInt8 UInt16 UInt32 UInt64 Double Float Bool String Character Array " +
                    "Dictionary Set Optional Void Never Any AnyObject Result Error Data URL Date"
            ),
            hasPreprocessor = true, tripleQuotes = true, annotations = true,
        )

        val go = CLikeLexer(
            keywords = WordSet(
                "break case chan const continue default defer else fallthrough for func go goto if import interface map " +
                    "package range return select struct switch type var true false nil iota"
            ),
            types = WordSet(
                "any bool byte comparable complex64 complex128 error float32 float64 int int8 int16 int32 int64 rune string " +
                    "uint uint8 uint16 uint32 uint64 uintptr append cap clear close copy delete len make max min new panic " +
                    "print println recover"
            ),
            rawBackticks = true,
        )

        val rust = CLikeLexer(
            keywords = WordSet(
                "as async await break const continue crate dyn else enum extern false fn for if impl in let loop match mod " +
                    "move mut pub ref return self Self static struct super trait true type union unsafe use where while yield"
            ),
            types = WordSet(
                "bool char str u8 u16 u32 u64 u128 usize i8 i16 i32 i64 i128 isize f32 f64 String Vec Option Result Box " +
                    "Some None Ok Err"
            ),
            hasSingleQuotes = false, charLiterals = true, hashAttributes = true, bangMacros = true,
        )

        val dart = CLikeLexer(
            keywords = WordSet(
                "abstract as assert async await base break case catch class const continue covariant default deferred do " +
                    "dynamic else enum export extends extension external factory false final finally for get hide if implements " +
                    "import in interface is late library mixin new null of on operator part required rethrow return sealed set " +
                    "show static super switch sync this throw true try typedef var void when while with yield"
            ),
            types = WordSet("int double num bool String List Map Set Object Never Future Stream Iterable Function"),
            tripleQuotes = true, tripleSingleQuotes = true, annotations = true,
        )

        val php = CLikeLexer(
            keywords = WordSet(
                "abstract and array as break callable case catch class clone const continue declare default do echo else " +
                    "elseif empty enddeclare endfor endforeach endif endswitch endwhile enum extends final finally fn for " +
                    "foreach function global goto if implements include include_once instanceof insteadof interface isset list " +
                    "match namespace new or print private protected public readonly require require_once return static switch " +
                    "throw trait try unset use var while xor yield true false null self parent",
                ignoreCase = true,
            ),
            types = WordSet("int float bool string object mixed void never iterable"),
            hashAttributes = true, hashComments = true, dollarVariables = true,
        )
    }
}
