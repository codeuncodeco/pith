import AppKit
import PithCore

/// Every command in the Text menu and the extra Edit menu items, with its
/// title and shortcut. Menu items carry the raw value and all go through
/// `EditorTextView.performTextCommand(_:)`.
enum TextCommand: String, CaseIterable {
    // Lines
    case moveUp, moveDown, duplicateLine, cutLine, copyLine, deleteLine, deleteToLineStart, deleteToLineEnd
    case joinLines, joinParagraphs, splitLines, wrapToColumn
    // Block
    case enclose, duplicateSelection, padWithSpaces, stripFirst, stripLast, stripTrailing, compressWhitespace
    case mergeBlankLines, removeBlankLines, modifyLines, alignLines, sortLines
    // Convert
    case uppercase, lowercase, invertCase, titleCase, sentenceCase
    case tabsToSpaces, spacesToTabs, indentTabsToSpaces, indentSpacesToTabs
    // Insert
    case insertTag, insertEncoding, insertShortDate, insertLongDate, insertFileName, insertPath
    // Code
    case toggleComment, blockComment, urlEncode, urlDecode, escapeC, unescapeC, charToHex, hexToChar
    case increaseNumber, decreaseNumber, matchingBrace, selectToBrace, updateTimestamps
    // Selection and clipboard
    case selectWordOrLine, selectLine, previousBlock, nextBlock, selectToPreviousBlock, selectToNextBlock
    case jumpToSelectionStart, jumpToSelectionEnd, copyAll, copyAdd, swapClipboard, clearClipboard

    var title: String {
        switch self {
        case .moveUp: "Move Line Up"
        case .moveDown: "Move Line Down"
        case .duplicateLine: "Duplicate Line"
        case .cutLine: "Cut Line"
        case .copyLine: "Copy Line"
        case .deleteLine: "Delete Line"
        case .deleteToLineStart: "Delete to Start of Line"
        case .deleteToLineEnd: "Delete to End of Line"
        case .joinLines: "Join Lines"
        case .joinParagraphs: "Join Paragraphs"
        case .splitLines: "Split Lines to Window Width"
        case .wrapToColumn: "Wrap at Column…"
        case .enclose: "Enclose Selection…"
        case .duplicateSelection: "Duplicate Selection"
        case .padWithSpaces: "Pad with Spaces"
        case .stripFirst: "Remove First Character"
        case .stripLast: "Remove Last Character"
        case .stripTrailing: "Remove Trailing Spaces"
        case .compressWhitespace: "Compress Whitespace"
        case .mergeBlankLines: "Merge Blank Lines"
        case .removeBlankLines: "Remove Blank Lines"
        case .modifyLines: "Modify Lines…"
        case .alignLines: "Align Lines…"
        case .sortLines: "Sort Lines…"
        case .uppercase: "Make Uppercase"
        case .lowercase: "Make Lowercase"
        case .invertCase: "Invert Case"
        case .titleCase: "Title Case"
        case .sentenceCase: "Sentence Case"
        case .tabsToSpaces: "Tabs to Spaces"
        case .spacesToTabs: "Spaces to Tabs"
        case .indentTabsToSpaces: "Indentation to Spaces"
        case .indentSpacesToTabs: "Indentation to Tabs"
        case .insertTag: "HTML or XML Tag…"
        case .insertEncoding: "Encoding Name"
        case .insertShortDate: "Date and Time, Short"
        case .insertLongDate: "Date and Time, Long"
        case .insertFileName: "File Name"
        case .insertPath: "File Path"
        case .toggleComment: "Toggle Comment"
        case .blockComment: "Block Comment"
        case .urlEncode: "URL Encode"
        case .urlDecode: "URL Decode"
        case .escapeC: "Escape Quotes and Backslashes"
        case .unescapeC: "Unescape Quotes and Backslashes"
        case .charToHex: "Character to Hex Code"
        case .hexToChar: "Hex Code to Character"
        case .increaseNumber: "Increase Number"
        case .decreaseNumber: "Decrease Number"
        case .matchingBrace: "Go to Matching Bracket"
        case .selectToBrace: "Select to Matching Bracket"
        case .updateTimestamps: "Update $Date$ Stamps"
        case .selectWordOrLine: "Select Word, Then Line"
        case .selectLine: "Select Line"
        case .previousBlock: "Previous Block"
        case .nextBlock: "Next Block"
        case .selectToPreviousBlock: "Select to Previous Block"
        case .selectToNextBlock: "Select to Next Block"
        case .jumpToSelectionStart: "Show Start of Selection"
        case .jumpToSelectionEnd: "Show End of Selection"
        case .copyAll: "Copy All"
        case .copyAdd: "Copy and Add to Clipboard"
        case .swapClipboard: "Swap with Clipboard"
        case .clearClipboard: "Clear Clipboard"
        }
    }

