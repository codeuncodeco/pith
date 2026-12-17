/// Shell, Ruby, Perl, Lua, SQL, PowerShell, batch files, makefiles,
/// Dockerfiles, Terraform and Apache config: languages that differ mostly in
/// their comments, quotes and variables, so one lexer reads a table of them.
struct ScriptLexer {
    struct Quote {
        var mark: UInt16
        var kind = TokenKind.string
        var escape: UInt16? = ch("\\")
        /// Two marks in a row stand for one, as in SQL's 'it''s'.
        var doubled = false
        var multiLine = true
    }

    var keywords: WordSet
    var builtins = WordSet("")
    var lineComments: [StaticString] = ["#"]
    /// `#` and `--` only start comments at the start of a word, so `a#b` isn't one.
    var commentAfterWord = false
    /// Comments only at the start of a line, as in batch files and Dockerfiles.
    var commentAtLineStart = false
    var blockComment: (open: StaticString, close: StaticString)? = nil
    /// Ruby's =begin and Perl's =pod blocks, which start and end at the margin.
    var marginBlock: (open: StaticString, close: StaticString)? = nil
    var quotes: [Quote] = [Quote(mark: ch("\"")), Quote(mark: ch("'"), escape: nil)]
    /// Characters that start a variable: `$name`, `${name}`, `@name`.
    var sigils: [UInt16] = [ch("$")]
    var percentVariables = false   // batch: %name% and %%i
    var longBrackets = false       // Lua: [[ … ]]
    var rubySymbols = false        // :name
    var firstWordIsKeyword = false // Dockerfile instructions, Apache directives
    var sectionTags = false        // Apache: <Directory …>
    var labels = false             // batch: :label
    var makeTargets = false        // make: target: prerequisites
    var keysBeforeEquals = false   // Terraform: name = value

    // States: 0 normal; 1 block comment; 2 margin block; 3 long bracket; 16 + n inside quotes[n].
    private enum State { static let block: LineState = 1, margin: LineState = 2, long: LineState = 3, quote: LineState = 16 }

