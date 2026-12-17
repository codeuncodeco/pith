import AppKit
import PithCore

final class EditorViewController: NSViewController, NSTextViewDelegate, NSTextLayoutManagerDelegate, NSTextContentStorageDelegate {
    private unowned let document: Document
    private let contentStorage = NSTextContentStorage()
    private let layoutManager = NSTextLayoutManager()
    private(set) var textView: EditorTextView!
    private(set) var highlighter: Highlighter
    private(set) var finder: Finder!
    let scrollView = EditorScrollView()
    private lazy var gutter = LineNumberGutter(scrollView: scrollView)
    let statusBar = StatusBar()
    private var statusHeight: NSLayoutConstraint!
    /// The app's settings with the file's own variables on top.
    private var settings = EditorSettings.current
    private var zoom = 0.0
    private var stampedLog = false
    /// A copy, since this controller can outlive its document.
    private var fileVariables = FileVariables()
    private var observers = [NSObjectProtocol]()

    init(document: Document) {
        self.document = document
        highlighter = Highlighter(storage: document.storage, syntax: document.syntax)
        super.init(nibName: nil, bundle: nil)
    }
    required init?(coder: NSCoder) { fatalError() }
    deinit { observers.forEach(NotificationCenter.default.removeObserver) }

    /// The window can outlive the document, so stop reacting to settings
    /// and theme changes, which read the document, once it closes.
    func documentWillClose() {
        observers.forEach(NotificationCenter.default.removeObserver)
        observers = []
    }

    // MARK: Building the view

