import Foundation

/// What the `pith` command asks the app to do. It travels as JSON inside the
/// Apple event that opens the files, so the app needs no URL scheme.
public struct OpenRequest: Codable, Equatable, Sendable {
    public struct File: Codable, Equatable, Sendable {
        public var path: String
        public var line: Int?
        public var column: Int?

        public init(path: String, line: Int? = nil, column: Int? = nil) {
            self.path = path
            self.line = line
            self.column = column
        }
    }

    public var files: [File] = []
    /// Text to select the first match of.
    public var find: String?
    /// A `TextEncoding` raw value.
    public var encoding: String?
    /// A `LineEnding` raw value.
    public var lineEnding: String?
    /// A `Syntax` raw value.
    public var syntax: String?
    public var newDocument = false
    public var clipboard = false
    /// Text read from standard input, for a new document.
    public var text: String?
    /// Set when the command waits; the app announces each closed document with it.
    public var waitToken: String?

    public init() {}

    /// The Apple event parameter holding the request.
    public static let eventKeyword: UInt32 = 0x50_69_52_71   // 'PiRq'
    /// Posted through the distributed notification centre, with the wait token as the object.
    public static let closedNotification = "com.codeuncode.pith.documentClosed"

    public var json: String {
        let encoder = JSONEncoder()
        encoder.outputFormatting = .sortedKeys
        return String(decoding: (try? encoder.encode(self)) ?? Data(), as: UTF8.self)
    }

    public init?(json: String) {
        guard let value = try? JSONDecoder().decode(OpenRequest.self, from: Data(json.utf8)) else { return nil }
        self = value
    }

    /// The number of documents the app will open for this request.
    public var documentCount: Int {
        files.count + (newDocument ? 1 : 0) + (clipboard ? 1 : 0) + (text != nil ? 1 : 0)
    }
}

/// The command line, parsed.
public enum CommandLineAction: Equatable {
    case open(OpenRequest, wait: Bool, readStandardInput: Bool)
    case help
    case version
}

public struct CommandLineError: Error, Equatable, CustomStringConvertible {
    public let description: String
    init(_ description: String) { self.description = description }
}

public enum PithCommandLine {
    public static let usage = """
    Usage: pith [options] [file[:line[:column]] ...]

    Opens files in Pith. Files that don't exist yet open empty and are
    created when saved.

      -l, --line LINE[:COLUMN]  Go to a line, and column, in the first file
      -f, --find TEXT           Select the first match of TEXT
      -e, --encoding NAME       Read and save as NAME, e.g. utf-8, windows-1251, shift_jis
          --lf, --crlf, --cr    Convert the line endings
      -s, --syntax NAME         Colour as a language, e.g. python or markdown
      -n, --new                 Open a new, empty document
      -c, --clipboard           Open a new document holding the clipboard
      -w, --wait                Wait until the documents are closed, for Git and
                                other tools that start an editor
      -                         Read text from standard input. Piped input is
                                read anyway when no files are given.
      -h, --help                Show this help
      -v, --version             Show the version

    Example: git config --global core.editor "pith --wait"
    """

