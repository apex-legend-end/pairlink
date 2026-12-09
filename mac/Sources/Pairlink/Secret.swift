import Foundation

/// The pairing code. It is kept in a private file in your own Library folder (not in Keychain,
/// because an unsigned app would be asked for your Mac password again after every update).
enum Secret {
    private static var folder: URL {
        let base = FileManager.default.urls(for: .applicationSupportDirectory, in: .userDomainMask).first
            ?? URL(fileURLWithPath: NSHomeDirectory()).appendingPathComponent("Library/Application Support")
        return base.appendingPathComponent("Pairlink", isDirectory: true)
    }

    private static var file: URL { folder.appendingPathComponent("pairing-code.txt") }

    /// True the very first time the app runs (no code existed yet).
    private(set) static var justCreated = false

    /// The pairing code as shown to people, like ABCD-EFGH-IJKL-MNOP.
    static func code() -> String {
        if let text = try? String(contentsOf: file, encoding: .utf8) {
            let trimmed = text.trimmingCharacters(in: .whitespacesAndNewlines)
            if Crypto.decodeCode(trimmed) != nil { return trimmed }
        }
        return regenerate(markNew: true)
    }

    static func bytes() -> Data {
        return Crypto.decodeCode(code()) ?? Data(count: 10)
    }

    @discardableResult
    static func regenerate(markNew: Bool = false) -> String {
        let fresh = Crypto.encodeCode(Crypto.randomBytes(10))
        do {
            try FileManager.default.createDirectory(at: folder, withIntermediateDirectories: true)
            try fresh.write(to: file, atomically: true, encoding: .utf8)
            try FileManager.default.setAttributes([.posixPermissions: 0o600], ofItemAtPath: file.path)
        } catch {
            NSLog("Pairlink: could not save the pairing code: \(error)")
        }
        if markNew { justCreated = true }
        return fresh
    }
}
