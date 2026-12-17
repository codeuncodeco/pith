/// The curly-brace family: C, C++, Objective-C, JavaScript, TypeScript, JSON,
/// Java, C#, Kotlin, Swift, Go, Rust, Dart and PHP. Options switch on each
/// language's kinds of strings and markers.
struct CLikeLexer {
    var keywords: WordSet
    var types = WordSet("")
    var hasPreprocessor = false
    var hasTemplates = false      // JavaScript `template literals`, and regular expressions
    var hasSingleQuotes = true
    var stringKeys = false        // "key": value
    var rawBackticks = false      // Go: `raw strings` with no escapes, across lines
    var tripleQuotes = false      // """text blocks""" across lines
    var tripleSingleQuotes = false // Dart's '''…'''
    var verbatimStrings = false   // C#'s @"…" with "" for a quote, across lines
    var annotations = false       // @Override, @MainActor
    var charLiterals = false      // Rust: 'a' is a character, 'a alone a lifetime
    var hashAttributes = false    // Rust and PHP: #[…]
    var bangMacros = false        // Rust: println!
    var hashComments = false      // PHP: # comments
    var dollarVariables = false   // PHP: $name

    enum State {
        static let normal: LineState = 0, comment: LineState = 1, template: LineState = 2, double: LineState = 3, single: LineState = 4
        static let tripleDouble: LineState = 5, tripleSingle: LineState = 6, verbatim: LineState = 7
    }

    /// Words after which a slash starts a regular expression, not a division.
    private static let beforeRegex = WordSet("return typeof case in of delete void throw new do else yield await instanceof")

