import Foundation

/// The encodings Pith reads and writes: Unicode, plus Notepad2's code pages
/// that macOS can convert. A byte order mark is part of the identity, so an
/// unedited file is always written back exactly as it was.
public struct TextEncoding: Hashable, Sendable, CustomStringConvertible {
    public let rawValue: String
    public let label: String
    /// The family it appears under in menus, such as "Cyrillic".
    public let group: String
    private let kind: Kind

    private enum Kind: Hashable, Sendable {
        case utf8(bom: Bool)
        case utf16(bigEndian: Bool, bom: Bool)
        case legacy(CFStringEncoding)
    }

    public var description: String { label }

    public init?(rawValue: String) {
        guard let found = Self.allCases.first(where: { $0.rawValue == rawValue }) else { return nil }
        self = found
    }

    private init(_ rawValue: String, _ label: String, _ group: String, _ kind: Kind) {
        self.rawValue = rawValue
        self.label = label
        self.group = group
        self.kind = kind
    }

    public static let utf8 = TextEncoding("utf8", "UTF-8", "Unicode", .utf8(bom: false))
    public static let utf8BOM = TextEncoding("utf8BOM", "UTF-8 with BOM", "Unicode", .utf8(bom: true))
    public static let utf16LE = TextEncoding("utf16LE", "UTF-16 LE", "Unicode", .utf16(bigEndian: false, bom: true))
    public static let utf16BE = TextEncoding("utf16BE", "UTF-16 BE", "Unicode", .utf16(bigEndian: true, bom: true))
    public static let utf16LENoBOM = TextEncoding("utf16LENoBOM", "UTF-16 LE, no BOM", "Unicode", .utf16(bigEndian: false, bom: false))
    public static let utf16BENoBOM = TextEncoding("utf16BENoBOM", "UTF-16 BE, no BOM", "Unicode", .utf16(bigEndian: true, bom: false))
    public static let windows1252 = codePage(1252, "windows1252", "Western European (Windows-1252)")!
    public static let latin1 = codePage(28591, "latin1", "Western European (ISO-8859-1)")!
    public static let macRoman = codePage(10000, "macRoman", "Western European (Mac)")!

    private static func codePage(_ page: UInt32, _ rawValue: String? = nil, _ label: String) -> TextEncoding? {
        let cf = CFStringConvertWindowsCodepageToEncoding(page)
        guard cf != kCFStringEncodingInvalidId, CFStringIsEncodingAvailable(cf) else { return nil }
        let group = label.components(separatedBy: " (").first ?? label
        return TextEncoding(rawValue ?? "cp\(page)", label, group, .legacy(cf))
    }

    /// Notepad2's list, less UTF-7 and the system "ANSI" and "OEM" code pages,
    /// which mean nothing on a Mac. Those macOS can't convert are left out.
    public static let allCases: [TextEncoding] = {
        let unicode = [utf8, utf8BOM, utf16LE, utf16BE, utf16LENoBOM, utf16BENoBOM]
        let pages: [(UInt32, String)] = [
            (28596, "Arabic (ISO-8859-6)"), (10004, "Arabic (Mac)"), (1256, "Arabic (Windows-1256)"),
            (775, "Baltic (DOS-775)"), (28594, "Baltic (ISO-8859-4)"), (1257, "Baltic (Windows-1257)"),
            (852, "Central European (DOS-852)"), (28592, "Central European (ISO-8859-2)"), (10029, "Central European (Mac)"),
            (1250, "Central European (Windows-1250)"), (936, "Chinese Simplified (GBK)"), (54936, "Chinese Simplified (GB18030)"),
            (10008, "Chinese Simplified (Mac)"), (950, "Chinese Traditional (Big5)"), (10002, "Chinese Traditional (Mac)"),
            (10082, "Croatian (Mac)"), (866, "Cyrillic (DOS-866)"), (28595, "Cyrillic (ISO-8859-5)"), (20866, "Cyrillic (KOI8-R)"),
            (21866, "Cyrillic (KOI8-U)"), (10007, "Cyrillic (Mac)"), (1251, "Cyrillic (Windows-1251)"),
            (28603, "Estonian (ISO-8859-13)"), (863, "French Canadian (DOS-863)"), (737, "Greek (DOS-737)"),
            (28597, "Greek (ISO-8859-7)"), (10006, "Greek (Mac)"), (1253, "Greek (Windows-1253)"), (869, "Greek, Modern (DOS-869)"),
            (862, "Hebrew (DOS-862)"), (28598, "Hebrew (ISO-8859-8)"), (10005, "Hebrew (Mac)"), (1255, "Hebrew (Windows-1255)"),
            (861, "Icelandic (DOS-861)"), (10079, "Icelandic (Mac)"), (10001, "Japanese (Mac)"), (932, "Japanese (Shift-JIS)"),
            (10003, "Korean (Mac)"), (949, "Korean (Windows-949)"), (28593, "Latin 3 (ISO-8859-3)"), (28605, "Latin 9 (ISO-8859-15)"),
            (865, "Nordic (DOS-865)"), (437, "OEM United States (DOS-437)"), (860, "Portuguese (DOS-860)"),
            (10010, "Romanian (Mac)"), (10021, "Thai (Mac)"), (874, "Thai (Windows-874)"), (857, "Turkish (DOS-857)"),
            (28599, "Turkish (ISO-8859-9)"), (10081, "Turkish (Mac)"), (1254, "Turkish (Windows-1254)"), (10017, "Ukrainian (Mac)"),
            (1258, "Vietnamese (Windows-1258)"), (850, "Western European (DOS-850)"), (37, "IBM EBCDIC (US-Canada)"),
        ]
        let legacy = pages.compactMap { codePage($0.0, nil, $0.1) } + [windows1252, latin1, macRoman]
        return unicode + legacy.sorted { $0.label.localizedStandardCompare($1.label) == .orderedAscending }
    }()

