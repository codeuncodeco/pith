import Foundation
import PithCore

// A plain program instead of XCTest, which needs a full Xcode install.
// Run with: swift run CoreChecks
// With --fixtures <folder> it writes the fixtures the Android core is tested against, and stops.

if let i = CommandLine.arguments.firstIndex(of: "--fixtures"), i + 1 < CommandLine.arguments.count {
    try writeFixtures(to: URL(fileURLWithPath: CommandLine.arguments[i + 1]))
    exit(failures == 0 ? 0 : 1)
}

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

// Every code page: what it decodes, it writes back byte for byte.
var singleByte = 0
for encoding in TextEncoding.allCases where !encoding.isUnicode {
    check(TextEncoding(rawValue: encoding.rawValue) == encoding, "\(encoding.label) found by its raw value")
    check(TextEncoding(name: encoding.ianaName) == encoding || encoding == .latin1 || encoding.ianaName.isEmpty,
          "\(encoding.label) found by its name \(encoding.ianaName): \(TextEncoding(name: encoding.ianaName)?.label ?? "nothing")")
    if let text = encoding.decode(Data(0...255)) {
        singleByte += 1
        check(encoding.encode(text) == Data(0...255), "\(encoding.label): all 256 bytes round trip")
    }
    for _ in 0..<200 {
        let bytes = Data((0..<Int.random(in: 1...24, using: &random)).map { _ in UInt8.random(in: 0...255, using: &random) })
        if let text = encoding.decode(bytes) { check(encoding.encode(text) == bytes, "\(encoding.label): \(Array(bytes)) round trip") }
    }
    let ascii = "Plain ASCII, 123.\n"
    if encoding.rawValue != "cp37" { check(encoding.encode(ascii) == Data(ascii.utf8), "\(encoding.label) keeps ASCII as is") }
}
check(TextEncoding.allCases.count >= 60, "Notepad2's code pages are there: \(TextEncoding.allCases.count)")
check(singleByte >= 20, "many code pages map all 256 bytes: \(singleByte)")
check(TextEncoding(name: "Shift_JIS")?.label == "Japanese (Shift-JIS)", "Shift_JIS by name")
check(TextEncoding(name: "koi8-r")?.label == "Cyrillic (KOI8-R)", "KOI8-R by name")
check(TextEncoding(name: "no-such-thing") == nil, "unknown names")
let japanese = TextEncoding(name: "shift_jis")!
check(japanese.decode(japanese.encode("日本語のテキスト")!) == "日本語のテキスト", "Shift-JIS text round trip")

// Declared encodings win over the Windows-1252 guess, but not over UTF-8 or a BOM.
let koi = TextEncoding(name: "koi8-r")!
let russian = "# -*- coding: koi8-r -*-\nПривет, мир\n"
let declared = TextEncoding.detect(koi.encode(russian)!)
check(declared.encoding == koi && declared.text == russian, "coding: koi8-r is followed, got \(declared.encoding)")
check(TextEncoding.detect(Data("<?xml version=\"1.0\" encoding=\"utf-16\"?><a/>".utf8)).encoding == .utf8, "a wrong UTF-16 claim is ignored")
check(TextEncoding.detect(Data("<meta charset=\"windows-1251\">ok".utf8)).encoding.label == "Cyrillic (Windows-1251)", "ASCII takes the declared code page, as in Notepad2")
check(TextEncoding.detect(Data("<meta charset=\"windows-1251\">Grüße".utf8)).encoding == .utf8, "but real UTF-8 beats an out-of-date declaration")
check(TextEncoding.detect(Data([0xEF, 0xBB, 0xBF] + Array("coding: latin1 é".utf8))).encoding == .utf8BOM, "a BOM wins")

