import AppKit
import PithCore

/// Every colour Pith draws with, in a light and a dark version. The user can
/// change any of them; the defaults are one quiet palette.
enum ThemeColor: String, CaseIterable, Codable {
    case text, background, currentLine, gutterText, gutterCurrent, invisible, separator, indentGuide, longLine
    case findMatch, brace, badBrace
    case keyword, type, string, number, comment, tag, attribute, property, preprocessor, escape

    init(_ token: TokenKind) {
        switch token {
        case .keyword: self = .keyword
        case .type: self = .type
        case .string: self = .string
        case .number: self = .number
        case .comment: self = .comment
        case .tag: self = .tag
        case .attribute: self = .attribute
        case .property: self = .property
        case .preprocessor: self = .preprocessor
        case .escape: self = .escape
        }
    }

    var label: String {
        switch self {
        case .text: "Text"
        case .background: "Background"
        case .currentLine: "Current line"
        case .gutterText: "Line numbers"
        case .gutterCurrent: "Current line number"
        case .invisible: "Invisible characters"
        case .separator: "Dividers"
        case .indentGuide: "Indent guides"
        case .longLine: "Long line marker"
        case .findMatch: "Find matches"
        case .brace: "Matching brackets"
        case .badBrace: "Unmatched bracket"
        case .keyword: "Keywords"
        case .type: "Types and built-ins"
        case .string: "Strings"
        case .number: "Numbers"
        case .comment: "Comments"
        case .tag: "Tags and headings"
        case .attribute: "Attributes"
        case .property: "Properties and variables"
        case .preprocessor: "Preprocessor and macros"
        case .escape: "Escapes"
        }
    }

    /// Whether text is drawn in this colour, rather than behind or beside it.
    var isForeground: Bool {
        switch self {
        case .background, .currentLine, .separator, .indentGuide, .longLine, .findMatch, .brace, .badBrace, .invisible: false
        default: true
        }
    }

    var defaults: (light: Int, dark: Int) {
        switch self {
        case .text: (0x24262B, 0xD9DBE0)
        case .background: (0xFFFFFF, 0x1C1D20)
        case .currentLine: (0xF3F5F8, 0x26282C)
        case .gutterText: (0x6F737B, 0x8A8E96)
        case .gutterCurrent: (0x24262B, 0xE6E7EA)
        case .invisible: (0xB4B9C2, 0x555A63)
        case .separator: (0xE4E6EA, 0x303237)
        case .indentGuide: (0xE6E8EC, 0x2E3035)
        case .longLine: (0xE2E4E8, 0x34363B)
        case .findMatch: (0xFCE8A6, 0x5A4813)
        case .brace: (0xC8DAFA, 0x34497A)
        case .badBrace: (0xF9D3D3, 0x642A2A)
        case .keyword: (0x8A3FA0, 0xC792DE)
        case .type: (0x1F6F8B, 0x7CC4D8)
        case .string: (0x2E7D4F, 0x93CBA0)
        case .number: (0xA8501A, 0xE5A872)
        case .comment: (0x687080, 0x8B919C)
        case .tag: (0x2459B3, 0x86AEF0)
        case .attribute: (0x96570B, 0xDDBB78)
        case .property: (0x2459B3, 0x86AEF0)
        case .preprocessor: (0xA33A5B, 0xE793AC)
        case .escape: (0xA8501A, 0xE5A872)
        }
    }
}

enum Theme {
    static let changed = Notification.Name("PithThemeChanged")
    static let defaultsKey = "palette"

    static let text = dynamic(.text)
    static let background = dynamic(.background)
    static let gutterText = dynamic(.gutterText)
    static let gutterCurrent = dynamic(.gutterCurrent)
    static let currentLine = dynamic(.currentLine)
    static let invisible = dynamic(.invisible)
    static let separator = dynamic(.separator)
    static let indentGuide = dynamic(.indentGuide)
    static let longLine = dynamic(.longLine)
    static let findMatch = dynamic(.findMatch)
    static let brace = dynamic(.brace)
    static let badBrace = dynamic(.badBrace)
    static let tokens: [NSColor] = TokenKind.allCases.map { dynamic(ThemeColor($0)) }

