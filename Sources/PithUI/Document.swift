import AppKit
import PithCore

/// One text file. NSDocument supplies autosave, Versions, tabs, recent files,
/// renaming from the title bar and warnings about conflicting changes.
@objc(PithDocument)
public final class Document: NSDocument {
    let storage = NSTextStorage()
    private(set) var encoding = TextEncoding.utf8
    private(set) var lineEnding = LineEnding.lf
    private(set) var hasMixedLineEndings = false
    private(set) var syntax = Syntax.plain
    private var syntaxChosenByUser = false
    private(set) var editor: EditorViewController?
    /// Settings the file carries for itself, such as `-*- tab-width: 8 -*-`.
    private(set) var fileVariables = FileVariables()
    var isReadOnly = false { didSet { editor?.documentChanged(textReplaced: false) } }
    /// The modification date the user chose to keep their version over.
    private var ignoredChange: Date?
    /// `pith --wait` commands waiting for this document to close.
    var waitTokens = [String]()

    public override init() {
        super.init()
        // Without a type, AppKit's fileType getter asks writableTypes, which asks fileType.
        fileType = "public.plain-text"
        let d = UserDefaults.standard
        encoding = d.string(forKey: EditorSettings.Key.newEncoding).flatMap { TextEncoding(rawValue: $0) } ?? .utf8
        lineEnding = d.string(forKey: EditorSettings.Key.newLineEnding).flatMap(LineEnding.init) ?? .lf
    }

    /// On by default, as in other Mac apps. Off, nothing is written until Save.
    public override class var autosavesInPlace: Bool {
        UserDefaults.standard.object(forKey: EditorSettings.Key.autosave) as? Bool ?? true
    }
    public override class func canConcurrentlyReadDocuments(ofType typeName: String) -> Bool { true }
    public override class func isNativeType(_ type: String) -> Bool { true }

    public override func makeWindowControllers() {
        let editor = EditorViewController(document: self)
        self.editor = editor
        let window = NSWindow(contentViewController: editor)
        window.setContentSize(NSSize(width: 840, height: 620))
        window.contentMinSize = NSSize(width: 420, height: 200)
        window.backgroundColor = Theme.background
        window.titlebarSeparatorStyle = .automatic
        window.tabbingIdentifier = "Editor"
        window.center()
        let controller = WindowController(window: window)
        controller.shouldCascadeWindows = true
        controller.windowFrameAutosaveName = "Editor"
        addWindowController(controller)
    }

    // MARK: Reading

    public override func read(from data: Data, ofType typeName: String) throws {
        let useVariables = UserDefaults.standard.object(forKey: EditorSettings.Key.fileVariables) as? Bool ?? true
        fileVariables = useVariables ? FileVariables(data) : FileVariables()
        let (encoding, text) = TextEncoding.detect(data, declarations: useVariables)
        load(text, encoding: encoding)
    }

    private func load(_ text: String, encoding: TextEncoding) {
        let endings = LineIndex(text as NSString).endings
        self.encoding = encoding
        lineEnding = endings.dominant ?? lineEnding
        hasMixedLineEndings = endings.isMixed
        if !syntaxChosenByUser { detectSyntax(text) }
        let attributes = editor?.textView?.typingAttributes ?? EditorSettings.current.attributes(zoom: 0)
        storage.setAttributedString(NSAttributedString(string: text, attributes: attributes))
        undoManager?.removeAllActions()
        editor?.documentChanged(textReplaced: true)
    }

    private func detectSyntax(_ text: String) {
        if let mode = fileVariables.mode.flatMap(Syntax.named) { syntax = mode; return }
        syntax = Syntax.detect(fileName: fileURL?.lastPathComponent, firstLine: String(text.prefix(200)), overrides: Self.syntaxOverrides)
    }

    static let syntaxOverridesKey = "syntaxByExtension"

    /// Extensions the user has tied to a syntax, such as "inc" to PHP.
    static var syntaxOverrides: [String: Syntax] {
        let stored = UserDefaults.standard.dictionary(forKey: syntaxOverridesKey) as? [String: String] ?? [:]
        return stored.compactMapValues(Syntax.init)
    }

    private var fileExtension: String? {
        let ext = fileURL?.pathExtension.lowercased() ?? ""
        return ext.isEmpty ? nil : ext
    }

