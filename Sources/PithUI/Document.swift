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

    public override class var autosavesInPlace: Bool { true }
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
        let (encoding, text) = TextEncoding.detect(data)
        load(text, encoding: encoding)
    }

    private func load(_ text: String, encoding: TextEncoding) {
        let endings = LineIndex(text as NSString).endings
        self.encoding = encoding
        lineEnding = endings.dominant ?? .lf
        hasMixedLineEndings = endings.isMixed
        if !syntaxChosenByUser { detectSyntax(text) }
        let attributes = editor?.textView?.typingAttributes ?? EditorSettings.current.attributes(zoom: 0)
        storage.setAttributedString(NSAttributedString(string: text, attributes: attributes))
        undoManager?.removeAllActions()
        editor?.documentChanged(textReplaced: true)
    }

    private func detectSyntax(_ text: String) {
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
            guard oldValue?.lastPathComponent != fileURL?.lastPathComponent, !syntaxChosenByUser, let editor else { return }
            detectSyntax(String(storage.string.prefix(200)))
            editor.documentChanged(textReplaced: false)
        }
    }

    /// Another app changed the file: follow it, unless there are edits here.
    /// With edits, NSDocument asks what to do at the next save.
    public override func presentedItemDidChange() {
        super.presentedItemDidChange()
        DispatchQueue.main.async { [weak self] in self?.reloadIfChangedOnDisk() }
    }

    func reloadIfChangedOnDisk() {
        guard let url = fileURL, !isDocumentEdited, !hasUnautosavedChanges,
              let onDisk = try? FileManager.default.attributesOfItem(atPath: url.path)[.modificationDate] as? Date,
              let known = fileModificationDate, onDisk != known else { return }
        try? revert(toContentsOf: url, ofType: fileType ?? "public.plain-text")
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
        (sender.representedObject as? String).flatMap(TextEncoding.init).map(setEncoding)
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
        guard let new = (sender.representedObject as? String).flatMap(TextEncoding.init), let url = fileURL else { return }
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
        let line = editor!.highlighter.index.line(at: textView.selectedRange().location)
        undoManager?.beginUndoGrouping()
        if text != storage.string, textView.shouldChangeText(in: all, replacementString: text) {
            storage.replaceCharacters(in: all, with: NSAttributedString(string: text, attributes: textView.typingAttributes))
            textView.didChangeText()
            textView.setSelectedRange(NSRange(location: editor!.highlighter.index.start(line), length: 0))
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
        guard let new = (sender.representedObject as? String).flatMap(Syntax.init) else { return }
        syntax = new
        syntaxChosenByUser = true
        editor?.documentChanged(textReplaced: false)
    }

    public override func validateUserInterfaceItem(_ item: NSValidatedUserInterfaceItem) -> Bool {
        guard let menuItem = item as? NSMenuItem else { return super.validateUserInterfaceItem(item) }
        let value = menuItem.representedObject as? String
        switch item.action {
        case #selector(convertEncoding): menuItem.state = value == encoding.rawValue ? .on : .off
        case #selector(reopenWithEncoding): return fileURL != nil
        case #selector(convertLineEndings): menuItem.state = value == lineEnding.rawValue && !hasMixedLineEndings ? .on : .off
        case #selector(chooseSyntax): menuItem.state = value == syntax.rawValue ? .on : .off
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

    /// Prints from a separate view, always in light colours and wrapped to the page.
    public override func printOperation(withSettings printSettings: [NSPrintInfo.AttributeKey: Any]) throws -> NSPrintOperation {
        let info = printInfo.copy() as! NSPrintInfo
        info.dictionary().addEntries(from: printSettings)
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
        var fontless = EditorSettings.current
        fontless.fontSize = min(fontless.fontSize, 10)
        text.setAttributes(fontless.attributes(zoom: 0), range: NSRange(location: 0, length: text.length))
        if let highlighter = editor?.highlighter, text.length < 2 << 20 {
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