    /// Finds an encoding from a name such as "utf-8", "Shift_JIS" or "latin1",
    /// as written in file variables and charset declarations.
    public init?(name: String) {
        let lower = name.trimmingCharacters(in: .whitespaces).lowercased()
        switch lower {
        case "utf-8", "utf8": self = .utf8; return
        case "utf-16", "utf16", "utf-16le", "unicode": self = .utf16LENoBOM; return
        case "utf-16be", "unicodebe": self = .utf16BENoBOM; return
        case "ascii", "us-ascii": self = .utf8; return
        case "latin1", "latin-1", "iso8859-1": self = .latin1; return
        default: break
        }
        // macOS gives these names different IDs from the Windows code pages
        // Notepad2 uses for them, so they're matched by Notepad2's alias lists.
        if let page = Self.aliases[lower.filter { $0.isLetter || $0.isNumber }], let found = TextEncoding(rawValue: "cp\(page)") {
            self = found
            return
        }
        let cf = CFStringConvertIANACharSetNameToEncoding(lower as CFString)
        guard cf != kCFStringEncodingInvalidId else { return nil }
        let page = CFStringConvertEncodingToWindowsCodepage(cf)
        let found = Self.allCases.first { if case .legacy(let e) = $0.kind { e == cf } else { false } }
            ?? Self.allCases.first { if case .legacy(let e) = $0.kind { page != 0 && page != UInt32.max && CFStringConvertEncodingToWindowsCodepage(e) == page } else { false } }
        guard let found else { return nil }
        self = found
    }

    private static let aliases: [String: Int] = {
        var map = [String: Int]()
        for (page, names) in [
            (932, "shiftjis shiftjs csshiftjis cswindows31j mskanji xmscp932 xsjis sjis windows31j cp932"),
            (936, "gb2312 chinese cngb csgb2312 csgb231280 gb231280 gbk cp936 windows936"),
            (950, "big5 cnbig5 csbig5 xxbig5 cp950 windows950"),
            (949, "windows949 ksc56011987 csksc5601 euckr isoir149 korean ksc56011989 cp949"),
            (54936, "gb18030"),
        ] { for name in names.split(separator: " ") { map[String(name)] = page } }
        return map
    }()

    /// Unicode encodings can hold any text, so saving in them never loses characters.
    public var isUnicode: Bool { if case .legacy = kind { false } else { true } }

    /// The name used in charset and encoding declarations.
    public var ianaName: String {
        switch kind {
        case .utf8: "utf-8"
        case .utf16(let big, _): big ? "utf-16be" : "utf-16le"
        case .legacy(let cf): (CFStringConvertEncodingToIANACharSetName(cf) as String?)?.lowercased() ?? rawValue
        }
    }

    var bom: [UInt8] {
        switch kind {
        case .utf8(true): [0xEF, 0xBB, 0xBF]
        case .utf16(false, true): [0xFF, 0xFE]
        case .utf16(true, true): [0xFE, 0xFF]
        default: []
        }
    }

