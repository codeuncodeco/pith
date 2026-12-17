import Foundation

public enum LineEnding: String, CaseIterable, Sendable {
    case lf, crlf, cr

    public var string: String {
        switch self { case .lf: "\n"; case .crlf: "\r\n"; case .cr: "\r" }
    }

    public var label: String {
        switch self { case .lf: "LF"; case .crlf: "CRLF"; case .cr: "CR" }
    }

    public var menuTitle: String {
        switch self {
        case .lf: "macOS and Unix (LF)"
        case .crlf: "Windows (CRLF)"
        case .cr: "Classic Mac (CR)"
        }
    }

    /// Rewrites every line ending in `text` to this one.
    public func normalize(_ text: String) -> String {
        guard text.utf16.contains(where: { $0 == 10 || $0 == 13 }) else { return text }
        let ending = Array(string.utf16)
        var out = [UInt16]()
        out.reserveCapacity(text.utf16.count)
        var afterCR = false
        for unit in text.utf16 {
            if unit == 13 { out += ending }
            else if unit == 10 { if !afterCR { out += ending } }
            else { out.append(unit) }
            afterCR = unit == 13
        }
        return NSString(characters: out, length: out.count) as String
    }
}

/// How often each line ending occurs in a file.
public struct LineEndingCounts: Equatable, Sendable {
    public var lf = 0, crlf = 0, cr = 0
    public init() {}

    public var isMixed: Bool { [lf, crlf, cr].filter { $0 > 0 }.count > 1 }

    /// The most common ending, or nil for a file with a single line.
    public var dominant: LineEnding? {
        guard lf + crlf + cr > 0 else { return nil }
        if lf >= crlf && lf >= cr { return .lf }
        return crlf >= cr ? .crlf : .cr
    }
}
