import Foundation
import PithCore

// Text commands, written with `|` for the caret and `[` `]` around a selection.

func parse(_ marked: String) -> (String, [NSRange]) {
    var out = "", ranges = [NSRange](), start: Int?
    for c in marked {
        switch c {
        case "|": ranges.append(NSRange(location: out.utf16.count, length: 0))
        case "[": start = out.utf16.count
        case "]": ranges.append(NSRange(location: start!, length: out.utf16.count - start!)); start = nil
        default: out.append(c)
        }
    }
    return (out, ranges.isEmpty ? [NSRange(location: 0, length: 0)] : ranges)
}

func mark(_ text: String, _ ranges: [NSRange]) -> String {
    var units = Array(text.utf16)
    for r in ranges.sorted(by: { $0.location > $1.location }) {
        if r.length == 0 { units.insert(124, at: r.location) }
        else { units.insert(93, at: NSMaxRange(r)); units.insert(91, at: r.location) }
    }
    return String(utf16CodeUnits: units, count: units.count)
}

func apply(_ marked: String, tab: Int = 4, spaces: Bool = true, eol: LineEnding = .lf,
           _ command: (EditContext) -> TextChange?) -> String? {
    let (text, ranges) = parse(marked)
    let ctx = EditContext(text: text as NSString, selections: ranges, tabWidth: tab, insertSpaces: spaces, lineEnding: eol)
    guard let change = command(ctx) else { return nil }
    let result = (text as NSString).replacingCharacters(in: change.range, with: change.replacement)
    // The trimmed change must give the same text.
    if let small = change.trimmed(in: text as NSString) {
        let again = (text as NSString).replacingCharacters(in: small.range, with: small.replacement)
        check(again == result, "trimmed change differs for \(marked.debugDescription)")
    }
    return mark(result, change.selections)
}

func expect(_ marked: String, _ want: String?, tab: Int = 4, spaces: Bool = true, eol: LineEnding = .lf,
            _ command: (EditContext) -> TextChange?, line: UInt = #line) {
    let got = apply(marked, tab: tab, spaces: spaces, eol: eol, command)
    check(got == want, "\(marked.debugDescription)\n   got  \(got.debugDescription)\n   want \(want.debugDescription)", line: line)
}

