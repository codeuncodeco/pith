import AppKit
import PithCore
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
        static let lineEndingMarks = "showLineEndings", wrapMarks = "showWrapMarks", indentGuides = "showIndentGuides"
        static let longLineMode = "longLineMode", longLineColumn = "longLineColumn"
        static let wrapIndent = "wrapIndent", wrapByCharacter = "wrapByCharacter"
        static let alwaysOnTop = "alwaysOnTop", translucent = "translucentWindows", titleStyle = "titleStyle"
        static let autosave = "autosave", newEncoding = "newFileEncoding", newLineEnding = "newFileLineEnding"
        static let trimOnSave = "trimTrailingSpacesOnSave", fixEndingsOnSave = "fixLineEndingsOnSave"
        static let fileChanged = "whenFileChanges", fileVariables = "useFileVariables", logFiles = "stampLogFiles"
        static let printHeader = "printHeaderAndFooter", printColours = "printColours", printSize = "printFontSize"
    }

    var fontName: String          // empty means the system monospaced font
    var fontSize: Double
    var tabWidth: Int
    var insertSpaces, wrapLines, lineNumbers, currentLine, invisibles, statusBar: Bool
    var indentWidth: Int          // 0 means the tab width
    var autoIndent, tabIndents, backspaceUnindents, autoCloseTags: Bool
    var lineEndingMarks, wrapMarks, indentGuides: Bool
    var longLineMode: String      // off, line or background
    var longLineColumn: Int
    var wrapIndent: String        // none, same or deeper
    var wrapByCharacter, alwaysOnTop, translucent: Bool
    var titleStyle: String        // name, folder or path

    static func registerDefaults() {
        UserDefaults.standard.register(defaults: [
            Key.fontName: "", Key.fontSize: 13.0, Key.tabWidth: 4, Key.insertSpaces: true, Key.wrapLines: true,
            Key.lineNumbers: true, Key.currentLine: true, Key.invisibles: false, Key.statusBar: true,
            Key.appearance: "system", Key.indentWidth: 0, Key.autoIndent: true, Key.tabIndents: true,
            Key.backspaceUnindents: false, Key.autoCloseTags: true,
            Key.lineEndingMarks: false, Key.wrapMarks: false, Key.indentGuides: false, Key.longLineMode: "off",
            Key.longLineColumn: 80, Key.wrapIndent: "same", Key.wrapByCharacter: false, Key.alwaysOnTop: false,
            Key.translucent: false, Key.titleStyle: "name",
            Key.autosave: true, Key.newEncoding: TextEncoding.utf8.rawValue, Key.newLineEnding: LineEnding.lf.rawValue,
            Key.trimOnSave: false, Key.fixEndingsOnSave: false, Key.fileChanged: "reload", Key.fileVariables: true,
            Key.logFiles: true, Key.printHeader: true, Key.printColours: true, Key.printSize: 10.0,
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
            backspaceUnindents: d.bool(forKey: Key.backspaceUnindents), autoCloseTags: d.bool(forKey: Key.autoCloseTags),
            lineEndingMarks: d.bool(forKey: Key.lineEndingMarks), wrapMarks: d.bool(forKey: Key.wrapMarks),
            indentGuides: d.bool(forKey: Key.indentGuides), longLineMode: d.string(forKey: Key.longLineMode) ?? "off",
            longLineColumn: min(1000, max(1, d.integer(forKey: Key.longLineColumn))),
            wrapIndent: d.string(forKey: Key.wrapIndent) ?? "same", wrapByCharacter: d.bool(forKey: Key.wrapByCharacter),
            alwaysOnTop: d.bool(forKey: Key.alwaysOnTop), translucent: d.bool(forKey: Key.translucent),
            titleStyle: d.string(forKey: Key.titleStyle) ?? "name")
    }

    /// Base text attributes. `zoom` is in points, per window.
    func attributes(zoom: Double) -> [NSAttributedString.Key: Any] {
        let size = max(6, fontSize + zoom)
        let font = NSFont(name: fontName, size: size) ?? .monospacedSystemFont(ofSize: size, weight: .regular)
        let style = NSMutableParagraphStyle()
        style.tabStops = []
        style.defaultTabInterval = (" " as NSString).size(withAttributes: [.font: font]).width * Double(tabWidth)
        style.lineHeightMultiple = 1.15
        style.lineBreakMode = wrapByCharacter ? .byCharWrapping : .byWordWrapping
        return [.font: font, .foregroundColor: Theme.text, .paragraphStyle: style.copy()]
    }

    /// A file's own variables override the settings for that file alone.
    func applying(_ vars: FileVariables) -> EditorSettings {
        var s = self
        if let v = vars.tabWidth { s.tabWidth = v }
        if let v = vars.indentWidth { s.indentWidth = v }
        if let v = vars.insertSpaces { s.insertSpaces = v }
        if let v = vars.tabIndents { s.tabIndents = v }
        if let v = vars.wrap { s.wrapLines = v }
        if let v = vars.longLineColumn, v > 0 { s.longLineColumn = v }
        return s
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
    @State var tab = 0

    var body: some View {
        TabView(selection: $tab) {
            GeneralSettings().tabItem { Label("General", systemImage: "gearshape") }.tag(0)
            EditingSettings().tabItem { Label("Editing", systemImage: "pencil") }.tag(1)
            ViewSettings().tabItem { Label("View", systemImage: "eye") }.tag(2)
            FileSettings().tabItem { Label("Files", systemImage: "doc") }.tag(3)
            ColourSettings().tabItem { Label("Colours", systemImage: "paintpalette") }.tag(4)
        }
        .frame(width: 500)
        .fixedSize(horizontal: false, vertical: true)
    }
}

private struct Number: View {
    let title: String
    @Binding var value: Int
    let range: ClosedRange<Int>
    var zero: String? = nil

    var body: some View {
        LabeledContent(title) {
            Text(value == 0 && zero != nil ? zero! : "\(value)").monospacedDigit()
            Stepper(title, value: $value, in: range).labelsHidden()
        }
    }
}

private struct GeneralSettings: View {
    @AppStorage(EditorSettings.Key.appearance) private var appearance = "system"
    @AppStorage(EditorSettings.Key.fontName) private var fontName = ""
    @AppStorage(EditorSettings.Key.fontSize) private var fontSize = 13.0
    @AppStorage(EditorSettings.Key.titleStyle) private var titleStyle = "name"
    @AppStorage(EditorSettings.Key.alwaysOnTop) private var alwaysOnTop = false
    @AppStorage(EditorSettings.Key.translucent) private var translucent = false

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
            Section("Windows") {
                Picker("Title shows", selection: $titleStyle) {
                    Text("File name").tag("name")
                    Text("File name and folder").tag("folder")
                    Text("Full path").tag("path")
                }
                Toggle("Keep windows on top of other apps", isOn: $alwaysOnTop)
                Toggle("Make windows slightly see-through", isOn: $translucent)
            }
        }
        .formStyle(.grouped)
    }
}

