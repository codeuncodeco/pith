import AppKit

/// Files kept at hand in File > Favourites, stored as paths.
enum Favourites {
    static let key = "favourites"

    static var all: [URL] {
        (UserDefaults.standard.stringArray(forKey: key) ?? []).map { URL(fileURLWithPath: $0) }
    }

    static func contains(_ url: URL) -> Bool { all.contains { $0.standardizedFileURL == url.standardizedFileURL } }

    static func toggle(_ url: URL) {
        var paths = UserDefaults.standard.stringArray(forKey: key) ?? []
        let path = url.standardizedFileURL.path
        if let i = paths.firstIndex(of: path) { paths.remove(at: i) } else { paths.append(path) }
        UserDefaults.standard.set(paths, forKey: key)
    }

    static func clear() { UserDefaults.standard.removeObject(forKey: key) }
}
