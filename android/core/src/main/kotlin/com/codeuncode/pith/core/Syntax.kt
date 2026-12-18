package com.codeuncode.pith.core

import com.codeuncode.pith.core.lexers.CLikeLexer
import com.codeuncode.pith.core.lexers.CSSLexer
import com.codeuncode.pith.core.lexers.ConfigLexer
import com.codeuncode.pith.core.lexers.DiffLexer
import com.codeuncode.pith.core.lexers.MarkdownLexer
import com.codeuncode.pith.core.lexers.MarkupLexer
import com.codeuncode.pith.core.lexers.PythonLexer
import com.codeuncode.pith.core.lexers.ScriptLexer
import com.codeuncode.pith.core.lexers.YAMLLexer

enum class TokenKind {
    KEYWORD, TYPE, STRING, NUMBER, COMMENT, TAG, ATTRIBUTE, PROPERTY, PREPROCESSOR, ESCAPE;

    /** The name the Mac version and the fixtures use, such as "keyword". */
    val raw: String = name.lowercase()

    companion object {
        private val all = entries.toTypedArray()
        fun of(ordinal: Int): TokenKind = all[ordinal]
    }
}

/**
 * Receives tokens, with ranges relative to the start of the line. [wantsTokens]
 * is false when only the line state is needed, which lets lexers skip keyword lookups.
 */
interface TokenSink {
    val wantsTokens: Boolean
    fun token(start: Int, end: Int, kind: TokenKind)
}

object NullSink : TokenSink {
    override val wantsTokens: Boolean get() = false
    override fun token(start: Int, end: Int, kind: TokenKind) {}
}

/** Collects tokens in flat arrays. Empty tokens are dropped. Call [clear] to reuse it. */
class ArraySink : TokenSink {
    override val wantsTokens: Boolean get() = true
    private var data = IntArray(48)
    var count = 0
        private set

    override fun token(start: Int, end: Int, kind: TokenKind) {
        if (end <= start) return
        if (count * 3 + 3 > data.size) data = data.copyOf(data.size * 2)
        val k = count * 3
        data[k] = start
        data[k + 1] = end
        data[k + 2] = kind.ordinal
        count++
    }

    fun start(i: Int): Int = data[i * 3]
    fun end(i: Int): Int = data[i * 3 + 1]
    fun kind(i: Int): TokenKind = TokenKind.of(data[i * 3 + 2])
    fun clear() { count = 0 }
}

/**
 * A line of UTF-16 units: `chars[offset, offset + count)`. `get(i)` returns unit `i`
 * of the line as an Int, so lexers read it as the Mac version reads its buffer.
 * Reuse one with [reset] to lex many lines without allocating.
 */
class Units(chars: CharArray = CharArray(0), offset: Int = 0, count: Int = 0) {
    var chars: CharArray = chars
        private set
    var offset: Int = offset
        private set
    var count: Int = count
        private set

    // What the last skipString or closeQuote found, instead of returning a tuple.
    @JvmField internal var closed = false
    @JvmField internal var escaped = false

    fun reset(chars: CharArray, offset: Int, count: Int): Units {
        this.chars = chars
        this.offset = offset
        this.count = count
        return this
    }

    operator fun get(i: Int): Int = chars[offset + i].code
}

/** Everything a lexer carries from one line to the next, as the Mac version's UInt32. Zero is the start of a file. */
typealias LineState = Int

data class LineComment(val token: String, val atStart: Boolean)
data class BlockComment(val open: String, val close: String)

enum class Syntax {
    PLAIN, APACHE, BATCH, C, CSHARP, CONFIG, CSS, DART, DIFF, DOCKERFILE, GO, HTML, JAVA, JAVASCRIPT, JSON,
    KOTLIN, LUA, MAKEFILE, MARKDOWN, PERL, PHP, POWERSHELL, PYTHON, RUBY, RUST, SCSS, SHELL, SQL, SWIFT,
    TERRAFORM, TOML, TYPESCRIPT, XML, YAML;

