import AppKit
import PithCore

// The `pith` command. It lives inside Pith.app (Contents/Helpers/pith) and
// sends its request to the app in the Apple event that opens the files.

func fail(_ message: String, code: Int32 = 1) -> Never {
    FileHandle.standardError.write(Data("pith: \(message)\n".utf8))
    exit(code)
}

/// The app this command belongs to, or the installed one.
func findApp() -> URL? {
    let me = Bundle.main.executableURL?.resolvingSymlinksInPath()
    if let me {
        let app = me.deletingLastPathComponent().deletingLastPathComponent().deletingLastPathComponent()
        if app.pathExtension == "app" { return app }
    }
    return NSWorkspace.shared.urlForApplication(withBundleIdentifier: "com.codeuncode.pith")
}

let action: CommandLineAction
do {
    action = try PithCommandLine.parse(Array(CommandLine.arguments.dropFirst()),
                                       directory: FileManager.default.currentDirectoryPath,
                                       inputIsPiped: isatty(FileHandle.standardInput.fileDescriptor) == 0)
} catch {
    fail("\(error)", code: 2)
}

guard let appURL = findApp() else { fail("can’t find Pith.app. Is it installed?") }

switch action {
case .help:
    print(PithCommandLine.usage)
case .version:
    print("pith " + (Bundle(url: appURL)?.object(forInfoDictionaryKey: "CFBundleShortVersionString") as? String ?? "unknown"))
case .open(var request, let wait, let readInput):
    if readInput {
        let data = FileHandle.standardInput.readDataToEndOfFile()
        request.text = TextEncoding.detect(data).text
    }
    if wait {
        guard request.documentCount > 0 else { fail("--wait needs something to open.", code: 2) }
        request.waitToken = UUID().uuidString
    }

    let event = NSAppleEventDescriptor(eventClass: AEEventClass(kCoreEventClass), eventID: AEEventID(kAEOpenDocuments),
                                       targetDescriptor: nil, returnID: AEReturnID(kAutoGenerateReturnID),
                                       transactionID: AETransactionID(kAnyTransactionID))
    let list = NSAppleEventDescriptor.list()
    for file in request.files { list.insert(NSAppleEventDescriptor(fileURL: URL(fileURLWithPath: file.path)), at: 0) }
    event.setParam(list, forKeyword: keyDirectObject)
    event.setParam(NSAppleEventDescriptor(string: request.json), forKeyword: OpenRequest.eventKeyword)

    // Listen before sending, so a quick close isn't missed.
    var remaining = request.documentCount
    if let token = request.waitToken {
        DistributedNotificationCenter.default().addObserver(forName: .init(OpenRequest.closedNotification), object: token, queue: .main) { _ in
            remaining -= 1
            if remaining <= 0 { exit(0) }
        }
    }

    let configuration = NSWorkspace.OpenConfiguration()
    configuration.appleEvent = event
    configuration.activates = true
    var launched: NSRunningApplication?
    var finished = false
    NSWorkspace.shared.openApplication(at: appURL, configuration: configuration) { app, error in
        if let error { fail(error.localizedDescription) }
        launched = app
        finished = true
    }
    while !finished { RunLoop.main.run(until: Date(timeIntervalSinceNow: 0.05)) }
    guard wait, let pid = launched?.processIdentifier else { exit(0) }

    // Stop waiting if Pith quits, so Git and friends never hang.
    NSWorkspace.shared.notificationCenter.addObserver(forName: NSWorkspace.didTerminateApplicationNotification, object: nil, queue: .main) { note in
        if (note.userInfo?[NSWorkspace.applicationUserInfoKey] as? NSRunningApplication)?.processIdentifier == pid { exit(0) }
    }
    RunLoop.main.run()
}