private struct FileSettings: View {
    @AppStorage(EditorSettings.Key.autosave) private var autosave = true
    @AppStorage(EditorSettings.Key.trimOnSave) private var trimOnSave = false
    @AppStorage(EditorSettings.Key.fixEndingsOnSave) private var fixEndingsOnSave = false
    @AppStorage(EditorSettings.Key.newEncoding) private var newEncoding = TextEncoding.utf8.rawValue
    @AppStorage(EditorSettings.Key.newLineEnding) private var newLineEnding = LineEnding.lf.rawValue
    @AppStorage(EditorSettings.Key.fileChanged) private var fileChanged = "reload"
    @AppStorage(EditorSettings.Key.fileVariables) private var fileVariables = true
    @AppStorage(EditorSettings.Key.logFiles) private var logFiles = true
    @AppStorage(EditorSettings.Key.printHeader) private var printHeader = true
    @AppStorage(EditorSettings.Key.printColours) private var printColours = true
    @AppStorage(EditorSettings.Key.printSize) private var printSize = 10.0

    var body: some View {
        Form {
            Section {
                Toggle("Save changes automatically", isOn: $autosave)
                Toggle("Remove trailing spaces when saving with ⌘S", isOn: $trimOnSave)
                Toggle("Make mixed line endings consistent when saving with ⌘S", isOn: $fixEndingsOnSave)
            } header: {
                Text("Saving")
            } footer: {
                Text("Autosave applies to windows opened after you change it. Tidying happens only when you save yourself, never while you type.")
                    .font(.footnote).foregroundStyle(.secondary)
            }
            Section("New documents") {
                Picker("Encoding", selection: $newEncoding) {
                    ForEach(TextEncoding.allCases.filter { $0.group == "Unicode" || $0.group == "Western European" }, id: \.rawValue) {
                        Text($0.label).tag($0.rawValue)
                    }
                }
                Picker("Line endings", selection: $newLineEnding) {
                    ForEach(LineEnding.allCases, id: \.rawValue) { Text($0.menuTitle).tag($0.rawValue) }
                }
            }
            Section("Opening files") {
                Picker("When another app changes a file", selection: $fileChanged) {
                    Text("Reload it").tag("reload")
                    Text("Ask first").tag("ask")
                    Text("Keep my version").tag("ignore")
                }
                Toggle("Use settings written in the file, like tab-width: 8", isOn: $fileVariables)
                Toggle("Add the date and time to files starting with .LOG", isOn: $logFiles)
            }
            Section("Printing") {
                Toggle("Print the file name, date and page numbers", isOn: $printHeader)
                Toggle("Print syntax colours", isOn: $printColours)
                LabeledContent("Text size") {
                    Text("\(Int(printSize)) pt").monospacedDigit()
                    Stepper("Text size", value: $printSize, in: 6...24).labelsHidden()
                }
            }
        }
        .formStyle(.grouped)
    }
}