    override func loadView() {
        fileVariables = document.fileVariables
        settings = EditorSettings.current.applying(fileVariables)
        let container = NSTextContainer(size: NSSize(width: 800, height: CGFloat.greatestFiniteMagnitude))
        container.lineFragmentPadding = 6
        layoutManager.textContainer = container
        layoutManager.delegate = self
        contentStorage.textStorage = document.storage
        contentStorage.delegate = self
        contentStorage.addTextLayoutManager(layoutManager)
        contentStorage.primaryTextLayoutManager = layoutManager

        textView = EditorTextView(frame: NSRect(x: 0, y: 0, width: 800, height: 560), textContainer: container)
        textView.delegate = self
        textView.isRichText = false
        textView.importsGraphics = false
        textView.allowsUndo = true
        textView.usesFindBar = false
        textView.isAutomaticQuoteSubstitutionEnabled = false
        textView.isAutomaticDashSubstitutionEnabled = false
        textView.isAutomaticTextReplacementEnabled = false
        textView.isAutomaticSpellingCorrectionEnabled = false
        textView.isAutomaticLinkDetectionEnabled = false
        textView.isContinuousSpellCheckingEnabled = false
        textView.smartInsertDeleteEnabled = false
        textView.backgroundColor = Theme.background
        textView.insertionPointColor = .controlAccentColor
        textView.selectedTextAttributes = [.backgroundColor: NSColor.selectedTextBackgroundColor]
        textView.textContainerInset = NSSize(width: 2, height: 8)
        textView.minSize = .zero
        textView.maxSize = NSSize(width: CGFloat.greatestFiniteMagnitude, height: CGFloat.greatestFiniteMagnitude)
        textView.isVerticallyResizable = true
        textView.autoresizingMask = [.width]
        textView.setAccessibilityLabel("Document text")

        scrollView.documentView = textView
        scrollView.drawsBackground = true
        scrollView.backgroundColor = Theme.background
        scrollView.linePosition = { [weak self] in self?.linePosition() }
        scrollView.scrollToFraction = { [weak self] in self?.scroll(toFraction: $0) }

        gutter.textView = textView
        gutter.clientView = textView
        gutter.highlighter = highlighter
        scrollView.verticalRulerView = gutter
        scrollView.hasVerticalRuler = true
        highlighter.attach(to: layoutManager)

        finder = Finder(textView: textView)
        let findBar = finder.bar
        findBar.isHidden = true
        let root = NSView(frame: NSRect(x: 0, y: 0, width: 840, height: 600))
        for view in [findBar, scrollView, statusBar] {
            view.translatesAutoresizingMaskIntoConstraints = false
            root.addSubview(view)
        }
        statusHeight = statusBar.topAnchor.constraint(equalTo: root.bottomAnchor, constant: -26)
        let findTop = scrollView.topAnchor.constraint(equalTo: root.safeAreaLayoutGuide.topAnchor)
        let belowFind = scrollView.topAnchor.constraint(equalTo: findBar.bottomAnchor)
        finder.onVisibilityChange = { [weak self] in
            guard let self else { return }
            self.keepingPosition {
                findTop.isActive = !self.finder.isVisible
                belowFind.isActive = self.finder.isVisible
                self.view.layoutSubtreeIfNeeded()
            }
        }
        NSLayoutConstraint.activate([
            statusHeight,
            scrollView.leadingAnchor.constraint(equalTo: root.leadingAnchor),
            scrollView.trailingAnchor.constraint(equalTo: root.trailingAnchor),
            findBar.leadingAnchor.constraint(equalTo: root.leadingAnchor),
            findBar.trailingAnchor.constraint(equalTo: root.trailingAnchor),
            findBar.topAnchor.constraint(equalTo: root.safeAreaLayoutGuide.topAnchor),
            findTop,
            scrollView.bottomAnchor.constraint(equalTo: statusBar.topAnchor),
            statusBar.leadingAnchor.constraint(equalTo: root.leadingAnchor),
            statusBar.trailingAnchor.constraint(equalTo: root.trailingAnchor),
        ])
        view = root
        apply(settings, textChanged: false)
        updateMenus()

        scrollView.contentView.postsBoundsChangedNotifications = true
        let center = NotificationCenter.default
        observers = [
            center.addObserver(forName: NSView.boundsDidChangeNotification, object: scrollView.contentView, queue: nil) { [weak self] _ in
                self?.gutter.needsDisplay = true
                self?.noteScroll()
            },
            center.addObserver(forName: NSView.frameDidChangeNotification, object: textView, queue: nil) { [weak self] _ in
                self?.gutter.needsDisplay = true
            },
            center.addObserver(forName: UserDefaults.didChangeNotification, object: nil, queue: .main) { [weak self] _ in
                self?.settingsChanged()
            },
            center.addObserver(forName: Theme.changed, object: nil, queue: .main) { [weak self] _ in
                self?.themeChanged()
            },
        ]
    }

    override func viewDidAppear() {
        super.viewDidAppear()
        applyWindowSettings(settings)
        view.window?.makeFirstResponder(textView)
        updateStatus()
        updateReadOnly()
        if !stampedLog { stampedLog = true; document.stampLogIfNeeded() }
    }

    private func updateReadOnly() {
        textView.isEditable = !document.isReadOnly
        view.window?.subtitle = document.isReadOnly ? "Read Only" : ""
    }

    func textLayoutManager(_ manager: NSTextLayoutManager, textLayoutFragmentFor location: NSTextLocation,
                           in element: NSTextElement) -> NSTextLayoutFragment {
        MarksFragment.anything
            ? MarksFragment(textElement: element, range: element.elementRange)
            : NSTextLayoutFragment(textElement: element, range: element.elementRange)
    }

    // MARK: Settings

    private func settingsChanged() {
        let new = EditorSettings.current.applying(fileVariables)
        guard new != settings else { return }
        let old = settings
        settings = new
        let textChanged = old.fontName != new.fontName || old.fontSize != new.fontSize || old.tabWidth != new.tabWidth
            || old.wrapByCharacter != new.wrapByCharacter
        apply(new, textChanged: textChanged)
        let marksChanged = old.invisibles != new.invisibles || old.lineEndingMarks != new.lineEndingMarks || old.wrapMarks != new.wrapMarks
        let paragraphsChanged = old.wrapIndent != new.wrapIndent || old.wrapByCharacter != new.wrapByCharacter
        if paragraphsChanged, !textChanged {
            keepingPosition { reformatParagraphs() }
        } else if marksChanged {
            keepingPosition { layoutManager.invalidateLayout(for: layoutManager.documentRange) }
        }
        if old.titleStyle != new.titleStyle { view.window?.windowController?.synchronizeWindowTitleWithDocumentName() }
    }