    func lex<S: TokenSink>(_ c: Units, _ range: Range<Int>, _ state: LineState, _ sink: inout S) -> LineState {
        var i = range.lowerBound
        let end = range.upperBound
        var state = state
        // The last thing seen, for telling a regular expression from a division.
        var operandBefore = false
        var sawCode = false

        while i < end {
            let start = i
            switch state {
            case State.comment:
                while i < end, !(c[i] == ch("*") && c.at(i + 1, end) == ch("/")) { i += 1 }
                if i < end { i += 2; state = State.normal }
                sink.token(start..<i, .comment)
                continue
            case State.template:
                while i < end, c[i] != ch("`") { i += c[i] == ch("\\") && !rawBackticks ? 2 : 1 }
                if i < end { i += 1; state = State.normal }
                i = min(i, end)
                sink.token(start..<i, .string)
                operandBefore = true
                continue
            case State.double, State.single:
                let s = c.skipString(i, end, quote: state == State.double ? ch("\"") : ch("'"))
                i = s.end
                if !s.escaped { state = State.normal }
                sink.token(start..<i, .string)
                operandBefore = true
                if s.escaped { return state }
                continue
            case State.tripleDouble, State.tripleSingle:
                let quote = state == State.tripleDouble ? ch("\"") : ch("'")
                while i < end, !(c[i] == quote && c.at(i + 1, end) == quote && c.at(i + 2, end) == quote) {
                    i += c[i] == ch("\\") ? 2 : 1
                }
                if i < end { i += 3; state = State.normal }
                i = min(i, end)
                sink.token(start..<i, .string)
                operandBefore = true
                continue
            case State.verbatim:
                while i < end {
                    if c[i] == ch("\"") {
                        if c.at(i + 1, end) == ch("\"") { i += 2; continue }
                        i += 1
                        state = State.normal
                        break
                    }
                    i += 1
                }
                sink.token(start..<i, .string)
                operandBefore = true
                continue
            default: break
            }

            let u = c[i]
            if u.isBlank || u.isNewline { i += 1; continue }
            defer { sawCode = true }

            if (u == ch("/") && c.at(i + 1, end) == ch("/")) || (u == ch("#") && hashComments && c.at(i + 1, end) != ch("[")) {
                i = end
                while i > start, c[i - 1].isNewline { i -= 1 }
                sink.token(start..<i, .comment)
                return State.normal
            }
            if u == ch("/"), c.at(i + 1, end) == ch("*") {
                state = State.comment
                sink.token(start..<i + 2, .comment)
                i += 2
            } else if u == ch("\""), tripleQuotes, c.at(i + 1, end) == u, c.at(i + 2, end) == u {
                sink.token(i..<i + 3, .string)
                i += 3
                state = State.tripleDouble
            } else if u == ch("'"), tripleSingleQuotes, c.at(i + 1, end) == u, c.at(i + 2, end) == u {
                sink.token(i..<i + 3, .string)
                i += 3
                state = State.tripleSingle
            } else if u == ch("@"), verbatimStrings, c.at(i + 1, end) == ch("\"") {
                sink.token(i..<i + 2, .string)
                i += 2
                state = State.verbatim
            } else if u == ch("'"), charLiterals {
                if let close = charLiteralEnd(c, i, end) {
                    sink.token(start..<close, .string)
                    i = close
                } else {
                    i = c.skipWord(i + 1, end)       // a lifetime such as 'a
                    sink.token(start..<i, .attribute)
                }
                operandBefore = true
            } else if u == ch("\"") || (u == ch("'") && hasSingleQuotes) {
                let s = c.skipString(i + 1, end, quote: u)
                i = s.end
                let isKey = stringKeys && s.closed && c.at(c.skipBlanks(i, end), end) == ch(":")
                sink.token(start..<i, isKey ? .property : .string)
                if s.escaped { return u == ch("\"") ? State.double : State.single }
                operandBefore = true
            } else if u == ch("`"), hasTemplates || rawBackticks {
                sink.token(i..<i + 1, .string)
                i += 1
                state = State.template
            } else if u == ch("/"), hasTemplates, !operandBefore, let close = regexEnd(c, i, end) {
                i = close
                sink.token(start..<i, .string)
                operandBefore = true
            } else if u.isDigit || (u == ch(".") && c.at(i + 1, end).isDigit) {
                i = c.skipNumber(i, end)
                sink.token(start..<i, .number)
                operandBefore = true
            } else if u == ch("$"), dollarVariables, c.at(i + 1, end).isWord {
                i = c.skipWord(i + 1, end)
                sink.token(start..<i, .property)
                operandBefore = true
            } else if u == ch("@"), annotations, c.at(i + 1, end).isWord {
                i = c.skipWord(i + 1, end)
                while c.at(i, end) == ch("."), c.at(i + 1, end).isWord { i = c.skipWord(i + 1, end) }
                sink.token(start..<i, .attribute)
            } else if u == ch("#"), hashAttributes, c.at(i + 1, end) == ch("[") || (c.at(i + 1, end) == ch("!") && c.at(i + 2, end) == ch("[")) {
                var depth = 0
                while i < end, !c[i].isNewline {
                    if c[i] == ch("[") { depth += 1 }
                    if c[i] == ch("]") { depth -= 1; if depth == 0 { i += 1; break } }
                    i += 1
                }
                sink.token(start..<i, .attribute)
            } else if u.isWord {
                i = c.skipWord(i, end)
                if bangMacros, c.at(i, end) == ch("!"), c.at(i + 1, end) != ch("=") {
                    i += 1
                    sink.token(start..<i, .preprocessor)
                } else if S.wantsTokens {
                    if keywords.contains(c, start..<i) { sink.token(start..<i, .keyword) }
                    else if types.contains(c, start..<i) { sink.token(start..<i, .type) }
                }
                operandBefore = !(hasTemplates && Self.beforeRegex.contains(c, start..<i))
            } else if u == ch("#"), hasPreprocessor, !sawCode {
                i = c.skipWord(c.skipBlanks(i + 1, end), end)
                sink.token(start..<i, .preprocessor)
                let angle = c.skipBlanks(i, end)
                if c.at(angle, end) == ch("<"), c.matches("include", at: i - 7, end),
                   let close = (angle..<end).first(where: { c[$0] == ch(">") }) {
                    sink.token(angle..<close + 1, .string)
                    i = close + 1
                }
            } else {
                operandBefore = u == ch(")") || u == ch("]") || u == ch("}")
                i += 1
            }
        }
        return state
    }