    func lex<S: TokenSink>(_ c: Units, _ range: Range<Int>, _ state: LineState, _ sink: inout S) -> LineState {
        var i = range.lowerBound
        var end = range.upperBound
        while end > i, c[end - 1].isNewline { end -= 1 }
        var state = state
        let lineStart = c.skipBlanks(i, end)

        // Blocks that open and close at the left margin.
        if let margin = marginBlock {
            if state == State.margin {
                if c.matches(margin.close, at: range.lowerBound, end) { state = 0 }
                sink.token(range.lowerBound..<end, .comment)
                return state
            }
            if state == 0, c.matches(margin.open, at: range.lowerBound, end) {
                sink.token(range.lowerBound..<end, .comment)
                return State.margin
            }
        }

        var atLineStart = true
        var firstWord = true
        while i < end {
            let start = i
            if state == State.block, let block = blockComment {
                if let close = find(block.close, c, i, end) { i = close + block.close.utf8CodeUnitCount; state = 0 } else { i = end }
                sink.token(start..<i, .comment)
                continue
            }
            if state == State.long {
                if let close = find("]]", c, i, end) { i = close + 2; state = 0 } else { i = end }
                sink.token(start..<i, .string)
                continue
            }
            if state >= State.quote {
                let quote = quotes[Int(state - State.quote)]
                let close = closeQuote(quote, c, i, end)
                i = close.end
                sink.token(start..<i, quote.kind)
                state = close.closed || !quote.multiLine ? 0 : state
                continue
            }

            let u = c[i]
            if u.isBlank { i += 1; continue }
            defer { atLineStart = false }

            if commentStarts(c, i, end, lineStart: i == lineStart) {
                if let block = blockComment, c.matches(block.open, at: i, end) {
                    // Lua's --[[ is a line comment's start too, so test the block first.
                    sink.token(i..<i + block.open.utf8CodeUnitCount, .comment)
                    i += block.open.utf8CodeUnitCount
                    state = State.block
                    continue
                }
                sink.token(i..<end, .comment)
                return 0
            }
            if let block = blockComment, c.matches(block.open, at: i, end) {
                sink.token(i..<i + block.open.utf8CodeUnitCount, .comment)
                i += block.open.utf8CodeUnitCount
                state = State.block
                continue
            }
            if longBrackets, u == ch("["), c.at(i + 1, end) == ch("[") {
                sink.token(i..<i + 2, .string)
                i += 2
                state = State.long
                continue
            }
            if let n = quotes.firstIndex(where: { $0.mark == u }) {
                let close = closeQuote(quotes[n], c, i + 1, end)
                i = close.end
                sink.token(start..<i, quotes[n].kind)
                if !close.closed, quotes[n].multiLine { state = State.quote + LineState(n) }
                firstWord = false
                continue
            }
            if sectionTags, u == ch("<"), atLineStart {
                i = (i..<end).first { c[$0] == ch(">") }.map { $0 + 1 } ?? end
                sink.token(start..<i, .tag)
                continue
            }
            if labels, u == ch(":"), atLineStart, c.at(i + 1, end).isWord {
                sink.token(i..<end, .tag)
                return 0
            }
            if sigils.contains(u), let stop = variableEnd(c, i, end) {
                sink.token(start..<stop, .property)
                i = stop
                firstWord = false
                continue
            }
            if percentVariables, u == ch("%") {
                if c.at(i + 1, end) == ch("%"), c.at(i + 2, end).isWord {
                    i += 3
                    sink.token(start..<i, .property)
                    continue
                }
                if let close = (i + 1..<end).first(where: { c[$0] == ch("%") || c[$0].isBlank }), c[close] == ch("%"), close > i + 1 {
                    i = close + 1
                    sink.token(start..<i, .property)
                    continue
                }
            }
            if rubySymbols, u == ch(":"), c.at(i + 1, end).isLetter || c.at(i + 1, end) == ch("_"),
               i == range.lowerBound || !(c[i - 1].isWord || c[i - 1] == ch(":")) {
                i = c.skipWord(i + 1, end)
                sink.token(start..<i, .attribute)
                continue
            }
            if u.isDigit, i == range.lowerBound || !c[i - 1].isWord {
                i = c.skipNumber(i, end)
                sink.token(start..<i, .number)
                firstWord = false
                continue
            }
            if u.isWord {
                i = c.skipWord(i, end)
                while (u.isLetter || u == ch("_")) && i < end && c[i] == ch("-") && c.at(i + 1, end).isWord { i = c.skipWord(i + 1, end) }
                if firstWord, firstWordIsKeyword {
                    sink.token(start..<i, .keyword)
                } else if makeTargets, atLineStart, isTarget(c, i, end) {
                    let colon = (i..<end).first { c[$0] == ch(":") }!
                    sink.token(start..<colon, .tag)
                    i = colon
                } else if keysBeforeEquals, c.at(c.skipBlanks(i, end), end) == ch("="), c.at(c.skipBlanks(i, end) + 1, end) != ch("=") {
                    sink.token(start..<i, .property)
                } else if S.wantsTokens {
                    if keywords.contains(c, start..<i) { sink.token(start..<i, .keyword) }
                    else if builtins.contains(c, start..<i) { sink.token(start..<i, .type) }
                }
                firstWord = false
                continue
            }
            if makeTargets, atLineStart, isTarget(c, i, end) {
                let colon = (i..<end).first { c[$0] == ch(":") }!
                sink.token(start..<colon, .tag)
                i = colon
                continue
            }
            i += 1
        }
        return state
    }

    private func commentStarts(_ c: Units, _ i: Int, _ end: Int, lineStart: Bool) -> Bool {
        if commentAtLineStart, !lineStart { return false }
        if commentAfterWord, i > 0, !(c[i - 1].isBlank || c[i - 1] == ch(";") || c[i - 1] == ch("(")) { return false }
        for marker in lineComments where c.matches(marker, at: i, end) {
            // A word marker such as rem must be followed by a space or the line's end.
            let after = i + marker.utf8CodeUnitCount
            if UInt16(marker.utf8Start[0]).isLetter, after < end, c[after].isWord { continue }
            return true
        }
        return false
    }