// File variables, as Notepad2 reads them.
func vars(_ s: String) -> FileVariables { FileVariables(Data(s.utf8)) }
check(vars("/* -*- tab-width: 8; indent-tabs-mode: nil; c-basic-indent: 2 -*- */").tabWidth == 8, "tab-width")
check(vars("-*- tab-width: 8; indent-tabs-mode: nil -*-").insertSpaces == true, "indent-tabs-mode: nil means spaces")
check(vars("-*- indent-tabs-mode: t -*-").insertSpaces == false, "t means tabs")
check(vars("c-basic-indent: 2").indentWidth == 2, "c-basic-indent")
check(vars("truncate-lines: 1").wrap == false, "truncate-lines")
check(vars("fill-column: 72").longLineColumn == 72, "fill-column")
check(vars("# vim: set my-tab-width: 3").tabWidth == nil, "only whole names count")
check(vars("-*- mode: python -*-").mode == "python", "mode")
check(vars("<?xml version=\"1.0\" encoding='Shift_JIS'?>").encoding == "shift_jis", "XML declaration")
check(vars("<meta http-equiv=\"Content-Type\" content=\"text/html; charset=windows-1252\">").encoding == "windows-1252", "meta charset")
check(vars("-*- enable-local-variables: nil; tab-width: 8 -*-").isEmpty, "variables can be turned off")
check(vars(String(repeating: "x", count: 2000) + "\n# Local Variables:\n# tab-width: 3\n# End:\n").tabWidth == 3, "the end of a long file")
check(vars("tab-width: 0").tabWidth == 1, "values are kept in range")
check(Syntax.named("python") == .python && Syntax.named("C++") == .c && Syntax.named("sh") == .shell && Syntax.named("Shell Script") == .shell, "modes name syntaxes")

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

let pieces = ["a", "\n", "\r", "\r\n", "word", "/*", "*/", "\"", "`", "'''", "{", "}", ";", "<script>", "</script>", "<", ">",
              "<!--", "-->", "\\", " ", "x: y", "/", "#", "$", "@", "'", "\"\"\"", "--[[", "]]", "[[", "<?php ", "?>", "<#", "#>",
              "=begin", "=end", "=pod", "=cut", "```", "~~~", "  ", "- ", "key: |", "%", "@\"", "#[", "--", "rem ", ":", "1", "!", "*", "_", "[", "](", ")"]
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
expect(.typescript, "let n: number = 1 as const", ["keyword:let", "type:number", "number:1", "keyword:as", "keyword:const"])
expect(.java, "@Override\npublic String s = \"\"\"\nhi\n\"\"\";", ["attribute:@Override", "keyword:public", "type:String", "string:\"\"\"", "string:\n", "string:hi\n", "string:\"\"\""])
expect(.csharp, "#region A\nvar p = @\"C:\\x\n\"\"y\";", ["preprocessor:#region", "keyword:var", "string:@\"", "string:C:\\x\n", "string:\"\"y\""])
expect(.kotlin, "val s: String = \"a\" // c", ["keyword:val", "type:String", "string:\"a\"", "comment:// c"])
expect(.swift, "@MainActor func f() async -> Int { nil }", ["attribute:@MainActor", "keyword:func", "keyword:async", "type:Int", "keyword:nil"])
expect(.go, "x := `a\\\nb` + len(y)", ["string:`", "string:a\\\n", "string:b`", "type:len"])
expect(.rust, "#[derive(Debug)]\nfn f<'a>(c: char) -> &'a str { println!(\"{}\", 'x') }",
       ["attribute:#[derive(Debug)]", "keyword:fn", "attribute:'a", "type:char", "attribute:'a", "type:str", "preprocessor:println!", "string:\"{}\"", "string:'x'"])
