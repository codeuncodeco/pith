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
    case plain, apache, batch, c, csharp, config, css, dart, diff, dockerfile, go, html, java, javascript, json
    case kotlin, lua, makefile, markdown, perl, php, powershell, python, ruby, rust, scss, shell, sql, swift
    case terraform, toml, typescript, xml, yaml

    /// Languages written in tags, where typing `>` can close a tag.
    public var isMarkup: Bool { self == .html || self == .xml || self == .php }

    public var label: String {
        switch self {
        case .plain: "Plain Text"
        case .apache: "Apache Config"
        case .batch: "Batch File"
        case .c: "C / C++ / Objective-C"
        case .csharp: "C#"
        case .config: "Config File"
        case .css: "CSS"
        case .dart: "Dart"
        case .diff: "Diff"
        case .dockerfile: "Dockerfile"
        case .go: "Go"
        case .html: "HTML"
        case .java: "Java / Groovy"
        case .javascript: "JavaScript"
        case .json: "JSON"
        case .kotlin: "Kotlin"
        case .lua: "Lua"
        case .makefile: "Makefile"
        case .markdown: "Markdown"
        case .perl: "Perl"
        case .php: "PHP"
        case .powershell: "PowerShell"
        case .python: "Python"
        case .ruby: "Ruby"
        case .rust: "Rust"
        case .scss: "SCSS / Less"
        case .shell: "Shell Script"
        case .sql: "SQL"
        case .swift: "Swift"
        case .terraform: "Terraform"
        case .toml: "TOML"
        case .typescript: "TypeScript"
        case .xml: "XML"
        case .yaml: "YAML"
        }
    }

    /// The token Toggle Comment adds, and whether it goes at the very start of
    /// the line rather than before the shallowest indent.
    public var lineComment: (token: String, atStart: Bool)? {
        switch self {
        case .c, .csharp, .dart, .go, .java, .javascript, .kotlin, .php, .rust, .scss, .swift, .typescript: ("//", false)
        case .apache, .config, .dockerfile, .makefile, .perl, .powershell, .python, .ruby, .shell, .terraform, .toml, .yaml: ("#", true)
        case .lua, .sql: ("--", false)
        case .batch: ("rem", true)
        case .plain, .css, .diff, .html, .json, .markdown, .xml: nil
        }
    }

    public var blockComment: (open: String, close: String)? {
        switch self {
        case .c, .csharp, .css, .dart, .go, .java, .javascript, .kotlin, .php, .rust, .scss, .sql, .swift, .terraform, .typescript: ("/*", "*/")
        case .html, .markdown, .xml: ("<!--", "-->")
        case .lua: ("--[[", "]]")
        case .powershell: ("<#", "#>")
        case .plain, .apache, .batch, .config, .diff, .dockerfile, .json, .makefile, .perl, .python, .ruby, .shell, .toml, .yaml: nil
        }
    }

    public var extensions: [String] {
        switch self {
        case .plain: ["txt", "text", "log", "nfo"]
        case .apache: []
        case .batch: ["bat", "cmd", "nt"]
        case .c: ["c", "cpp", "cxx", "cc", "c++", "h", "hpp", "hxx", "hh", "m", "mm", "inl", "idl", "ino", "cu", "metal"]
        case .csharp: ["cs", "csx"]
        case .config: ["ini", "inf", "cfg", "conf", "properties", "reg", "url", "theme", "env", "editorconfig"]
        case .css: ["css"]
        case .dart: ["dart"]
        case .diff: ["diff", "patch", "rej"]
        case .dockerfile: ["dockerfile", "containerfile"]
        case .go: ["go"]
        case .html: ["html", "htm", "xhtml", "shtml", "vue", "svelte", "astro"]
        case .java: ["java", "jav", "groovy", "gradle", "jenkinsfile"]
        case .javascript: ["js", "mjs", "cjs", "jsx"]
        case .json: ["json", "jsonc", "json5", "geojson", "webmanifest", "ipynb"]
        case .kotlin: ["kt", "kts"]
        case .lua: ["lua", "luau"]
        case .makefile: ["mk", "mak", "make"]
        case .markdown: ["md", "markdown", "mdown", "mkd", "mkdn", "mdx"]
        case .perl: ["pl", "pm", "pod", "cgi"]
        case .php: ["php", "phtml", "phps", "php3", "php4", "php5", "php7", "php8"]
        case .powershell: ["ps1", "psm1", "psd1"]
        case .python: ["py", "pyw", "pyi"]
        case .ruby: ["rb", "rake", "gemspec", "ru", "podspec", "rbw"]
        case .rust: ["rs"]
        case .scss: ["scss", "less"]
        case .shell: ["sh", "bash", "zsh", "ksh", "dash", "fish", "command", "tool"]
        case .sql: ["sql", "ddl", "dml", "psql", "pgsql", "mysql"]
        case .swift: ["swift", "swiftinterface"]
        case .terraform: ["tf", "tfvars", "hcl", "nomad"]
        case .toml: ["toml"]
        case .typescript: ["ts", "tsx", "mts", "cts"]
        case .xml: ["xml", "xsl", "xslt", "xsd", "rss", "atom", "svg", "rdf", "xaml", "plist", "storyboard", "xib", "csproj", "vbproj", "props", "targets", "resx", "wsdl"]
        case .yaml: ["yml", "yaml"]
        }
    }

    private static let byName: [String: Syntax] = [
        ".env": .config, ".editorconfig": .config, ".gitconfig": .config, ".gitmodules": .config, ".npmrc": .config,
        "config": .config, ".gitattributes": .config, ".gitignore": .config, ".dockerignore": .config,
        ".htaccess": .apache, ".htpasswd": .apache, "httpd.conf": .apache, "apache2.conf": .apache,
        "makefile": .makefile, "gnumakefile": .makefile, "dockerfile": .dockerfile, "containerfile": .dockerfile,
        "gemfile": .ruby, "rakefile": .ruby, "podfile": .ruby, "vagrantfile": .ruby, "brewfile": .ruby, "fastfile": .ruby,
        "appfile": .ruby, "guardfile": .ruby, "jenkinsfile": .java,
        ".bashrc": .shell, ".bash_profile": .shell, ".bash_aliases": .shell, ".bash_logout": .shell, ".profile": .shell,
        ".zshrc": .shell, ".zprofile": .shell, ".zshenv": .shell, ".zlogin": .shell, ".kshrc": .shell, "pkgbuild": .shell,
        "cargo.lock": .toml, "pipfile": .toml, "poetry.lock": .toml, ".clang-format": .yaml, ".clang-tidy": .yaml,
    ]

    private static let interpreters: [(String, Syntax)] = [
        ("python", .python), ("node", .javascript), ("deno", .typescript), ("bun", .typescript), ("ts-node", .typescript),
        ("tsx", .typescript), ("bash", .shell), ("zsh", .shell), ("ksh", .shell), ("dash", .shell), ("fish", .shell),
        ("/sh", .shell), (" sh", .shell), ("ruby", .ruby), ("perl", .perl), ("lua", .lua), ("pwsh", .powershell),
        ("php", .php), ("swift", .swift), ("make", .makefile),
    ]

    /// The syntax a file variable such as `mode: python` names: by raw value,
    /// label, an extension, or an interpreter.
    public static func named(_ name: String) -> Syntax? {
        let lower = name.trimmingCharacters(in: .whitespaces).lowercased()
        guard !lower.isEmpty else { return nil }
        if let match = Syntax(rawValue: lower) { return match }
        if let match = allCases.first(where: { $0.label.lowercased() == lower || $0.extensions.contains(lower) }) { return match }
        if let match = interpreters.first(where: { $0.0.trimmingCharacters(in: CharacterSet(charactersIn: "/ ")) == lower }) { return match.1 }
        switch lower {
        case "text", "fundamental", "plain": return .plain
        case "objc", "objective-c", "c++", "cpp": return .c
        case "js", "node": return .javascript
        case "sh", "bash", "zsh": return .shell
        case "conf", "ini", "properties": return .config
        case "make", "gnumakefile": return .makefile
        case "docker": return .dockerfile
        case "hcl": return .terraform
        case "less", "sass": return .scss
        default: return nil
        }
    }

    /// Picks a syntax from the file name, then from the start of the text.
    /// `overrides` maps lowercase extensions to the syntax the user chose for them.
    public static func detect(fileName: String?, firstLine: String, overrides: [String: Syntax] = [:]) -> Syntax {
        if let name = fileName?.lowercased() {
            let ext = (name as NSString).pathExtension
            if !ext.isEmpty, let match = overrides[ext] { return match }
            if let match = byName[name] { return match }
            if name.hasPrefix("dockerfile.") || name.hasPrefix("containerfile.") { return .dockerfile }
            if name.hasPrefix("makefile.") { return .makefile }
            if !ext.isEmpty, let match = allCases.first(where: { $0.extensions.contains(ext) }) { return match }
        }
        let start = firstLine.prefix(200).lowercased()
        if start.hasPrefix("#!") {
            let line = start.prefix { $0 != "\n" && $0 != "\r" }
            if let match = interpreters.first(where: { line.contains($0.0) }) { return match.1 }
        }
        if start.hasPrefix("<?xml") { return .xml }
        if start.hasPrefix("<?php") { return .php }
        if start.hasPrefix("<!doctype html") || start.hasPrefix("<html") { return .html }
        if start.hasPrefix("diff --git ") || start.hasPrefix("--- ") && start.contains("\n+++ ") { return .diff }
        return .plain
    }

    /// Lexes one line, including its line ending, and returns the state for the next.
    /// Token ranges are relative to the start of `line`.
    public func lex<S: TokenSink>(_ line: UnsafeBufferPointer<UInt16>, state: LineState, into sink: inout S) -> LineState {
        let all = 0..<line.count
        switch self {
        case .plain: return 0
        case .c: return CLikeLexer.c.lex(line, all, state, &sink)
        case .csharp: return CLikeLexer.csharp.lex(line, all, state, &sink)
        case .dart: return CLikeLexer.dart.lex(line, all, state, &sink)
        case .go: return CLikeLexer.go.lex(line, all, state, &sink)
        case .java: return CLikeLexer.java.lex(line, all, state, &sink)
        case .javascript: return CLikeLexer.javascript.lex(line, all, state, &sink)
        case .json: return CLikeLexer.json.lex(line, all, state, &sink)
        case .kotlin: return CLikeLexer.kotlin.lex(line, all, state, &sink)
        case .rust: return CLikeLexer.rust.lex(line, all, state, &sink)
        case .swift: return CLikeLexer.swift.lex(line, all, state, &sink)
        case .typescript: return CLikeLexer.typescript.lex(line, all, state, &sink)
        case .css: return CSSLexer.lex(line, all, state, &sink)
        case .scss: return CSSLexer.lex(line, all, state, &sink, lineComments: true)
        case .html: return MarkupLexer(isHTML: true).lex(line, state, &sink)
        case .php: return MarkupLexer(isHTML: true, php: true).lex(line, state, &sink)
        case .xml: return MarkupLexer(isHTML: false).lex(line, state, &sink)
        case .python: return PythonLexer.lex(line, all, state, &sink)
        case .config, .toml: return ConfigLexer.lex(line, all, state, &sink)
        case .apache: return ScriptLexer.apache.lex(line, all, state, &sink)
        case .batch: return ScriptLexer.batch.lex(line, all, state, &sink)
        case .dockerfile: return ScriptLexer.dockerfile.lex(line, all, state, &sink)
        case .lua: return ScriptLexer.lua.lex(line, all, state, &sink)
        case .makefile: return ScriptLexer.makefile.lex(line, all, state, &sink)
        case .perl: return ScriptLexer.perl.lex(line, all, state, &sink)
        case .powershell: return ScriptLexer.powershell.lex(line, all, state, &sink)
        case .ruby: return ScriptLexer.ruby.lex(line, all, state, &sink)
        case .shell: return ScriptLexer.shell.lex(line, all, state, &sink)
        case .sql: return ScriptLexer.sql.lex(line, all, state, &sink)
        case .terraform: return ScriptLexer.terraform.lex(line, all, state, &sink)
        case .markdown: return MarkdownLexer.lex(line, all, state, &sink)
        case .yaml: return YAMLLexer.lex(line, all, state, &sink)
        case .diff: return DiffLexer.lex(line, all, state, &sink)
        }
    }
}
