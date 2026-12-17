import Foundation
import PithCore

// A plain program instead of XCTest, which needs a full Xcode install.
// Run with: swift run CoreChecks

var failures = 0, passes = 0
func check(_ ok: Bool, _ what: @autoclosure () -> String, line: UInt = #line) {
    if ok { passes += 1 } else { failures += 1; print("FAIL line \(line): \(what())") }
}

struct SeededRandom: RandomNumberGenerator {
    var state: UInt64
    mutating func next() -> UInt64 { state = state &* 6364136223846793005 &+ 1442695040888963407; return state ^ (state >> 29) }
}
var random = SeededRandom(state: 42)

// MARK: Encodings

func roundTrip(_ bytes: [UInt8], expect: TextEncoding?, _ name: String) {
    let data = Data(bytes)
    let (encoding, text) = TextEncoding.detect(data)
    if let expect { check(encoding == expect, "\(name): detected \(encoding), expected \(expect)") }
    check(encoding.encode(text) == data, "\(name): bytes changed after a round trip as \(encoding)")
}

let sample = "Grüße, 世界 👋\r\nsecond line\n"
for encoding in TextEncoding.allCases where encoding.isUnicode {
    let data = encoding.encode("plain enough text to be recognised\n" + sample)!
    roundTrip([UInt8](data), expect: encoding, encoding.label)
}
roundTrip([], expect: .utf8, "empty file")
roundTrip(Array("hello\n".utf8), expect: .utf8, "ASCII")
roundTrip([0xEF, 0xBB, 0xBF], expect: .utf8BOM, "only a BOM")
roundTrip([0xEF, 0xBB, 0xBF, 0xEF, 0xBB, 0xBF, 65], expect: .utf8BOM, "double BOM")
roundTrip([0xFF, 0xFE, 0xFF, 0xFE, 65, 0], expect: .utf16LE, "double UTF-16 BOM")
roundTrip([0xFF, 0xFE, 65], expect: nil, "odd-length UTF-16")
roundTrip([0xFF, 0xFE, 0x00, 0xD8, 65, 0], expect: nil, "lone surrogate")
roundTrip([0xEF, 0xBB, 0xBF, 0xC3, 0x28], expect: nil, "BOM then invalid UTF-8")
roundTrip([0x63, 0x61, 0x66, 0xE9], expect: .windows1252, "Windows-1252 é")
roundTrip([0x93, 0x68, 0x69, 0x94], expect: .windows1252, "curly quotes")
roundTrip([0x81, 0x8D, 0x41], expect: .latin1, "bytes undefined in Windows-1252")
roundTrip([0xED, 0xA0, 0x80], expect: nil, "UTF-8 encoded surrogate")
roundTrip([0xC0, 0x80], expect: nil, "overlong UTF-8")
roundTrip([65, 0, 66], expect: nil, "embedded NUL")
roundTrip(Array(0...255), expect: nil, "every byte")
for _ in 0..<3000 {
    let n = Int.random(in: 0...40, using: &random)
    roundTrip((0..<n).map { _ in UInt8.random(in: 0...255, using: &random) }, expect: nil, "random bytes")
}
check(TextEncoding.macRoman.encode(TextEncoding.macRoman.decode(Data(0...255))!) == Data(0...255), "Mac Roman round trip")
check(TextEncoding.windows1252.encode("→") == nil, "lossy encoding is refused")
check(TextEncoding.windows1252.firstUnsupportedCharacter(in: "café → 世") == "→", "names the first unsupported character")
check(TextEncoding.latin1.firstUnsupportedCharacter(in: "café") == nil, "Latin-1 can hold é")

// MARK: Line endings

check(LineEnding.lf.normalize("a\r\nb\rc\nd\r\r\n\n") == "a\nb\nc\nd\n\n\n", "normalise to LF")
check(LineEnding.crlf.normalize("a\nb\r\nc\r") == "a\r\nb\r\nc\r\n", "normalise to CRLF")
check(LineEnding.cr.normalize("a👋\nb") == "a👋\rb", "normalise to CR")
let mixed = LineIndex("a\r\nb\nc\rd\n")
check(mixed.endings.isMixed && mixed.endings.dominant == .lf && mixed.endings.lf == 2 && mixed.endings.cr == 1 && mixed.endings.crlf == 1, "counts mixed endings")
check(LineIndex("abc").endings.dominant == nil, "no endings in a single line")

// MARK: Line index

func naiveStarts(_ text: NSString) -> [Int] {
    var starts = [0]
    for i in 0..<text.length {
        let c = text.character(at: i)
        if c == 10 || (c == 13 && !(i + 1 < text.length && text.character(at: i + 1) == 10)) { starts.append(i + 1) }
    }
    return starts
}
func starts(_ index: LineIndex) -> [Int] { (0..<index.count).map(index.start) }