    /// Mac shortcuts. Notepad2's Alt shortcuts can't carry over, because Option
    /// types characters on a Mac.
    var shortcut: (key: String, flags: NSEvent.ModifierFlags)? {
        switch self {
        case .moveUp: ("[", [.command, .option])
        case .moveDown: ("]", [.command, .option])
        case .duplicateLine: ("d", .command)
        case .deleteLine: ("K", [.command, .shift])
        case .joinLines: ("j", [.command, .option])
        case .selectLine: ("L", [.command, .shift])
        case .toggleComment: ("/", .command)
        case .blockComment: ("/", [.command, .control])
        case .uppercase: ("u", [.command, .control])
        case .lowercase: ("l", [.command, .control])
        case .matchingBrace: ("b", [.command, .control])
        case .selectToBrace: ("B", [.command, .control, .shift])
        case .previousBlock: (String(UnicodeScalar(NSUpArrowFunctionKey)!), [.control, .option])
        case .nextBlock: (String(UnicodeScalar(NSDownArrowFunctionKey)!), [.control, .option])
        case .selectToPreviousBlock: (String(UnicodeScalar(NSUpArrowFunctionKey)!), [.control, .option, .shift])
        case .selectToNextBlock: (String(UnicodeScalar(NSDownArrowFunctionKey)!), [.control, .option, .shift])
        case .increaseNumber: ("=", [.command, .control, .option])
        case .decreaseNumber: ("-", [.command, .control, .option])
        default: nil
        }
    }

    /// Commands that only move or select, so they work in read-only documents.
    var changesText: Bool {
        ![.copyLine, .matchingBrace, .selectToBrace, .selectWordOrLine, .selectLine, .previousBlock, .nextBlock,
          .selectToPreviousBlock, .selectToNextBlock, .jumpToSelectionStart, .jumpToSelectionEnd, .copyAll, .copyAdd,
          .clearClipboard].contains(self)
    }

    func menuItem() -> NSMenuItem {
        let item = NSMenuItem(title: title, action: #selector(EditorTextView.performTextCommand(_:)), keyEquivalent: shortcut?.key ?? "")
        if let shortcut { item.keyEquivalentModifierMask = shortcut.flags }
        item.representedObject = rawValue
        return item
    }

    static func menu(_ title: String, _ commands: [TextCommand?]) -> NSMenuItem {
        let holder = NSMenuItem(title: title, action: nil, keyEquivalent: "")
        holder.submenu = NSMenu(title: title)
        for command in commands { holder.submenu!.addItem(command?.menuItem() ?? .separator()) }
        return holder
    }
}

extension EditorTextView {
    private var document: Document? { window?.windowController?.document as? Document }
    private var text: NSString { textStorage!.mutableString }

    @objc func performTextCommand(_ sender: Any?) {
        guard let raw = (sender as? NSMenuItem)?.representedObject as? String, let command = TextCommand(rawValue: raw) else { return }
        perform(command)
    }