func commandChecks() {
    // Indent
    expect("[a\nb]\n", "[    a\n    b\n]") { LineCommands.shiftIndent($0, by: 1) }
    expect("    if|", "if|") { LineCommands.shiftIndent($0, by: -1) }
    expect("\tx|", "x|", spaces: false) { LineCommands.shiftIndent($0, by: -1) }
    expect("[a\n\nb]", "[\ta\n\n\tb]", spaces: false) { LineCommands.shiftIndent($0, by: 1) }

    // Moving, duplicating, deleting
    expect("a\nb|\nc\n", "b|\na\nc\n") { LineCommands.move($0, up: true) }
    expect("a\nb|", "b|\na") { LineCommands.move($0, up: true) }
    expect("a|\nb", "b\na|") { LineCommands.move($0, up: false) }
    expect("a|\r\nb\r\n", "b\r\na|\r\n") { LineCommands.move($0, up: false) }
    expect("[a\nb\n]c\n", "c\n[a\nb\n]") { LineCommands.move($0, up: false) }
    expect("a|\nb", nil) { LineCommands.move($0, up: true) }
    expect("a\nb|", nil) { LineCommands.move($0, up: false) }
    expect("a|\nb", "a\na|\nb") { LineCommands.duplicate($0) }
    expect("a\nb|", "a\nb\nb|") { LineCommands.duplicate($0) }
    expect("a\nb|\nc", "a\n|c") { LineCommands.delete($0) }
    expect("a\nb|", "|a") { LineCommands.delete($0) }

    // Joining and wrapping
    expect("a|\n  b\nc", "[a b]\nc") { LineCommands.join($0) }
    expect("[x\ny\nz]\n", "[x y z]\n") { LineCommands.join($0) }
    expect("one\ntwo\n\n\nthree\nfour|", "[one two\n\nthree four]") { LineCommands.joinParagraphs($0) }
    expect("aaa bbb ccc ddd|", "[aaa bbb\nccc ddd]") { LineCommands.wrap($0, column: 7) }
    expect("  aa bb cc|", "[  aa\n  bb\n  cc]") { LineCommands.wrap($0, column: 6) }
    expect("short|\n", nil) { LineCommands.wrap($0, column: 70).flatMap { $0.trimmed(in: "short\n") } }

    // Comments
    expect("int a;|\n", "// int a;|\n") { LineCommands.toggleLineComment($0, token: "//", atStart: false) }
    expect("// int a;|\n", "int a;|\n") { LineCommands.toggleLineComment($0, token: "//", atStart: false) }
    expect("[  a\n    b]\n", "[  // a\n  //   b\n]") { LineCommands.toggleLineComment($0, token: "//", atStart: false) }
    expect("[  a\n\n  b]", "[#   a\n\n#   b]") { LineCommands.toggleLineComment($0, token: "#", atStart: true) }
    expect("[  -- x\n  y]", "[  x\n  y]") { LineCommands.toggleLineComment($0, token: "--", atStart: true) }

    // Selecting
    let words = "  hello world  " as NSString
    check(LineCommands.selectWordOrLine(words, NSRange(location: 4, length: 0)) == NSRange(location: 2, length: 5), "select word")
    check(LineCommands.selectWordOrLine(words, NSRange(location: 0, length: 0)) == NSRange(location: 2, length: 5), "select next word")
    check(LineCommands.selectWordOrLine(words, NSRange(location: 2, length: 5)) == NSRange(location: 2, length: 13), "then the line")
    let lines = "a\nb\nc" as NSString
    check(LineCommands.selectLines(lines, NSRange(location: 0, length: 0)) == NSRange(location: 0, length: 2), "select line")
    check(LineCommands.selectLines(lines, NSRange(location: 0, length: 2)) == NSRange(location: 0, length: 4), "select another line")
    let blocks = "a\nb\n\nc\nd\n\n\ne" as NSString
    check(LineCommands.blockBoundary(blocks, from: 0, forward: true) == 5, "next block")
    check(LineCommands.blockBoundary(blocks, from: 5, forward: true) == 11, "next block again")
    check(LineCommands.blockBoundary(blocks, from: 11, forward: false) == 5, "previous block")
    check(LineCommands.blockBoundary(blocks, from: 6, forward: false) == 5, "start of this block")

    // Block
    expect("a[bc]d", "a([bc])d") { BlockCommands.enclose($0, open: "(", close: ")") }
    expect("a|d", "a<b>|</b>d") { BlockCommands.enclose($0, open: "<b>", close: "</b>") }
    expect("a[bc]d", "a[bc]bcd") { BlockCommands.duplicateSelection($0) }
    expect("[ab\nabcd\na]", "[ab  \nabcd\na   ]") { BlockCommands.padWithSpaces($0) }
    expect("ab\ncd\n|", "b\nd\n|") { BlockCommands.stripFirstCharacter($0) }
    expect("ab\ncd\n|", "a\nc\n|") { BlockCommands.stripLastCharacter($0) }
    expect("a  \nb\t\n|", "a\nb\n|") { BlockCommands.stripTrailingBlanks($0) }
    expect("  a   b \t c  \nd|", "a b c\nd|") { BlockCommands.compressWhitespace($0) }
    expect("a\n\n \nb\n\n|", "a\nb\n|") { BlockCommands.removeBlankLines($0, merge: false) }
    expect("a\n\n\nb\n|", "a\n\nb\n|") { BlockCommands.removeBlankLines($0, merge: true) }
    expect("[a\nb\nc]", "[1. a\n2. b\n3. c]") { BlockCommands.modifyLines($0, prefix: "$(N). ", append: "", firstLineNumber: 1) }
    expect("[" + (1...10).map { "x\($0)" }.joined(separator: "\n") + "]",
           "[" + (1...10).map { "<\(String(format: "%02d", $0))>x\($0)" }.joined(separator: "\n") + "]") {
        BlockCommands.modifyLines($0, prefix: "<$(0N)>", append: "", firstLineNumber: 1)
    }
    expect("a|", "|a;  5") { BlockCommands.modifyLines($0, prefix: "", append: ";  $(L)", firstLineNumber: 5) }
    expect("[ab\nabcd]", "[  ab\nabcd]") { BlockCommands.align($0, .right) }
    expect("[ab\nabcd]", "[ ab\nabcd]") { BlockCommands.align($0, .center) }
    expect("[  a  b\n  abcde]", "[  a   b\n  abcde]") { BlockCommands.align($0, .justify) }
    expect("[   a b\n  cd]", "[  a b\n  cd]") { BlockCommands.align($0, .left) }

    // Sort
    expect("c\na\nb\n|", "|a\nb\nc\n") { BlockCommands.sort($0, []) }
    expect("[c\na\nb]", "[c\nb\na]") { BlockCommands.sort($0, [.descending]) }
    expect("b\na\nb\n|", "|a\nb\n") { BlockCommands.sort($0, [.mergeDuplicates]) }
    expect("b\na\nb\nc|", "|a\nc") { BlockCommands.sort($0, [.removeDuplicates]) }
    expect("b\na\nb\n|", "|b\nb\n") { BlockCommands.sort($0, [.removeUnique]) }
    expect("10\n9\n|", "|9\n10\n") { BlockCommands.sort($0, [.numbers]) }
    expect("B\na\nc|", "|a\nB\nc") { BlockCommands.sort($0, [.ignoreCase]) }
    expect("x b\ny a\n|", "|y a\nx b\n") { BlockCommands.sort($0, [.byColumn], column: 2) }
    expect("b\r\na|", "|a\r\nb", eol: .crlf) { BlockCommands.sort($0, []) }
    var seeded = SeededRandom(state: 7)
    let shuffled = apply("1\n2\n3\n4\n5\n6\n7\n8|") { BlockCommands.sort($0, [.shuffle], column: 0, random: &seeded) }
    check(shuffled.map { Set($0.replacingOccurrences(of: "|", with: "").split(separator: "\n")) } == Set((1...8).map { Substring(String($0)) }), "shuffle keeps every line")

    // Convert
    expect("[hello world]", "[HELLO WORLD]") { ConvertCommands.changeCase($0, .upper) }
    expect("hel|lo x", "HEL|LO x") { ConvertCommands.changeCase($0, .upper) }
    expect("[hELLO wORLD's]", "[Hello World's]") { ConvertCommands.changeCase($0, .title) }
    expect("[hello. WORLD]", "[Hello. World]") { ConvertCommands.changeCase($0, .sentence) }
    expect("[aB ß]", "[Ab SS]") { ConvertCommands.changeCase($0, .invert) }
    expect("\ta\tb|", "    a   b|") { ConvertCommands.tabsToSpaces($0, indentOnly: false) }
    expect("\ta\tb|", "    a\tb|") { ConvertCommands.tabsToSpaces($0, indentOnly: true) }
    expect("        a|", "\t\ta|") { ConvertCommands.spacesToTabs($0, indentOnly: false) }
    expect("a       b|", "a\t\tb|") { ConvertCommands.spacesToTabs($0, indentOnly: false) }
    expect("a       b|", "a\tb|", tab: 8) { ConvertCommands.spacesToTabs($0, indentOnly: false) }
    expect("a       b|", nil) { ConvertCommands.spacesToTabs($0, indentOnly: true) }
    expect("😀\ta|", "😀   a|") { ConvertCommands.tabsToSpaces($0, indentOnly: false) }

    // Special
    expect("[a b/c]", "[a%20b%2Fc]") { ConvertCommands.urlEncode($0) }
    expect("[a%20b%2Fc]", "[a b/c]") { ConvertCommands.urlDecode($0) }
    expect("[a\"b\\c]", "[a\\\"b\\\\c]") { ConvertCommands.escapeC($0) }
    expect("[a\\\"b\\\\c\\n]", "[a\"b\\c\\n]") { ConvertCommands.unescapeC($0) }
    expect("[é]", "[\\xE9]") { ConvertCommands.characterToHex($0) }
    expect("|€", "[\\u20AC]") { ConvertCommands.characterToHex($0) }
    expect("|😀", "[\\U0001F600]") { ConvertCommands.characterToHex($0) }
    expect("[\\x41]", "[A]") { ConvertCommands.hexToCharacter($0) }
    expect("\\[u00e9]", "[é]") { ConvertCommands.hexToCharacter($0) }
    expect("[0x1F600]", "[😀]") { ConvertCommands.hexToCharacter($0) }
    expect("[009]", "[010]") { ConvertCommands.step($0, by: 1) }
    expect("[0x0F]", "[0x10]") { ConvertCommands.step($0, by: 1) }
    expect("[0xAB]", "[0xAA]") { ConvertCommands.step($0, by: -1) }
    expect("v12| px", "v13| px") { ConvertCommands.step($0, by: 1) }
    expect("x = 0x1|f;", "x = 0x20|;") { ConvertCommands.step($0, by: 1) }
    expect("[0]", nil) { ConvertCommands.step($0, by: -1) }
    expect("[-3]", nil) { ConvertCommands.step($0, by: 1) }
    let braces = "a(b[c]d)" as NSString
    check(ConvertCommands.matchingBrace(braces, near: 8)! == (7, 1), "brace before the caret")
    check(ConvertCommands.matchingBrace(braces, near: 3)! == (3, 5), "brace after the caret")
    check(ConvertCommands.matchingBrace("((" as NSString, near: 0)!.match == nil, "unmatched brace")
    check(ConvertCommands.matchingBrace("abc" as NSString, near: 1) == nil, "no brace")
    let then = Date(timeIntervalSince1970: 0)
    let stamp = apply("x $Date: 2001/01/01 $|") { ConvertCommands.updateTimestamps($0, now: then) }
    check(stamp?.contains("$Date: 19") == true || stamp?.contains("$Date: 1970") == true, "timestamp updated: \(stamp ?? "nil")")
    check(ConvertCommands.transformBackslashes("a\\tb\\x41\\u00e9\\\\n") == "a\tbAé\\n", "backslashes")

    // Search
    func regex(_ q: SearchQuery) -> NSRegularExpression { try! q.expression() }
    let hay = "abcb" as NSString
    let b = regex(SearchQuery("b"))
    check(TextSearch.next(b, in: hay, from: NSRange(location: 0, length: 0), backwards: false, wrap: true)! == (NSRange(location: 1, length: 1), false), "find next")
    check(TextSearch.next(b, in: hay, from: NSRange(location: 1, length: 1), backwards: false, wrap: true)! == (NSRange(location: 3, length: 1), false), "find again")
    check(TextSearch.next(b, in: hay, from: NSRange(location: 3, length: 1), backwards: false, wrap: true)! == (NSRange(location: 1, length: 1), true), "find wraps")
    check(TextSearch.next(b, in: hay, from: NSRange(location: 3, length: 1), backwards: false, wrap: false) == nil, "no wrap")
    check(TextSearch.next(b, in: hay, from: NSRange(location: 3, length: 1), backwards: true, wrap: true)! == (NSRange(location: 1, length: 1), false), "find previous")
    check(TextSearch.next(b, in: hay, from: NSRange(location: 1, length: 1), backwards: true, wrap: true)! == (NSRange(location: 3, length: 1), true), "previous wraps")
    let long = String(repeating: "x", count: 300_000) + "needle" + String(repeating: "y", count: 300_000) as NSString
    check(TextSearch.next(regex(SearchQuery("needle")), in: long, from: NSRange(location: long.length, length: 0), backwards: true, wrap: false)?.range.location == 300_000, "previous far away")
    let caret = regex(SearchQuery("^", regex: true))
    check(TextSearch.next(caret, in: "a\nb" as NSString, from: NSRange(location: 0, length: 0), backwards: false, wrap: false)?.range.location == 2, "empty match moves on")
    check(TextSearch.all(regex(SearchQuery("cat", wholeWord: true)), in: "cat concat cat." as NSString).count == 2, "whole word")
    check(TextSearch.all(regex(SearchQuery("cat", wordStart: true)), in: "cat concat catalog" as NSString).count == 2, "word start")
    check(TextSearch.all(regex(SearchQuery("CAT", caseSensitive: true)), in: "cat CAT" as NSString).count == 1, "match case")
    check(TextSearch.all(regex(SearchQuery("a.c")), in: "abc a.c" as NSString).count == 1, "plain text is literal")
    check(TextSearch.all(regex(SearchQuery("a\\tb", backslashes: true)), in: "a\tb" as NSString).count == 1, "backslashes in plain text")
    check(TextSearch.all(regex(SearchQuery("\\<b", regex: true)), in: "ab b" as NSString) == [NSRange(location: 3, length: 1)], "Notepad2 word start")
    func replaced(_ text: String, _ q: SearchQuery, clipboard: String? = nil) -> String? {
        let ns = text as NSString
        guard let r = TextSearch.replaceAll(try! q.expression(), in: ns, range: NSRange(location: 0, length: ns.length),
                                           template: q.template(clipboard: clipboard), keepSelection: false) else { return nil }
        return ns.replacingCharacters(in: r.change.range, with: r.change.replacement)
    }
    check(replaced("abcb", SearchQuery("b", replacement: "x")) == "axcx", "replace all")
    check(replaced("ab", SearchQuery("(a)(b)", replacement: "\\2\\1", regex: true)) == "ba", "groups with backslashes")
    check(replaced("ab", SearchQuery("(a)(b)", replacement: "$2-$1", regex: true)) == "b-a", "groups with dollars")
    check(replaced("a,b", SearchQuery(",", replacement: "\\n", regex: true)) == "a\nb", "line break in a replacement")
    check(replaced("a$b", SearchQuery("$", replacement: "\\", regex: false)) == "a\\b", "plain replacement is literal")
    check(replaced("x", SearchQuery("x", replacement: "^c"), clipboard: "$1\\") == "$1\\", "^c is the clipboard")
    check(replaced("abc", SearchQuery("z")) == nil, "nothing to replace")
}
