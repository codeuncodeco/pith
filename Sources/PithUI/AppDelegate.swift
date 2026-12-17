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

    @objc private func openRecent(_ sender: NSMenuItem) {
        guard let url = sender.representedObject as? URL else { return }
        NSDocumentController.shared.openDocument(withContentsOf: url, display: true) { _, _, error in
            if let error { NSApp.presentError(error) }
        }
    }
}