    /** The Mac version's raw value, such as "csharp". */
    val raw: String = name.lowercase()

    /** Languages written in tags, where typing `>` can close a tag. */
    val isMarkup: Boolean get() = this == HTML || this == XML || this == PHP

    val label: String
        get() = when (this) {
            PLAIN -> "Plain Text"
            APACHE -> "Apache Config"
            BATCH -> "Batch File"
            C -> "C / C++ / Objective-C"
            CSHARP -> "C#"
            CONFIG -> "Config File"
            CSS -> "CSS"
            DART -> "Dart"
            DIFF -> "Diff"
            DOCKERFILE -> "Dockerfile"
            GO -> "Go"
            HTML -> "HTML"
            JAVA -> "Java / Groovy"
            JAVASCRIPT -> "JavaScript"
            JSON -> "JSON"
            KOTLIN -> "Kotlin"
            LUA -> "Lua"
            MAKEFILE -> "Makefile"
            MARKDOWN -> "Markdown"
            PERL -> "Perl"
            PHP -> "PHP"
            POWERSHELL -> "PowerShell"
            PYTHON -> "Python"
            RUBY -> "Ruby"
            RUST -> "Rust"
            SCSS -> "SCSS / Less"
            SHELL -> "Shell Script"
            SQL -> "SQL"
            SWIFT -> "Swift"
            TERRAFORM -> "Terraform"
            TOML -> "TOML"
            TYPESCRIPT -> "TypeScript"
            XML -> "XML"
            YAML -> "YAML"
        }

    /**
     * The token Toggle Comment adds, and whether it goes at the very start of
     * the line rather than before the shallowest indent.
     */
    val lineComment: LineComment?
        get() = when (this) {
            C, CSHARP, DART, GO, JAVA, JAVASCRIPT, KOTLIN, PHP, RUST, SCSS, SWIFT, TYPESCRIPT -> LineComment("//", false)
            APACHE, CONFIG, DOCKERFILE, MAKEFILE, PERL, POWERSHELL, PYTHON, RUBY, SHELL, TERRAFORM, TOML, YAML -> LineComment("#", true)
            LUA, SQL -> LineComment("--", false)
            BATCH -> LineComment("rem", true)
            PLAIN, CSS, DIFF, HTML, JSON, MARKDOWN, XML -> null
        }

    val blockComment: BlockComment?
        get() = when (this) {
            C, CSHARP, CSS, DART, GO, JAVA, JAVASCRIPT, KOTLIN, PHP, RUST, SCSS, SQL, SWIFT, TERRAFORM, TYPESCRIPT -> BlockComment("/*", "*/")
            HTML, MARKDOWN, XML -> BlockComment("<!--", "-->")
            LUA -> BlockComment("--[[", "]]")
            POWERSHELL -> BlockComment("<#", "#>")
            PLAIN, APACHE, BATCH, CONFIG, DIFF, DOCKERFILE, JSON, MAKEFILE, PERL, PYTHON, RUBY, SHELL, TOML, YAML -> null
        }

