/// Small ASCII helpers shared by the lexers.
@inline(__always) func ch(_ c: Unicode.Scalar) -> UInt16 { UInt16(truncatingIfNeeded: c.value) }

extension UInt16 {
    @inline(__always) var isDigit: Bool { self >= 48 && self <= 57 }
    @inline(__always) var isLetter: Bool { (self | 32) >= 97 && (self | 32) <= 122 }
    /// Letters, digits, underscore, dollar and anything outside ASCII.
    @inline(__always) var isWord: Bool { isLetter || isDigit || self == 95 || self == 36 || self >= 128 }
    @inline(__always) var isBlank: Bool { self == 32 || self == 9 }
    @inline(__always) var isNewline: Bool { self == 10 || self == 13 }
}

extension UnsafeBufferPointer where Element == UInt16 {
    @inline(__always) func at(_ i: Int, _ end: Int) -> UInt16 { i < end ? self[i] : 0 }

    /// Case-insensitive match of a lowercase ASCII string.
    func matches(_ lowercase: StaticString, at i: Int, _ end: Int) -> Bool {
        let n = lowercase.utf8CodeUnitCount
        guard i >= 0, i + n <= end else { return false }
        for k in 0..<n {
            let u = self[i + k], want = UInt16(lowercase.utf8Start[k])
            if u != want && !(u.isLetter && (u | 32) == want) { return false }
        }
        return true
    }

    func skipWord(_ i: Int, _ end: Int) -> Int {
        var i = i
        while i < end, self[i].isWord { i += 1 }
        return i
    }

    func skipBlanks(_ i: Int, _ end: Int) -> Int {
        var i = i
        while i < end, self[i].isBlank { i += 1 }
        return i
    }

    /// Returns the end of the number starting at `i`: 42, 0xFF, 1.5e-3, 10px, 1_000.
    func skipNumber(_ i: Int, _ end: Int) -> Int {
        let isHex = self[i] == 48 && (at(i + 1, end) | 32) == 120
        var i = i
        while i < end {
            let c = self[i]
            if c.isWord || c == 46 || c == 37 { i += 1 }
            else if c == 43 || c == 45, !isHex, (self[i - 1] | 32) == 101, at(i + 1, end).isDigit { i += 1 }
            else { break }
        }
        return i
    }

    /// Returns the position after the closing quote. `closed` is false if the line
    /// ran out first; `escaped` is true if it ended in a backslash.
    func skipString(_ start: Int, _ end: Int, quote: UInt16) -> (end: Int, closed: Bool, escaped: Bool) {
        var i = start
        while i < end {
            let c = self[i]
            if c == quote { return (i + 1, true, false) }
            if c == 92 {
                if at(i + 1, end).isNewline || i + 1 == end { return (end, false, true) }
                i += 2
            } else if c.isNewline {
                return (i, false, false)
            } else {
                i += 1
            }
        }
        return (end, false, false)
    }
}

/// A set of ASCII words that can be tested without creating strings.
/// With `ignoreCase`, ASCII letters match in either case, as SQL and batch keywords do.
struct WordSet {
    private let hashes: Set<UInt64>
    private let ignoreCase: Bool

    init(_ words: String, ignoreCase: Bool = false) {
        self.ignoreCase = ignoreCase
        hashes = Set(words.split(whereSeparator: \.isWhitespace).map { Self.hash($0.utf16, ignoreCase) })
    }

    private static func hash<C: Sequence>(_ units: C, _ ignoreCase: Bool) -> UInt64 where C.Element == UInt16 {
        var h: UInt64 = 0xcbf29ce484222325
        for u in units { h = (h ^ UInt64(ignoreCase && u.isLetter ? u | 32 : u)) &* 0x100000001b3 }
        return h
    }

    func contains(_ c: Units, _ range: Range<Int>) -> Bool {
        range.count <= 24 && hashes.contains(Self.hash(c[range], ignoreCase))
    }
}
