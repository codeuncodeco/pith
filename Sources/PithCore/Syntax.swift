import Foundation

public enum TokenKind: UInt8, CaseIterable, Sendable {
    case keyword, type, string, number, comment, tag, attribute, property, preprocessor, escape
}

/// Receives tokens. `wantsTokens` is false when only the line state is needed,
/// which lets lexers skip keyword lookups.
public protocol TokenSink {
    static var wantsTokens: Bool { get }
    mutating func token(_ range: Range<Int>, _ kind: TokenKind)
}

struct NullSink: TokenSink {
    static var wantsTokens: Bool { false }
    @inline(__always) mutating func token(_ range: Range<Int>, _ kind: TokenKind) {}
}

public struct ArraySink: TokenSink {
    public static var wantsTokens: Bool { true }
    public var tokens: [(range: Range<Int>, kind: TokenKind)] = []
    public init() {}
    public mutating func token(_ range: Range<Int>, _ kind: TokenKind) {
        if !range.isEmpty { tokens.append((range, kind)) }
    }
}

typealias Units = UnsafeBufferPointer<UInt16>

/// Everything a lexer carries from one line to the next. Zero is the start of a file.
public typealias LineState = UInt32

public enum Syntax: String, CaseIterable, Sendable {
    case plain, c, config, css, html, javascript, json, python, xml

    /// Languages written in tags, where typing `>` can close a tag.
    public var isMarkup: Bool { self == .html || self == .xml }

    /// The token Toggle Comment adds, and whether it goes at the very start of
    /// the line rather than before the shallowest indent.
    public var lineComment: (token: String, atStart: Bool)? {
        switch self {
        case .c, .javascript: ("//", false)
        case .python, .config: ("#", true)
        case .plain, .css, .html, .json, .xml: nil
        }
    }

    public var blockComment: (open: String, close: String)? {
        switch self {
        case .c, .javascript, .css: ("/*", "*/")
        case .html, .xml: ("<!--", "-->")
        case .plain, .json, .python, .config: nil
        }
    }

    public var label: String {
        switch self {
        case .plain: "Plain Text"
        case .c: "C / C++"
        case .config: "Config File"
        case .css: "CSS"
        case .html: "HTML"
        case .javascript: "JavaScript"
        case .json: "JSON"
        case .python: "Python"
        case .xml: "XML"
        }
    }

    private var extensions: [String] {
        switch self {
        case .plain: ["txt", "text", "log", "nfo"]
        case .c: ["c", "cpp", "cxx", "cc", "h", "hpp", "hxx", "hh", "m", "mm", "inl", "idl"]
        case .config: ["ini", "inf", "cfg", "conf", "properties", "reg", "url", "theme", "toml", "env"]
        case .css: ["css"]
        case .html: ["html", "htm", "xhtml", "shtml", "vue", "svelte"]
        case .javascript: ["js", "mjs", "cjs", "jsx", "ts", "tsx"]
        case .json: ["json", "jsonc", "geojson", "webmanifest"]
        case .python: ["py", "pyw", "pyi"]
        case .xml: ["xml", "xsl", "xslt", "xsd", "rss", "atom", "svg", "rdf", "xaml", "plist", "storyboard", "xib"]
        }
    }

    private static let byName: [String: Syntax] = [
        ".env": .config, ".editorconfig": .config, ".gitconfig": .config, ".gitmodules": .config,
        ".npmrc": .config, "config": .config, ".htaccess": .config,
    ]

    /// Picks a syntax from the file name, then from the start of the text.
    public static func detect(fileName: String?, firstLine: String) -> Syntax {
        if let name = fileName?.lowercased() {
            if let match = byName[name] { return match }
            let ext = (name as NSString).pathExtension
            if !ext.isEmpty, let match = allCases.first(where: { $0.extensions.contains(ext) }) { return match }
        }
        let start = firstLine.prefix(200).lowercased()
        if start.hasPrefix("#!") {
            if start.contains("python") { return .python }
            if start.contains("node") || start.contains("deno") || start.contains("bun") { return .javascript }
        }
        if start.hasPrefix("<?xml") { return .xml }
        if start.hasPrefix("<!doctype html") || start.hasPrefix("<html") { return .html }
        return .plain
    }

    /// Lexes one line, including its line ending, and returns the state for the next.
    /// Token ranges are relative to the start of `line`.
    public func lex<S: TokenSink>(_ line: UnsafeBufferPointer<UInt16>, state: LineState, into sink: inout S) -> LineState {
        let all = 0..<line.count
        switch self {
        case .plain: return 0
        case .c: return CLikeLexer.c.lex(line, all, state, &sink)
        case .javascript: return CLikeLexer.javascript.lex(line, all, state, &sink)
        case .json: return CLikeLexer.json.lex(line, all, state, &sink)
        case .css: return CSSLexer.lex(line, all, state, &sink)
        case .html: return MarkupLexer(isHTML: true).lex(line, state, &sink)
        case .xml: return MarkupLexer(isHTML: false).lex(line, state, &sink)
        case .python: return PythonLexer.lex(line, all, state, &sink)
        case .config: return ConfigLexer.lex(line, all, state, &sink)
        }
    }
}