expect(.dart, "final s = '''a\nb''';", ["keyword:final", "string:'''", "string:a\n", "string:b'''"])
expect(.php, "<p><?php echo $name; # hi ?></p>", ["tag:<p", "tag:>", "preprocessor:<?php", "keyword:echo", "property:$name", "comment:# hi ", "preprocessor:?>", "tag:</p", "tag:>"])
expect(.php, "<?php\nIF ($a) { // x\n}", ["preprocessor:<?php", "keyword:IF", "property:$a", "comment:// x"])
expect(.shell, "if [ \"$x\" ]; then echo ${y}#z # c\nfi", ["keyword:if", "string:\"$x\"", "keyword:then", "type:echo", "property:${y}", "comment:# c", "keyword:fi"])
expect(.shell, "a='one\ntwo' $1", ["string:'one", "string:two'", "property:$1"])
expect(.ruby, "=begin\nnote\n=end\ndef f(:sym, @x) end", ["comment:=begin", "comment:note", "comment:=end", "keyword:def", "attribute::sym", "property:@x", "keyword:end"])
expect(.perl, "my $x = 'a'; # c", ["keyword:my", "property:$x", "string:'a'", "comment:# c"])
expect(.lua, "local s = [[a\nb]] --[[ c\nd ]] -- e", ["keyword:local", "string:[[", "string:a", "string:b]]", "comment:--[[", "comment: c", "comment:d ]]", "comment:-- e"])
expect(.sql, "SELECT name FROM t WHERE x = 'it''s' -- c", ["keyword:SELECT", "keyword:FROM", "keyword:WHERE", "string:'it''s'", "comment:-- c"])
expect(.sql, "select count(*) from \"T\" /* a\nb */", ["keyword:select", "type:count", "keyword:from", "property:\"T\"", "comment:/*", "comment: a", "comment:b */"])
expect(.powershell, "<# a\n#> $x = \"a`\"b\" # c", ["comment:<#", "comment: a", "comment:#>", "property:$x", "string:\"a`\"b\"", "comment:# c"])
expect(.batch, "@echo off\nrem note\n:loop\nset X=%PATH%;%%i", ["keyword:echo", "keyword:off", "comment:rem note", "tag::loop", "keyword:set", "property:%PATH%", "property:%%i"])
expect(.makefile, "CC := cc\nall: main.o\n\t$(CC) -o $@ $^ # c", ["tag:all", "property:$(CC)", "property:$@", "property:$^", "comment:# c"])
expect(.dockerfile, "FROM swift AS build\nRUN echo $HOME # not a comment\n# a comment", ["keyword:FROM", "keyword:AS", "keyword:RUN", "property:$HOME", "comment:# a comment"])
expect(.terraform, "resource \"a\" \"b\" {\n  count = 2 # c\n}", ["keyword:resource", "string:\"a\"", "string:\"b\"", "property:count", "number:2", "comment:# c"])
expect(.apache, "<Directory /var>\n  Options -Indexes\n</Directory>", ["tag:<Directory /var>", "keyword:Options", "tag:</Directory>"])
expect(.scss, "$x: 1px; // c\na { b: url(http://x) }", ["property:$x", "number:1px", "comment:// c", "tag:a", "property:b"])
expect(.markdown, "# Title\n- [x] **bold** and `code`\n```swift\nlet x\n```\n> quote\n[a](b)", ["keyword:# Title", "keyword:-", "keyword:[x]", "type:**bold**", "string:`code`", "preprocessor:```swift", "string:let x", "preprocessor:```", "comment:> quote", "tag:[a]", "string:(b)"])
expect(.markdown, "snake_case_name and _em_ 2. x\n1. item", ["attribute:_em_", "keyword:1."])
expect(.yaml, "# c\nkey: value # c\nlist:\n  - &a 12\n  - \"s\"\ntext: |\n  line\n\n  more\nnext: true", ["comment:# c", "property:key", "comment:# c", "property:list", "keyword:-", "attribute:&a", "number:12", "keyword:-", "string:\"s\"", "property:text", "keyword:|", "string:  line", "string:  more", "property:next", "keyword:true"])
expect(.yaml, "- |\n  text\n- b", ["keyword:-", "keyword:|", "string:  text", "keyword:-"])
expect(.diff, "diff --git a b\n@@ -1 +1 @@\n-old\n+new\n same", ["keyword:diff --git a b", "tag:@@ -1 +1 @@", "preprocessor:-old", "string:+new"])
for syntax in Syntax.allCases { for _ in 0..<400 { _ = tokens(syntax, randomText(30)) } }

