import AppKit
import PithCore

/// Items shared by the Format menu and the status bar. They find the current
/// document through the responder chain.
enum FormatMenu {
    private static func item(_ title: String, _ action: Selector, _ value: String) -> NSMenuItem {
        let item = NSMenuItem(title: title, action: action, keyEquivalent: "")
        item.representedObject = value
        return item
    }

    /// Plain Text first, then the languages by name, then the per-extension choice.
    static func syntaxItems() -> [NSMenuItem] {
        let languages = Syntax.allCases.filter { $0 != .plain }.sorted { $0.label.localizedStandardCompare($1.label) == .orderedAscending }
        let always = NSMenuItem(title: "Always Use for Files Like This", action: #selector(Document.rememberSyntaxForExtension), keyEquivalent: "")
        always.toolTip = "Use this syntax whenever a file with this extension is opened"
        return [item(Syntax.plain.label, #selector(Document.chooseSyntax), Syntax.plain.rawValue), .separator()]
            + languages.map { item($0.label, #selector(Document.chooseSyntax), $0.rawValue) }
            + [.separator(), always]
    }

    static func lineEndingItems() -> [NSMenuItem] {
        LineEnding.allCases.map { item($0.menuTitle, #selector(Document.convertLineEndings), $0.rawValue) }
    }

    /// Unicode and Western European directly in the menu, other regions in
    /// submenus, since macOS can convert about 60 encodings.
    static func encodingItems() -> [NSMenuItem] {
        func list(_ action: Selector) -> [NSMenuItem] {
            var groups = [(String, [TextEncoding])]()
            for encoding in TextEncoding.allCases {
                if let i = groups.firstIndex(where: { $0.0 == encoding.group }) { groups[i].1.append(encoding) }
                else { groups.append((encoding.group, [encoding])) }
            }
            let main = ["Unicode", "Western European"]
            var items = [NSMenuItem]()
            for name in main {
                guard let group = groups.first(where: { $0.0 == name }) else { continue }
                items += group.1.map { item($0.label, action, $0.rawValue) } + [.separator()]
            }
            for (name, encodings) in groups where !main.contains(name) {
                let sub = NSMenuItem(title: name, action: nil, keyEquivalent: "")
                sub.submenu = NSMenu(title: name)
                encodings.forEach { sub.submenu!.addItem(item($0.label, action, $0.rawValue)) }
                items.append(sub)
            }
            return items
        }
        let reopen = NSMenuItem(title: "Reopen With", action: nil, keyEquivalent: "")
        reopen.submenu = NSMenu()
        list(#selector(Document.reopenWithEncoding)).forEach(reopen.submenu!.addItem)
        return [.sectionHeader(title: "Convert To")] + list(#selector(Document.convertEncoding)) + [.separator(), reopen]
    }
}

enum MainMenu {
    static func make(_ delegate: AppDelegate) -> NSMenu {
        let main = NSMenu()
        func add(_ title: String, _ items: [NSMenuItem]) -> NSMenu {
            let menu = NSMenu(title: title)
            items.forEach(menu.addItem)
            let holder = NSMenuItem(title: title, action: nil, keyEquivalent: "")
            holder.submenu = menu
            main.addItem(holder)
            return menu
        }
        func item(_ title: String, _ action: Selector?, _ key: String = "", _ flags: NSEvent.ModifierFlags = .command,
                  tag: Int = 0, target: AnyObject? = nil) -> NSMenuItem {
            let item = NSMenuItem(title: title, action: action, keyEquivalent: key)
            item.keyEquivalentModifierMask = flags
            item.tag = tag
            item.target = target
            return item
        }
        func submenu(_ title: String, _ items: [NSMenuItem]) -> NSMenuItem {
            let holder = NSMenuItem(title: title, action: nil, keyEquivalent: "")
            holder.submenu = NSMenu(title: title)
            items.forEach(holder.submenu!.addItem)
            return holder
        }
        func toggle(_ title: String, _ key: String, _ shortcut: String = "", _ flags: NSEvent.ModifierFlags = .command) -> NSMenuItem {
            let result = item(title, #selector(AppDelegate.toggleSetting), shortcut, flags, target: delegate)
            result.representedObject = key
            return result
        }
        let line = NSMenuItem.separator
        func choice(_ title: String, _ key: String, _ value: String) -> NSMenuItem {
            let result = item(title, #selector(AppDelegate.chooseSetting), target: delegate)
            result.representedObject = [key, value]
            return result
        }

        let services = submenu("Services", [])
        NSApp.servicesMenu = services.submenu
        _ = add(appName, [
            item("About \(appName)", #selector(AppDelegate.showAbout), target: delegate),
            line(),
            item("Settings…", #selector(AppDelegate.showSettings), ",", target: delegate),
            line(),
            services,
            line(),
            item("Hide \(appName)", #selector(NSApplication.hide), "h"),
            item("Hide Others", #selector(NSApplication.hideOtherApplications), "h", [.command, .option]),
            item("Show All", #selector(NSApplication.unhideAllApplications)),
            line(),
            item("Quit \(appName)", #selector(NSApplication.terminate), "q"),
        ])

        let recent = submenu("Open Recent", [])
        recent.submenu!.delegate = delegate
        let favourites = submenu("Favourites", [])
        favourites.submenu!.delegate = delegate
        let openWith = submenu("Open With", [])
        openWith.submenu!.delegate = delegate
        _ = add("File", [
            item("New", #selector(NSDocumentController.newDocument), "n"),
            item("New Tab", #selector(NSResponder.newWindowForTab), "t"),
            item("Open…", #selector(NSDocumentController.openDocument(_:)), "o"),
            recent,
            favourites,
            line(),
            item("Close", #selector(NSWindow.performClose), "w"),
            item("Save…", #selector(NSDocument.save(_:)), "s"),
            item("Duplicate", #selector(NSDocument.duplicate(_:)), "S", [.command, .shift]),
            item("Save As…", #selector(NSDocument.saveAs), "S", [.command, .shift, .option]),
            item("Save a Copy…", #selector(NSDocument.saveTo(_:))),
            item("Rename…", #selector(NSDocument.rename(_:))),
            item("Move To…", #selector(NSDocument.move(_:))),
            submenu("Revert To", [
                item("Last Saved Version", #selector(NSDocument.revertToSaved)),
                item("Browse All Versions…", #selector(NSDocument.browseVersions)),
            ]),
            item("Read Only", #selector(Document.toggleReadOnly)),
            line(),
            openWith,
            item("Show in Finder", #selector(Document.revealInFinder), "R", [.command, .shift]),
            item("Copy Path", #selector(Document.copyPath), "C", [.command, .control]),
            item("Add to Favourites", #selector(Document.addToFavourites)),
            line(),
            item("Page Setup…", #selector(NSDocument.runPageLayout), "P", [.command, .shift]),
            item("Print…", #selector(NSDocument.printDocument), "p"),
        ])

        _ = add("Edit", [
            item("Undo", Selector(("undo:")), "z"),
            item("Redo", Selector(("redo:")), "Z", [.command, .shift]),
            line(),
            item("Cut", #selector(NSText.cut), "x"),
            item("Copy", #selector(NSText.copy(_:)), "c"),
            item("Paste", #selector(NSText.paste), "v"),
            item("Delete", #selector(NSText.delete)),
            item("Select All", #selector(NSText.selectAll), "a"),
            TextCommand.menu("Selection", [.selectWordOrLine, .selectLine, nil, .previousBlock, .nextBlock,
                                           .selectToPreviousBlock, .selectToNextBlock, nil, .selectToBrace,
                                           nil, .jumpToSelectionStart, .jumpToSelectionEnd]),
            TextCommand.menu("Clipboard", [.copyAll, .copyAdd, .swapClipboard, .clearClipboard]),
            line(),
            submenu("Find", [
                item("Find…", #selector(EditorViewController.showFind), "f"),
                item("Find and Replace…", #selector(EditorViewController.showReplace), "f", [.command, .option]),
                item("Find Next", #selector(EditorViewController.findNext), "g"),
                item("Find Previous", #selector(EditorViewController.findPrevious), "G", [.command, .shift]),
                item("Replace and Find Next", #selector(EditorViewController.replaceAndFind), "g", [.command, .option]),
                line(),
                item("Select to Next Match", #selector(EditorViewController.selectToNextMatch), "g", [.command, .control]),
                item("Select to Previous Match", #selector(EditorViewController.selectToPreviousMatch), "G", [.command, .control, .shift]),
                line(),
                item("Use Selection for Find", #selector(EditorViewController.useSelectionForFind), "e"),
                item("Use Selection for Replace", #selector(EditorViewController.useSelectionForReplace), "E", [.command, .shift]),
                item("Jump to Selection", #selector(NSResponder.centerSelectionInVisibleArea), "j"),
            ]),
            item("Go to Line…", #selector(EditorViewController.goToLine), "l"),
            line(),
            submenu("Spelling", [
                item("Check Document Now", #selector(NSText.checkSpelling), ";"),
                item("Check Spelling While Typing", #selector(NSTextView.toggleContinuousSpellChecking)),
            ]),
            submenu("Speech", [
                item("Start Speaking", #selector(NSTextView.startSpeaking)),
                item("Stop Speaking", #selector(NSTextView.stopSpeaking)),
            ]),
        ])

        _ = add("Text", [
            item("Shift Left", #selector(EditorTextView.shiftLeft), "["),
            item("Shift Right", #selector(EditorTextView.shiftRight), "]"),
            TextCommand.moveUp.menuItem(), TextCommand.moveDown.menuItem(),
            line(),
            TextCommand.menu("Lines", [.duplicateLine, .cutLine, .copyLine, .deleteLine, nil,
                                       .deleteToLineStart, .deleteToLineEnd, nil, .joinLines, .joinParagraphs,
                                       .splitLines, .wrapToColumn]),
            TextCommand.menu("Block", [.enclose, .duplicateSelection, nil, .padWithSpaces, .stripFirst, .stripLast,
                                       .stripTrailing, .compressWhitespace, .mergeBlankLines, .removeBlankLines, nil,
                                       .modifyLines, .alignLines, .sortLines]),
            TextCommand.menu("Convert", [.uppercase, .lowercase, .invertCase, .titleCase, .sentenceCase, nil,
                                         .tabsToSpaces, .spacesToTabs, .indentTabsToSpaces, .indentSpacesToTabs, nil,
                                         .urlEncode, .urlDecode, .escapeC, .unescapeC, .charToHex, .hexToChar]),
            TextCommand.menu("Insert", [.insertTag, nil, .insertShortDate, .insertLongDate, nil,
                                        .insertFileName, .insertPath, .insertEncoding]),
            line(),
            TextCommand.toggleComment.menuItem(), TextCommand.blockComment.menuItem(),
            TextCommand.matchingBrace.menuItem(),
            TextCommand.increaseNumber.menuItem(), TextCommand.decreaseNumber.menuItem(),
            TextCommand.updateTimestamps.menuItem(),
        ])

        _ = add("Format", [
            submenu("Syntax", FormatMenu.syntaxItems()),
            submenu("Text Encoding", FormatMenu.encodingItems()),
            submenu("Line Endings", FormatMenu.lineEndingItems()),
            line(),
            toggle("Insert Spaces for Tabs", EditorSettings.Key.insertSpaces),
            toggle("Auto-Indent", EditorSettings.Key.autoIndent),
            toggle("Tab Key Indents Lines", EditorSettings.Key.tabIndents),
            toggle("Backspace Removes Indent", EditorSettings.Key.backspaceUnindents),
            toggle("Close HTML and XML Tags", EditorSettings.Key.autoCloseTags),
        ])

        _ = add("View", [
            toggle("Wrap Lines", EditorSettings.Key.wrapLines, "l", [.command, .option]),
            toggle("Line Numbers", EditorSettings.Key.lineNumbers),
            toggle("Highlight Current Line", EditorSettings.Key.currentLine),
            toggle("Show Spaces and Tabs", EditorSettings.Key.invisibles, "i", [.command, .shift]),
            toggle("Show Line Endings", EditorSettings.Key.lineEndingMarks),
            toggle("Show Wrap Marks", EditorSettings.Key.wrapMarks),
            toggle("Show Indent Guides", EditorSettings.Key.indentGuides),
            submenu("Long Line Marker", [
                choice("Off", EditorSettings.Key.longLineMode, "off"),
                choice("Line", EditorSettings.Key.longLineMode, "line"),
                choice("Background", EditorSettings.Key.longLineMode, "background"),
                line(),
                item("Column…", #selector(AppDelegate.chooseLongLineColumn), target: delegate),
            ]),
            toggle("Status Bar", EditorSettings.Key.statusBar, "/", [.command, .option]),
            line(),
            item("Zoom In", #selector(EditorViewController.zoomIn), "+"),
            item("Zoom Out", #selector(EditorViewController.zoomOut), "-"),
            item("Actual Size", #selector(EditorViewController.resetZoom), "0"),
            line(),
            item("Show Tab Bar", #selector(NSWindow.toggleTabBar)),
            item("Enter Full Screen", #selector(NSWindow.toggleFullScreen), "f", [.command, .control]),
        ])

        NSApp.windowsMenu = add("Window", [
            item("Minimize", #selector(NSWindow.performMiniaturize), "m"),
            item("Zoom", #selector(NSWindow.performZoom)),
            line(),
            toggle("Keep on Top", EditorSettings.Key.alwaysOnTop),
            toggle("See Through", EditorSettings.Key.translucent),
            line(),
            item("Bring All to Front", #selector(NSApplication.arrangeInFront)),
        ])
        NSApp.helpMenu = add("Help", [
            item("License and Credits", #selector(AppDelegate.showCredits), target: delegate),
        ])
        return main
    }
}