    private var legacy: String.Encoding? {
        if case .legacy(let cf) = kind { return String.Encoding(rawValue: CFStringConvertEncodingToNSStringEncoding(cf)) }
        return nil
    }

    // MARK: Decoding

    /// Returns nil unless the text can be turned back into exactly the same bytes.
    public func decode(_ data: Data) -> String? {
        guard data.starts(with: bom) else { return nil }
        let body = data.dropFirst(bom.count)
        switch kind {
        case .utf8:
            // Invalid bytes are replaced, so the text is only valid if nothing changed.
            // Foundation's own UTF-8 decoder drops byte order marks.
            let text = String(decoding: body, as: UTF8.self)
            return Data(text.utf8) == body ? text : nil
        case .utf16(let big, _):
            return decodeUTF16(body, bigEndian: big)
        case .legacy:
            guard let text = String(data: body, encoding: legacy!) else { return nil }
            return text.data(using: legacy!) == body ? text : nil
        }
    }

    private func decodeUTF16(_ body: Data, bigEndian: Bool) -> String? {
        guard body.count % 2 == 0 else { return nil }
        var units = [UInt16](repeating: 0, count: body.count / 2)
        _ = units.withUnsafeMutableBytes { body.copyBytes(to: $0) }
        if bigEndian { for i in units.indices { units[i] = units[i].byteSwapped } }
        // A lone surrogate would be silently replaced later on, so reject it here.
        var i = 0
        while i < units.count {
            if UTF16.isLeadSurrogate(units[i]) {
                guard i + 1 < units.count, UTF16.isTrailSurrogate(units[i + 1]) else { return nil }
                i += 2
            } else if UTF16.isTrailSurrogate(units[i]) {
                return nil
            } else {
                i += 1
            }
        }
        return NSString(characters: units, length: units.count) as String
    }

    // MARK: Encoding

    /// Returns nil if the encoding cannot represent every character.
    public func encode(_ text: String) -> Data? {
        if let legacy { return text.data(using: legacy, allowLossyConversion: false) }
        var data = Data(bom)
        switch kind {
        case .utf8:
            data.append(contentsOf: text.utf8)
        case .utf16(let big, _):
            var units = Array(text.utf16)
            if big { for i in units.indices { units[i] = units[i].byteSwapped } }
            units.withUnsafeBytes { data.append(contentsOf: $0) }
        case .legacy:
            return nil
        }
        return data
    }

    /// The first character that `encode` cannot represent, for error messages.
    public func firstUnsupportedCharacter(in text: String) -> Character? {
        guard let legacy else { return nil }
        var known = Set<Character>()
        return text.first { c in
            !c.isASCII && known.insert(c).inserted && !String(c).canBeConverted(to: legacy)
        }
    }

    // MARK: Detection

    /// Follows the order Notepad2 uses: marked Unicode, an encoding the file
    /// declares (`coding:`, `charset=`, `<?xml encoding=…?>`), unmarked UTF-16,
    /// valid UTF-8, then an 8-bit fallback. Latin-1 accepts any bytes at all,
    /// so this always succeeds.
    public static func detect(_ data: Data, declarations: Bool = true) -> (encoding: TextEncoding, text: String) {
        for candidate in [utf8BOM, utf16LE, utf16BE] where data.starts(with: candidate.bom) {
            if let text = candidate.decode(data) { return (candidate, text) }
        }
        // Only code pages: UTF-8 is found anyway, and a wrong UTF-16 claim would
        // garble the text. Text that is valid UTF-8 beyond ASCII keeps UTF-8, as
        // the declaration is then most likely out of date.
        if declarations, let name = FileVariables(data).encoding, let declared = TextEncoding(name: name), !declared.isUnicode,
           data.allSatisfy({ $0 < 0x80 }) || utf8.decode(data) == nil, let text = declared.decode(data) {
            return (declared, text)
        }
        if let guess = unmarkedUTF16(data), let text = guess.decode(data) { return (guess, text) }
        for candidate in [utf8, windows1252] {
            if let text = candidate.decode(data) { return (candidate, text) }
        }
        return (latin1, latin1.decode(data)!)
    }

