import AppKit

/// A scroll view whose vertical scroller is positioned by line number.
///
/// TextKit 2 only estimates the height of text it hasn't laid out, and the
/// estimate changes while scrolling, which makes a normal scroller jump about.
/// Line numbers are exact, so the knob stays put and dragging it is precise.
final class EditorScrollView: NSScrollView {
    /// Position from 0 to 1, and the visible share of the document.
    var linePosition: (() -> (value: Double, proportion: Double)?)?
    var scrollToFraction: ((Double) -> Void)?

    override init(frame: NSRect) {
        super.init(frame: frame)
        verticalScroller = LineScroller()
        hasVerticalScroller = true
    }
    required init?(coder: NSCoder) { fatalError() }

    override func reflectScrolledClipView(_ clip: NSClipView) {
        super.reflectScrolledClipView(clip)
        updateScroller()
    }

    func updateScroller() {
        guard let scroller = verticalScroller as? LineScroller, !scroller.isTracking, let position = linePosition?() else { return }
        scroller.knobProportion = position.proportion
        scroller.doubleValue = position.value
    }
}

final class LineScroller: NSScroller {
    private(set) var isTracking = false
    override class var isCompatibleWithOverlayScrollers: Bool { true }

    override func trackKnob(with event: NSEvent) {
        guard let window, let scrollView = superview as? EditorScrollView else { return super.trackKnob(with: event) }
        isTracking = true
        let slot = rect(for: .knobSlot), knob = rect(for: .knob)
        let travel = slot.height - knob.height
        let grab = convert(event.locationInWindow, from: nil).y - knob.minY
        while travel > 0, let next = window.nextEvent(matching: [.leftMouseDragged, .leftMouseUp]), next.type != .leftMouseUp {
            let y = convert(next.locationInWindow, from: nil).y - grab - slot.minY
            let value = min(1, max(0, y / travel))
            doubleValue = value
            scrollView.scrollToFraction?(value)
            doubleValue = value
        }
        isTracking = false
        scrollView.updateScroller()
    }
}
