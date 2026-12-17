import Foundation
import PithCore

// Writes what this core does for a wide set of inputs to fixtures/*.json.
// The Android version's core is tested against these files, so both versions
// colour, edit, search and decode text the same way.
//   swift run CoreChecks --fixtures fixtures

private struct FixtureRandom: RandomNumberGenerator {
    var state: UInt64
    mutating func next() -> UInt64 { state = state &* 6364136223846793005 &+ 1442695040888963407; return state ^ (state >> 29) }
}

private func hex(_ data: Data) -> String { data.map { String(format: "%02x", $0) }.joined() }
private func orNull<T>(_ value: T?) -> Any { value.map { $0 as Any } ?? NSNull() }

private func write(_ object: Any, _ name: String, to folder: URL) throws {
    let data = try JSONSerialization.data(withJSONObject: object, options: [.sortedKeys, .withoutEscapingSlashes])
    try (data + Data("\n".utf8)).write(to: folder.appendingPathComponent(name))
    print("  \(name): \(data.count / 1024) KB")
}

/// Every word in the lexers' string literals, so each keyword list is covered.
private func lexerVocabulary() -> [String] {
    let folder = URL(fileURLWithPath: #filePath).deletingLastPathComponent()
        .deletingLastPathComponent().appendingPathComponent("PithCore/Lexers")
    var words = Set<String>()
    let files = (try? FileManager.default.contentsOfDirectory(at: folder, includingPropertiesForKeys: nil)) ?? []
    for file in files where file.pathExtension == "swift" {
        guard let source = try? String(contentsOf: file, encoding: .utf8) else { continue }
        // Multi-line literals hold the keyword lists; one-line literals hold the rest.
        let literal = try! NSRegularExpression(pattern: "\"\"\"(.*?)\"\"\"|\"([^\"\\\\\\n]{2,})\"", options: .dotMatchesLineSeparators)
        for m in literal.matches(in: source, range: NSRange(location: 0, length: (source as NSString).length)) {
            let group = m.range(at: 1).location != NSNotFound ? 1 : 2
            for word in (source as NSString).substring(with: m.range(at: group)).split(whereSeparator: { $0 == " " || $0 == "\n" }) where word.count < 30 {
                words.insert(String(word))
            }
        }
    }
    precondition(words.count > 500, "found the lexer sources at \(folder.path)")
    return words.sorted()
}

private let piecesForText = ["a", "\n", "\r", "\r\n", "word", "/*", "*/", "\"", "`", "'''", "{", "}", ";", "<script>", "</script>", "<", ">",
    "<!--", "-->", "\\", " ", "x: y", "/", "#", "$", "@", "'", "\"\"\"", "--[[", "]]", "[[", "<?php ", "?>", "<#", "#>",
    "=begin", "=end", "=pod", "=cut", "```", "~~~", "  ", "- ", "key: |", "%", "@\"", "#[", "--", "rem ", ":", "1", "!", "*", "_", "[", "](", ")",
    "0x1F", "1.5e-3", "\t", "é", "👋", "<style>", "</style>", "<?", "${", "$(", "%%", "&amp;", "=", "+", "-", "#!", "@@ ", "> "]

// MARK: Lexers

private func lexed(_ syntax: Syntax, _ text: String) -> [String: Any] {
    let ns = text as NSString, index = LineIndex(ns)
    var state: LineState = 0, tokens = [[Any]](), states = [Int]()
    for line in 0..<index.count {
        let from = index.start(line), to = line + 1 < index.count ? index.start(line + 1) : ns.length
        let units = Array(ns.substring(with: NSRange(location: from, length: to - from)).utf16)
        units.withUnsafeBufferPointer { buffer in
            var sink = ArraySink()
            state = syntax.lex(buffer, state: state, into: &sink)
            for t in sink.tokens { tokens.append([from + t.range.lowerBound, from + t.range.upperBound, "\(t.kind)"]) }
        }
        states.append(Int(state))
    }
    return ["syntax": syntax.rawValue, "text": text, "tokens": tokens, "states": states]
}

private func lexerFixtures(_ random: inout FixtureRandom) -> [String: Any] {
    let vocabulary = lexerVocabulary()
    let samples: [String] = [
        "#include <stdio.h>\nint main(void) { printf(\"%d\\n\", 0xFF); return 0; } // done\n",
        "/* multi\nline */ const x = `a ${b} c`; let r = /[/]x/g; a / b / c\n",
        "<!doctype html>\n<html lang=\"en\"><head><style>\np { top: 0 }\n</style>\n<script>let x = '<b>' // c\n</script></head>\n<body class=\"a\">&amp; <!-- c\nd --> <?php echo $x; ?></body></html>\n",
        "def f(self, *args):\n    '''doc\n    string'''\n    return f\"{x}\" # c\n@dec\nclass A: pass\n",
        "SELECT a, count(*) FROM t WHERE x = 'it''s' /* c\nd */ -- e\n",
        "# Title\n\n- [ ] item **bold** _em_ `code`\n```\nfenced\n```\n> quote\n1. one\n[a](b)\n",
        "key: value\nlist:\n  - &anchor 12\n  - \"s\" # c\ntext: |\n  block\n\n  more\nnext: true\n",
        "diff --git a/x b/x\n--- a/x\n+++ b/x\n@@ -1,2 +1,2 @@\n-old\n+new\n same\n",
        "[section]\nname = \"value\" ; comment\n# another\nkey=1\n",
        "<?xml version=\"1.0\"?>\n<!DOCTYPE x>\n<a b='c'><![CDATA[ raw < ]]></a>\n",
        "local t = { [1] = \"a\" } --[[ long\ncomment ]] print(#t)\n",
        "if [ -n \"$1\" ]; then\n  echo \"${HOME}/x\" | grep -E '^a' # c\nfi\n<<EOF\nhere\nEOF\n",
        "fn main() { let s = r#\"raw\"#; let c = b'x'; println!(\"{}\", s); }\n",
        "@media (max-width: 10px) { .a > #b::before { content: \"x\"; color: #fff !important } }\n",
        "$var: 10px; // c\n.a { &:hover { width: $var * 2 } }\n",
    ]
    var cases = [[String: Any]]()
    for syntax in Syntax.allCases {
        // Every word the lexers know, in several cases and positions.
        var soup = ""
        for (k, word) in vocabulary.enumerated() {
            soup += word + (k % 7 == 6 ? "\n" : " ")
            if k % 11 == 0 { soup += word.uppercased() + " " }
        }
        cases.append(lexed(syntax, soup))
        for sample in samples { cases.append(lexed(syntax, sample)) }
        for _ in 0..<40 {
            let n = Int.random(in: 0...60, using: &random)
            cases.append(lexed(syntax, (0..<n).map { _ in piecesForText.randomElement(using: &random)! }.joined()))
        }
        // A long line, as in minified files.
        cases.append(lexed(syntax, String(repeating: "a = \"b\"; /* c */ ", count: 400)))
    }
    return ["cases": cases]
}

// MARK: Line index and endings

private func lineFixtures(_ random: inout FixtureRandom) -> [String: Any] {
    var index = [[String: Any]](), normalize = [[String: Any]]()
    for k in 0..<200 {
        let n = Int.random(in: 0...(k < 190 ? 40 : 4000), using: &random)
        let text = (0..<n).map { _ in ["a", "\n", "\r", "\r\n", "é", "👋", " ", "\r\r", "\n\r"].randomElement(using: &random)! }.joined()
        let i = LineIndex(text as NSString)
        index.append(["text": text, "starts": (0..<i.count).map(i.start),
                      "endings": [i.endings.lf, i.endings.crlf, i.endings.cr], "dominant": orNull(i.endings.dominant?.rawValue)])
        if k < 60 { for e in LineEnding.allCases { normalize.append(["text": text, "ending": e.rawValue, "result": e.normalize(text)]) } }
    }
    return ["index": index, "normalize": normalize]
}

// MARK: Commands

private struct CommandSpec {
    let name: String
    let args: [String: Any]
    let run: (EditContext) -> TextChange?
}

private let commandSpecs: [CommandSpec] = {
    var specs: [CommandSpec] = [
        .init(name: "shiftIndent", args: ["by": 1]) { LineCommands.shiftIndent($0, by: 1) },
        .init(name: "shiftIndent", args: ["by": -1]) { LineCommands.shiftIndent($0, by: -1) },
        .init(name: "move", args: ["up": true]) { LineCommands.move($0, up: true) },
        .init(name: "move", args: ["up": false]) { LineCommands.move($0, up: false) },
        .init(name: "duplicate", args: [:]) { LineCommands.duplicate($0) },
        .init(name: "delete", args: [:]) { LineCommands.delete($0) },
        .init(name: "join", args: [:]) { LineCommands.join($0) },
        .init(name: "joinParagraphs", args: [:]) { LineCommands.joinParagraphs($0) },
        .init(name: "wrap", args: ["column": 10]) { LineCommands.wrap($0, column: 10) },
        .init(name: "wrap", args: ["column": 30]) { LineCommands.wrap($0, column: 30) },
        .init(name: "toggleLineComment", args: ["token": "//", "atStart": false]) { LineCommands.toggleLineComment($0, token: "//", atStart: false) },
        .init(name: "toggleLineComment", args: ["token": "#", "atStart": true]) { LineCommands.toggleLineComment($0, token: "#", atStart: true) },
        .init(name: "toggleLineComment", args: ["token": "--", "atStart": false]) { LineCommands.toggleLineComment($0, token: "--", atStart: false) },
        .init(name: "enclose", args: ["open": "(", "close": ")"]) { BlockCommands.enclose($0, open: "(", close: ")") },
        .init(name: "enclose", args: ["open": "<b>", "close": "</b>"]) { BlockCommands.enclose($0, open: "<b>", close: "</b>") },
        .init(name: "duplicateSelection", args: [:]) { BlockCommands.duplicateSelection($0) },
        .init(name: "padWithSpaces", args: [:]) { BlockCommands.padWithSpaces($0) },
        .init(name: "stripFirstCharacter", args: [:]) { BlockCommands.stripFirstCharacter($0) },
        .init(name: "stripLastCharacter", args: [:]) { BlockCommands.stripLastCharacter($0) },
        .init(name: "stripTrailingBlanks", args: [:]) { BlockCommands.stripTrailingBlanks($0) },
        .init(name: "compressWhitespace", args: [:]) { BlockCommands.compressWhitespace($0) },
        .init(name: "removeBlankLines", args: ["merge": true]) { BlockCommands.removeBlankLines($0, merge: true) },
        .init(name: "removeBlankLines", args: ["merge": false]) { BlockCommands.removeBlankLines($0, merge: false) },
        .init(name: "modifyLines", args: ["prefix": "$(L) ", "append": "", "first": 1]) { BlockCommands.modifyLines($0, prefix: "$(L) ", append: "", firstLineNumber: 1) },
        .init(name: "modifyLines", args: ["prefix": "- ", "append": ";", "first": 1]) { BlockCommands.modifyLines($0, prefix: "- ", append: ";", firstLineNumber: 1) },
        .init(name: "modifyLines", args: ["prefix": "$(0N). ", "append": " $(I)", "first": 7]) { BlockCommands.modifyLines($0, prefix: "$(0N). ", append: " $(I)", firstLineNumber: 7) },
        .init(name: "urlEncode", args: [:]) { ConvertCommands.urlEncode($0) },
        .init(name: "urlDecode", args: [:]) { ConvertCommands.urlDecode($0) },
        .init(name: "escapeC", args: [:]) { ConvertCommands.escapeC($0) },
        .init(name: "unescapeC", args: [:]) { ConvertCommands.unescapeC($0) },
        .init(name: "characterToHex", args: [:]) { ConvertCommands.characterToHex($0) },
        .init(name: "hexToCharacter", args: [:]) { ConvertCommands.hexToCharacter($0) },
        .init(name: "step", args: ["by": 1]) { ConvertCommands.step($0, by: 1) },
        .init(name: "step", args: ["by": -1]) { ConvertCommands.step($0, by: -1) },
    ]
    for mode in BlockCommands.Alignment.allCases {
        specs.append(.init(name: "align", args: ["mode": "\(mode)"]) { BlockCommands.align($0, mode) })
    }
    let sorts: [(String, BlockCommands.SortOptions, Int)] = [
        ("", [], 0), ("descending", [.descending], 0), ("mergeDuplicates", [.mergeDuplicates], 0),
        ("removeDuplicates", [.removeDuplicates], 0), ("removeUnique", [.removeUnique], 0), ("ignoreCase", [.ignoreCase], 0),
        ("numbers", [.numbers], 0), ("byColumn", [.byColumn], 2), ("descending ignoreCase numbers", [.descending, .ignoreCase, .numbers], 0),
    ]
    for (names, options, column) in sorts {
        specs.append(.init(name: "sort", args: ["options": names, "column": column]) { BlockCommands.sort($0, options, column: column) })
    }
    let cases: [(String, ConvertCommands.Case)] = [("upper", .upper), ("lower", .lower), ("invert", .invert), ("title", .title), ("sentence", .sentence)]
    for (name, mode) in cases {
        specs.append(.init(name: "changeCase", args: ["mode": name]) { ConvertCommands.changeCase($0, mode) })
    }
    for indentOnly in [true, false] {
        specs.append(.init(name: "tabsToSpaces", args: ["indentOnly": indentOnly]) { ConvertCommands.tabsToSpaces($0, indentOnly: indentOnly) })
        specs.append(.init(name: "spacesToTabs", args: ["indentOnly": indentOnly]) { ConvertCommands.spacesToTabs($0, indentOnly: indentOnly) })
    }
    return specs
}()

/// Hand-written inputs, marked with `|` for a caret and `[` `]` for a selection.
private let markedInputs: [(String, Int, Bool, LineEnding)] = [
    ("", 4, true, .lf), ("|", 4, true, .lf), ("a|", 4, true, .lf), ("|a\nb\nc\n", 4, true, .lf), ("a\nb|\nc\n", 4, true, .lf),
    ("a\nb\nc|", 4, true, .lf), ("[a\nb]\nc\n", 4, true, .lf), ("[a\nb\n]c\n", 4, true, .lf), ("a\n[b\nc\n]", 4, true, .lf),
    ("[a\r\nb\r\n]c\r\n", 4, true, .crlf), ("x|\r\ny\r\nz", 4, true, .crlf), ("a\rb|\rc", 4, true, .cr),
    ("\tif x:|\n\t\treturn 1\n", 4, false, .lf), ("[\tif x:\n\t\treturn 1\n]", 8, false, .lf), ("    a|\n        b\n", 4, true, .lf),
    ("[  // a\n  // b\n]", 4, true, .lf), ("[# a\n  b\n]", 4, true, .lf), ("[-- a\n-- b]", 4, true, .lf),
    ("[hello world]", 4, true, .lf), ("say [hello] now", 4, true, .lf), ("[ÉCOLE élève ǅungla ß]", 4, true, .lf),
    ("[the QUICK brown. fox jumps! over]", 4, true, .lf), ("[a 👋 b\nc 👍🏽 d]", 4, true, .lf), ("[line one\nline two\nline three]", 4, true, .lf),
    ("[b\na\nc\nB\na\n]", 4, true, .lf), ("[10\n9\n100\n-1\nx2\nx10\n]", 4, true, .lf), ("[ab z\nab a\naa m\n]", 4, true, .lf),
    ("[dup\nDup\ndup\nuniq\n]", 4, true, .lf), ("[a\n\n\n\nb\n\nc]", 4, true, .lf), ("[short\na much longer line\nmid line]", 4, true, .lf),
    ("[para one\nstill one\n\npara two\nmore]", 4, true, .lf), ("[words that should wrap at a narrow column width please]", 4, true, .lf),
    ("[a  b\t\tc   \n  d  ]", 4, true, .lf), ("[trailing   \n  spaces\t\n]", 4, true, .lf), ("[\t\tx\n    y\n  \tz]", 4, true, .lf),
    ("[a b&c=d/é ü?]", 4, true, .lf), ("[a%20b%26c%C3%A9]", 4, true, .lf), ("[say \"hi\"\\ now\ttab\n]", 4, true, .lf),
    ("[say \\\"hi\\\"\\\\ \\t]", 4, true, .lf), ("[A]", 4, true, .lf), ("[0x41]", 4, true, .lf), ("[é]", 4, true, .lf), ("[👋]", 4, true, .lf),
    ("x = 41| + 1", 4, true, .lf), ("x = -1|", 4, true, .lf), ("v0x0F|", 4, true, .lf), ("count9|9", 4, true, .lf),
    ("|a\n|b\n|c", 4, true, .lf), ("a|\nb|\nc|", 4, true, .lf), ("[ab]c\n[de]f", 4, true, .lf), ("x[ y ]z\nx[ y ]z", 4, true, .lf),
    ("[tab\tseparated\tcols\nmore\tcols\there]", 8, false, .lf), ("[{\n  \"a\": 1\n}]", 2, true, .lf),
]

private func commandFixtures(_ random: inout FixtureRandom) -> [String: Any] {
    var inputs = markedInputs
    let words = ["alpha", "Beta", "gamma", "  ", "\t", "42", "-7", "é", "👋", "x", "Zed", "//", "#", "a b", "", "line"]
    for k in 0..<40 {
        let lineCount = Int.random(in: 1...6, using: &random)
        let lines = (0..<lineCount).map { _ in (0..<Int.random(in: 0...4, using: &random)).map { _ in words.randomElement(using: &random)! }.joined(separator: " ") }
        let eol: LineEnding = k % 5 == 0 ? .crlf : .lf
        var text = lines.joined(separator: eol.string) + (Bool.random(using: &random) ? eol.string : "")
        // Place a caret, a selection, or several carets on whole characters.
        let chars = Array(text)
        var offsets = Set<Int>()
        for _ in 0..<(k % 7 == 0 ? 3 : (k % 2 == 0 ? 2 : 1)) { offsets.insert(Int.random(in: 0...chars.count, using: &random)) }
        let sorted = offsets.sorted()
        var marked = ""
        for (i, c) in chars.enumerated() {
            if k % 2 == 0, sorted.count >= 2, i == sorted[0] { marked += "[" }
            if k % 2 == 0, sorted.count >= 2, i == sorted[1] { marked += "]" }
            if k % 2 == 1 || sorted.count < 2, sorted.contains(i) { marked += "|" }
            marked.append(c)
        }
        if k % 2 == 0, sorted.count >= 2, sorted[1] == chars.count { marked += "]" }
        if (k % 2 == 1 || sorted.count < 2), sorted.contains(chars.count) { marked += "|" }
        text = marked
        inputs.append((text, [2, 4, 8].randomElement(using: &random)!, Bool.random(using: &random), eol))
    }

    var cases = [[String: Any]]()
    for (marked, tab, spaces, eol) in inputs {
        for spec in commandSpecs {
            let output = apply(marked, tab: tab, spaces: spaces, eol: eol, spec.run)
            cases.append(["command": spec.name, "args": spec.args, "input": marked, "tab": tab, "spaces": spaces,
                          "eol": eol.rawValue, "output": orNull(output)])
        }
    }

    // Functions that answer with a position rather than a change.
    var ranges = [[String: Any]]()
    for (marked, _, _, _) in inputs {
        let (text, selections) = parse(marked)
        let ns = text as NSString, sel = selections[0]
        let word = LineCommands.selectWordOrLine(ns, sel), lines = LineCommands.selectLines(ns, sel)
        var entry: [String: Any] = ["input": marked,
            "selectWordOrLine": [word.location, word.length], "selectLines": [lines.location, lines.length],
            "blockForward": LineCommands.blockBoundary(ns, from: sel.location, forward: true),
            "blockBackward": LineCommands.blockBoundary(ns, from: sel.location, forward: false)]
        if let brace = ConvertCommands.matchingBrace(ns, near: sel.location) {
            entry["brace"] = [brace.brace, orNull(brace.match)]
        } else {
            entry["brace"] = NSNull()
        }
        ranges.append(entry)
    }
    // Square brackets clash with the selection markers, so these give the caret as a number.
    for marked in ["(a [b] {c})|", "|(a [b] {c})", "(a [b|] {c})", "f(x|", "]|", "[|", "{{|}", "((|)", "a(b)c|", "x[1]|", "|[[]]"] {
        let caret = (marked as NSString).range(of: "|").location
        let text = marked.replacingOccurrences(of: "|", with: "")
        let brace = ConvertCommands.matchingBrace(text as NSString, near: caret)
        ranges.append(["text": text, "caret": caret, "brace": orNull(brace.map { [$0.brace, orNull($0.match)] as [Any] })])
    }

    let backslashes = ["plain", "a\\nb", "\\t\\r\\\\", "\\x41\\x4a", "\\u00e9\\u1F44B", "\\q", "end\\", "\\x4", "\\u12"].map {
        ["input": $0, "output": ConvertCommands.transformBackslashes($0)]
    }
    return ["cases": cases, "ranges": ranges, "backslashes": backslashes]
}

// MARK: Search

private func searchFixtures() -> [String: Any] {
    let texts = [
        "The cat sat on the mat.\nCats, CATS and caterpillars.\r\nconcat cat_cat\n",
        "email me@example.com or you@test.org\n\tindented line\n    spaced line\nend",
        "naïve café Über über ÜBER 👋 cat 👋cat\n",
        "a\n\nb\n\n\nc",
        "x1 x22 x333 y4\n2026-01-04 2026-12-31\n",
        "",
    ]
    let queries: [SearchQuery] = [
        SearchQuery("cat"), SearchQuery("cat", caseSensitive: true), SearchQuery("cat", wholeWord: true), SearchQuery("cat", wordStart: true),
        SearchQuery("über"), SearchQuery("ÜBER", caseSensitive: true), SearchQuery("👋"), SearchQuery("a.b"), SearchQuery("(x)"),
        SearchQuery("\\n", backslashes: true), SearchQuery("\\t", backslashes: true), SearchQuery("\\x41", backslashes: true),
        SearchQuery("(\\w+)@(\\w+)", regex: true), SearchQuery("^\\s+", regex: true), SearchQuery("$", regex: true),
        SearchQuery("^", regex: true), SearchQuery("\\d+", regex: true), SearchQuery("cat|mat", regex: true),
        SearchQuery("x*", regex: true), SearchQuery("\\bcat\\b", regex: true), SearchQuery("\\<ca", regex: true),
        SearchQuery("t\\>", regex: true), SearchQuery("(\\d{4})-(\\d\\d)-(\\d\\d)", regex: true), SearchQuery(".+", regex: true),
        SearchQuery("^$", regex: true), SearchQuery("[a-c]+", regex: true, caseSensitive: true), SearchQuery("über", regex: true),
        SearchQuery("\\R", regex: true), SearchQuery("(?i)CAT", regex: true, caseSensitive: true), SearchQuery("[", regex: true),
        SearchQuery("a{2,", regex: true), SearchQuery("\\p{Lu}+", regex: true, caseSensitive: true), SearchQuery("cat", regex: true, wholeWord: true),
    ]
    let replacements = ["X", "", "<\\1>", "$2.$1", "\\3/\\2/\\1", "a\\nb", "\\t$0", "$$", "\\\\", "^c"]
    var cases = [[String: Any]]()
    for (qi, base) in queries.enumerated() {
        guard let regex = try? base.expression() else {
            cases.append(["text": base.text, "regex": base.regex, "caseSensitive": base.caseSensitive, "wholeWord": base.wholeWord,
                          "wordStart": base.wordStart, "backslashes": base.backslashes, "error": true])
            continue
        }
        for text in texts {
            let ns = text as NSString
            var entry: [String: Any] = ["text": base.text, "regex": base.regex, "caseSensitive": base.caseSensitive, "wholeWord": base.wholeWord,
                                        "wordStart": base.wordStart, "backslashes": base.backslashes, "in": text]
            entry["all"] = TextSearch.all(regex, in: ns).map { [$0.location, $0.length] }
            var steps = [[Any]]()
            for start in [0, 3, ns.length / 2, ns.length] where start <= ns.length {
                for selLength in [0, 2] where start + selLength <= ns.length {
                    for backwards in [false, true] {
                        for wrap in [true, false] {
                            let sel = NSRange(location: start, length: selLength)
                            let found = TextSearch.next(regex, in: ns, from: sel, backwards: backwards, wrap: wrap)
                            steps.append([start, selLength, backwards, wrap, orNull(found.map { [$0.range.location, $0.range.length, $0.wrapped] as [Any] })])
                        }
                    }
                }
            }
            entry["next"] = steps
            var replaced = [[Any]]()
            for (ri, replacement) in replacements.enumerated() where (qi + ri) % 3 == 0 || ri < 2 {
                var q = base
                q.replacement = replacement
                let template = q.template(clipboard: "clip$1\\")
                for (range, keep) in [(NSRange(location: 0, length: ns.length), false), (NSRange(location: min(4, ns.length), length: max(0, ns.length - 8)), true)] where range.length >= 0 {
                    let result = TextSearch.replaceAll(regex, in: ns, range: range, template: template, keepSelection: keep)
                    let after = result.map { (ns.replacingCharacters(in: $0.change.range, with: $0.change.replacement), $0.count, $0.change.selections[0]) }
                    replaced.append([replacement, template, range.location, range.length, keep,
                                     orNull(after.map { [$0.0, $0.1, $0.2.location, $0.2.length] as [Any] })])
                }
            }
            entry["replaceAll"] = replaced
            cases.append(entry)
        }
    }
    return ["cases": cases]
}

// MARK: Encodings and file variables

private func encodingFixtures(_ random: inout FixtureRandom) -> [String: Any] {
    let list = TextEncoding.allCases.map { e -> [String: Any] in
        ["raw": e.rawValue, "label": e.label, "group": e.group, "iana": e.ianaName, "unicode": e.isUnicode]
    }
    var detect = [[String: Any]]()
    func addDetect(_ data: Data) {
        let (encoding, text) = TextEncoding.detect(data)
        detect.append(["bytes": hex(data), "encoding": encoding.rawValue, "text": text])
    }
    let sample = "Grüße, 世界 👋\r\nsecond line\n"
    for e in TextEncoding.allCases where e.isUnicode { addDetect(e.encode("plain enough text to be recognised\n" + sample)!) }
    for bytes: [UInt8] in [[], Array("hello\n".utf8), [0xEF, 0xBB, 0xBF], [0xEF, 0xBB, 0xBF, 0xEF, 0xBB, 0xBF, 65], [0xFF, 0xFE, 0xFF, 0xFE, 65, 0],
                           [0xFF, 0xFE, 65], [0xFF, 0xFE, 0x00, 0xD8, 65, 0], [0xEF, 0xBB, 0xBF, 0xC3, 0x28], [0x63, 0x61, 0x66, 0xE9],
                           [0x93, 0x68, 0x69, 0x94], [0x81, 0x8D, 0x41], [0xED, 0xA0, 0x80], [0xC0, 0x80], [65, 0, 66], Array(0...255)] {
        addDetect(Data(bytes))
    }
    for text in ["# -*- coding: koi8-r -*-\nПривет, мир\n", "<meta charset=\"windows-1251\">ok", "<meta charset=\"windows-1251\">Grüße",
                 "<?xml version=\"1.0\" encoding=\"utf-16\"?><a/>", "coding: latin1 é", "<?xml version=\"1.0\" encoding=\"Shift_JIS\"?>\n<a>日本</a>"] {
        addDetect(Data(text.utf8))
        if let koi = TextEncoding(name: "koi8-r"), let d = koi.encode(text) { addDetect(d) }
        if let sjis = TextEncoding(name: "shift_jis"), let d = sjis.encode(text) { addDetect(d) }
    }
    for _ in 0..<400 {
        let n = Int.random(in: 0...40, using: &random)
        addDetect(Data((0..<n).map { _ in UInt8.random(in: 0...255, using: &random) }))
    }
    // Mostly-ASCII UTF-16 without a BOM, both ways round.
    for e in [TextEncoding.utf16LENoBOM, .utf16BENoBOM] { addDetect(e.encode("Unmarked UTF-16 text that is long enough.\n")!) }

    var decode = [[String: Any]](), encode = [[String: Any]]()
    let strings = ["Plain ASCII, 123.\n", "café", "Grüße", "→", "Привет", "日本語のテキスト", "中文", "한국어", "שלום", "مرحبا", "Ελληνικά", "ĞŞİ", "👋", "€", "\u{0}\u{1F}"]
    for e in TextEncoding.allCases {
        var samples: [Data] = [Data(0...255)]
        for _ in 0..<30 { samples.append(Data((0..<Int.random(in: 1...16, using: &random)).map { _ in UInt8.random(in: 0...255, using: &random) })) }
        decode.append(["encoding": e.rawValue, "cases": samples.map { [hex($0), orNull(e.decode($0))] as [Any] }])
        encode.append(["encoding": e.rawValue, "cases": strings.map { s -> [Any] in
            [s, orNull(e.encode(s).map(hex)), orNull(e.firstUnsupportedCharacter(in: s).map(String.init))]
        }])
    }
    let names = ["utf-8", "UTF8", "utf-16", "unicode", "utf-16be", "ascii", "latin1", "ISO-8859-1", "iso8859-1", "Shift_JIS", "sjis", "cp932",
                 "gb2312", "GBK", "gb18030", "big5", "euc-kr", "koi8-r", "KOI8-U", "windows-1251", "windows-1252", "cp1252", "macintosh",
                 "x-mac-cyrillic", "ibm437", "cp437", "iso-8859-15", "no-such-thing", "", " utf-8 "]
    let byName = names.map { n -> [Any] in [n, orNull(TextEncoding(name: n)?.rawValue)] }
        + TextEncoding.allCases.map { e -> [Any] in [e.ianaName, orNull(TextEncoding(name: e.ianaName)?.rawValue)] }

    var variables = [[String: Any]]()
    let variableTexts = [
        "/* -*- tab-width: 8; indent-tabs-mode: nil; c-basic-indent: 2 -*- */", "-*- tab-width: 8; indent-tabs-mode: nil -*-",
        "-*- indent-tabs-mode: t -*-", "c-basic-indent: 2", "truncate-lines: 1", "fill-column: 72", "# vim: set my-tab-width: 3",
        "-*- mode: python -*-", "<?xml version=\"1.0\" encoding='Shift_JIS'?>", "<meta http-equiv=\"Content-Type\" content=\"text/html; charset=windows-1252\">",
        "-*- enable-local-variables: nil; tab-width: 8 -*-", String(repeating: "x", count: 2000) + "\n# Local Variables:\n# tab-width: 3\n# End:\n",
        "tab-width: 0", "tab-width: 9999", "c-tab-always-indent: nil", "coding: utf-8", "# coding=latin-1", "mode: \"Shell Script\"",
        "TAB-WIDTH: 2", "x-tab-width: 5", "tab-width = 6", "fill-column: true", "",
    ]
    for t in variableTexts {
        for bom in [false, true] where !bom || t.hasPrefix("coding") {
            let data = (bom ? Data([0xEF, 0xBB, 0xBF]) : Data()) + Data(t.utf8)
            let v = FileVariables(data)
            variables.append(["bytes": hex(data), "tabWidth": orNull(v.tabWidth), "indentWidth": orNull(v.indentWidth),
                              "insertSpaces": orNull(v.insertSpaces), "tabIndents": orNull(v.tabIndents), "wrap": orNull(v.wrap),
                              "longLineColumn": orNull(v.longLineColumn), "encoding": orNull(v.encoding), "mode": orNull(v.mode)])
        }
    }
    return ["list": list, "detect": detect, "decode": decode, "encode": encode, "byName": byName, "fileVariables": variables]
}

// MARK: Syntax tables and detection

private func syntaxFixtures() -> [String: Any] {
    let list = Syntax.allCases.map { s -> [String: Any] in
        ["raw": s.rawValue, "label": s.label, "isMarkup": s.isMarkup, "extensions": s.extensions,
         "lineComment": orNull(s.lineComment.map { [$0.token, $0.atStart] as [Any] }),
         "blockComment": orNull(s.blockComment.map { [$0.open, $0.close] })]
    }
    var detect = [[Any]]()
    var names = Syntax.allCases.flatMap { s in s.extensions.flatMap { ["x.\($0)", "X.\($0.uppercased())"] } }
    names += [".env", ".editorconfig", ".gitconfig", ".gitignore", ".htaccess", "httpd.conf", "Makefile", "GNUmakefile", "Dockerfile",
              "Dockerfile.dev", "Containerfile", "makefile.inc", "Gemfile", "Rakefile", "Podfile", "Jenkinsfile", ".bashrc", ".zshrc",
              "PKGBUILD", "Cargo.lock", "Pipfile", ".clang-format", "notes", "README", "a.unknownext", "archive.tar.gz", "noext."]
    for name in names { detect.append([name, "", Syntax.detect(fileName: name, firstLine: "").rawValue]) }
    for line in ["#!/usr/bin/env python3", "#!/bin/sh\necho", "#!/bin/bash", "#!/usr/bin/env -S deno run", "#!/usr/bin/env node", "#!/usr/bin/ruby",
                 "#!/usr/bin/perl -w", "#!/usr/bin/env lua", "#!/usr/bin/pwsh", "#!/usr/bin/php", "#!/usr/bin/env swift", "#!/usr/bin/make -f",
                 "#! /usr/bin/env zsh", "#!/usr/bin/env fish", "<?xml version=\"1.0\"?>", "<?php echo 1;", "<!DOCTYPE html>", "<html>",
                 "diff --git a/x b/x", "--- a/x\n+++ b/x", "--- a/x", "hello", "", "#!", "# not a shebang"] {
        detect.append(["run", line, Syntax.detect(fileName: "run", firstLine: line).rawValue])
        detect.append([NSNull(), line, Syntax.detect(fileName: nil, firstLine: line).rawValue] as [Any])
    }
    let named = ["python", "Python", "C++", "cpp", "objc", "sh", "bash", "Shell Script", "js", "node", "conf", "ini", "make", "docker",
                 "hcl", "less", "sass", "text", "fundamental", "ts", "rb", "YAML", "go", "nonsense", "", " rust ", "perl"].map { n -> [Any] in
        [n, orNull(Syntax.named(n)?.rawValue)]
    }
    return ["list": list, "detect": detect, "named": named]
}

func writeFixtures(to folder: URL) throws {
    try FileManager.default.createDirectory(at: folder, withIntermediateDirectories: true)
    var random = FixtureRandom(state: 2026)
    print("Writing fixtures to \(folder.path)")
    try write(lexerFixtures(&random), "lexers.json", to: folder)
    try write(lineFixtures(&random), "lines.json", to: folder)
    try write(commandFixtures(&random), "commands.json", to: folder)
    try write(searchFixtures(), "search.json", to: folder)
    try write(encodingFixtures(&random), "encodings.json", to: folder)
    try write(syntaxFixtures(), "syntax.json", to: folder)
}
