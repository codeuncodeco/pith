import AppKit
import PithCore

/// One quiet palette in two appearances.
enum Theme {
    static let text = dynamic(0x24262B, 0xD9DBE0)
    static let background = dynamic(0xFFFFFF, 0x1C1D20)
    static let gutterText = dynamic(0x6F737B, 0x8A8E96)
    static let gutterCurrent = dynamic(0x24262B, 0xE6E7EA)
    static let currentLine = dynamic(0xF3F5F8, 0x26282C)
    static let invisible = dynamic(0xB4B9C2, 0x555A63)
    static let separator = dynamic(0xE4E6EA, 0x303237)
    static let findMatch = dynamic(0xFCE8A6, 0x5A4813)
    static let brace = dynamic(0xC8DAFA, 0x34497A)
    static let badBrace = dynamic(0xF9D3D3, 0x642A2A)

    static let tokens: [NSColor] = TokenKind.allCases.map {
        switch $0 {
        case .keyword: dynamic(0x8A3FA0, 0xC792DE)
        case .type: dynamic(0x1F6F8B, 0x7CC4D8)
        case .string: dynamic(0x2E7D4F, 0x93CBA0)
        case .number: dynamic(0xA8501A, 0xE5A872)
        case .comment: dynamic(0x6B7280, 0x8B919C)
        case .tag: dynamic(0x2459B3, 0x86AEF0)
        case .attribute: dynamic(0x96570B, 0xDDBB78)
        case .property: dynamic(0x2459B3, 0x86AEF0)
        case .preprocessor: dynamic(0xA33A5B, 0xE793AC)
        case .escape: dynamic(0xA8501A, 0xE5A872)
        }
    }

    private static func dynamic(_ light: Int, _ dark: Int) -> NSColor {
        func color(_ hex: Int) -> NSColor {
            NSColor(srgbRed: Double(hex >> 16 & 255) / 255, green: Double(hex >> 8 & 255) / 255, blue: Double(hex & 255) / 255, alpha: 1)
        }
        let (lightColor, darkColor) = (color(light), color(dark))
        return NSColor(name: nil) { $0.bestMatch(from: [.aqua, .darkAqua]) == .darkAqua ? darkColor : lightColor }
    }
}