    func perform(_ command: TextCommand) {
        if command.changesText, !isEditable { return NSSound.beep() }
        let ctx = editContext
        let name = command.title.replacingOccurrences(of: "…", with: "")
        func run(_ change: TextChange?) { apply(change, named: name) }

        switch command {
        case .moveUp: run(LineCommands.move(ctx, up: true))
        case .moveDown: run(LineCommands.move(ctx, up: false))
        case .duplicateLine: run(LineCommands.duplicate(ctx))
        case .cutLine:
            copyToClipboard(text.substring(with: ctx.selectedLines))
            run(LineCommands.delete(ctx))
        case .copyLine: copyToClipboard(text.substring(with: ctx.selectedLines))
        case .deleteLine: run(LineCommands.delete(ctx))
        case .deleteToLineStart: deleteToBeginningOfLine(nil)
        case .deleteToLineEnd: deleteToEndOfLine(nil)
        case .joinLines: run(LineCommands.join(ctx))
        case .joinParagraphs: run(LineCommands.joinParagraphs(ctx))
        case .splitLines: run(LineCommands.wrap(ctx, column: visibleColumns))
        case .wrapToColumn:
            Prompt.ask(window, title: "Wrap at Column", message: "Long lines are broken between words so none is wider than this.",
                       fields: [.init(label: "Column:", key: "wrapColumn", initial: "80", width: 80)],
                       button: "Wrap", validate: { Int($0[0]).map { $0 > 0 } ?? false }) { [weak self] answer in
                guard let self else { return }
                self.apply(LineCommands.wrap(self.editContext, column: Int(answer.texts[0]) ?? 80), named: "Wrap")
            }

        case .enclose:
            Prompt.ask(window, title: "Enclose Selection", fields: [
                .init(label: "Before:", key: "encloseBefore"), .init(label: "After:", key: "encloseAfter"),
            ], button: "Enclose") { [weak self] answer in
                guard let self else { return }
                self.apply(BlockCommands.enclose(self.editContext, open: answer.texts[0], close: answer.texts[1]), named: "Enclose")
            }
        case .duplicateSelection: run(BlockCommands.duplicateSelection(ctx))
        case .padWithSpaces: run(BlockCommands.padWithSpaces(ctx))
        case .stripFirst: run(BlockCommands.stripFirstCharacter(ctx))
        case .stripLast: run(BlockCommands.stripLastCharacter(ctx))
        case .stripTrailing: run(BlockCommands.stripTrailingBlanks(ctx))
        case .compressWhitespace: run(BlockCommands.compressWhitespace(ctx))
        case .mergeBlankLines: run(BlockCommands.removeBlankLines(ctx, merge: true))
        case .removeBlankLines: run(BlockCommands.removeBlankLines(ctx, merge: false))
        case .modifyLines:
            Prompt.ask(window, title: "Modify Lines",
                       message: "Adds text to the start and end of each selected line. $(L) inserts the line number, $(N) counts from 1 and $(I) from 0. Write $(0L), $(0N) or $(0I) to pad with zeros.",
                       fields: [.init(label: "Before each line:", key: "modifyPrefix"), .init(label: "After each line:", key: "modifyAppend")],
                       button: "Modify") { [weak self] answer in
                guard let self, let highlighter = (self.delegate as? EditorViewController)?.highlighter else { return }
                let first = highlighter.index.line(at: self.editContext.selection.location) + 1
                self.apply(BlockCommands.modifyLines(self.editContext, prefix: answer.texts[0], append: answer.texts[1], firstLineNumber: first), named: "Modify Lines")
            }
        case .alignLines:
            Prompt.ask(window, title: "Align Lines", choices: [
                .init(label: "Align:", key: "alignMode", options: ["Left", "Right", "Centre", "Justify", "Justify, except last lines of paragraphs"]),
            ], button: "Align") { [weak self] answer in
                guard let self else { return }
                self.apply(BlockCommands.align(self.editContext, BlockCommands.Alignment(rawValue: answer.choices[0]) ?? .left), named: "Align")
            }
        case .sortLines:
            Prompt.ask(window, title: "Sort Lines", message: "Sorts the selected lines, or every line if nothing is selected.",
                       choices: [.init(label: "Order:", key: "sortOrder", options: ["Ascending", "Descending", "Shuffle"])],
                       toggles: [
                        .init(label: "Keep one of each duplicate line", key: "sortMerge"),
                        .init(label: "Remove lines that have duplicates", key: "sortRemoveDuplicates"),
                        .init(label: "Remove lines that have no duplicates", key: "sortRemoveUnique"),
                        .init(label: "Ignore case", key: "sortIgnoreCase"),
                        .init(label: "Compare numbers by value", key: "sortNumbers"),
                        .init(label: "Sort from the caret’s column", key: "sortColumn"),
                       ], button: "Sort") { [weak self] answer in
                guard let self else { return }
                var options = BlockCommands.SortOptions()
                if answer.choices[0] == 1 { options.insert(.descending) }
                if answer.choices[0] == 2 { options.insert(.shuffle) }
                let flags: [BlockCommands.SortOptions] = [.mergeDuplicates, .removeDuplicates, .removeUnique, .ignoreCase, .numbers, .byColumn]
                for (flag, on) in zip(flags, answer.toggles) where on { options.insert(flag) }
                let ctx = self.editContext
                let column = ctx.selections.map { self.column(at: $0.location) }.min() ?? 0
                self.apply(BlockCommands.sort(ctx, options, column: column), named: "Sort Lines")
            }

        case .uppercase: run(ConvertCommands.changeCase(ctx, .upper))
        case .lowercase: run(ConvertCommands.changeCase(ctx, .lower))
        case .invertCase: run(ConvertCommands.changeCase(ctx, .invert))
        case .titleCase: run(ConvertCommands.changeCase(ctx, .title))
        case .sentenceCase: run(ConvertCommands.changeCase(ctx, .sentence))
        case .tabsToSpaces: run(ConvertCommands.tabsToSpaces(ctx, indentOnly: false))
        case .spacesToTabs: run(ConvertCommands.spacesToTabs(ctx, indentOnly: false))
        case .indentTabsToSpaces: run(ConvertCommands.tabsToSpaces(ctx, indentOnly: true))
        case .indentSpacesToTabs: run(ConvertCommands.spacesToTabs(ctx, indentOnly: true))

        case .insertTag:
            Prompt.ask(window, title: "Insert Tag", message: "The closing tag is added for you.",
                       fields: [.init(label: "Opening tag:", key: "insertTag", initial: "<div>")], button: "Insert") { [weak self] answer in
                guard let self else { return }
                let (open, close) = Self.tagPair(answer.texts[0])
                self.apply(BlockCommands.enclose(self.editContext, open: open, close: close), named: "Insert Tag")
            }
        case .insertEncoding: insertText(document?.encoding.ianaName ?? "utf-8", replacementRange: selectedRange())
        case .insertShortDate: insertText(Date().formatted(date: .numeric, time: .shortened), replacementRange: selectedRange())
        case .insertLongDate: insertText(Date().formatted(date: .complete, time: .shortened), replacementRange: selectedRange())
        case .insertFileName: insertText(document?.fileURL?.lastPathComponent ?? document?.displayName ?? "Untitled", replacementRange: selectedRange())
        case .insertPath: insertText(document?.fileURL?.path ?? document?.displayName ?? "Untitled", replacementRange: selectedRange())

        case .toggleComment:
            guard let comment = syntax.lineComment else { return NSSound.beep() }
            run(LineCommands.toggleLineComment(ctx, token: comment.token, atStart: comment.atStart))
        case .blockComment:
            guard let pair = syntax.blockComment else { return NSSound.beep() }
            run(BlockCommands.enclose(ctx, open: pair.open, close: pair.close))
        case .urlEncode: run(ConvertCommands.urlEncode(ctx))
        case .urlDecode: run(ConvertCommands.urlDecode(ctx))
        case .escapeC: run(ConvertCommands.escapeC(ctx))
        case .unescapeC: run(ConvertCommands.unescapeC(ctx))
        case .charToHex: run(ConvertCommands.characterToHex(ctx))
        case .hexToChar: run(ConvertCommands.hexToCharacter(ctx))
        case .increaseNumber: run(ConvertCommands.step(ctx, by: 1))
        case .decreaseNumber: run(ConvertCommands.step(ctx, by: -1))
        case .matchingBrace, .selectToBrace:
            let caret = selectedRange().location
            guard let found = ConvertCommands.matchingBrace(text, near: caret), let match = found.match else { return NSSound.beep() }
            if command == .matchingBrace {
                setSelectedRange(NSRange(location: match, length: 0))
            } else {
                let low = min(found.brace, match), high = max(found.brace, match) + 1
                setSelectedRange(NSRange(location: low, length: high - low))
            }
            scrollRangeToVisible(selectedRange())
        case .updateTimestamps: run(ConvertCommands.updateTimestamps(ctx))

        case .selectWordOrLine: select(LineCommands.selectWordOrLine(text, selectedRange()))
        case .selectLine: select(LineCommands.selectLines(text, selectedRange()))
        case .previousBlock, .nextBlock, .selectToPreviousBlock, .selectToNextBlock:
            let forward = command == .nextBlock || command == .selectToNextBlock
            let selection = selectedRange()
            let from = forward ? NSMaxRange(selection) : selection.location
            let target = LineCommands.blockBoundary(text, from: from, forward: forward)
            if command == .previousBlock || command == .nextBlock { select(NSRange(location: target, length: 0)) }
            else if forward { select(NSRange(location: selection.location, length: target - selection.location)) }
            else { select(NSRange(location: target, length: NSMaxRange(selection) - target)) }
        case .jumpToSelectionStart: scrollRangeToVisible(NSRange(location: selectedRange().location, length: 0))
        case .jumpToSelectionEnd: scrollRangeToVisible(NSRange(location: NSMaxRange(selectedRange()), length: 0))
        case .copyAll: copyToClipboard(text as String)
        case .copyAdd:
            let piece = ctx.hasSelection ? ctx.selections.map { text.substring(with: $0) }.joined(separator: lineEnding.string) : text as String
            let board = NSPasteboard.general
            let old = board.string(forType: .string) ?? ""
            copyToClipboard(old.isEmpty ? piece : old + lineEnding.string + lineEnding.string + piece)
        case .swapClipboard:
            guard let pasted = NSPasteboard.general.string(forType: .string).map(lineEnding.normalize) else { return NSSound.beep() }
            let selection = selectedRange()
            let old = text.substring(with: selection)
            guard apply(TextChange(range: selection, selecting: pasted), named: "Swap with Clipboard") else { return }
            if old.isEmpty { NSPasteboard.general.clearContents() } else { copyToClipboard(old) }
        case .clearClipboard: NSPasteboard.general.clearContents()
        }
    }