    /// Ties this file's extension to the current syntax, or unties it if it already is.
    @objc func rememberSyntaxForExtension(_ sender: Any?) {
        guard let ext = fileExtension else { return }
        var stored = UserDefaults.standard.dictionary(forKey: Self.syntaxOverridesKey) as? [String: String] ?? [:]
        stored[ext] = stored[ext] == syntax.rawValue ? nil : syntax.rawValue
        UserDefaults.standard.set(stored, forKey: Self.syntaxOverridesKey)
    }

    public override var fileURL: URL? {
        didSet {
            // A new name can mean a new language, for example after the first save.
            guard oldValue?.lastPathComponent != fileURL?.lastPathComponent, !syntaxChosenByUser else { return }
            detectSyntax(String(storage.string.prefix(200)))
            editor?.documentChanged(textReplaced: false)
        }
    }

    /// Another app changed the file: follow it, unless there are edits here.
    /// With edits, NSDocument asks what to do at the next save.
    public override func presentedItemDidChange() {
        super.presentedItemDidChange()
        DispatchQueue.main.async { [weak self] in self?.reloadIfChangedOnDisk() }
    }

    /// Follows, asks or ignores, as set in Settings > Files.
    func reloadIfChangedOnDisk() {
        guard let url = fileURL, !isDocumentEdited, !hasUnautosavedChanges,
              let onDisk = try? FileManager.default.attributesOfItem(atPath: url.path)[.modificationDate] as? Date,
              let known = fileModificationDate, onDisk != known, onDisk != ignoredChange else { return }
        let reload = { try? self.revert(toContentsOf: url, ofType: self.fileType ?? "public.plain-text") }
        switch UserDefaults.standard.string(forKey: EditorSettings.Key.fileChanged) {
        case "ignore":
            ignoredChange = onDisk
        case "ask":
            guard let window = windowForSheet, window.attachedSheet == nil else { return }
            let alert = NSAlert()
            alert.messageText = "“\(url.lastPathComponent)” was changed by another app."
            alert.informativeText = "Reload it to see the changes, or keep the version shown here."
            alert.addButton(withTitle: "Reload")
            alert.addButton(withTitle: "Keep This Version")
            alert.beginSheetModal(for: window) { response in
                if response == .alertFirstButtonReturn { _ = reload() } else { self.ignoredChange = onDisk }
            }
        default:
            _ = reload()
        }
    }

    // MARK: Saving with ⌘S

    /// Tidying happens only on an explicit save, so autosave never changes
    /// the text while you type.
    public override func save(_ sender: Any?) {
        let d = UserDefaults.standard
        if let textView = editor?.textView, textView.isEditable {
            if d.bool(forKey: EditorSettings.Key.trimOnSave) {
                let all = EditContext(text: storage.mutableString, selections: [NSRange(location: 0, length: storage.length)], tabWidth: textView.tabWidth)
                if var change = BlockCommands.stripTrailingBlanks(all) {
                    let place = caretPlace()
                    change.selections = []
                    textView.apply(change, named: "Remove Trailing Spaces")
                    restoreCaret(place)
                }
            }
            if d.bool(forKey: EditorSettings.Key.fixEndingsOnSave), hasMixedLineEndings { setLineEnding(lineEnding) }
        }
        super.save(sender)
    }

    /// The caret as a line and column, for changes that keep the lines.
    private func caretPlace() -> (line: Int, column: Int) {
        guard let editor else { return (0, 0) }
        let caret = editor.textView.selectedRange().location
        let line = editor.highlighter.index.line(at: caret)
        return (line, caret - editor.highlighter.index.start(line))
    }

    private func restoreCaret(_ place: (line: Int, column: Int)) {
        guard let editor else { return }
        let index = editor.highlighter.index
        let start = index.start(min(place.line, index.count - 1))
        let end = storage.mutableString.lineContentEnd(at: start)
        editor.textView.setSelectedRange(NSRange(location: min(start + place.column, end), length: 0))
    }

    // MARK: .LOG files

    /// Like Notepad, a file starting with .LOG gets the date and time added at
    /// its end each time it's opened.
    func stampLogIfNeeded() {
        guard fileURL != nil, storage.string.hasPrefix(".LOG"), UserDefaults.standard.bool(forKey: EditorSettings.Key.logFiles),
              let textView = editor?.textView, textView.isEditable else { return }
        let end = storage.length
        let lastIsBreak = end > 0 && [10, 13].contains(storage.mutableString.character(at: end - 1))
        let stamp = (lastIsBreak ? "" : lineEnding.string) + Date().formatted(date: .numeric, time: .shortened) + lineEnding.string
        textView.apply(TextChange(range: NSRange(location: end, length: 0), replacement: stamp,
                                  selection: NSRange(location: end + stamp.utf16.count, length: 0)), named: "Add Date and Time")
    }