    private func regexEnd(_ c: Units, _ start: Int, _ end: Int) -> Int? {
        var i = start + 1
        var inClass = false
        while i < end, !c[i].isNewline {
            switch c[i] {
            case ch("\\"): i += 1
            case ch("["): inClass = true
            case ch("]"): inClass = false
            case ch("/") where !inClass: return c.skipWord(i + 1, end)
            default: break
            }
            i += 1
        }
        return nil
    }

    /// The end of a character literal such as 'a', '\n' or '\u{1F600}', or nil
    /// if the quote starts a lifetime instead.
    private func charLiteralEnd(_ c: Units, _ start: Int, _ end: Int) -> Int? {
        var i = start + 1
        guard i < end, !c[i].isNewline else { return nil }
        if c[i] == ch("\\") {
            i += 2
            while i < end, i < start + 12, c[i] != ch("'"), !c[i].isNewline { i += 1 }
        } else {
            i += (0xD800...0xDBFF).contains(c[i]) ? 2 : 1
        }
        return c.at(i, end) == ch("'") ? i + 1 : nil
    }
}

// Keyword lists started from Notepad2 4.2.25 (see NOTICE), brought up to date:
// Microsoft-only C++ extensions and unused JavaScript reserved words are gone,
// and everything added to the languages since 2011 is in.
extension CLikeLexer {
    static let c = CLikeLexer(
        keywords: WordSet("""
            alignas alignof asm auto break case catch class concept const const_cast consteval constexpr constinit \
            continue co_await co_return co_yield decltype default delete do dynamic_cast else enum explicit export \
            extern false final for friend goto if import inline module mutable namespace new noexcept nullptr operator \
            override private protected public register reinterpret_cast requires restrict return sizeof static \
            static_assert static_cast struct switch template this thread_local throw true try typedef typeid typename \
            typeof union using virtual volatile while _Alignas _Alignof _Atomic _Generic _Noreturn _Static_assert \
            nil YES NO self super
            """),
        types: WordSet("""
            bool char char8_t char16_t char32_t double float int long short signed unsigned void wchar_t size_t \
            ssize_t ptrdiff_t intptr_t uintptr_t int8_t int16_t int32_t int64_t uint8_t uint16_t uint32_t uint64_t \
            BOOL id instancetype SEL
            """),
        hasPreprocessor: true)

    private static let javascriptKeywords = WordSet("""
        abstract any as async await break case catch class const continue debugger declare default delete do else \
        enum export extends false finally for from function get if implements import in instanceof interface is \
        keyof let namespace new null of private protected public readonly return satisfies set static super switch \
        this throw true try type typeof undefined var void while with yield accessor infer override unique using
        """)

    static let javascript = CLikeLexer(keywords: javascriptKeywords, hasTemplates: true)

    static let typescript = CLikeLexer(
        keywords: javascriptKeywords,
        types: WordSet("string number boolean bigint symbol object never unknown Record Partial Readonly Promise Array"),
        hasTemplates: true, annotations: true)

    static let json = CLikeLexer(keywords: WordSet("true false null"), hasSingleQuotes: false, stringKeys: true)

    static let java = CLikeLexer(
        keywords: WordSet("""
            abstract assert break case catch class const continue default do else enum exports extends final finally \
            for goto if implements import instanceof interface module native new non-sealed open opens package permits \
            private protected provides public record requires return sealed static strictfp super switch synchronized \
            this throw throws to transient transitive try uses var when while with yield true false null \
            def in as trait
            """),
        types: WordSet("""
            boolean byte char double float int long short void String Object Integer Long Double Boolean Character \
            List Map Set Optional
            """),
        tripleQuotes: true, annotations: true)

