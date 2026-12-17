import AppKit
import PithCore

/// Search text and options, shared by every window. The text lives on the
/// system find pasteboard, as in other Mac apps, so ⌘E in one app and ⌘G in
/// another work together.
enum FindState {
    enum Key {
        static let regex = "find.regex", caseSensitive = "find.caseSensitive", wholeWord = "find.wholeWord"
        static let wordStart = "find.wordStart", backslashes = "find.backslashes", noWrap = "find.noWrap"
        static let closeAfter = "find.closeAfter"
    }
    /// The checks swap this for a private one.
    static var pasteboard = NSPasteboard(name: .find)
    static var replacement = ""

    static var text: String {
        get { pasteboard.string(forType: .string) ?? "" }
        set {
            guard newValue != text else { return }
            pasteboard.clearContents()
            pasteboard.setString(newValue, forType: .string)
        }
    }

    static func flag(_ key: String) -> Bool { UserDefaults.standard.bool(forKey: key) }

    static var query: SearchQuery {
        SearchQuery(text, replacement: replacement, regex: flag(Key.regex), caseSensitive: flag(Key.caseSensitive),
                    wholeWord: flag(Key.wholeWord), wordStart: flag(Key.wordStart), backslashes: flag(Key.backslashes))
    }

    static let options: [(title: String, key: String)] = [
        ("Regular Expression", Key.regex), ("Match Case", Key.caseSensitive), ("Whole Words", Key.wholeWord),
        ("Start of Words", Key.wordStart), ("Backslash Escapes", Key.backslashes),
    ]
}

/// The bar above the text: a search row, and a replace row when replacing.
final class FindBar: NSView, NSSearchFieldDelegate, NSMenuDelegate {
    let searchField = NSSearchField()
    let replaceField = NSSearchField()
    let count = NSTextField(labelWithString: "")
    private let arrows = NSSegmentedControl()
    private let options = NSPopUpButton(frame: .zero, pullsDown: true)
    private let replaceRow: NSStackView
    private var height: NSLayoutConstraint!

    var onSearchChange: () -> Void = {}
    var onFind: (_ backwards: Bool) -> Void = { _ in }
    var onReplace: () -> Void = {}
    var onReplaceAll: (_ inSelection: Bool) -> Void = { _ in }
    var onClose: () -> Void = {}

    var showsReplace = false {
        didSet { replaceRow.isHidden = !showsReplace; height.constant = showsReplace ? 60 : 32 }
    }