let pieces = ["a", "\n", "\r", "\r\n", "word", "/*", "*/", "\"", "`", "'''", "{", "}", ";", "<script>", "</script>", "<", ">", "<!--", "-->", "\\", " ", "x: y", "/"]
func randomText(_ n: Int) -> String { (0..<n).map { _ in pieces.randomElement(using: &random)! }.joined() }

let long = String(repeating: "0123456789abcde\r\n", count: 20_000) as NSString     // crosses chunk boundaries
check(starts(LineIndex(long)) == naiveStarts(long), "long CRLF text")
do {
    let index = LineIndex("")
    index.edit(old: 0..<0, newLength: long.length, text: long)
    check(starts(index) == naiveStarts(long), "long CRLF text inserted")
}

// MARK: Incremental index and highlighting against full recalculation

for syntax in Syntax.allCases {
    for round in 0..<60 {
        let text = NSMutableString(string: randomText(Int.random(in: 0...60, using: &random)))
        let index = LineIndex(text)
        let states = LineStates(syntax: syntax, lineCount: index.count)
        if round % 2 == 0 { states.advance(to: .max, text: text, index: index) }
        for _ in 0..<40 {
            let a = Int.random(in: 0...text.length, using: &random)
            let b = min(text.length, a + (Bool.random(using: &random) ? 0 : Int.random(in: 0...12, using: &random)))
            let new = Int.random(in: 0...3, using: &random) == 0 ? "" : randomText(Int.random(in: 1...4, using: &random))
            text.replaceCharacters(in: NSRange(location: a, length: b - a), with: new)
            states.edit(index.edit(old: a..<b, newLength: new.utf16.count, text: text))
            if starts(index) != naiveStarts(text) { check(false, "index wrong after an edit (\(syntax))"); break }
            // Sometimes leave work pending so edits pile up.
            if Bool.random(using: &random) {
                states.advance(to: Int.random(in: 0...index.count, using: &random), text: text, index: index)
            }
            let fresh = LineStates(syntax: syntax, lineCount: index.count)
            fresh.advance(to: .max, text: text, index: index)
            let same = (0..<states.valid).allSatisfy { states.state($0) == fresh.state($0) }
            if !same { check(false, "highlight state wrong after an edit (\(syntax))"); break }
            passes += 1
        }
    }
}
for offset in 0...mixed.start(mixed.count - 1) {
    check(mixed.line(at: offset) == naiveStarts("a\r\nb\nc\rd\n").lastIndex { $0 <= offset }!, "line at \(offset)")
}

// MARK: Tokens

/// Lexes `text` and renders it as "kind:word kind:word".
func tokens(_ syntax: Syntax, _ text: String) -> [String] {
    let ns = text as NSString, index = LineIndex(ns)
    var state: LineState = 0, out = [String]()
    for line in 0..<index.count {
        let from = index.start(line), to = line + 1 < index.count ? index.start(line + 1) : ns.length
        let units = Array((ns.substring(with: NSRange(location: from, length: to - from))).utf16)
        units.withUnsafeBufferPointer { buffer in
            var sink = ArraySink()
            state = syntax.lex(buffer, state: state, into: &sink)
            var last = 0
            for t in sink.tokens {
                check(t.range.lowerBound >= last && t.range.upperBound <= units.count, "\(syntax) tokens overlap or overrun in \(text.debugDescription)")
                last = t.range.upperBound
                out.append("\(t.kind):" + ns.substring(with: NSRange(location: from + t.range.lowerBound, length: t.range.count)))
            }
        }
    }
    return out
}
func expect(_ syntax: Syntax, _ text: String, _ want: [String], line: UInt = #line) {
    let got = tokens(syntax, text)
    check(got == want, "\(syntax) \(text.debugDescription)\n   got  \(got)\n   want \(want)", line: line)
}