    static let csharp = CLikeLexer(
        keywords: WordSet("""
            abstract add as async await base break case catch checked class const continue default delegate do else \
            enum event explicit extern false file finally fixed for foreach get global goto if implicit in init \
            interface internal is lock managed nameof namespace new not null operator or out override params partial \
            private protected public readonly record ref remove required return scoped sealed set sizeof stackalloc \
            static struct switch this throw true try typeof unchecked unsafe using value var virtual volatile when \
            where while with yield and
            """),
        types: WordSet("""
            bool byte char decimal double dynamic float int long nint nuint object sbyte short string uint ulong ushort \
            void Task List Dictionary
            """),
        hasPreprocessor: true, tripleQuotes: true, verbatimStrings: true)

    static let kotlin = CLikeLexer(
        keywords: WordSet("""
            abstract actual annotation as break by catch class companion const constructor continue crossinline data \
            delegate do dynamic else enum expect external false field final finally for fun get if import in infix init \
            inline inner interface internal is lateinit noinline null object open operator out override package private \
            protected public reified return sealed set super suspend tailrec this throw true try typealias typeof val \
            value var vararg when where while it
            """),
        types: WordSet("Any Boolean Byte Char Double Float Int Long Nothing Short String Unit Array List Map Set MutableList MutableMap"),
        tripleQuotes: true, annotations: true)

    static let swift = CLikeLexer(
        keywords: WordSet("""
            actor any as associatedtype async await borrowing break case catch class consume consuming continue \
            convenience default defer deinit didSet do dynamic else enum extension fallthrough false fileprivate final \
            for func get guard if import in indirect init inout internal is lazy let macro mutating nil nonisolated \
            nonmutating open operator optional override package precedencegroup private protocol public repeat \
            required rethrows return self Self sending set some static struct subscript super switch throw throws \
            true try typealias unowned var weak where while willSet
            """),
        types: WordSet("""
            Int Int8 Int16 Int32 Int64 UInt UInt8 UInt16 UInt32 UInt64 Double Float Bool String Character Array \
            Dictionary Set Optional Void Never Any AnyObject Result Error Data URL Date
            """),
        hasPreprocessor: true, tripleQuotes: true, annotations: true)

    static let go = CLikeLexer(
        keywords: WordSet("""
            break case chan const continue default defer else fallthrough for func go goto if import interface map \
            package range return select struct switch type var true false nil iota
            """),
        types: WordSet("""
            any bool byte comparable complex64 complex128 error float32 float64 int int8 int16 int32 int64 rune string \
            uint uint8 uint16 uint32 uint64 uintptr append cap clear close copy delete len make max min new panic \
            print println recover
            """),
        rawBackticks: true)

    static let rust = CLikeLexer(
        keywords: WordSet("""
            as async await break const continue crate dyn else enum extern false fn for if impl in let loop match mod \
            move mut pub ref return self Self static struct super trait true type union unsafe use where while yield
            """),
        types: WordSet("""
            bool char str u8 u16 u32 u64 u128 usize i8 i16 i32 i64 i128 isize f32 f64 String Vec Option Result Box \
            Some None Ok Err
            """),
        hasSingleQuotes: false, charLiterals: true, hashAttributes: true, bangMacros: true)

    static let dart = CLikeLexer(
        keywords: WordSet("""
            abstract as assert async await base break case catch class const continue covariant default deferred do \
            dynamic else enum export extends extension external factory false final finally for get hide if implements \
            import in interface is late library mixin new null of on operator part required rethrow return sealed set \
            show static super switch sync this throw true try typedef var void when while with yield
            """),
        types: WordSet("int double num bool String List Map Set Object Never Future Stream Iterable Function"),
        tripleQuotes: true, tripleSingleQuotes: true, annotations: true)

    static let php = CLikeLexer(
        keywords: WordSet("""
            abstract and array as break callable case catch class clone const continue declare default do echo else \
            elseif empty enddeclare endfor endforeach endif endswitch endwhile enum extends final finally fn for \
            foreach function global goto if implements include include_once instanceof insteadof interface isset list \
            match namespace new or print private protected public readonly require require_once return static switch \
            throw trait try unset use var while xor yield true false null self parent
            """, ignoreCase: true),
        types: WordSet("int float bool string object mixed void never iterable"),
        hashAttributes: true, hashComments: true, dollarVariables: true)
}