    // MARK: File menu

    @objc func toggleReadOnly(_ sender: Any?) { isReadOnly.toggle() }

    @objc func revealInFinder(_ sender: Any?) {
        guard let url = fileURL else { return NSSound.beep() }
        NSWorkspace.shared.activateFileViewerSelecting([url])
    }

    @objc func copyPath(_ sender: Any?) {
        guard let url = fileURL else { return NSSound.beep() }
        NSPasteboard.general.clearContents()
        NSPasteboard.general.setString(url.path, forType: .string)
    }

    @objc func openWithApplication(_ sender: NSMenuItem) {
        guard let file = fileURL, let app = sender.representedObject as? URL else { return }
        NSWorkspace.shared.open([file], withApplicationAt: app, configuration: NSWorkspace.OpenConfiguration())
    }

    @objc func openWithOtherApplication(_ sender: Any?) {
        guard let file = fileURL else { return }
        let panel = NSOpenPanel()
        panel.directoryURL = URL(fileURLWithPath: "/Applications")
        panel.allowedContentTypes = [.application]
        panel.prompt = "Open"
        panel.message = "Choose an app to open “\(file.lastPathComponent)”."
        guard panel.runModal() == .OK, let app = panel.url else { return }
        NSWorkspace.shared.open([file], withApplicationAt: app, configuration: NSWorkspace.OpenConfiguration())
    }

    @objc func addToFavourites(_ sender: Any?) {
        guard let url = fileURL else { return }
        Favourites.toggle(url)
    }

    // MARK: Writing

    public override func canAsynchronouslyWrite(to url: URL, ofType typeName: String, for operation: NSDocument.SaveOperationType) -> Bool { true }

    public override func data(ofType typeName: String) throws -> Data {
        let text = storage.string.copy() as! String, encoding = encoding
        unblockUserInteraction()
        guard let data = encoding.encode(text) else { throw unencodable(text) }
        return data
    }

    private var isEncodable: Bool { encoding.isUnicode || encoding.encode(storage.string) != nil }

    private func unencodable(_ text: String) -> NSError {
        let character = encoding.firstUnsupportedCharacter(in: text).map { "“\($0)”" } ?? "some characters"
        return NSError(domain: NSCocoaErrorDomain, code: NSFileWriteInapplicableStringEncodingError, userInfo: [
            NSLocalizedDescriptionKey: "\(encoding.label) can’t store \(character).",
            NSLocalizedRecoverySuggestionErrorKey: "Save as UTF-8 to keep all the text, or remove what doesn’t fit.",
        ])
    }

    /// Autosave waits rather than dropping characters.
    public override func checkAutosavingSafety() throws {
        try super.checkAutosavingSafety()
        if !isEncodable { throw unencodable(storage.string) }
    }

    public override func save(to url: URL, ofType typeName: String, for operation: NSDocument.SaveOperationType,
                              completionHandler: @escaping (Error?) -> Void) {
        let isAutosave = [.autosaveInPlaceOperation, .autosaveElsewhereOperation, .autosaveAsOperation].contains(operation)
        guard !isAutosave, !isEncodable, let window = windowForSheet else {
            return super.save(to: url, ofType: typeName, for: operation, completionHandler: completionHandler)
        }
        let alert = NSAlert(error: unencodable(storage.string))
        alert.addButton(withTitle: "Save as UTF-8")
        alert.addButton(withTitle: "Cancel")
        alert.beginSheetModal(for: window) { response in
            guard response == .alertFirstButtonReturn else { return completionHandler(CocoaError(.userCancelled)) }
            self.encoding = .utf8
            self.editor?.documentChanged(textReplaced: false)
            super.save(to: url, ofType: typeName, for: operation, completionHandler: completionHandler)
        }
    }

    // Keep whatever extension the file has; only suggest .txt for new files.
    public override func writableTypes(for operation: NSDocument.SaveOperationType) -> [String] {
        [fileType ?? "public.plain-text"]
    }

    public override func fileNameExtension(forType type: String, saveOperation: NSDocument.SaveOperationType) -> String? {
        fileURL.map(\.pathExtension) ?? "txt"
    }

    public override func prepareSavePanel(_ panel: NSSavePanel) -> Bool {
        panel.allowedContentTypes = []
        panel.allowsOtherFileTypes = true
        panel.isExtensionHidden = false
        panel.accessoryView = nil
        return true
    }