    override init(frame: NSRect) {
        let replace = NSButton(title: "Replace", target: nil, action: nil)
        let all = NSButton(title: "All", target: nil, action: nil)
        let inSelection = NSButton(title: "In Selection", target: nil, action: nil)
        replaceRow = NSStackView(views: [replaceField, replace, all, inSelection])
        super.init(frame: frame)

        searchField.placeholderString = "Find"
        searchField.setAccessibilityLabel("Find")
        searchField.recentsAutosaveName = "PithFind"
        searchField.maximumRecents = 12
        searchField.searchMenuTemplate = Self.recentsMenu()
        searchField.sendsWholeSearchString = false
        searchField.sendsSearchStringImmediately = false
        searchField.delegate = self
        replaceField.placeholderString = "Replace"
        replaceField.setAccessibilityLabel("Replace with")
        replaceField.recentsAutosaveName = "PithReplace"
        replaceField.maximumRecents = 12
        replaceField.searchMenuTemplate = Self.recentsMenu()
        replaceField.delegate = self
        (replaceField.cell as? NSSearchFieldCell)?.searchButtonCell = nil

        count.font = .monospacedDigitSystemFont(ofSize: 11, weight: .regular)
        count.textColor = .secondaryLabelColor
        count.setContentCompressionResistancePriority(.defaultLow, for: .horizontal)
        count.setAccessibilityLabel("Matches")

        arrows.segmentCount = 2
        arrows.trackingMode = .momentary
        arrows.setImage(NSImage(systemSymbolName: "chevron.left", accessibilityDescription: "Previous match"), forSegment: 0)
        arrows.setImage(NSImage(systemSymbolName: "chevron.right", accessibilityDescription: "Next match"), forSegment: 1)
        arrows.setToolTip("Find Previous (⇧⌘G)", forSegment: 0)
        arrows.setToolTip("Find Next (⌘G)", forSegment: 1)
        arrows.target = self
        arrows.action = #selector(arrowClicked)

        options.isBordered = false
        options.menu!.delegate = self
        let head = NSMenuItem()
        head.image = NSImage(systemSymbolName: "slider.horizontal.3", accessibilityDescription: "Find options")
        options.menu!.addItem(head)
        for option in FindState.options { options.menu!.addItem(optionItem(option.title, option.key)) }
        options.menu!.addItem(.separator())
        options.menu!.addItem(optionItem("Stop at the End", FindState.Key.noWrap))
        options.menu!.addItem(optionItem("Close After Finding", FindState.Key.closeAfter))
        options.toolTip = "Find options"
        options.setAccessibilityLabel("Find options")

        let done = NSButton(title: "Done", target: self, action: #selector(close))
        done.keyEquivalent = "\u{1b}"
        for button in [replace, all, inSelection, done] { button.bezelStyle = .rounded; button.controlSize = .small }
        replace.target = self; replace.action = #selector(replaceClicked)
        all.target = self; all.action = #selector(replaceAllClicked)
        inSelection.target = self; inSelection.action = #selector(replaceInSelectionClicked)
        all.toolTip = "Replace every match"
        inSelection.toolTip = "Replace every match inside the selection"

        let searchRow = NSStackView(views: [options, searchField, count, arrows, done])
        for row in [searchRow, replaceRow] {
            row.spacing = 8
            row.edgeInsets = NSEdgeInsets(top: 0, left: 10, bottom: 0, right: 10)
        }
        replaceRow.edgeInsets.left = 10 + 32
        searchRow.setHuggingPriority(.defaultHigh, for: .vertical)
        let rows = NSStackView(views: [searchRow, replaceRow])
        rows.orientation = .vertical
        rows.spacing = 6
        rows.alignment = .leading
        rows.translatesAutoresizingMaskIntoConstraints = false
        addSubview(rows)
        height = heightAnchor.constraint(equalToConstant: 32)
        NSLayoutConstraint.activate([
            height,
            rows.leadingAnchor.constraint(equalTo: leadingAnchor),
            rows.trailingAnchor.constraint(equalTo: trailingAnchor),
            rows.topAnchor.constraint(equalTo: topAnchor, constant: 5),
            searchRow.widthAnchor.constraint(equalTo: rows.widthAnchor),
            replaceRow.widthAnchor.constraint(equalTo: rows.widthAnchor),
            replaceField.widthAnchor.constraint(equalTo: searchField.widthAnchor),
            searchField.widthAnchor.constraint(greaterThanOrEqualToConstant: 160),
            count.widthAnchor.constraint(greaterThanOrEqualToConstant: 60),
            options.widthAnchor.constraint(equalToConstant: 24),
        ])
        searchField.nextKeyView = replaceField
        replaceField.nextKeyView = searchField
        replaceRow.isHidden = true
        setAccessibilityRole(.group)
        setAccessibilityLabel("Find bar")
        updatePlaceholder()
    }
    required init?(coder: NSCoder) { fatalError() }

    private static func recentsMenu() -> NSMenu {
        let menu = NSMenu(title: "Recent")
        let title = NSMenuItem(title: "Recent Searches", action: nil, keyEquivalent: "")
        title.tag = NSSearchField.recentsTitleMenuItemTag
        let items = NSMenuItem(title: "", action: nil, keyEquivalent: "")
        items.tag = NSSearchField.recentsMenuItemTag
        let none = NSMenuItem(title: "No Recent Searches", action: nil, keyEquivalent: "")
        none.tag = NSSearchField.noRecentsMenuItemTag
        let clear = NSMenuItem(title: "Clear Recent Searches", action: nil, keyEquivalent: "")
        clear.tag = NSSearchField.clearRecentsMenuItemTag
        [title, items, none, .separator(), clear].forEach(menu.addItem)
        return menu
    }

    private func optionItem(_ title: String, _ key: String) -> NSMenuItem {
        let item = NSMenuItem(title: title, action: #selector(toggleOption), keyEquivalent: "")
        item.target = self
        item.representedObject = key
        return item
    }

    func menuNeedsUpdate(_ menu: NSMenu) {
        for item in menu.items {
            guard let key = item.representedObject as? String else { continue }
            item.state = FindState.flag(key) ? .on : .off
            // Start of Words is part of Whole Words, and escapes are always on in a regex.
            if key == FindState.Key.wordStart { item.isEnabled = !FindState.flag(FindState.Key.wholeWord) }
            if key == FindState.Key.backslashes { item.isEnabled = !FindState.flag(FindState.Key.regex) }
        }
    }

    @objc private func toggleOption(_ sender: NSMenuItem) {
        guard let key = sender.representedObject as? String else { return }
        UserDefaults.standard.set(!FindState.flag(key), forKey: key)
        updatePlaceholder()
        onSearchChange()
    }

    /// The placeholder says which options are on, so they're never a surprise.
    func updatePlaceholder() {
        let on = FindState.options.filter { FindState.flag($0.key) }.map { $0.title.lowercased() }
        searchField.placeholderString = on.isEmpty ? "Find" : "Find: " + ListFormatter.localizedString(byJoining: on)
        options.contentTintColor = on.isEmpty ? .secondaryLabelColor : .controlAccentColor
    }

    func remember(_ field: NSSearchField) {
        let value = field.stringValue
        guard !value.isEmpty else { return }
        field.recentSearches = [value] + field.recentSearches.filter { $0 != value }.prefix(field.maximumRecents - 1)
    }

    func show(count text: String, problem: Bool = false) {
        count.stringValue = text
        count.textColor = problem ? .systemRed : .secondaryLabelColor
    }

    // MARK: Actions

    @objc private func arrowClicked(_ sender: NSSegmentedControl) { onFind(sender.selectedSegment == 0) }
    @objc private func close() { onClose() }
    @objc private func replaceClicked() { FindState.replacement = replaceField.stringValue; remember(replaceField); onReplace() }
    @objc private func replaceAllClicked() { FindState.replacement = replaceField.stringValue; remember(replaceField); onReplaceAll(false) }
    @objc private func replaceInSelectionClicked() { FindState.replacement = replaceField.stringValue; remember(replaceField); onReplaceAll(true) }

    func controlTextDidChange(_ note: Notification) {
        if note.object as? NSSearchField === searchField {
            FindState.text = searchField.stringValue
            onSearchChange()
        } else {
            FindState.replacement = replaceField.stringValue
        }
    }

    func control(_ control: NSControl, textView: NSTextView, doCommandBy selector: Selector) -> Bool {
        switch selector {
        case #selector(NSResponder.insertNewline(_:)):
            let backwards = NSApp.currentEvent?.modifierFlags.contains(.shift) ?? false
            if control === replaceField { replaceClicked() } else { remember(searchField); onFind(backwards) }
            return true
        case #selector(NSResponder.cancelOperation(_:)):
            onClose()
            return true
        default:
            return false
        }
    }

    override func draw(_ dirtyRect: NSRect) {
        Theme.background.setFill()
        bounds.fill()
        Theme.separator.setFill()
        NSRect(x: 0, y: bounds.maxY - 1, width: bounds.width, height: 1).fill()
    }
    override var isFlipped: Bool { true }
}

/// Runs searches for one editor: incremental finding while typing, the match
/// count and highlights (worked out off the main thread), and replacing.
final class Finder {
    private unowned let textView: EditorTextView
    let bar = FindBar()
    private var origin: NSRange?
    private var generation = 0
    private var running: Cancel?
    private final class Cancel { var flag = false }
    private let queue = DispatchQueue(label: "Pith.find", qos: .userInitiated)
    private var pending: DispatchWorkItem?
    static let countLimit = 100_000

    init(textView: EditorTextView) {
        self.textView = textView
        bar.onSearchChange = { [weak self] in self?.searchChanged() }
        bar.onFind = { [weak self] in self?.find(backwards: $0, fromBar: true) }
        bar.onReplace = { [weak self] in self?.replace() }
        bar.onReplaceAll = { [weak self] in self?.replaceAll(inSelection: $0) }
        bar.onClose = { [weak self] in self?.hide() }
    }

    var isVisible: Bool { !bar.isHidden }
    var onVisibilityChange: () -> Void = {}
    private var text: NSString { textView.textStorage!.mutableString }

    func show(replace: Bool) {
        bar.showsReplace = replace
        bar.searchField.stringValue = FindState.text
        bar.replaceField.stringValue = FindState.replacement
        bar.updatePlaceholder()
        if bar.isHidden {
            bar.isHidden = false
            onVisibilityChange()
        }
        origin = textView.selectedRange()
        textView.window?.makeFirstResponder(bar.searchField)
        bar.searchField.currentEditor()?.selectAll(nil)
        recount()
    }

    func hide() {
        guard !bar.isHidden else { return }
        bar.isHidden = true
        textView.matchRanges = []
        generation += 1
        onVisibilityChange()
        textView.window?.makeFirstResponder(textView)
    }

    private func expression(beepOnError: Bool = true) -> NSRegularExpression? {
        let query = FindState.query
        guard !query.text.isEmpty else { return nil }
        do { return try query.expression() } catch {
            bar.show(count: "Invalid pattern", problem: true)
            if beepOnError { NSSound.beep() }
            return nil
        }
    }

    /// Typing in the search field finds the first match from where the search began.
    private func searchChanged() {
        let start = origin ?? textView.selectedRange()
        origin = start
        if let regex = expression(beepOnError: false),
           let found = TextSearch.next(regex, in: text, from: NSRange(location: start.location, length: 0), backwards: false,
                                       wrap: !FindState.flag(FindState.Key.noWrap)) {
            select(found.range)
        } else {
            textView.setSelectedRange(start)
        }
        recount()
    }

    @discardableResult
    func find(backwards: Bool, fromBar: Bool = false) -> Bool {
        if FindState.text.isEmpty { show(replace: false); return false }
        guard let regex = expression() else { return false }
        guard let found = TextSearch.next(regex, in: text, from: textView.selectedRange(), backwards: backwards,
                                          wrap: !FindState.flag(FindState.Key.noWrap)) else {
            NSSound.beep()
            if isVisible { bar.show(count: "Not found", problem: true) }
            return false
        }
        select(found.range)
        origin = nil
        if fromBar, FindState.flag(FindState.Key.closeAfter) { hide() }
        if found.wrapped { note(backwards ? "Wrapped to the end" : "Wrapped to the start") }
        else if isVisible { showPosition() }
        return true
    }

    /// Extends the selection to take in the next or previous match.
    func extend(backwards: Bool) {
        guard let regex = expression() else { return NSSound.beep() }
        let selection = textView.selectedRange()
        guard let found = TextSearch.next(regex, in: text, from: selection, backwards: backwards, wrap: false) else { return NSSound.beep() }
        let union = NSUnionRange(selection, found.range)
        textView.setSelectedRange(union)
        textView.scrollRangeToVisible(found.range)
    }

    func useSelection(forReplace: Bool) {
        let selection = textView.selectedRange()
        guard selection.length > 0 else { return NSSound.beep() }
        let string = text.substring(with: selection)
        if forReplace {
            FindState.replacement = string
            bar.replaceField.stringValue = string
        } else {
            // In a regex, the selection should match itself.
            FindState.text = FindState.flag(FindState.Key.regex) ? NSRegularExpression.escapedPattern(for: string) : string
            bar.searchField.stringValue = FindState.text
            origin = nil
            if isVisible { recount() }
        }
    }

    /// Replaces the selection if it is a match, then finds the next one.
    func replace() {
        guard let regex = expression() else { return }
        let selection = textView.selectedRange()
        if let replacement = TextSearch.replacement(regex, in: text, match: selection, template: FindState.query.template(clipboard: NSPasteboard.general.string(forType: .string))) {
            textView.apply(TextChange(range: selection, replacement: replacement,
                                      selection: NSRange(location: selection.location + replacement.utf16.count, length: 0)), named: "Replace")
        }
        find(backwards: false)
    }

    @discardableResult
    func replaceAll(inSelection: Bool) -> Int {
        guard let regex = expression() else { return 0 }
        let selection = textView.selectedRange()
        if inSelection, selection.length == 0 { NSSound.beep(); return 0 }
        let range = inSelection ? selection : NSRange(location: 0, length: text.length)
        let template = FindState.query.template(clipboard: NSPasteboard.general.string(forType: .string))
        guard var result = TextSearch.replaceAll(regex, in: text, range: range, template: template, keepSelection: inSelection) else {
            NSSound.beep()
            bar.show(count: "Not found", problem: true)
            return 0
        }
        if !inSelection {
            let caret = min(selection.location, result.change.range.location + result.change.replacement.utf16.count)
            result.change.selections = [NSRange(location: caret, length: 0)]
        }
        textView.apply(result.change, named: "Replace All")
        note(result.count == 1 ? "Replaced 1" : "Replaced \(result.count.formatted())")
        return result.count
    }

    private func select(_ range: NSRange) {
        textView.setSelectedRange(range)
        textView.scrollRangeToVisible(range)
        textView.showFindIndicator(for: range)
    }

    private func note(_ message: String) {
        guard isVisible else { return }
        bar.show(count: message)
        let token = generation
        DispatchQueue.main.asyncAfter(deadline: .now() + 1.5) { [weak self] in
            guard let self, self.generation == token else { return }
            self.showPosition()
        }
    }

    // MARK: Counting and highlighting

    func textChanged() {
        guard isVisible else { return }
        textView.matchRanges = []
        recount(delay: 0.25)
    }

    /// Counts matches on a background queue. A newer request cancels an older one.
    func recount(delay: Double = 0.05) {
        generation += 1
        pending?.cancel()
        running?.flag = true
        let token = generation
        let cancel = Cancel()
        running = cancel
        guard isVisible, !FindState.text.isEmpty, let regex = expression(beepOnError: false) else {
            textView.matchRanges = []
            if FindState.text.isEmpty { bar.show(count: "") }
            return
        }
        let work = DispatchWorkItem { [weak self] in
            guard let self else { return }
            let snapshot = self.text.copy() as! NSString
            self.queue.async { [weak self] in
                let ranges = TextSearch.all(regex, in: snapshot, limit: Self.countLimit) { cancel.flag }
                DispatchQueue.main.async {
                    guard let self, self.generation == token else { return }
                    self.textView.matchRanges = ranges
                    self.showPosition()
                }
            }
        }
        pending = work
        DispatchQueue.main.asyncAfter(deadline: .now() + delay, execute: work)
    }

    private func showPosition() {
        let ranges = textView.matchRanges
        guard !FindState.text.isEmpty else { return bar.show(count: "") }
        if ranges.isEmpty { return bar.show(count: "Not found", problem: true) }
        let total = ranges.count >= Self.countLimit ? "\(Self.countLimit.formatted())+" : ranges.count.formatted()
        let selection = textView.selectedRange()
        if let index = EditorTextView.firstIndex(in: ranges, endingAfter: selection.location), ranges[index] == selection {
            bar.show(count: "\((index + 1).formatted()) of \(total)")
        } else {
            bar.show(count: ranges.count == 1 ? "1 match" : "\(total) matches")
        }
    }
}