check(Syntax.detect(fileName: "a.PY", firstLine: "") == .python, "extension, any case")
check(Syntax.detect(fileName: ".gitconfig", firstLine: "") == .config, "dot file")
check(Syntax.detect(fileName: "run", firstLine: "#!/usr/bin/env python3") == .python, "shebang")
check(Syntax.detect(fileName: "notes", firstLine: "hello") == .plain, "plain text")
check(Syntax.detect(fileName: "Dockerfile.dev", firstLine: "") == .dockerfile, "Dockerfile variants")
check(Syntax.detect(fileName: "Gemfile", firstLine: "") == .ruby, "Gemfile")
check(Syntax.detect(fileName: "run", firstLine: "#!/bin/sh\necho") == .shell, "sh shebang")
check(Syntax.detect(fileName: "run", firstLine: "#!/usr/bin/env -S deno run") == .typescript, "deno shebang")
check(Syntax.detect(fileName: "a.ts", firstLine: "") == .typescript, "TypeScript")
check(Syntax.detect(fileName: "a.ts", firstLine: "", overrides: ["ts": .javascript]) == .javascript, "user's choice for an extension wins")
check(Set(Syntax.allCases.flatMap(\.extensions)).count == Syntax.allCases.flatMap(\.extensions).count, "no extension claimed twice")

// MARK: Text commands and search

commandChecks()

// MARK: The pith command

do {
    let existing: Set<String> = ["/work/notes.txt", "/work/odd:12"]
    func parse(_ args: [String], piped: Bool = false) -> Result<CommandLineAction, CommandLineError> {
        Result { try PithCommandLine.parse(args, directory: "/work", inputIsPiped: piped, exists: existing.contains) }
            .mapError { $0 as! CommandLineError }
    }
    func request(_ args: [String], piped: Bool = false) -> (OpenRequest, Bool, Bool)? {
        if case .success(.open(let r, let wait, let input)) = parse(args, piped: piped) { return (r, wait, input) }
        return nil
    }
    func failure(_ args: [String]) -> String? {
        if case .failure(let error) = parse(args) { return error.description }
        return nil
    }

    let simple = request(["notes.txt", "../other.md", "~/x.txt"])!.0
    check(simple.files.map(\.path) == ["/work/notes.txt", "/other.md", NSHomeDirectory() + "/x.txt"], "paths made absolute: \(simple.files.map(\.path))")
    let positioned = request(["main.c:12:5", "lib.c:7", "odd:12", "new:file"])!.0
    check(positioned.files == [.init(path: "/work/main.c", line: 12, column: 5), .init(path: "/work/lib.c", line: 7),
                               .init(path: "/work/odd:12"), .init(path: "/work/new:file")], "file:line:column \(positioned.files)")
    let options = request(["-l", "40:2", "--find=TODO", "-e", "Shift_JIS", "--crlf", "-s", "py", "-w", "a.txt", "b.txt"])!
    check(options.0.files[0] == .init(path: "/work/a.txt", line: 40, column: 2) && options.0.files[1].line == nil, "--line goes to the first file")
    check(options.0.find == "TODO" && options.0.lineEnding == "crlf" && options.0.syntax == "python" && options.1, "options \(options)")
    check(options.0.encoding.flatMap { TextEncoding(rawValue: $0) } == TextEncoding(name: "shift_jis"), "encoding by name")
    check(request(["-"])!.2 && !request(["a"])!.2, "- reads standard input")
    check(request([], piped: true)!.2, "piped input is read when no files are given")
    check(!request(["a"], piped: true)!.2 && !request(["-n"], piped: true)!.2, "piped input left alone with files or --new")
    check(request(["--", "-n"])!.0.files.map(\.path) == ["/work/-n"], "-- ends the options")
    check(request(["-n", "-c"]).map { $0.0.newDocument && $0.0.clipboard && $0.0.documentCount == 2 } == true, "new and clipboard")
    check(parse(["-h"]) == .success(.help) && parse(["--version"]) == .success(.version), "help and version")
    check(failure(["-x"])?.contains("Unknown option -x") == true, "unknown option")
    check(failure(["-e", "klingon", "a"])?.contains("klingon") == true, "unknown encoding")
    check(failure(["-s", "cobol", "a"])?.contains("python") == true, "unknown language lists the known ones")
    check(failure(["-l", "0", "a"]) != nil && failure(["-l", "4"]) != nil && failure(["-f"]) != nil, "bad values refused")
    let round = OpenRequest(json: options.0.json)
    check(round == options.0, "request survives JSON")
    check(PithCommandLine.usage.contains("--wait"), "usage mentions --wait")
}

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