    // MARK: Format menu

    @objc func convertEncoding(_ sender: NSMenuItem) {
        (sender.representedObject as? String).flatMap { TextEncoding(rawValue: $0) }.map(setEncoding)
    }

    func setEncoding(_ new: TextEncoding) {
        guard new != encoding else { return }
        let old = encoding
        undoManager?.registerUndo(withTarget: self) { $0.setEncoding(old) }
        undoManager?.setActionName("Change Encoding")
        encoding = new
        editor?.documentChanged(textReplaced: false)
    }

    @objc func reopenWithEncoding(_ sender: NSMenuItem) {
        (sender.representedObject as? String).flatMap { TextEncoding(rawValue: $0) }.map(reopen)
    }

    /// Reads the file again as `new`, asking first if that loses edits.
    func reopen(with new: TextEncoding) {
        guard let url = fileURL else { return }
        do {
            let data = try Data(contentsOf: url)
            guard let text = new.decode(data) else {
                throw NSError(domain: NSCocoaErrorDomain, code: NSFileReadInapplicableStringEncodingError, userInfo: [
                    NSLocalizedDescriptionKey: "“\(url.lastPathComponent)” isn’t valid \(new.label).",
                    NSLocalizedRecoverySuggestionErrorKey: "The document has been left as it was.",
                ])
            }
            let replace = { self.load(text, encoding: new); self.updateChangeCount(.changeCleared) }
            guard isDocumentEdited, let window = windowForSheet else { return replace() }
            let alert = NSAlert()
            alert.messageText = "Reopen and lose your latest changes?"
            alert.informativeText = "Reopening reads the file again. Edits that haven’t been saved will be lost."
            alert.addButton(withTitle: "Reopen").hasDestructiveAction = true
            alert.addButton(withTitle: "Cancel")
            alert.beginSheetModal(for: window) { if $0 == .alertFirstButtonReturn { replace() } }
        } catch {
            if let window = windowForSheet { presentError(error, modalFor: window, delegate: nil, didPresent: nil, contextInfo: nil) }
        }
    }

    @objc func convertLineEndings(_ sender: NSMenuItem) {
        (sender.representedObject as? String).flatMap(LineEnding.init).map(setLineEnding)
    }

    func setLineEnding(_ new: LineEnding) {
        guard new != lineEnding || hasMixedLineEndings, let textView = editor?.textView else { return }
        let all = NSRange(location: 0, length: storage.length)
        let text = new.normalize(storage.string)
        // Line numbers don't change, so use them to keep the insertion point in place.
        let place = caretPlace()
        undoManager?.beginUndoGrouping()
        if text != storage.string, textView.shouldChangeText(in: all, replacementString: text) {
            storage.replaceCharacters(in: all, with: NSAttributedString(string: text, attributes: textView.typingAttributes))
            textView.didChangeText()
            restoreCaret(place)
        }
        noteLineEnding(new, mixed: false)
        undoManager?.setActionName("Convert Line Endings")
        undoManager?.endUndoGrouping()
    }

    private func noteLineEnding(_ new: LineEnding, mixed: Bool) {
        let old = (lineEnding, hasMixedLineEndings)
        undoManager?.registerUndo(withTarget: self) { $0.noteLineEnding(old.0, mixed: old.1) }
        lineEnding = new
        hasMixedLineEndings = mixed
        editor?.documentChanged(textReplaced: false)
    }

    @objc func chooseSyntax(_ sender: NSMenuItem) {
        (sender.representedObject as? String).flatMap(Syntax.init).map(choose)
    }

    func choose(_ new: Syntax) {
        syntax = new
        syntaxChosenByUser = true
        editor?.documentChanged(textReplaced: false)
    }

    /// For a document with nothing on disk yet, where there is nothing to convert.
    func setInitialEncoding(_ new: TextEncoding) { encoding = new; editor?.documentChanged(textReplaced: false) }
    func setInitialLineEnding(_ new: LineEnding) { lineEnding = new; editor?.documentChanged(textReplaced: false) }

    /// Fills an untitled document, which then counts as edited.
    func replaceText(_ text: String) {
        load(text, encoding: encoding)
        if !text.isEmpty { updateChangeCount(.changeDone) }
    }

    public override func close() {
        let tokens = waitTokens
        waitTokens = []
        editor?.documentWillClose()
        super.close()
        tokens.forEach(Self.announceClosed)
    }