    /// Resolved colours, indexed by ThemeColor's position; [0] light, [1] dark.
    /// The dynamic colours read these when drawn, so changes show without
    /// re-highlighting anything.
    private static var resolved: [[NSColor]] = build()

    private static func dynamic(_ color: ThemeColor) -> NSColor {
        let index = ThemeColor.allCases.firstIndex(of: color)!
        return NSColor(name: nil) { appearance in
            resolved[appearance.bestMatch(from: [.aqua, .darkAqua]) == .darkAqua ? 1 : 0][index]
        }
    }

    static func nsColor(_ hex: Int) -> NSColor {
        NSColor(srgbRed: Double(hex >> 16 & 255) / 255, green: Double(hex >> 8 & 255) / 255, blue: Double(hex & 255) / 255, alpha: 1)
    }

    static func hex(_ color: NSColor) -> Int {
        let c = color.usingColorSpace(.sRGB) ?? color
        func byte(_ v: CGFloat) -> Int { Int((min(1, max(0, v)) * 255).rounded()) }
        return byte(c.redComponent) << 16 | byte(c.greenComponent) << 8 | byte(c.blueComponent)
    }

    // MARK: The stored palette

    /// Only colours that differ from the defaults are stored, as "light dark" hex pairs.
    private static var stored: [String: String] {
        get { UserDefaults.standard.dictionary(forKey: defaultsKey) as? [String: String] ?? [:] }
        set { UserDefaults.standard.set(newValue, forKey: defaultsKey) }
    }

    static func value(_ color: ThemeColor, dark: Bool) -> Int {
        let parts = stored[color.rawValue]?.split(separator: " ").compactMap { Int($0, radix: 16) } ?? []
        if parts.count == 2 { return parts[dark ? 1 : 0] }
        return dark ? color.defaults.dark : color.defaults.light
    }

    static func set(_ color: ThemeColor, dark: Bool, to hex: Int) {
        var light = value(color, dark: false), darkValue = value(color, dark: true)
        if dark { darkValue = hex } else { light = hex }
        var all = stored
        all[color.rawValue] = (light, darkValue) == color.defaults ? nil : String(format: "%06X %06X", light, darkValue)
        stored = all
        reload()
    }

    static func reset() {
        UserDefaults.standard.removeObject(forKey: defaultsKey)
        reload()
    }

    static var isCustomised: Bool { !stored.isEmpty }

    private static func build() -> [[NSColor]] {
        [false, true].map { dark in ThemeColor.allCases.map { nsColor(value($0, dark: dark)) } }
    }

    static func reload() {
        resolved = build()
        NotificationCenter.default.post(name: changed, object: nil)
    }

    // MARK: Files

    struct File: Codable {
        var app = "Pith"
        var version = 1
        var light: [String: String]
        var dark: [String: String]
    }

    static func export() throws -> Data {
        func side(_ dark: Bool) -> [String: String] {
            Dictionary(uniqueKeysWithValues: ThemeColor.allCases.map { ($0.rawValue, String(format: "#%06X", value($0, dark: dark))) })
        }
        let encoder = JSONEncoder()
        encoder.outputFormatting = [.prettyPrinted, .sortedKeys]
        return try encoder.encode(File(light: side(false), dark: side(true)))
    }

    /// Reads a palette file. Unknown names are ignored and missing ones keep their defaults.
    static func `import`(_ data: Data) throws {
        let file = try JSONDecoder().decode(File.self, from: data)
        func parse(_ s: String?) -> Int? {
            guard var s = s?.trimmingCharacters(in: .whitespaces) else { return nil }
            if s.hasPrefix("#") { s.removeFirst() }
            return s.count == 6 ? Int(s, radix: 16) : nil
        }
        var all = [String: String]()
        for color in ThemeColor.allCases {
            let light = parse(file.light[color.rawValue]) ?? color.defaults.light
            let dark = parse(file.dark[color.rawValue]) ?? color.defaults.dark
            if (light, dark) != color.defaults { all[color.rawValue] = String(format: "%06X %06X", light, dark) }
        }
        stored = all
        reload()
    }
}
