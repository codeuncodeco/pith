/// C, C++, JavaScript and JSON.
struct CLikeLexer {
    var keywords: WordSet
    var types = WordSet("")
    var hasPreprocessor = false
    var hasTemplates = false      // `template literals`, and regular expressions
    var hasSingleQuotes = true
    var stringKeys = false        // "key": value

    private enum State { static let normal: LineState = 0, comment: LineState = 1, template: LineState = 2, double: LineState = 3, single: LineState = 4 }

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
                while i < end, c[i] != ch("`") { i += c[i] == ch("\\") ? 2 : 1 }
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
            default: break
            }

            let u = c[i]
            if u.isBlank || u.isNewline { i += 1; continue }
            defer { sawCode = true }

            if u == ch("/"), c.at(i + 1, end) == ch("/") {
                i = end
                while i > start, c[i - 1].isNewline { i -= 1 }
                sink.token(start..<i, .comment)
                return State.normal
            }
            if u == ch("/"), c.at(i + 1, end) == ch("*") {
                state = State.comment
                sink.token(start..<i + 2, .comment)
                i += 2
            } else if u == ch("\"") || (u == ch("'") && hasSingleQuotes) {
                let s = c.skipString(i + 1, end, quote: u)
                i = s.end
                let isKey = stringKeys && s.closed && c.at(c.skipBlanks(i, end), end) == ch(":")
                sink.token(start..<i, isKey ? .property : .string)
                if s.escaped { return u == ch("\"") ? State.double : State.single }
                operandBefore = true
            } else if u == ch("`"), hasTemplates {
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
            } else if u.isWord {
                i = c.skipWord(i, end)
                if S.wantsTokens {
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

    static let javascript = CLikeLexer(
        keywords: WordSet("""
            abstract any as async await break case catch class const continue debugger declare default delete do else \
            enum export extends false finally for from function get if implements import in instanceof interface is \
            keyof let namespace new null of private protected public readonly return satisfies set static super switch \
            this throw true try type typeof undefined var void while with yield
            """),
        hasTemplates: true)

    static let json = CLikeLexer(keywords: WordSet("true false null"), hasSingleQuotes: false, stringKeys: true)
}
