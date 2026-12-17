// swift-tools-version:5.9
import PackageDescription

let package = Package(
    name: "Pith",
    platforms: [.macOS(.v14)],
    targets: [
        // Text logic only: encodings, line index, lexers. No AppKit.
        .target(name: "PithCore"),
        .target(name: "PithUI", dependencies: ["PithCore"]),
        .executableTarget(name: "Pith", dependencies: ["PithUI"]),
        // The `pith` command, bundled as Pith.app/Contents/Helpers/pith.
        .executableTarget(name: "PithTool", dependencies: ["PithCore"]),
        // Plain programs, so they run with only the Command Line Tools installed.
        .executableTarget(name: "CoreChecks", dependencies: ["PithCore"]),
        .executableTarget(name: "EditorChecks", dependencies: ["PithUI"]),
    ]
)