    private func apply(_ s: EditorSettings, textChanged: Bool) {
        let attributes = s.attributes(zoom: zoom)
        textView.typingAttributes = attributes
        textView.font = attributes[.font] as? NSFont
        textView.defaultParagraphStyle = attributes[.paragraphStyle] as? NSParagraphStyle
        textView.tabWidth = s.tabWidth
        textView.insertsSpaces = s.insertSpaces
        textView.indentWidth = s.indentWidth
        textView.autoIndent = s.autoIndent
        textView.tabIndents = s.tabIndents
        textView.backspaceUnindents = s.backspaceUnindents
        textView.autoCloseTags = s.autoCloseTags
        textView.syntax = document.syntax
        MarksFragment.spaces = s.invisibles
        MarksFragment.lineEndings = s.lineEndingMarks
        MarksFragment.wraps = s.wrapMarks && s.wrapLines
        textView.indentGuides = s.indentGuides
        textView.longLineMode = s.longLineMode
        textView.longLineColumn = s.longLineColumn
        if let font = attributes[.font] as? NSFont { textView.columnWidth = (" " as NSString).size(withAttributes: [.font: font]).width }
        applyWindowSettings(s)
        textView.lineEnding = document.lineEnding
        textView.highlightsCurrentLine = s.currentLine
        if textChanged { keepingPosition { document.storage.setAttributes(attributes, range: NSRange(location: 0, length: document.storage.length)) } }

        let container = textView.textContainer!
        if container.widthTracksTextView != s.wrapLines || textView.isHorizontallyResizable == s.wrapLines {
            keepingPosition {
                textView.isHorizontallyResizable = !s.wrapLines
                textView.autoresizingMask = s.wrapLines ? [.width] : [.width, .height]
                container.widthTracksTextView = s.wrapLines
                scrollView.hasHorizontalScroller = !s.wrapLines
                if s.wrapLines {
                    fitWidth()
                } else {
                    container.size = NSSize(width: CGFloat.greatestFiniteMagnitude, height: .greatestFiniteMagnitude)
                }
            }
        }
        gutter.fontSize = max(8, (s.fontSize + zoom) * 0.85)
        if scrollView.rulersVisible != s.lineNumbers {
            scrollView.rulersVisible = s.lineNumbers
            scrollView.tile()
            if s.wrapLines { fitWidth() }
        }
        statusBar.isHidden = !s.statusBar
        statusHeight.constant = s.statusBar ? -26 : 0
        updateGutterWidth()
        textView.needsDisplay = true
    }

    private var themeRedrawPending = false

    /// Colours are read when drawn, so only the drawing needs redoing. A colour
    /// picker sends many changes while dragging; they're redrawn once per pass.
    private func themeChanged() {
        guard !themeRedrawPending else { return }
        themeRedrawPending = true
        DispatchQueue.main.async { [weak self] in
            self?.themeRedrawPending = false
            self?.redrawForTheme()
        }
    }

    private func redrawForTheme() {
        keepingPosition { layoutManager.invalidateLayout(for: layoutManager.documentRange) }
        for view in [textView, gutter, statusBar, finder.bar, view] as [NSView?] { view?.needsDisplay = true }
        view.window?.backgroundColor = Theme.background
    }

    func applyWindowSettings(_ s: EditorSettings) {
        guard let window = view.window else { return }
        window.level = s.alwaysOnTop ? .floating : .normal
        window.alphaValue = s.translucent ? 0.85 : 1
    }

