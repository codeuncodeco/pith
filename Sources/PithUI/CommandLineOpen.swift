import AppKit
import PithCore

/// Opens documents for the Finder, the Dock and the `pith` command. All of them
/// send an open-documents Apple event; `pith` adds an `OpenRequest` to it.
extension AppDelegate {
    func installOpenHandler() {
        NSAppleEventManager.shared().setEventHandler(self, andSelector: #selector(handleOpenDocuments(_:withReply:)),
                                                     forEventClass: AEEventClass(kCoreEventClass), andEventID: AEEventID(kAEOpenDocuments))
    }

    @objc func handleOpenDocuments(_ event: NSAppleEventDescriptor, withReply reply: NSAppleEventDescriptor) {
        if let json = event.paramDescriptor(forKeyword: OpenRequest.eventKeyword)?.stringValue, let request = OpenRequest(json: json) {
            perform(request)
            return
        }
        guard let list = event.paramDescriptor(forKeyword: keyDirectObject) else { return }
        let items = list.numberOfItems > 0 ? (1...list.numberOfItems).compactMap { list.atIndex($0) } : [list]
        for item in items {
            guard let url = item.fileURLValue ?? item.coerce(toDescriptorType: typeFileURL)?.fileURLValue else { continue }
            NSDocumentController.shared.openDocument(withContentsOf: url, display: true) { _, _, error in
                if let error { NSApp.presentError(error) }
            }
        }
    }

    func perform(_ request: OpenRequest) {
        NSApp.activate(ignoringOtherApps: true)
        for file in request.files {
            let url = URL(fileURLWithPath: file.path)
            if FileManager.default.fileExists(atPath: url.path) {
                NSDocumentController.shared.openDocument(withContentsOf: url, display: true) { document, _, error in
                    if let document = document as? Document {
                        document.apply(request, line: file.line, column: file.column)
                    } else {
                        if let error { NSApp.presentError(error) }
                        Document.announceClosed(request.waitToken)
                    }
                }
            } else {
                // Opens empty, and the file is created when saved.
                let document = Document()
                document.fileURL = url
                document.fileType = "public.plain-text"
                show(document, request, line: file.line, column: file.column)
            }
        }
        if request.newDocument { show(Document(), request) }
        if request.clipboard { show(Document(text: NSPasteboard.general.string(forType: .string) ?? ""), request) }
        if let text = request.text { show(Document(text: text), request) }
    }

    private func show(_ document: Document, _ request: OpenRequest, line: Int? = nil, column: Int? = nil) {
        NSDocumentController.shared.addDocument(document)
        document.makeWindowControllers()
        document.showWindows()
        document.apply(request, line: line, column: column)
    }
}

extension Document {
    /// A new, untitled document holding `text`, such as piped input.
    convenience init(text: String) {
        self.init()
        replaceText(text)
    }

    /// Applies the options of a `pith` command to this document.
    func apply(_ request: OpenRequest, line: Int?, column: Int?) {
        let onDisk = fileURL.map { FileManager.default.fileExists(atPath: $0.path) } ?? false
        if let encoding = request.encoding.flatMap({ TextEncoding(rawValue: $0) }) {
            if onDisk { if encoding != self.encoding { reopen(with: encoding) } } else { setInitialEncoding(encoding) }
        }
        if let ending = request.lineEnding.flatMap(LineEnding.init) {
            if storage.length == 0 { setInitialLineEnding(ending) } else { setLineEnding(ending) }
        }
        if let syntax = request.syntax.flatMap(Syntax.init) { choose(syntax) }
        if let token = request.waitToken { waitTokens.append(token) }
        guard let editor else { return }
        if let line { _ = editor.go(to: column.map { "\(line):\($0)" } ?? "\(line)") }
        if let text = request.find {
            FindState.text = text
            editor.finder.find(backwards: false)
        }
    }

    static func announceClosed(_ token: String?) {
        guard let token else { return }
        DistributedNotificationCenter.default().postNotificationName(.init(OpenRequest.closedNotification), object: token,
                                                                     userInfo: nil, deliverImmediately: true)
    }
}