    /// Mostly-Latin UTF-16 has a zero in nearly every high byte and almost none
    /// in the low bytes.
    private static func unmarkedUTF16(_ data: Data) -> TextEncoding? {
        guard data.count >= 4, data.count % 2 == 0 else { return nil }
        let sample = data.prefix(4096)
        var zeros = [0, 0]
        for (i, byte) in sample.enumerated() where byte == 0 { zeros[i & 1] += 1 }
        let pairs = sample.count / 2
        if zeros[1] * 10 >= pairs * 7, zeros[0] * 20 <= pairs { return .utf16LENoBOM }
        if zeros[0] * 10 >= pairs * 7, zeros[1] * 20 <= pairs { return .utf16BENoBOM }
        return nil
    }
}

/// Settings a file can carry for itself, in Emacs style or as a charset
/// declaration: `-*- tab-width: 4; mode: python -*-`, `<?xml encoding="…"?>`.
/// Read from the first 512 bytes, or the last 512 if the start has none.
/// From Notepad2's FileVars_Init.
public struct FileVariables: Equatable, Sendable {
    public var tabWidth: Int?
    public var indentWidth: Int?
    public var insertSpaces: Bool?
    public var tabIndents: Bool?
    public var wrap: Bool?
    public var longLineColumn: Int?
    public var encoding: String?
    public var mode: String?

    public var isEmpty: Bool { self == FileVariables() }

    public init() {}

    public init(_ data: Data) {
        let window = 511
        self.init(text: String(decoding: data.prefix(window), as: Unicode.ASCII.self), allowEncoding: !data.starts(with: [0xEF, 0xBB, 0xBF]))
        if isEmpty, data.count > window + 1 {
            self.init(text: String(decoding: data.suffix(window), as: Unicode.ASCII.self), allowEncoding: !data.starts(with: [0xEF, 0xBB, 0xBF]))
        }
    }

    init(text: String, allowEncoding: Bool) {
        let s = text.lowercased()
        if Self.int(s, "enable-local-variables") == 0 { return }
        tabWidth = Self.int(s, "tab-width").map { min(max($0, 1), 256) }
        indentWidth = Self.int(s, "c-basic-indent").map { min(max($0, 0), 256) }
        insertSpaces = Self.int(s, "indent-tabs-mode").map { $0 == 0 }
        tabIndents = Self.int(s, "c-tab-always-indent").map { $0 != 0 }
        wrap = Self.int(s, "truncate-lines").map { $0 == 0 }
        longLineColumn = Self.int(s, "fill-column").map { min(max($0, 0), 4096) }
        if allowEncoding { encoding = Self.string(s, "encoding") ?? Self.string(s, "charset") ?? Self.string(s, "coding") }
        mode = Self.string(s, "mode")
    }

    /// Where the value after `name:` or `name=` starts, with `name` not part of a longer word.
    private static func valueStart(_ s: String, _ name: String) -> (String.Index, quoted: Bool)? {
        var from = s.startIndex
        while let found = s.range(of: name, range: from..<s.endIndex) {
            from = found.upperBound
            if found.lowerBound > s.startIndex {
                let before = s[s.index(before: found.lowerBound)]
                if before.isLetter || before.isNumber || before == "-" || before == "_" { continue }
            }
            var i = found.upperBound
            while i < s.endIndex, s[i] == " " { i = s.index(after: i) }
            guard i < s.endIndex, s[i] == ":" || s[i] == "=" else { continue }
            var quoted = false
            while i < s.endIndex, ":=\"' \t".contains(s[i]) {
                if s[i] == "\"" || s[i] == "'" { quoted = true }
                i = s.index(after: i)
            }
            return (i, quoted)
        }
        return nil
    }

    static func int(_ s: String, _ name: String) -> Int? {
        guard let (start, _) = valueStart(s, name) else { return nil }
        let token = s[start...].prefix(31).prefix { $0.isLetter || $0.isNumber }
        if let n = Int(token) { return n }
        if token.hasPrefix("t") { return 1 }
        if token.hasPrefix("n") || token.hasPrefix("f") { return 0 }
        return nil
    }

    static func string(_ s: String, _ name: String) -> String? {
        guard let (start, quoted) = valueStart(s, name) else { return nil }
        let token = s[start...].prefix(31).prefix { $0.isLetter || $0.isNumber || "+-/_.".contains($0) || (quoted && $0 == " ") }
        let value = token.trimmingCharacters(in: CharacterSet(charactersIn: " \t:=\"'"))
        return value.isEmpty ? nil : value
    }
}