    /// Makes the content storage build its paragraphs again, for a new wrap indent.
    private func reformatParagraphs() {
        let all = NSRange(location: 0, length: document.storage.length)
        guard all.length > 0 else { return }
        document.storage.beginEditing()
        document.storage.edited(.editedAttributes, range: all, changeInLength: 0)
        document.storage.endEditing()
    }

    // MARK: Wrapped line indent

    /// Wrapped rows line up under the start of their line's text, or one level
    /// deeper. Done per paragraph as it is laid out, so it costs nothing for
    /// text out of view.
    func textContentStorage(_ storage: NSTextContentStorage, textParagraphWith range: NSRange) -> NSTextParagraph? {
        guard settings.wrapLines, settings.wrapIndent != "none", range.length > 0, textView != nil, let text = storage.textStorage else { return nil }
        let units = text.mutableString
        var width = 0, i = range.location
        let end = min(NSMaxRange(range), range.location + 200)
        while i < end {
            let u = units.character(at: i)
            if u == 32 { width += 1 } else if u == 9 { width += settings.tabWidth - width % settings.tabWidth } else { break }
            i += 1
        }
        if i == NSMaxRange(range) { return nil }            // a blank line
        if settings.wrapIndent == "deeper" { width += settings.indentWidth > 0 ? settings.indentWidth : settings.tabWidth }
        guard width > 0 else { return nil }
        let indent = min(CGFloat(width) * textView.columnWidth, max(0, scrollView.contentView.bounds.width * 0.5))
        let paragraph = NSMutableAttributedString(attributedString: text.attributedSubstring(from: range))
        let style = ((paragraph.attribute(.paragraphStyle, at: 0, effectiveRange: nil) as? NSParagraphStyle) ?? .default).mutableCopy() as! NSMutableParagraphStyle
        style.headIndent = indent
        paragraph.addAttribute(.paragraphStyle, value: style, range: NSRange(location: 0, length: paragraph.length))
        return NSTextParagraph(attributedString: paragraph)
    }

    /// The clip view can extend under the line numbers, so leave out its insets.
    private func fitWidth() {
        let clip = scrollView.contentView
        let width = clip.bounds.width - clip.contentInsets.left - clip.contentInsets.right
        guard width > 0 else { return }
        textView.setFrameSize(NSSize(width: width, height: textView.frame.height))
        textView.textContainer?.size = NSSize(width: width - 2 * textView.textContainerInset.width, height: .greatestFiniteMagnitude)
    }

    private func updateGutterWidth() {
        let width = gutter.idealWidth
        if gutter.ruleThickness != width {
            gutter.ruleThickness = width
            if settings.wrapLines, settings.lineNumbers { scrollView.tile(); fitWidth() }
        }
        gutter.needsDisplay = true
    }

    private func keepingPosition(_ change: () -> Void) {
        let top = isViewLoaded ? gutter.visibleLines.lowerBound : 0
        change()
        if top > 0 { scroll(toLine: top) }
    }

    @objc func zoomIn(_ sender: Any?) { setZoom(zoom + 1) }
    @objc func zoomOut(_ sender: Any?) { setZoom(zoom - 1) }
    @objc func resetZoom(_ sender: Any?) { setZoom(0) }

    private func setZoom(_ value: Double) {
        let new = min(60, max(6 - settings.fontSize, value))
        guard new != zoom else { return }
        zoom = new
        apply(settings, textChanged: true)
    }

    // MARK: Scrolling by line

    private func linePosition() -> (value: Double, proportion: Double)? {
        let count = highlighter.index.count
        let lines = gutter.visibleLines
        guard !lines.isEmpty else { return nil }
        if lines.lowerBound == 0, lines.upperBound >= count, textView.frame.height <= scrollView.contentSize.height + 1 { return (0, 1) }
        let visible = scrollView.documentVisibleRect
        let proportion = min(1, Double(max(1, lines.count)) / Double(max(1, count)))
        if visible.minY <= 0 { return (0, proportion) }
        if lines.upperBound >= count, visible.maxY >= textView.frame.height - 1 { return (1, proportion) }
        return (min(1, Double(lines.lowerBound) / Double(max(1, count - lines.count + 1))), proportion)
    }

