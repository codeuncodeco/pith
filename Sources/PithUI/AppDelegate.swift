import AppKit
import SwiftUI

public final class AppDelegate: NSObject, NSApplicationDelegate, NSMenuDelegate, NSMenuItemValidation {
    private var settingsWindow: NSWindow?

    public override init() {
        super.init()
        EditorSettings.registerDefaults()
    }

    public func applicationWillFinishLaunching(_ notification: Notification) {
        NSApp.mainMenu = MainMenu.make(self)
        installOpenHandler()
        EditorSettings.applyAppearance()
        NotificationCenter.default.addObserver(forName: UserDefaults.didChangeNotification, object: nil, queue: .main) { _ in
            EditorSettings.applyAppearance()
        }
    }

    public func applicationSupportsSecureRestorableState(_ app: NSApplication) -> Bool { true }

    // MARK: Menu actions

    @objc func toggleSetting(_ sender: NSMenuItem) {
        guard let key = sender.representedObject as? String else { return }
        UserDefaults.standard.set(!UserDefaults.standard.bool(forKey: key), forKey: key)
    }

    /// Items that pick one value for a setting carry [key, value].
    @objc func chooseSetting(_ sender: NSMenuItem) {
        guard let pair = sender.representedObject as? [String], pair.count == 2 else { return }
        UserDefaults.standard.set(pair[1], forKey: pair[0])
    }

    @objc func chooseLongLineColumn(_ sender: Any?) {
        let current = UserDefaults.standard.integer(forKey: EditorSettings.Key.longLineColumn)
        Prompt.ask(NSApp.keyWindow, title: "Long Line Marker", message: "Mark text that goes past this column.",
                   fields: [.init(label: "Column:", key: "longLineColumn", initial: String(current), width: 80)],
                   button: "Set", validate: { Int($0[0]).map { (1...1000).contains($0) } ?? false }) { answer in
            UserDefaults.standard.set(Int(answer.texts[0]) ?? current, forKey: EditorSettings.Key.longLineColumn)
            if UserDefaults.standard.string(forKey: EditorSettings.Key.longLineMode) == "off" {
                UserDefaults.standard.set("line", forKey: EditorSettings.Key.longLineMode)
            }
        }
    }