    private func select(_ range: NSRange) {
        setSelectedRange(range)
        scrollRangeToVisible(range)
    }

    private func copyToClipboard(_ string: String) {
        let board = NSPasteboard.general
        board.clearContents()
        board.setString(string, forType: .string)
    }

    /// How many characters fit across the window, for splitting lines.
    var visibleColumns: Int {
        let font = self.font ?? .monospacedSystemFont(ofSize: 13, weight: .regular)
        let advance = ("0" as NSString).size(withAttributes: [.font: font]).width
        let width = enclosingScrollView?.contentView.bounds.width ?? bounds.width
        return max(10, Int((width - 2 * textContainerInset.width - 12) / max(1, advance)))
    }

    /// `<a href="x">` gives `</a>`. Self-closing and empty elements get no closing tag.
    static func tagPair(_ input: String) -> (String, String) {
        var open = input.trimmingCharacters(in: .whitespaces)
        if open.isEmpty { return ("", "") }
        if !open.hasPrefix("<") { open = "<" + open }
        if !open.hasSuffix(">") { open += ">" }
        let name = open.dropFirst().prefix { $0.isLetter || $0.isNumber || ":_-.".contains($0) }
        let empty: Set<String> = ["area", "base", "br", "col", "embed", "hr", "img", "input", "link", "meta", "source", "track", "wbr"]
        if name.isEmpty || open.hasSuffix("/>") || empty.contains(name.lowercased()) { return (open, "") }
        return (open, "</\(name)>")
    }
}