    private func scroll(toFraction fraction: Double) {
        if fraction >= 1 { return textView.scrollToEndOfDocument(nil) }
        let span = max(0, highlighter.index.count - gutter.visibleLines.count)
        scroll(toLine: Int((Double(span) * fraction).rounded()))
    }

    /// Puts `line` (from zero) at the top of the window.
    func scroll(toLine line: Int) {
        let line = min(max(0, line), highlighter.index.count - 1)
        let clip = scrollView.contentView
        guard line > 0, let location = contentStorage.location(contentStorage.documentRange.location, offsetBy: highlighter.index.start(line)) else {
            clip.scroll(to: NSPoint(x: clip.bounds.minX, y: 0))
            return scrollView.reflectScrolledClipView(clip)
        }
        // Moving there replaces estimated heights with real ones, so settle in a few steps.
        for _ in 0..<3 {
            layoutManager.ensureLayout(for: NSTextRange(location: location))
            guard let fragment = layoutManager.textLayoutFragment(for: location) else { break }
            let y = min(fragment.layoutFragmentFrame.minY + textView.textContainerOrigin.y, max(0, textView.frame.height - clip.bounds.height))
            if abs(y - clip.bounds.minY) < 0.5 { break }
            clip.scroll(to: NSPoint(x: clip.bounds.minX, y: y))
            layoutManager.textViewportLayoutController.layoutViewport()
        }
        scrollView.reflectScrolledClipView(clip)
    }

    // MARK: Keeping typing fast

    private var lastScrollY = 0.0
    private var distanceScrolled = 0.0