private struct EditingSettings: View {
    @AppStorage(EditorSettings.Key.tabWidth) private var tabWidth = 4
    @AppStorage(EditorSettings.Key.indentWidth) private var indentWidth = 0
    @AppStorage(EditorSettings.Key.insertSpaces) private var insertSpaces = true
    @AppStorage(EditorSettings.Key.autoIndent) private var autoIndent = true
    @AppStorage(EditorSettings.Key.tabIndents) private var tabIndents = true
    @AppStorage(EditorSettings.Key.backspaceUnindents) private var backspaceUnindents = false
    @AppStorage(EditorSettings.Key.autoCloseTags) private var autoCloseTags = true

    var body: some View {
        Form {
            Section("Tabs and indentation") {
                Number(title: "Tab width", value: $tabWidth, range: 1...16)
                Number(title: "Indent size", value: $indentWidth, range: 0...16, zero: "Same as tab width")
                Toggle("Insert spaces instead of tabs", isOn: $insertSpaces)
                Toggle("Keep the indentation of the line above", isOn: $autoIndent)
                Toggle("Tab in the indentation indents the line", isOn: $tabIndents)
                Toggle("Backspace in the indentation removes a level", isOn: $backspaceUnindents)
            }
            Section("HTML and XML") {
                Toggle("Add the closing tag when typing >", isOn: $autoCloseTags)
            }
        }
        .formStyle(.grouped)
    }
}

private struct ViewSettings: View {
    @AppStorage(EditorSettings.Key.wrapLines) private var wrapLines = true
    @AppStorage(EditorSettings.Key.wrapByCharacter) private var wrapByCharacter = false
    @AppStorage(EditorSettings.Key.wrapIndent) private var wrapIndent = "same"
    @AppStorage(EditorSettings.Key.wrapMarks) private var wrapMarks = false
    @AppStorage(EditorSettings.Key.lineNumbers) private var lineNumbers = true
    @AppStorage(EditorSettings.Key.currentLine) private var currentLine = true
    @AppStorage(EditorSettings.Key.invisibles) private var invisibles = false
    @AppStorage(EditorSettings.Key.lineEndingMarks) private var lineEndingMarks = false
    @AppStorage(EditorSettings.Key.indentGuides) private var indentGuides = false
    @AppStorage(EditorSettings.Key.longLineMode) private var longLineMode = "off"
    @AppStorage(EditorSettings.Key.longLineColumn) private var longLineColumn = 80
    @AppStorage(EditorSettings.Key.statusBar) private var statusBar = true