    /// - Parameters:
    ///   - arguments: the arguments, without the program name.
    ///   - directory: where relative paths start from.
    ///   - inputIsPiped: whether standard input is a pipe or file rather than a terminal.
    ///   - exists: whether a path exists, so `name:12` can still be a real file name.
    public static func parse(_ arguments: [String], directory: String, inputIsPiped: Bool,
                             exists: (String) -> Bool = { FileManager.default.fileExists(atPath: $0) }) throws -> CommandLineAction {
        var request = OpenRequest()
        var wait = false, readInput = false, onlyFiles = false
        var line: (Int, Int?)?
        var i = 0

        func value(_ option: String) throws -> String {
            i += 1
            guard i < arguments.count else { throw CommandLineError("\(option) needs a value.") }
            return arguments[i]
        }

        while i < arguments.count {
            let argument = arguments[i]
            if onlyFiles || !argument.hasPrefix("-") || argument == "-" {
                if argument == "-" && !onlyFiles { readInput = true } else { request.files.append(file(argument, directory: directory, exists: exists)) }
                i += 1
                continue
            }
            var option = argument, inline: String?
            if argument.hasPrefix("--"), let equals = argument.firstIndex(of: "=") {
                option = String(argument[..<equals])
                inline = String(argument[argument.index(after: equals)...])
            }
            func take() throws -> String {
                if let inline { return inline }
                return try value(option)
            }
            switch option {
            case "--": onlyFiles = true
            case "-h", "--help": return .help
            case "-v", "--version": return .version
            case "-w", "--wait": wait = true
            case "-n", "--new": request.newDocument = true
            case "-c", "--clipboard": request.clipboard = true
            case "--lf": request.lineEnding = LineEnding.lf.rawValue
            case "--crlf": request.lineEnding = LineEnding.crlf.rawValue
            case "--cr": request.lineEnding = LineEnding.cr.rawValue
            case "-f", "--find":
                let text = try take()
                guard !text.isEmpty else { throw CommandLineError("--find needs some text.") }
                request.find = text
            case "-l", "--line":
                let text = try take()
                guard let parsed = position(text) else { throw CommandLineError("“\(text)” isn’t a line number, or LINE:COLUMN.") }
                line = parsed
            case "-e", "--encoding":
                let name = try take()
                guard let encoding = TextEncoding(name: name) else { throw CommandLineError("Pith doesn’t know the encoding “\(name)”.") }
                request.encoding = encoding.rawValue
            case "-s", "--syntax":
                let name = try take()
                guard let syntax = Syntax.named(name) else {
                    throw CommandLineError("Pith doesn’t know the language “\(name)”. Try one of: "
                        + Syntax.allCases.map(\.rawValue).joined(separator: ", ") + ".")
                }
                request.syntax = syntax.rawValue
            default:
                throw CommandLineError("Unknown option \(argument). Run pith --help to see the options.")
            }
            i += 1
        }

        if let (number, column) = line {
            if request.files.isEmpty { throw CommandLineError("--line needs a file to go to.") }
            request.files[0].line = number
            request.files[0].column = column
        }
        if request.files.isEmpty, !request.newDocument, !request.clipboard, inputIsPiped { readInput = true }
        return .open(request, wait: wait, readStandardInput: readInput)
    }

    /// "12" or "12:5", with lines and columns counted from 1.
    static func position(_ text: String) -> (Int, Int?)? {
        let parts = text.split(separator: ":", omittingEmptySubsequences: false)
        guard (1...2).contains(parts.count), let line = Int(parts[0]), line > 0 else { return nil }
        if parts.count == 1 { return (line, nil) }
        guard let column = Int(parts[1]), column > 0 else { return nil }
        return (line, column)
    }

    /// An absolute path, taking a `:line` or `:line:column` suffix off the end
    /// unless the whole name is a file that exists.
    static func file(_ argument: String, directory: String, exists: (String) -> Bool) -> OpenRequest.File {
        func absolute(_ path: String) -> String {
            let expanded = (path as NSString).expandingTildeInPath
            let full = expanded.hasPrefix("/") ? expanded : (directory as NSString).appendingPathComponent(expanded)
            return (full as NSString).standardizingPath
        }
        let whole = absolute(argument)
        if exists(whole) { return .init(path: whole) }
        let parts = argument.split(separator: ":", omittingEmptySubsequences: false)
        for count in [2, 1] where parts.count > count {
            let tail = parts.suffix(count).joined(separator: ":")
            let head = parts.dropLast(count).joined(separator: ":")
            if !head.isEmpty, let (line, column) = position(tail) {
                return .init(path: absolute(head), line: line, column: column)
            }
        }
        return .init(path: whole)
    }
}
