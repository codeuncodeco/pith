import AppKit
import SwiftUI

/// The app's name lives here and in Scripts/bundle.sh, and nowhere else.
public let appName = "Pith"

/// What the user can change, read from UserDefaults in one go so editors can
/// tell whether anything relevant to them is different.
struct EditorSettings: Equatable {
    enum Key {
        static let fontName = "fontName", fontSize = "fontSize", tabWidth = "tabWidth"
        static let insertSpaces = "insertSpaces", wrapLines = "wrapLines", lineNumbers = "lineNumbers"
        static let currentLine = "highlightCurrentLine", invisibles = "showInvisibles", statusBar = "showStatusBar"
        static let appearance = "appearance"
        static let indentWidth = "indentWidth", autoIndent = "autoIndent", tabIndents = "tabIndents"
        static let backspaceUnindents = "backspaceUnindents", autoCloseTags = "autoCloseTags"
    }

    var fontName: String          // empty means the system monospaced font
    var fontSize: Double
    var tabWidth: Int
    var insertSpaces, wrapLines, lineNumbers, currentLine, invisibles, statusBar: Bool
    var indentWidth: Int          // 0 means the tab width
    var autoIndent, tabIndents, backspaceUnindents, autoCloseTags: Bool

    static func registerDefaults() {
        UserDefaults.standard.register(defaults: [
            Key.fontName: "", Key.fontSize: 13.0, Key.tabWidth: 4, Key.insertSpaces: true, Key.wrapLines: true,
            Key.lineNumbers: true, Key.currentLine: true, Key.invisibles: false, Key.statusBar: true,
            Key.appearance: "system", Key.indentWidth: 0, Key.autoIndent: true, Key.tabIndents: true,
            Key.backspaceUnindents: false, Key.autoCloseTags: true,
        ])
    }

    static var current: EditorSettings {
        let d = UserDefaults.standard
        return EditorSettings(
            fontName: d.string(forKey: Key.fontName) ?? "",
            fontSize: min(96, max(8, d.double(forKey: Key.fontSize))),
            tabWidth: min(16, max(1, d.integer(forKey: Key.tabWidth))),
            insertSpaces: d.bool(forKey: Key.insertSpaces), wrapLines: d.bool(forKey: Key.wrapLines),
            lineNumbers: d.bool(forKey: Key.lineNumbers), currentLine: d.bool(forKey: Key.currentLine),
            invisibles: d.bool(forKey: Key.invisibles), statusBar: d.bool(forKey: Key.statusBar),
            indentWidth: min(16, max(0, d.integer(forKey: Key.indentWidth))),
            autoIndent: d.bool(forKey: Key.autoIndent), tabIndents: d.bool(forKey: Key.tabIndents),
            backspaceUnindents: d.bool(forKey: Key.backspaceUnindents), autoCloseTags: d.bool(forKey: Key.autoCloseTags))
    }

    /// Base text attributes. `zoom` is in points, per window.
    func attributes(zoom: Double) -> [NSAttributedString.Key: Any] {
        let size = max(6, fontSize + zoom)
        let font = NSFont(name: fontName, size: size) ?? .monospacedSystemFont(ofSize: size, weight: .regular)
        let style = NSMutableParagraphStyle()
        style.tabStops = []
        style.defaultTabInterval = (" " as NSString).size(withAttributes: [.font: font]).width * Double(tabWidth)
        style.lineHeightMultiple = 1.15
        return [.font: font, .foregroundColor: Theme.text, .paragraphStyle: style.copy()]
    }

    static func applyAppearance() {
        switch UserDefaults.standard.string(forKey: Key.appearance) {
        case "light": NSApp.appearance = NSAppearance(named: .aqua)
        case "dark": NSApp.appearance = NSAppearance(named: .darkAqua)
        default: NSApp.appearance = nil
        }
    }
}

struct SettingsView: View {
    @AppStorage(EditorSettings.Key.fontName) private var fontName = ""
    @AppStorage(EditorSettings.Key.fontSize) private var fontSize = 13.0
    @AppStorage(EditorSettings.Key.tabWidth) private var tabWidth = 4
    @AppStorage(EditorSettings.Key.insertSpaces) private var insertSpaces = true
    @AppStorage(EditorSettings.Key.wrapLines) private var wrapLines = true
    @AppStorage(EditorSettings.Key.lineNumbers) private var lineNumbers = true
    @AppStorage(EditorSettings.Key.currentLine) private var currentLine = true
    @AppStorage(EditorSettings.Key.invisibles) private var invisibles = false
    @AppStorage(EditorSettings.Key.statusBar) private var statusBar = true
    @AppStorage(EditorSettings.Key.appearance) private var appearance = "system"

    private static let families = NSFontManager.shared.availableFontFamilies.filter {
        NSFont(name: $0, size: 12)?.isFixedPitch == true && !$0.hasPrefix(".")
    }

    var body: some View {
        Form {
            Section {
                Picker("Appearance", selection: $appearance) {
                    Text("System").tag("system")
                    Text("Light").tag("light")
                    Text("Dark").tag("dark")
                }
                Picker("Font", selection: $fontName) {
                    Text("System Monospaced").tag("")
                    Divider()
                    ForEach(Self.families, id: \.self) { Text($0).tag($0) }
                }
                LabeledContent("Size") {
                    Text("\(Int(fontSize)) pt").monospacedDigit()
                    Stepper("Size", value: $fontSize, in: 8...96).labelsHidden()
                }
            }
            Section {
                LabeledContent("Tab width") {
                    Text("\(tabWidth)").monospacedDigit()
                    Stepper("Tab width", value: $tabWidth, in: 1...16).labelsHidden()
                }
                Toggle("Insert spaces instead of tabs", isOn: $insertSpaces)
            }
            Section {
                Toggle("Wrap lines", isOn: $wrapLines)
                Toggle("Line numbers", isOn: $lineNumbers)
                Toggle("Highlight current line", isOn: $currentLine)
                Toggle("Show invisibles", isOn: $invisibles)
                Toggle("Status bar", isOn: $statusBar)
            }
        }
        .formStyle(.grouped)
        .frame(width: 400)
        .fixedSize()
    }
}
