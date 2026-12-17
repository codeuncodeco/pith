// swift-tools-version:5.9
import PackageDescription

let package = Package(
    name: "Notepad",
    platforms: [.macOS(.v14)],
    targets: [
        // Text logic only: encodings, line index, lexers. No AppKit.
        .target(name: "NotepadCore"),
        .target(name: "NotepadUI", dependencies: ["NotepadCore"]),
        .executableTarget(name: "Notepad", dependencies: ["NotepadUI"]),
        // Plain programs, so they run with only the Command Line Tools installed.
        .executableTarget(name: "CoreChecks", dependencies: ["NotepadCore"]),
        .executableTarget(name: "EditorChecks", dependencies: ["NotepadUI"]),
    ]
)