    private func noteScroll() {
        let bounds = scrollView.contentView.bounds
        distanceScrolled += abs(bounds.minY - lastScrollY)
        lastScrollY = bounds.minY
        guard distanceScrolled > bounds.height * 20 else { return }
        NSObject.cancelPreviousPerformRequests(withTarget: self, selector: #selector(forgetOffscreenText), object: nil)
        perform(#selector(forgetOffscreenText), with: nil, afterDelay: 0.25)
    }

    /// TextKit remembers every paragraph it has shown and renumbers all those
    /// after the insertion point on each keystroke. After scrolling through
    /// 1,200 pages that took 38 ms per key; without them it takes 1.5 ms.
    /// Marking the text below the window as changed makes TextKit forget it.
    @objc private func forgetOffscreenText() {
        guard !textView.hasMarkedText(), let end = layoutManager.textViewportLayoutController.viewportRange?.endLocation else { return }
        distanceScrolled = 0
        let offset = contentStorage.offset(from: contentStorage.documentRange.location, to: end)
        let rest = NSRange(location: offset, length: document.storage.length - offset)
        if rest.length > 0 { document.storage.edited(.editedAttributes, range: rest, changeInLength: 0) }
    }

    // MARK: Text changes

    func textDidChange(_ notification: Notification) {
        highlighter.didEdit(visible: gutter.visibleLines)
        finder.textChanged()
        updateGutterWidth()
        updateStatus()
    }

    func textViewDidChangeSelection(_ notification: Notification) {
        gutter.needsDisplay = true
        textView.updateBraces()
        updateStatus()
    }

    /// The document replaced its text, encoding, line endings or syntax.
    func documentChanged(textReplaced: Bool) {
        guard isViewLoaded else { return }
        if textReplaced {
            let selection = textView.selectedRange()
            textView.typingAttributes = settings.attributes(zoom: zoom)
            textView.setSelectedRange(NSRange(location: min(selection.location, document.storage.length), length: 0))
        }
        if textReplaced { fileVariables = document.fileVariables; settingsChanged() }
        updateReadOnly()
        if highlighter.syntax != document.syntax { highlighter.setSyntax(document.syntax) }
        textView.syntax = document.syntax
        textView.lineEnding = document.lineEnding
        updateGutterWidth()
        updateStatus()
        updateMenus()
    }

    // MARK: Status bar

    private func updateStatus() {
        guard settings.statusBar, textView != nil else { return }
        let ranges = textView.selectedRanges.map(\.rangeValue)
        let selection = ranges.first ?? NSRange()
        let index = highlighter.index
        statusBar.show(line: index.line(at: selection.location) + 1, lineCount: index.count,
                       column: textView.column(at: selection.location) + 1,
                       selected: ranges.reduce(0) { $0 + $1.length }, carets: ranges.count,
                       characters: document.storage.length)
    }

    private func updateMenus() {
        StatusBar.fill(statusBar.syntax, title: highlighter.isTooLarge ? "Plain Text (large file)" : document.syntax.label, items: FormatMenu.syntaxItems())
        StatusBar.fill(statusBar.encoding, title: document.encoding.label, items: FormatMenu.encodingItems())
        StatusBar.fill(statusBar.lineEnding, title: document.hasMixedLineEndings ? "Mixed" : document.lineEnding.label, items: FormatMenu.lineEndingItems())
    }

    // MARK: Find

    @objc func showFind(_ sender: Any?) { finder.show(replace: false) }
    @objc func showReplace(_ sender: Any?) { finder.show(replace: true) }
    @objc func findNext(_ sender: Any?) { finder.find(backwards: false) }
    @objc func findPrevious(_ sender: Any?) { finder.find(backwards: true) }
    @objc func replaceAndFind(_ sender: Any?) { finder.replace() }
    @objc func selectToNextMatch(_ sender: Any?) { finder.extend(backwards: false) }
    @objc func selectToPreviousMatch(_ sender: Any?) { finder.extend(backwards: true) }
    @objc func useSelectionForFind(_ sender: Any?) { finder.useSelection(forReplace: false) }
    @objc func useSelectionForReplace(_ sender: Any?) { finder.useSelection(forReplace: true) }
    @objc func hideFind(_ sender: Any?) { finder.hide() }

    // MARK: Go to line

    @objc func goToLine(_ sender: Any?) {
        guard let window = view.window else { return }
        let alert = NSAlert()
        alert.messageText = "Go to Line"
        alert.informativeText = "Enter a line from 1 to \(highlighter.index.count.formatted()). Add a column with a colon, as in 12:5."
        let field = NSTextField(frame: NSRect(x: 0, y: 0, width: 220, height: 24))
        field.setAccessibilityLabel("Line number")
        alert.accessoryView = field
        alert.addButton(withTitle: "Go")
        alert.addButton(withTitle: "Cancel")
        alert.window.initialFirstResponder = field
        alert.beginSheetModal(for: window) { [weak self] response in
            if response == .alertFirstButtonReturn, self?.go(to: field.stringValue) == false { NSSound.beep() }
        }
    }

    @discardableResult
    func go(to input: String) -> Bool {
        let parts = input.split(separator: ":").map { Int($0.filter { $0.isASCII && $0.isNumber }) }
        guard let first = parts.first, let number = first else { return false }
        let line = min(max(1, number), highlighter.index.count) - 1
        let start = highlighter.index.start(line)
        var length = highlighter.end(of: line) - start
        let text = document.storage.mutableString
        while length > 0, [10, 13].contains(text.character(at: start + length - 1)) { length -= 1 }
        let column = parts.count > 1 ? (parts[1] ?? 1) : 1
        textView.setSelectedRange(NSRange(location: start + min(max(0, column - 1), length), length: 0))
        let visible = gutter.visibleLines
        if !visible.dropFirst().dropLast(2).contains(line) { scroll(toLine: max(0, line - visible.count / 3)) }
        textView.scrollRangeToVisible(textView.selectedRange())
        return true
    }
}