    private func closeQuote(_ quote: Quote, _ c: Units, _ start: Int, _ end: Int) -> (end: Int, closed: Bool) {
        var i = start
        while i < end {
            let u = c[i]
            if let escape = quote.escape, u == escape { i += 2; continue }
            if u == quote.mark {
                if quote.doubled, c.at(i + 1, end) == quote.mark { i += 2; continue }
                return (i + 1, true)
            }
            i += 1
        }
        return (end, false)
    }

    /// `$name`, `${…}`, `$(…)` in make, and one-character specials such as `$@` and `$1`.
    private func variableEnd(_ c: Units, _ i: Int, _ end: Int) -> Int? {
        let next = c.at(i + 1, end)
        if next == ch("{") || (makeTargets && next == ch("(")) {
            let close: UInt16 = next == ch("{") ? ch("}") : ch(")")
            return (i + 2..<end).first { c[$0] == close }.map { $0 + 1 } ?? end
        }
        if next.isWord { return c.skipWord(i + 1, end) }
        if c[i] == ch("$"), [ch("@"), ch("#"), ch("?"), ch("*"), ch("!"), ch("$"), ch("<"), ch("^"), ch("_")].contains(next) { return i + 2 }
        return nil
    }

    /// `name other: deps` at the start of a line, but not `name := value`.
    private func isTarget(_ c: Units, _ i: Int, _ end: Int) -> Bool {
        var k = i
        while k < end {
            let u = c[k]
            if u == ch(":") { return c.at(k + 1, end) != ch("=") }
            if u == ch("=") || u == ch("#") { return false }
            k += 1
        }
        return false
    }

    private func find(_ text: StaticString, _ c: Units, _ start: Int, _ end: Int) -> Int? {
        let first = UInt16(text.utf8Start[0])
        var i = start
        while i < end {
            if c[i] == first, c.matches(text, at: i, end) { return i }
            i += 1
        }
        return nil
    }
}

extension ScriptLexer {
    static let shell = ScriptLexer(
        keywords: WordSet("""
            if then else elif fi for while until do done case esac in function select time return local export \
            declare readonly typeset unset shift break continue exit source alias trap eval exec set
            """),
        builtins: WordSet("""
            echo printf cd pwd read test true false let wait kill jobs bg fg umask getopts command builtin type \
            hash ulimit mkdir rm cp mv ls cat grep sed awk find xargs sort uniq head tail chmod chown curl git
            """),
        commentAfterWord: true,
        quotes: [Quote(mark: ch("\"")), Quote(mark: ch("'"), escape: nil), Quote(mark: ch("`"))])

    static let ruby = ScriptLexer(
        keywords: WordSet("""
            alias and begin break case class def defined? do else elsif end ensure false for if in module next nil \
            not or redo rescue retry return self super then true undef unless until when while yield __method__ \
            require require_relative attr_reader attr_writer attr_accessor include extend private protected public \
            raise lambda proc loop puts
            """),
        builtins: WordSet("Array Hash String Integer Float Symbol Proc Struct Comparable Enumerable Kernel Object"),
        marginBlock: ("=begin", "=end"),
        quotes: [Quote(mark: ch("\"")), Quote(mark: ch("'")), Quote(mark: ch("`"))],
        sigils: [ch("$"), ch("@")],
        rubySymbols: true)

    static let perl = ScriptLexer(
        keywords: WordSet("""
            my our local sub if elsif else unless while until for foreach do last next redo return use no require \
            package BEGIN END and or not eq ne lt gt le ge cmp undef defined wantarray die eval print printf say \
            open close chomp split join push pop shift unshift keys values each exists delete map grep sort reverse
            """),
        marginBlock: ("=", "=cut"),
        quotes: [Quote(mark: ch("\"")), Quote(mark: ch("'")), Quote(mark: ch("`"))],
        sigils: [ch("$"), ch("@")])

    static let lua = ScriptLexer(
        keywords: WordSet("and break do else elseif end false for function goto if in local nil not or repeat return then true until while"),
        builtins: WordSet("""
            assert error ipairs next pairs pcall print rawequal rawget rawlen rawset require select setmetatable \
            getmetatable tonumber tostring type xpcall string table math io os coroutine utf8 self
            """),
        lineComments: ["--"],
        blockComment: ("--[[", "]]"),
        quotes: [Quote(mark: ch("\""), multiLine: false), Quote(mark: ch("'"), multiLine: false)],
        sigils: [],
        longBrackets: true)

