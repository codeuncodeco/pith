import AppKit
import NotepadCore

/// Keeps the line index current and colours text as it is laid out.
///
/// Colours are TextKit 2 rendering attributes, which sit on top of the text
/// without causing layout, and are only asked for where text is on screen.
final class Highlighter: NSObject, NSTextStorageDelegate {
    /// Beyond this many UTF-16 units, files are shown as plain text.
    static let sizeLimit = 20 << 20
    /// Very long lines, as in minified files, are only coloured up to here.
    static let lineLimit = 20_000

    let storage: NSTextStorage
    private(set) var index: LineIndex
    private var states: LineStates
    private var buffer = [UInt16]()
    private weak var layoutManager: NSTextLayoutManager?

    private(set) var syntax: Syntax
    var isTooLarge: Bool { storage.length > Self.sizeLimit }

    init(storage: NSTextStorage, syntax: Syntax) {
        self.storage = storage
        self.syntax = syntax
        index = LineIndex(storage.mutableString)
        states = LineStates(syntax: storage.length > Self.sizeLimit ? .plain : syntax, lineCount: index.count)
        super.init()
        storage.delegate = self
    }

    func attach(to manager: NSTextLayoutManager) {
        layoutManager = manager
        manager.renderingAttributesValidator = { [weak self] manager, fragment in self?.color(fragment, in: manager) }
    }

    func setSyntax(_ new: Syntax) {
        syntax = new
        states = LineStates(syntax: isTooLarge ? .plain : new, lineCount: index.count)
        recolor()
    }

    private func recolor() {
        guard let layoutManager else { return }
        layoutManager.invalidateRenderingAttributes(for: layoutManager.documentRange)
        layoutManager.textViewportLayoutController.layoutViewport()
    }

    // MARK: Text changes

    func textStorage(_ storage: NSTextStorage, didProcessEditing mask: NSTextStorageEditActions,
                     range: NSRange, changeInLength delta: Int) {
        guard mask.contains(.editedCharacters) else { return }
        let old = range.location..<(range.location + range.length - delta)
        states.edit(index.edit(old: old, newLength: range.length, text: storage.mutableString))
        if states.syntax != .plain && isTooLarge { states = LineStates(syntax: .plain, lineCount: index.count) }
    }

    /// Call once an edit is finished. Recolours following lines whose meaning
    /// changed, for example after opening a comment.
    func didEdit(visible: Range<Int>) {
        guard states.syntax != .plain else { return }
        let changed = states.advance(to: visible.upperBound, text: storage.mutableString, index: index)
        let lines = changed.clamped(to: visible)
        guard !lines.isEmpty, let layoutManager,
              let range = textRange(index.start(lines.lowerBound)..<end(of: lines.upperBound - 1)) else { return }
        layoutManager.invalidateRenderingAttributes(for: range)
    }

    func end(of line: Int) -> Int { line + 1 < index.count ? index.start(line + 1) : storage.length }

    // MARK: Colouring

    private func color(_ fragment: NSTextLayoutFragment, in manager: NSTextLayoutManager) {
        guard states.syntax != .plain, let content = manager.textContentManager else { return }
        let start = content.offset(from: content.documentRange.location, to: fragment.rangeInElement.location)
        manager.removeRenderingAttribute(.foregroundColor, for: fragment.rangeInElement)
        tokens(inLineAt: start) { range, kind in
            guard let from = content.location(fragment.rangeInElement.location, offsetBy: range.lowerBound - start),
                  let to = content.location(from, offsetBy: range.count),
                  let textRange = NSTextRange(location: from, end: to) else { return }
            manager.addRenderingAttribute(.foregroundColor, value: Theme.tokens[Int(kind.rawValue)], for: textRange)
        }
    }

    /// Reports the tokens of the line containing `offset`, in document coordinates.
    func tokens(inLineAt offset: Int, _ body: (Range<Int>, TokenKind) -> Void) {
        let line = index.line(at: offset)
        states.advance(to: line + 1, text: storage.mutableString, index: index)
        guard let state = states.state(line) else { return }
        let start = index.start(line)
        let length = min(end(of: line) - start, Self.lineLimit)
        guard length > 0 else { return }
        if buffer.count < length { buffer = [UInt16](repeating: 0, count: max(length, 1024)) }
        var sink = ArraySink()
        buffer.withUnsafeMutableBufferPointer {
            storage.mutableString.getCharacters($0.baseAddress!, range: NSRange(location: start, length: length))
            _ = states.syntax.lex(UnsafeBufferPointer(rebasing: UnsafeBufferPointer($0)[0..<length]), state: state, into: &sink)
        }
        for token in sink.tokens {
            body(start + token.range.lowerBound..<start + token.range.upperBound, token.kind)
        }
    }

    private func textRange(_ range: Range<Int>) -> NSTextRange? {
        guard let content = layoutManager?.textContentManager,
              let from = content.location(content.documentRange.location, offsetBy: range.lowerBound),
              let to = content.location(from, offsetBy: range.count) else { return nil }
        return NSTextRange(location: from, end: to)
    }
}
