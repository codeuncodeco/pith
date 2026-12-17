import Foundation

/// The encodings Pith reads and writes. A byte order mark is part of the
/// identity, so an unedited file is always written back exactly as it was.
public enum TextEncoding: String, CaseIterable, Sendable {
    case utf8, utf8BOM
    case utf16LE, utf16BE          // with BOM
    case utf16LENoBOM, utf16BENoBOM
    case windows1252, latin1, macRoman

    public var label: String {
        switch self {
        case .utf8: "UTF-8"
        case .utf8BOM: "UTF-8 with BOM"
        case .utf16LE: "UTF-16 LE"
        case .utf16BE: "UTF-16 BE"
        case .utf16LENoBOM: "UTF-16 LE, no BOM"
        case .utf16BENoBOM: "UTF-16 BE, no BOM"
        case .windows1252: "Windows-1252"
        case .latin1: "ISO Latin-1"
        case .macRoman: "Mac Roman"
        }
    }

    /// Unicode encodings can hold any text, so saving in them never loses characters.
    /// The name used in charset and encoding declarations.
    public var ianaName: String {
        switch self {
        case .utf8, .utf8BOM: "utf-8"
        case .utf16LE, .utf16LENoBOM: "utf-16le"
        case .utf16BE, .utf16BENoBOM: "utf-16be"
        case .windows1252: "windows-1252"
        case .latin1: "iso-8859-1"
        case .macRoman: "macintosh"
        }
    }

    public var isUnicode: Bool { eightBit == nil }

    var bom: [UInt8] {
        switch self {
        case .utf8BOM: [0xEF, 0xBB, 0xBF]
        case .utf16LE: [0xFF, 0xFE]
        case .utf16BE: [0xFE, 0xFF]
        default: []
        }
    }

    private var eightBit: String.Encoding? {
        switch self {
        case .windows1252: .windowsCP1252
        case .latin1: .isoLatin1
        case .macRoman: .macOSRoman
        default: nil
        }
    }

    private var isBigEndian: Bool { self == .utf16BE || self == .utf16BENoBOM }

    // MARK: Decoding

    /// Returns nil unless the text can be turned back into exactly the same bytes.
    public func decode(_ data: Data) -> String? {
        guard data.starts(with: bom) else { return nil }
        let body = data.dropFirst(bom.count)
        switch self {
        case .utf8, .utf8BOM:
            // Invalid bytes are replaced, so the text is only valid if nothing changed.
            // Foundation's own UTF-8 decoder drops byte order marks.
            let text = String(decoding: body, as: UTF8.self)
            return Data(text.utf8) == body ? text : nil
        case .utf16LE, .utf16BE, .utf16LENoBOM, .utf16BENoBOM:
            return decodeUTF16(body)
        case .windows1252, .latin1, .macRoman:
            guard let text = String(data: body, encoding: eightBit!) else { return nil }
            return text.data(using: eightBit!) == body ? text : nil
        }
    }

    private func decodeUTF16(_ body: Data) -> String? {
        guard body.count % 2 == 0 else { return nil }
        var units = [UInt16](repeating: 0, count: body.count / 2)
        _ = units.withUnsafeMutableBytes { body.copyBytes(to: $0) }
        if isBigEndian { for i in units.indices { units[i] = units[i].byteSwapped } }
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
        if let eightBit { return text.data(using: eightBit, allowLossyConversion: false) }
        var data = Data(bom)
        switch self {
        case .utf8, .utf8BOM:
            data.append(contentsOf: text.utf8)
        default:
            var units = Array(text.utf16)
            if isBigEndian { for i in units.indices { units[i] = units[i].byteSwapped } }
            units.withUnsafeBytes { data.append(contentsOf: $0) }
        }
        return data
    }

    /// The first character that `encode` cannot represent, for error messages.
    public func firstUnsupportedCharacter(in text: String) -> Character? {
        guard let eightBit else { return nil }
        var known = Set<Character>()
        return text.first { c in
            !c.isASCII && known.insert(c).inserted && !String(c).canBeConverted(to: eightBit)
        }
    }

    // MARK: Detection

    /// Follows the order Notepad2 uses: marked Unicode, unmarked UTF-16,
    /// valid UTF-8, then an 8-bit fallback. Latin-1 accepts any bytes at all,
    /// so this always succeeds.
    public static func detect(_ data: Data) -> (encoding: TextEncoding, text: String) {
        for candidate in [utf8BOM, utf16LE, utf16BE] where data.starts(with: candidate.bom) {
            if let text = candidate.decode(data) { return (candidate, text) }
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