    public func validateMenuItem(_ item: NSMenuItem) -> Bool {
        if item.action == #selector(toggleSetting), let key = item.representedObject as? String {
            item.state = UserDefaults.standard.bool(forKey: key) ? .on : .off
        }
        if item.action == #selector(chooseSetting), let pair = item.representedObject as? [String], pair.count == 2 {
            item.state = UserDefaults.standard.string(forKey: pair[0]) == pair[1] ? .on : .off
        }
        if item.action == #selector(chooseLongLineColumn) {
            item.title = "Column \(UserDefaults.standard.integer(forKey: EditorSettings.Key.longLineColumn))…"
        }
        return true
    }

    @objc func showSettings(_ sender: Any?) {
        if settingsWindow == nil {
            let window = NSWindow(contentViewController: NSHostingController(rootView: SettingsView()))
            window.title = "Settings"
            window.styleMask = [.titled, .closable]
            window.isReleasedWhenClosed = false
            window.center()
            settingsWindow = window
        }
        settingsWindow?.makeKeyAndOrderFront(nil)
    }

    @objc func showAbout(_ sender: Any?) {
        let style = NSMutableParagraphStyle()
        style.alignment = .center
        let base: [NSAttributedString.Key: Any] = [.font: NSFont.systemFont(ofSize: 11), .foregroundColor: NSColor.labelColor, .paragraphStyle: style]
        let credits = NSMutableAttributedString(string: "Inspired by ", attributes: base)
        credits.append(NSAttributedString(string: "Notepad2 by Florian Balmer", attributes: base.merging([.link: URL(string: "https://www.flos-freeware.ch")!]) { $1 }))
        credits.append(NSAttributedString(string: ".\nNot affiliated with or endorsed by its author.", attributes: base))
        NSApp.orderFrontStandardAboutPanel(options: [.credits: credits, .applicationName: appName])
        NSApp.activate()
    }

    @objc func showCredits(_ sender: Any?) {
        if let url = Bundle.main.url(forResource: "NOTICE", withExtension: "txt") { NSWorkspace.shared.open(url) }
    }

    // MARK: Open Recent

    public func menuNeedsUpdate(_ menu: NSMenu) {
        menu.removeAllItems()
        switch menu.title {
        case "Favourites": fillFavourites(menu); return
        case "Open With":
            let document = (NSApp.mainWindow?.windowController?.document ?? NSDocumentController.shared.currentDocument) as? Document
            fillOpenWith(menu, for: document?.fileURL); return
        default: break
        }
        for url in NSDocumentController.shared.recentDocumentURLs {
            let item = NSMenuItem(title: url.lastPathComponent, action: #selector(openRecent), keyEquivalent: "")
            item.target = self
            item.representedObject = url
            item.toolTip = url.path
            item.image = NSWorkspace.shared.icon(forFile: url.path)
            item.image?.size = NSSize(width: 16, height: 16)
            menu.addItem(item)
        }
        if !menu.items.isEmpty { menu.addItem(.separator()) }
        menu.addItem(withTitle: "Clear Menu", action: #selector(NSDocumentController.clearRecentDocuments), keyEquivalent: "")
    }

    private func fileItem(_ url: URL, _ action: Selector) -> NSMenuItem {
        let item = NSMenuItem(title: FileManager.default.displayName(atPath: url.path), action: action, keyEquivalent: "")
        item.representedObject = url
        item.toolTip = url.path
        item.image = NSWorkspace.shared.icon(forFile: url.path)
        item.image?.size = NSSize(width: 16, height: 16)
        return item
    }

    private func fillFavourites(_ menu: NSMenu) {
        let favourites = Favourites.all
        for url in favourites {
            let item = fileItem(url, #selector(openRecent))
            item.target = self
            menu.addItem(item)
        }
        if favourites.isEmpty {
            menu.addItem(withTitle: "No Favourites", action: nil, keyEquivalent: "").isEnabled = false
        }
        menu.addItem(.separator())
        let add = NSMenuItem(title: "Add to Favourites", action: #selector(Document.addToFavourites), keyEquivalent: "")
        menu.addItem(add)
        let clear = NSMenuItem(title: "Clear Favourites", action: favourites.isEmpty ? nil : #selector(clearFavourites), keyEquivalent: "")
        clear.target = self
        menu.addItem(clear)
    }

    @objc private func clearFavourites(_ sender: Any?) { Favourites.clear() }

    /// Apps that can open the front document, default first. Items go
    /// through the responder chain to the document.
    func fillOpenWith(_ menu: NSMenu, for file: URL?) {
        guard let file else {
            menu.addItem(withTitle: "Save the Document First", action: nil, keyEquivalent: "").isEnabled = false
            return
        }
        let own = Bundle.main.bundleURL.standardizedFileURL
        let preferred = NSWorkspace.shared.urlForApplication(toOpen: file)?.standardizedFileURL
        var apps = NSWorkspace.shared.urlsForApplications(toOpen: file).map(\.standardizedFileURL).filter { $0 != own }
        var seen = Set<String>()
        apps = apps.filter { seen.insert($0.lastPathComponent).inserted }
        if let preferred, let i = apps.firstIndex(of: preferred) { apps.insert(apps.remove(at: i), at: 0) }
        for (i, app) in apps.prefix(30).enumerated() {
            let item = fileItem(app, #selector(Document.openWithApplication))
            item.title = FileManager.default.displayName(atPath: app.path).replacingOccurrences(of: ".app", with: "")
            if i == 0, app == preferred { item.title += " (default)" }
            menu.addItem(item)
        }
        menu.addItem(.separator())
        menu.addItem(withTitle: "Other…", action: #selector(Document.openWithOtherApplication), keyEquivalent: "")
    }

    @objc private func openRecent(_ sender: NSMenuItem) {
        guard let url = sender.representedObject as? URL else { return }
        NSDocumentController.shared.openDocument(withContentsOf: url, display: true) { _, _, error in
            if let error { NSApp.presentError(error) }
        }
    }
}