    val extensions: List<String>
        get() = when (this) {
            PLAIN -> listOf("txt", "text", "log", "nfo")
            APACHE -> listOf()
            BATCH -> listOf("bat", "cmd", "nt")
            C -> listOf("c", "cpp", "cxx", "cc", "c++", "h", "hpp", "hxx", "hh", "m", "mm", "inl", "idl", "ino", "cu", "metal")
            CSHARP -> listOf("cs", "csx")
            CONFIG -> listOf("ini", "inf", "cfg", "conf", "properties", "reg", "url", "theme", "env", "editorconfig")
            CSS -> listOf("css")
            DART -> listOf("dart")
            DIFF -> listOf("diff", "patch", "rej")
            DOCKERFILE -> listOf("dockerfile", "containerfile")
            GO -> listOf("go")
            HTML -> listOf("html", "htm", "xhtml", "shtml", "vue", "svelte", "astro")
            JAVA -> listOf("java", "jav", "groovy", "gradle", "jenkinsfile")
            JAVASCRIPT -> listOf("js", "mjs", "cjs", "jsx")
            JSON -> listOf("json", "jsonc", "json5", "geojson", "webmanifest", "ipynb")
            KOTLIN -> listOf("kt", "kts")
            LUA -> listOf("lua", "luau")
            MAKEFILE -> listOf("mk", "mak", "make")
            MARKDOWN -> listOf("md", "markdown", "mdown", "mkd", "mkdn", "mdx")
            PERL -> listOf("pl", "pm", "pod", "cgi")
            PHP -> listOf("php", "phtml", "phps", "php3", "php4", "php5", "php7", "php8")
            POWERSHELL -> listOf("ps1", "psm1", "psd1")
            PYTHON -> listOf("py", "pyw", "pyi")
            RUBY -> listOf("rb", "rake", "gemspec", "ru", "podspec", "rbw")
            RUST -> listOf("rs")
            SCSS -> listOf("scss", "less")
            SHELL -> listOf("sh", "bash", "zsh", "ksh", "dash", "fish", "command", "tool")
            SQL -> listOf("sql", "ddl", "dml", "psql", "pgsql", "mysql")
            SWIFT -> listOf("swift", "swiftinterface")
            TERRAFORM -> listOf("tf", "tfvars", "hcl", "nomad")
            TOML -> listOf("toml")
            TYPESCRIPT -> listOf("ts", "tsx", "mts", "cts")
            XML -> listOf("xml", "xsl", "xslt", "xsd", "rss", "atom", "svg", "rdf", "xaml", "plist", "storyboard", "xib", "csproj",
                "vbproj", "props", "targets", "resx", "wsdl")
            YAML -> listOf("yml", "yaml")
        }

    /**
     * Lexes one line, including its line ending, and returns the state for the next.
     * Token ranges are relative to the start of [line].
     */
    fun lex(line: Units, state: LineState, sink: TokenSink): LineState {
        val end = line.count
        return when (this) {
            PLAIN -> 0
            C -> CLikeLexer.c.lex(line, 0, end, state, sink)
            CSHARP -> CLikeLexer.csharp.lex(line, 0, end, state, sink)
            DART -> CLikeLexer.dart.lex(line, 0, end, state, sink)
            GO -> CLikeLexer.go.lex(line, 0, end, state, sink)
            JAVA -> CLikeLexer.java.lex(line, 0, end, state, sink)
            JAVASCRIPT -> CLikeLexer.javascript.lex(line, 0, end, state, sink)
            JSON -> CLikeLexer.json.lex(line, 0, end, state, sink)
            KOTLIN -> CLikeLexer.kotlin.lex(line, 0, end, state, sink)
            RUST -> CLikeLexer.rust.lex(line, 0, end, state, sink)
            SWIFT -> CLikeLexer.swift.lex(line, 0, end, state, sink)
            TYPESCRIPT -> CLikeLexer.typescript.lex(line, 0, end, state, sink)
            CSS -> CSSLexer.lex(line, 0, end, state, sink)
            SCSS -> CSSLexer.lex(line, 0, end, state, sink, lineComments = true)
            HTML -> MarkupLexer.html.lex(line, state, sink)
            PHP -> MarkupLexer.php.lex(line, state, sink)
            XML -> MarkupLexer.xml.lex(line, state, sink)
            PYTHON -> PythonLexer.lex(line, 0, end, state, sink)
            CONFIG, TOML -> ConfigLexer.lex(line, 0, end, state, sink)
            APACHE -> ScriptLexer.apache.lex(line, 0, end, state, sink)
            BATCH -> ScriptLexer.batch.lex(line, 0, end, state, sink)
            DOCKERFILE -> ScriptLexer.dockerfile.lex(line, 0, end, state, sink)
            LUA -> ScriptLexer.lua.lex(line, 0, end, state, sink)
            MAKEFILE -> ScriptLexer.makefile.lex(line, 0, end, state, sink)
            PERL -> ScriptLexer.perl.lex(line, 0, end, state, sink)
            POWERSHELL -> ScriptLexer.powershell.lex(line, 0, end, state, sink)
            RUBY -> ScriptLexer.ruby.lex(line, 0, end, state, sink)
            SHELL -> ScriptLexer.shell.lex(line, 0, end, state, sink)
            SQL -> ScriptLexer.sql.lex(line, 0, end, state, sink)
            TERRAFORM -> ScriptLexer.terraform.lex(line, 0, end, state, sink)
            MARKDOWN -> MarkdownLexer.lex(line, 0, end, state, sink)
            YAML -> YAMLLexer.lex(line, 0, end, state, sink)
            DIFF -> DiffLexer.lex(line, 0, end, state, sink)
        }
    }