    public override func validateUserInterfaceItem(_ item: NSValidatedUserInterfaceItem) -> Bool {
        guard let menuItem = item as? NSMenuItem else { return super.validateUserInterfaceItem(item) }
        let value = menuItem.representedObject as? String
        switch item.action {
        case #selector(convertEncoding): menuItem.state = value == encoding.rawValue ? .on : .off
        case #selector(reopenWithEncoding): return fileURL != nil
        case #selector(convertLineEndings): menuItem.state = value == lineEnding.rawValue && !hasMixedLineEndings ? .on : .off
        case #selector(chooseSyntax): menuItem.state = value == syntax.rawValue ? .on : .off
        case #selector(toggleReadOnly): menuItem.state = isReadOnly ? .on : .off
        case #selector(revealInFinder), #selector(copyPath), #selector(openWithOtherApplication): return fileURL != nil
        case #selector(addToFavourites):
            guard let url = fileURL else { menuItem.title = "Add to Favourites"; return false }
            menuItem.title = Favourites.contains(url) ? "Remove from Favourites" : "Add to Favourites"
        case #selector(rememberSyntaxForExtension):
            guard let ext = fileExtension else {
                menuItem.title = "Always Use for Files Like This"
                return false
            }
            menuItem.title = "Always Use \(syntax.label) for .\(ext) Files"
            menuItem.state = Self.syntaxOverrides[ext] == syntax ? .on : .off
        default: return super.validateUserInterfaceItem(item)
        }
        return true
    }

    // MARK: Printing

    /// Prints from a separate view, always in light colours and wrapped to the
    /// page, with the name, date and page numbers unless turned off.
    public override func printOperation(withSettings printSettings: [NSPrintInfo.AttributeKey: Any]) throws -> NSPrintOperation {
        let d = UserDefaults.standard
        let info = printInfo.copy() as! NSPrintInfo
        info.dictionary().addEntries(from: printSettings)
        info.dictionary()[NSPrintInfo.AttributeKey.headerAndFooter] = d.bool(forKey: EditorSettings.Key.printHeader)
        info.horizontalPagination = .fit
        info.verticalPagination = .automatic
        info.isHorizontallyCentered = false
        info.isVerticallyCentered = false
        let width = info.paperSize.width - info.leftMargin - info.rightMargin

        let view = NSTextView(usingTextLayoutManager: false)
        view.frame = NSRect(x: 0, y: 0, width: width, height: 100)
        view.appearance = NSAppearance(named: .aqua)
        view.textContainer?.lineFragmentPadding = 0
        let text = NSMutableAttributedString(attributedString: storage)
        var fontless = EditorSettings.current.applying(fileVariables)
        let size = d.double(forKey: EditorSettings.Key.printSize)
        fontless.fontSize = size > 0 ? size : fontless.fontSize
        text.setAttributes(fontless.attributes(zoom: 0), range: NSRange(location: 0, length: text.length))
        if d.bool(forKey: EditorSettings.Key.printColours), let highlighter = editor?.highlighter, text.length < 2 << 20 {
            for line in 0..<highlighter.index.count {
                highlighter.tokens(inLineAt: highlighter.index.start(line)) { range, kind in
                    text.addAttribute(.foregroundColor, value: Theme.tokens[Int(kind.rawValue)], range: NSRange(range))
                }
            }
        }
        view.textStorage?.setAttributedString(text)
        view.sizeToFit()
        let operation = NSPrintOperation(view: view, printInfo: info)
        operation.jobTitle = displayName
        return operation
    }
}

final class WindowController: NSWindowController {
    /// The + button in the tab bar, and File > New Tab.
    @objc override func newWindowForTab(_ sender: Any?) {
        guard let window, let document = try? NSDocumentController.shared.openUntitledDocumentAndDisplay(false) else { return }
        document.makeWindowControllers()
        if let tab = document.windowControllers.first?.window { window.addTabbedWindow(tab, ordered: .above) }
        document.showWindows()
    }

    /// The title can add the file's folder, or show its whole path.
    override func windowTitle(forDocumentDisplayName name: String) -> String {
        guard let url = (document as? NSDocument)?.fileURL else { return name }
        switch UserDefaults.standard.string(forKey: EditorSettings.Key.titleStyle) {
        case "folder": return "\(name) — \(url.deletingLastPathComponent().lastPathComponent)"
        case "path": return (url.path as NSString).abbreviatingWithTildeInPath
        default: return name
        }
    }
}