expect(.c, "#include <stdio.h>\nint x = 0xFF; // hi\n", ["preprocessor:#include", "string:<stdio.h>", "type:int", "number:0xFF", "comment:// hi"])
expect(.c, "/* a\nb */ return 1.5e-3;", ["comment:/*", "comment: a\n", "comment:b */", "keyword:return", "number:1.5e-3"])
expect(.c, "char *s = \"a\\\"b\";", ["type:char", "string:\"a\\\"b\""])
expect(.javascript, "const r = /[/]x/g; a / b / c", ["keyword:const", "string:/[/]x/g"])
expect(.javascript, "return /a/", ["keyword:return", "string:/a/"])
expect(.javascript, "`a\nb` + 1", ["string:`", "string:a\n", "string:b`", "number:1"])
expect(.json, "{\"a\": \"b\", \"c\" : [1, true]}", ["property:\"a\"", "string:\"b\"", "property:\"c\"", "number:1", "keyword:true"])
expect(.python, "@app.route\ndef f(self): return f'x' # c", ["attribute:@app.route", "keyword:def", "type:self", "keyword:return", "string:f'x'", "comment:# c"])
expect(.python, "x = '''a\nb''' + 'c'", ["string:'''", "string:a\n", "string:b'''", "string:'c'"])
expect(.css, "a:hover { color: #fff; margin: -1px !important }", ["tag:a", "type::hover", "property:color", "number:#fff", "property:margin", "number:-1px", "keyword:!important"])
expect(.css, "@media print {\n  .a > b { --x: 1 }\n}", ["keyword:@media", "tag:print", "attribute:.a", "tag:b", "property:--x", "number:1"])
expect(.html, "<a href=\"x\">&amp; 1 < 2</a>", ["tag:<a", "attribute:href", "string:\"", "string:x\"", "tag:>", "escape:&amp;", "tag:</a", "tag:>"])
expect(.html, "<script>let x = '<b>'</script><p>", ["tag:<script", "tag:>", "keyword:let", "string:'<b>'", "tag:</script", "tag:>", "tag:<p", "tag:>"])
expect(.html, "<style>\np { top: 0 }\n</style>", ["tag:<style", "tag:>", "tag:p", "property:top", "number:0", "tag:</style", "tag:>"])
expect(.xml, "<?xml version='1.0'?>\n<!-- x\n--><a/>", ["preprocessor:<?xml version='1.0'?>", "comment:<!--", "comment: x\n", "comment:-->", "tag:<a", "tag:/>"])
expect(.config, "; note\n[main]\nname = \"x\" # y\r\n", ["comment:; note", "tag:[main]", "property:name", "string:\"x\"", "comment:# y"])
for syntax in Syntax.allCases { for _ in 0..<400 { _ = tokens(syntax, randomText(30)) } }

check(Syntax.detect(fileName: "a.PY", firstLine: "") == .python, "extension, any case")
check(Syntax.detect(fileName: ".gitconfig", firstLine: "") == .config, "dot file")
check(Syntax.detect(fileName: "run", firstLine: "#!/usr/bin/env python3") == .python, "shebang")
check(Syntax.detect(fileName: "notes", firstLine: "hello") == .plain, "plain text")

// MARK: Text commands and search

commandChecks()

// MARK: Speed

func time(_ name: String, _ body: () -> Void) {
    let start = DispatchTime.now()
    body()
    print(String(format: "  %-36@ %7.1f ms", name as NSString, Double(DispatchTime.now().uptimeNanoseconds - start.uptimeNanoseconds) / 1e6))
}
let code = NSMutableString(string: String(repeating: "    for (int i = 0; i < count; i++) { total += values[i] / 2; } // sum \"all\" of them\n", count: 122_000))
print("10 MB of C:")
var index = LineIndex()
time("build line index") { index = LineIndex(code) }
let states = LineStates(syntax: .c, lineCount: index.count)
time("lex every line") { states.advance(to: .max, text: code, index: index) }
time("1000 edits in the middle, with lexing") {
    let at = code.length / 2
    for _ in 0..<1000 {
        code.insert("x\n", at: at)
        states.edit(index.edit(old: at..<at, newLength: 2, text: code))
        states.advance(to: .max, text: code, index: index)
    }
}

do {
    let whole = EditContext(text: code, selections: [NSRange(location: 0, length: code.length)], tabWidth: 4)
    var count = 0
    let words = try! SearchQuery("total", wholeWord: true).expression()
    time("count whole-word matches") { count = TextSearch.all(words, in: code).count }
    check(count == 122_000, "every line matched once, got \(count)")
    let regex = try! SearchQuery("values\\[(\\w+)\\]", regex: true).expression()
    time("regex replace all (122,000 matches)") { count = TextSearch.replaceAll(regex, in: code, range: NSRange(location: 0, length: code.length), template: "items[$1]", keepSelection: false)?.count ?? 0 }
    check(count == 122_000, "replace all count, got \(count)")
    var change: TextChange?
    time("sort 122,000 lines") { change = BlockCommands.sort(whole, []) }
    check(change != nil, "sorted")
    time("sort, numbers and ignoring case") { change = BlockCommands.sort(whole, [.numbers, .ignoreCase]) }
    time("trim trailing blanks everywhere") { change = BlockCommands.stripTrailingBlanks(whole) }
    time("tabs to spaces everywhere") { change = ConvertCommands.tabsToSpaces(whole, indentOnly: false) }
}

print(failures == 0 ? "All \(passes) checks passed." : "\(failures) failed, \(passes) passed.")
exit(failures == 0 ? 0 : 1)