    var body: some View {
        Form {
            Section("Wrapping") {
                Toggle("Wrap long lines", isOn: $wrapLines)
                Group {
                    Picker("Break lines", selection: $wrapByCharacter) {
                        Text("Between words").tag(false)
                        Text("Anywhere").tag(true)
                    }
                    Picker("Wrapped rows start", selection: $wrapIndent) {
                        Text("At the left edge").tag("none")
                        Text("Under the line's text").tag("same")
                        Text("One level further in").tag("deeper")
                    }
                    Toggle("Mark where lines wrap", isOn: $wrapMarks)
                }
                .disabled(!wrapLines)
            }
            Section("Marks") {
                Toggle("Line numbers", isOn: $lineNumbers)
                Toggle("Highlight the current line", isOn: $currentLine)
                Toggle("Spaces and tabs", isOn: $invisibles)
                Toggle("Line endings", isOn: $lineEndingMarks)
                Toggle("Indent guides", isOn: $indentGuides)
                Picker("Long line marker", selection: $longLineMode) {
                    Text("Off").tag("off")
                    Text("Line").tag("line")
                    Text("Background").tag("background")
                }
                Number(title: "Marker column", value: $longLineColumn, range: 1...1000)
                    .disabled(longLineMode == "off")
                Toggle("Status bar", isOn: $statusBar)
            }
        }
        .formStyle(.grouped)
    }
}

/// Follows palette changes made anywhere, so the pickers show them.
private final class PaletteModel: ObservableObject {
    @Published var revision = 0
    private var observer: NSObjectProtocol?
    init() {
        observer = NotificationCenter.default.addObserver(forName: Theme.changed, object: nil, queue: .main) { [weak self] _ in
            self?.revision += 1
        }
    }
    deinit { observer.map(NotificationCenter.default.removeObserver) }
}

private struct ColourSettings: View {
    @StateObject private var palette = PaletteModel()
    @State private var problem: String?

    private func binding(_ color: ThemeColor, dark: Bool) -> Binding<Color> {
        Binding(
            get: { _ = palette.revision; return Color(nsColor: Theme.nsColor(Theme.value(color, dark: dark))) },
            set: { Theme.set(color, dark: dark, to: Theme.hex(NSColor($0))) })
    }

    var body: some View {
        Form {
            Section {
                Grid(alignment: .leading, horizontalSpacing: 16, verticalSpacing: 6) {
                    GridRow {
                        Text("")
                        Text("Light").foregroundStyle(.secondary)
                        Text("Dark").foregroundStyle(.secondary)
                    }
                    ForEach(ThemeColor.allCases, id: \.self) { color in
                        GridRow {
                            Text(color.label)
                            ColorPicker("\(color.label), light", selection: binding(color, dark: false), supportsOpacity: false).labelsHidden()
                            ColorPicker("\(color.label), dark", selection: binding(color, dark: true), supportsOpacity: false).labelsHidden()
                        }
                    }
                }
            }
            Section {
                HStack {
                    Button("Restore Defaults") { Theme.reset() }
                        .disabled(!Theme.isCustomised && palette.revision >= 0)
                    Spacer()
                    Button("Import…", action: importPalette)
                    Button("Export…", action: exportPalette)
                }
                if let problem { Text(problem).foregroundStyle(.red).font(.callout) }
            }
        }
        .formStyle(.grouped)
        .frame(height: 560)
    }

    private func importPalette() {
        let panel = NSOpenPanel()
        panel.allowedContentTypes = [.json]
        guard panel.runModal() == .OK, let url = panel.url else { return }
        do { try Theme.import(Data(contentsOf: url)); problem = nil }
        catch { problem = "That file isn't a Pith colour palette." }
    }

    private func exportPalette() {
        let panel = NSSavePanel()
        panel.allowedContentTypes = [.json]
        panel.nameFieldStringValue = "Pith Colours.json"
        guard panel.runModal() == .OK, let url = panel.url else { return }
        do { try Theme.export().write(to: url); problem = nil }
        catch { problem = error.localizedDescription }
    }
}