    /** Lexes `chars[start, end)` as one line. Allocates a small [Units]; reuse one with the other overload in loops. */
    fun lex(chars: CharArray, start: Int, end: Int, state: LineState, sink: TokenSink): LineState =
        lex(Units(chars, start, end - start), state, sink)

    companion object {
        private val all = entries.toList()

        fun fromRaw(raw: String): Syntax? = all.firstOrNull { it.raw == raw }

        private val byName: Map<String, Syntax> = mapOf(
            ".env" to CONFIG, ".editorconfig" to CONFIG, ".gitconfig" to CONFIG, ".gitmodules" to CONFIG, ".npmrc" to CONFIG,
            "config" to CONFIG, ".gitattributes" to CONFIG, ".gitignore" to CONFIG, ".dockerignore" to CONFIG,
            ".htaccess" to APACHE, ".htpasswd" to APACHE, "httpd.conf" to APACHE, "apache2.conf" to APACHE,
            "makefile" to MAKEFILE, "gnumakefile" to MAKEFILE, "dockerfile" to DOCKERFILE, "containerfile" to DOCKERFILE,
            "gemfile" to RUBY, "rakefile" to RUBY, "podfile" to RUBY, "vagrantfile" to RUBY, "brewfile" to RUBY, "fastfile" to RUBY,
            "appfile" to RUBY, "guardfile" to RUBY, "jenkinsfile" to JAVA,
            ".bashrc" to SHELL, ".bash_profile" to SHELL, ".bash_aliases" to SHELL, ".bash_logout" to SHELL, ".profile" to SHELL,
            ".zshrc" to SHELL, ".zprofile" to SHELL, ".zshenv" to SHELL, ".zlogin" to SHELL, ".kshrc" to SHELL, "pkgbuild" to SHELL,
            "cargo.lock" to TOML, "pipfile" to TOML, "poetry.lock" to TOML, ".clang-format" to YAML, ".clang-tidy" to YAML,
        )

        private val interpreters: List<Pair<String, Syntax>> = listOf(
            "python" to PYTHON, "node" to JAVASCRIPT, "deno" to TYPESCRIPT, "bun" to TYPESCRIPT, "ts-node" to TYPESCRIPT,
            "tsx" to TYPESCRIPT, "bash" to SHELL, "zsh" to SHELL, "ksh" to SHELL, "dash" to SHELL, "fish" to SHELL,
            "/sh" to SHELL, " sh" to SHELL, "ruby" to RUBY, "perl" to PERL, "lua" to LUA, "pwsh" to POWERSHELL,
            "php" to PHP, "swift" to SWIFT, "make" to MAKEFILE,
        )

        /**
         * The syntax a file variable such as `mode: python` names: by raw value,
         * label, an extension, or an interpreter.
         */
        fun named(name: String): Syntax? {
            val lower = name.trim { it == ' ' || it == '\t' || Character.getType(it) == Character.SPACE_SEPARATOR.toInt() }.lowercase()
            if (lower.isEmpty()) return null
            fromRaw(lower)?.let { return it }
            all.firstOrNull { it.label.lowercase() == lower || lower in it.extensions }?.let { return it }
            interpreters.firstOrNull { it.first.trim('/', ' ') == lower }?.let { return it.second }
            return when (lower) {
                "text", "fundamental", "plain" -> PLAIN
                "objc", "objective-c", "c++", "cpp" -> C
                "js", "node" -> JAVASCRIPT
                "sh", "bash", "zsh" -> SHELL
                "conf", "ini", "properties" -> CONFIG
                "make", "gnumakefile" -> MAKEFILE
                "docker" -> DOCKERFILE
                "hcl" -> TERRAFORM
                "less", "sass" -> SCSS
                else -> null
            }
        }

        /**
         * Picks a syntax from the file name, then from the start of the text.
         * [overrides] maps lowercase extensions to the syntax the user chose for them.
         */
        fun detect(fileName: String?, firstLine: CharSequence, overrides: Map<String, Syntax> = emptyMap()): Syntax {
            if (fileName != null) {
                val name = fileName.lowercase()
                val ext = pathExtension(name)
                if (ext.isNotEmpty()) overrides[ext]?.let { return it }
                byName[name]?.let { return it }
                if (name.startsWith("dockerfile.") || name.startsWith("containerfile.")) return DOCKERFILE
                if (name.startsWith("makefile.")) return MAKEFILE
                if (ext.isNotEmpty()) all.firstOrNull { ext in it.extensions }?.let { return it }
            }
            val start = prefixCharacters(firstLine, 200).lowercase()
            if (start.startsWith("#!")) {
                // Swift compares Characters, and CRLF is one Character that is neither "\n" nor "\r".
                var stop = 0
                while (stop < start.length) {
                    val c = start[stop]
                    if (c == '\n') break
                    if (c == '\r') {
                        if (stop + 1 < start.length && start[stop + 1] == '\n') { stop += 2; continue }
                        break
                    }
                    stop++
                }
                val line = start.substring(0, stop)
                interpreters.firstOrNull { it.first in line }?.let { return it.second }
            }
            if (start.startsWith("<?xml")) return XML
            if (start.startsWith("<?php")) return PHP
            if (start.startsWith("<!doctype html") || start.startsWith("<html")) return HTML
            if (start.startsWith("diff --git ") || start.startsWith("--- ") && "\n+++ " in start) return DIFF
            return PLAIN
        }

        /** NSString's pathExtension: after the last dot of the last path component, if that dot isn't first. */
        internal fun pathExtension(path: String): String {
            var end = path.length
            while (end > 1 && path[end - 1] == '/') end--
            val component = path.substring(path.lastIndexOf('/', end - 1) + 1, end)
            val dot = component.lastIndexOf('.')
            if (dot <= 0) return ""
            val ext = component.substring(dot + 1)
            return if (' ' in ext) "" else ext
        }

        /**
         * The first [n] characters, as Swift's `prefix` counts them. Code points with
         * any combining marks after them stand in for Swift's grapheme clusters.
         */
        private fun prefixCharacters(text: CharSequence, n: Int): String {
            var i = 0
            var taken = 0
            while (i < text.length && taken < n) {
                val c = text[i]
                if (c == '\r' && i + 1 < text.length && text[i + 1] == '\n') { i += 2; taken++; continue }
                i += Character.charCount(Character.codePointAt(text, i))
                while (i < text.length) {
                    val next = Character.codePointAt(text, i)
                    val type = Character.getType(next)
                    val extend = type == Character.NON_SPACING_MARK.toInt() || type == Character.ENCLOSING_MARK.toInt() ||
                        type == Character.COMBINING_SPACING_MARK.toInt() || next == 0x200D || next in 0xFE00..0xFE0F ||
                        next in 0x1F3FB..0x1F3FF
                    if (!extend) break
                    i += Character.charCount(next)
                }
                taken++
            }
            return text.subSequence(0, i).toString()
        }
    }
}