    static let sql = ScriptLexer(
        keywords: WordSet("""
            add all alter and any as asc begin between by case cascade check column commit constraint create cross \
            database default delete desc distinct drop else end exists explain foreign from full grant group having \
            if in index inner insert intersect into is join key left like limit merge natural not null offset on or \
            order outer over partition primary procedure references replace returning revoke right rollback select \
            set table then to transaction trigger truncate union unique update using values view when where window \
            with true false function returns language declare
            """, ignoreCase: true),
        builtins: WordSet("""
            bigint binary bit blob boolean char date datetime decimal double float int integer interval json jsonb \
            money nchar numeric nvarchar real serial smallint text time timestamp tinyint uuid varchar count sum avg \
            min max coalesce nullif cast now
            """, ignoreCase: true),
        lineComments: ["--"],
        blockComment: ("/*", "*/"),
        quotes: [Quote(mark: ch("'"), escape: nil, doubled: true), Quote(mark: ch("\""), kind: .property, escape: nil, doubled: true),
                 Quote(mark: ch("`"), kind: .property, escape: nil, multiLine: false)],
        sigils: [ch("@")])

    static let powershell = ScriptLexer(
        keywords: WordSet("""
            begin break catch class continue data define do dynamicparam else elseif end enum exit filter finally \
            for foreach from function hidden if in param process return static switch throw trap try until using \
            var while
            """, ignoreCase: true),
        builtins: WordSet("Write-Host Write-Output Get-Item Set-Item Get-ChildItem Get-Content Set-Content", ignoreCase: true),
        commentAfterWord: true,
        blockComment: ("<#", "#>"),
        quotes: [Quote(mark: ch("\""), escape: ch("`"), doubled: true), Quote(mark: ch("'"), escape: nil, doubled: true)])

    static let batch = ScriptLexer(
        keywords: WordSet("""
            if else for in do goto call exit set setlocal endlocal echo off on not exist defined errorlevel equ neq \
            lss leq gtr geq shift pause cls cd chdir md mkdir rd rmdir del erase copy move ren rename type start \
            pushd popd title color choice timeout
            """, ignoreCase: true),
        lineComments: ["rem", "::", "@rem"],
        commentAtLineStart: true,
        quotes: [Quote(mark: ch("\""), escape: nil, multiLine: false)],
        sigils: [ch("!")],
        percentVariables: true,
        labels: true)

    static let makefile = ScriptLexer(
        keywords: WordSet("""
            ifeq ifneq ifdef ifndef else endif include -include sinclude define endef export unexport override \
            private vpath .PHONY .DEFAULT .SUFFIXES
            """),
        builtins: WordSet("""
            subst patsubst strip findstring filter filter-out sort word wordlist words firstword lastword dir notdir \
            suffix basename addsuffix addprefix join wildcard realpath abspath if or and foreach call value eval \
            origin flavor shell error warning info
            """),
        makeTargets: true)

    static let dockerfile = ScriptLexer(
        keywords: WordSet("as", ignoreCase: true),
        commentAtLineStart: true,
        firstWordIsKeyword: true)

    static let terraform = ScriptLexer(
        keywords: WordSet("""
            resource data variable output module provider locals terraform for in if true false null each count \
            for_each dynamic content lifecycle depends_on import moved removed check
            """),
        builtins: WordSet("string number bool list map set object any tuple"),
        lineComments: ["#", "//"],
        blockComment: ("/*", "*/"),
        quotes: [Quote(mark: ch("\""), multiLine: false)],
        sigils: [],
        keysBeforeEquals: true)

    static let apache = ScriptLexer(
        keywords: WordSet(""),
        commentAtLineStart: true,
        quotes: [Quote(mark: ch("\""), multiLine: false)],
        sigils: [ch("$"), ch("%")],
        firstWordIsKeyword: true,
        sectionTags: true)
}
