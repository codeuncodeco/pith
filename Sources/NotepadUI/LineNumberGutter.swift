import AppKit
import NotepadCore

/// Line numbers beside the text. Click or drag to select whole lines.
final class LineNumberGutter: NSRulerView {
    weak var textView: EditorTextView?
    var highlighter: Highlighter?
    var fontSize = 11.0 { didSet { digits = Digits(size: fontSize); needsDisplay = true } }
    private var digits = Digits(size: 11)
    private var dragStart: Int?

    override var isFlipped: Bool { true }

    init(scrollView: NSScrollView) {
        super.init(scrollView: scrollView, orientation: .verticalRuler)
        clipsToBounds = true
        reservedThicknessForMarkers = 0
        reservedThicknessForAccessoryView = 0
        setAccessibilityElement(false)      // VoiceOver already reads line numbers from the text view
    }
    required init(coder: NSCoder) { fatalError() }

    /// Glyphs for 0 to 9, all the same width. Drawing them directly is several
    /// times faster than drawing strings, and happens on every keystroke.
    private struct Digits {
        let font: NSFont
        let glyphs: [CGGlyph]
        let width: CGFloat

        init(size: Double) {
            font = .monospacedDigitSystemFont(ofSize: size, weight: .regular)
            var found = [CGGlyph](repeating: 0, count: 10)
            CTFontGetGlyphsForCharacters(font, Array("0123456789".utf16), &found, 10)
            glyphs = found
            width = CTFontGetAdvancesForGlyphs(font, .horizontal, found, nil, 1)
        }

        func draw(_ number: Int, rightEdge: CGFloat, baseline: CGFloat, in context: CGContext) {
            var line = [CGGlyph](), places = [CGPoint](), rest = number, x = rightEdge
            repeat {
                x -= width
                line.append(glyphs[rest % 10])
                places.append(CGPoint(x: x, y: -baseline))      // the context is flipped back below
                rest /= 10
            } while rest > 0
            CTFontDrawGlyphs(font, line, places, line.count, context)
        }
    }

    var idealWidth: CGFloat {
        ceil(digits.width * CGFloat(max(3, String(highlighter?.index.count ?? 1).count))) + 22
    }

    /// Calls `body` with each visible line (from zero) and its first row in text view coordinates.
    private func forEachVisibleLine(_ body: (_ line: Int, _ row: NSRect, _ baseline: CGFloat) -> Void) {
        guard let textView, let highlighter, let manager = textView.textLayoutManager,
              let content = manager.textContentManager,
              let viewport = manager.textViewportLayoutController.viewportRange else { return }
        let index = highlighter.index, length = highlighter.storage.length
        let visible = textView.visibleRect, origin = textView.textContainerOrigin.y
        let end = content.offset(from: content.documentRange.location, to: viewport.endLocation)

        manager.enumerateTextLayoutFragments(from: viewport.location, options: []) { fragment in
            let frame = fragment.layoutFragmentFrame
            let offset = content.offset(from: content.documentRange.location, to: fragment.rangeInElement.location)
            let line = index.line(at: offset)
            // Text past the viewport has no layout yet and claims zero height, so
            // without this check the loop would run to the end of the file.
            guard let first = fragment.textLineFragments.first, offset <= end else { return false }
            func report(_ line: Int, _ row: NSTextLineFragment) {
                let bounds = row.typographicBounds
                let y = frame.minY + origin + bounds.minY
                body(line, NSRect(x: 0, y: y, width: 0, height: bounds.height), y + row.glyphOrigin.y)
            }
            if index.start(line) == offset, !(offset == length && line > 0 && first.characterRange.length == 0 && frame.height == 0) {
                report(line, first)
            }
            // The empty line after a final line break is part of the last fragment.
            if let last = fragment.textLineFragments.last, last !== first, last.characterRange.length == 0,
               index.start(index.count - 1) == length, line == index.count - 2 {
                report(index.count - 1, last)
            }
            return frame.minY + origin < visible.maxY
        }
    }

    var visibleLines: Range<Int> {
        var low = Int.max, high = 0
        forEachVisibleLine { line, _, _ in low = min(low, line); high = max(high, line + 1) }
        return low < high ? low..<high : 0..<0
    }

    override func draw(_ dirtyRect: NSRect) {
        Theme.background.setFill()
        bounds.fill()      // not dirtyRect, which can reach outside this view
        guard let textView, let highlighter else { return }
        let selection = textView.selectedRange()
        let firstSelected = highlighter.index.line(at: selection.location)
        let lastSelected = selection.length == 0 ? firstSelected : highlighter.index.line(at: NSMaxRange(selection) - 1)
        guard let context = NSGraphicsContext.current?.cgContext else { return }
        let shift = textView.visibleRect.minY
        context.textMatrix = .identity
        forEachVisibleLine { line, row, baseline in
            let isCurrent = (firstSelected...lastSelected).contains(line)
            if isCurrent, selection.length == 0, textView.highlightsCurrentLine {
                Theme.currentLine.setFill()
                NSRect(x: 0, y: row.minY - shift, width: bounds.width, height: row.height).fill()
            }
            (isCurrent ? Theme.gutterCurrent : Theme.gutterText).setFill()
            context.saveGState()
            context.scaleBy(x: 1, y: -1)
            digits.draw(line + 1, rightEdge: bounds.width - 10, baseline: baseline - shift, in: context)
            context.restoreGState()
        }
    }

    // MARK: Selecting lines

    private func line(at event: NSEvent) -> Int? {
        guard let textView else { return nil }
        let y = convert(event.locationInWindow, from: nil).y + textView.visibleRect.minY
        var result: Int?
        forEachVisibleLine { line, row, _ in if row.minY <= y || result == nil { result = line } }
        return result
    }

    override func mouseDown(with event: NSEvent) {
        dragStart = line(at: event)
        mouseDragged(with: event)
    }

    override func mouseDragged(with event: NSEvent) {
        guard let start = dragStart, let now = line(at: event), let textView, let highlighter else { return }
        let from = highlighter.index.start(min(start, now)), to = highlighter.end(of: max(start, now))
        window?.makeFirstResponder(textView)
        textView.setSelectedRange(NSRange(location: from, length: to - from))
        textView.autoscroll(with: event)
    }
}
