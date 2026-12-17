import AppKit

/// Small sheets that ask for a few values, built on NSAlert so they look and
/// behave like the rest of macOS. Answers are remembered for next time.
enum Prompt {
    struct Field {
        var label: String
        var key: String
        var initial: String = ""
        var width: CGFloat = 260
    }
    struct Choice {
        var label: String
        var key: String
        var options: [String]
    }
    struct Toggle {
        var label: String
        var key: String
        var initial = false
    }
    struct Answer {
        var texts: [String]
        var choices: [Int]
        var toggles: [Bool]
    }

    private static let defaults = UserDefaults.standard

    static func ask(_ window: NSWindow?, title: String, message: String? = nil, fields: [Field] = [],
                    choices: [Choice] = [], toggles: [Toggle] = [], button: String = "OK",
                    validate: (([String]) -> Bool)? = nil, completion: @escaping (Answer) -> Void) {
        let alert = NSAlert()
        alert.messageText = title
        if let message { alert.informativeText = message }
        alert.addButton(withTitle: button)
        alert.addButton(withTitle: "Cancel")

        var rows = [[NSView]]()
        let textFields = fields.map { field -> NSTextField in
            let input = NSTextField(string: defaults.string(forKey: "prompt." + field.key) ?? field.initial)
            input.setAccessibilityLabel(field.label)
            input.widthAnchor.constraint(equalToConstant: field.width).isActive = true
            rows.append([label(field.label), input])
            return input
        }
        let popUps = choices.map { choice -> NSPopUpButton in
            let popUp = NSPopUpButton(frame: .zero, pullsDown: false)
            popUp.addItems(withTitles: choice.options)
            popUp.selectItem(at: min(choice.options.count - 1, defaults.integer(forKey: "prompt." + choice.key)))
            popUp.setAccessibilityLabel(choice.label)
            rows.append([label(choice.label), popUp])
            return popUp
        }
        let boxes = toggles.map { toggle -> NSButton in
            let box = NSButton(checkboxWithTitle: toggle.label, target: nil, action: nil)
            let stored = defaults.object(forKey: "prompt." + toggle.key) as? Bool
            box.state = (stored ?? toggle.initial) ? .on : .off
            rows.append([NSView(), box])
            return box
        }
        let grid = NSGridView(views: rows)
        grid.rowSpacing = 8
        grid.columnSpacing = 8
        grid.column(at: 0).xPlacement = .trailing
        grid.rowAlignment = .firstBaseline
        grid.translatesAutoresizingMaskIntoConstraints = true
        grid.frame.size = grid.fittingSize
        alert.accessoryView = grid
        alert.window.initialFirstResponder = textFields.first ?? popUps.first

        let finish: (NSApplication.ModalResponse) -> Void = { response in
            guard response == .alertFirstButtonReturn else { return }
            let answer = Answer(texts: textFields.map(\.stringValue), choices: popUps.map(\.indexOfSelectedItem),
                                toggles: boxes.map { $0.state == .on })
            if let validate, !validate(answer.texts) { return NSSound.beep() }
            for (field, value) in zip(fields, answer.texts) { defaults.set(value, forKey: "prompt." + field.key) }
            for (choice, value) in zip(choices, answer.choices) { defaults.set(value, forKey: "prompt." + choice.key) }
            for (toggle, value) in zip(toggles, answer.toggles) { defaults.set(value, forKey: "prompt." + toggle.key) }
            completion(answer)
        }
        if let window { alert.beginSheetModal(for: window, completionHandler: finish) }
        else { finish(alert.runModal()) }
    }

    private static func label(_ text: String) -> NSTextField {
        let label = NSTextField(labelWithString: text)
        label.alignment = .right
        return label
    }
}
