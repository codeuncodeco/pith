import AppKit
import NotepadCore

/// Position and size on the left; syntax, encoding and line endings as menus on the right.
final class StatusBar: NSView {
    private let position = StatusBar.label()
    private let size = StatusBar.label()
    let syntax = StatusBar.popUp("Syntax")
    let encoding = StatusBar.popUp("Text encoding")
    let lineEnding = StatusBar.popUp("Line endings")

    override init(frame: NSRect) {
        super.init(frame: frame)
        let stack = NSStackView(views: [position, NSView(), size, syntax, encoding, lineEnding])
        stack.spacing = 12
        stack.setCustomSpacing(6, after: size)
        stack.setCustomSpacing(2, after: syntax)
        stack.setCustomSpacing(2, after: encoding)
        stack.translatesAutoresizingMaskIntoConstraints = false
        addSubview(stack)
        NSLayoutConstraint.activate([
            stack.leadingAnchor.constraint(equalTo: leadingAnchor, constant: 12),
            stack.trailingAnchor.constraint(equalTo: trailingAnchor, constant: -6),
            stack.centerYAnchor.constraint(equalTo: centerYAnchor),
            heightAnchor.constraint(equalToConstant: 26),
        ])
        position.setContentCompressionResistancePriority(.defaultLow, for: .horizontal)
        size.setContentCompressionResistancePriority(.defaultLow - 1, for: .horizontal)
        setAccessibilityRole(.group)
        setAccessibilityLabel("Status bar")
    }
    required init?(coder: NSCoder) { fatalError() }

    private static func label() -> NSTextField {
        let label = NSTextField(labelWithString: "")
        label.font = .monospacedDigitSystemFont(ofSize: 11, weight: .regular)
        label.textColor = .secondaryLabelColor
        label.lineBreakMode = .byTruncatingTail
        return label
    }

    private static func popUp(_ name: String) -> NSPopUpButton {
        let button = NSPopUpButton(frame: .zero, pullsDown: true)
        button.isBordered = false
        button.controlSize = .small
        button.font = .systemFont(ofSize: 11)
        button.contentTintColor = .secondaryLabelColor
        button.toolTip = name
        button.setAccessibilityLabel(name)
        return button
    }

    override func draw(_ dirtyRect: NSRect) {
        Theme.background.setFill()
        bounds.fill()      // not dirtyRect, which can reach outside this view
        Theme.separator.setFill()
        NSRect(x: 0, y: bounds.maxY - 1, width: bounds.width, height: 1).fill()
    }

    /// A pull-down button shows its first item as the title.
    static func fill(_ button: NSPopUpButton, title: String, items: [NSMenuItem]) {
        let menu = NSMenu()
        menu.addItem(withTitle: title, action: nil, keyEquivalent: "")
        items.forEach(menu.addItem)
        button.menu = menu
        button.setAccessibilityValue(title)
    }

    func show(line: Int, lineCount: Int, column: Int, selected: Int, carets: Int, characters: Int) {
        var text = "Line \(line.formatted()) of \(lineCount.formatted()), Column \(column.formatted())"
        if carets > 1 { text += "  ·  \(carets.formatted()) selections" }
        else if selected > 0 { text += "  ·  \(selected.formatted()) selected" }
        position.stringValue = text
        size.stringValue = characters == 1 ? "1 character" : "\(characters.formatted()) characters"
    }
}
