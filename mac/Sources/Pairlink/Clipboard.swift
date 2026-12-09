import AppKit

/// Watches the Mac's clipboard and hands over new text. Text from the phone is put on the
/// clipboard through `set`, which remembers it so it does not bounce back to the phone.
final class ClipboardSync {
    var onNewText: ((String) -> Void)?
    private var timer: Timer?
    private var lastCount = NSPasteboard.general.changeCount

    func start() {
        lastCount = NSPasteboard.general.changeCount
        timer = Timer.scheduledTimer(withTimeInterval: 0.7, repeats: true) { [weak self] _ in
            self?.poll()
        }
    }

    private func poll() {
        let board = NSPasteboard.general
        let count = board.changeCount
        if count == lastCount { return }
        lastCount = count
        // Password managers mark what they copy as secret. Never share those.
        let types = board.types ?? []
        let secret = NSPasteboard.PasteboardType("org.nspasteboard.ConcealedType")
        let transient = NSPasteboard.PasteboardType("org.nspasteboard.TransientType")
        if types.contains(secret) || types.contains(transient) { return }
        guard let text = board.string(forType: .string), !text.isEmpty, text.utf8.count <= 200_000 else { return }
        onNewText?(text)
    }

    func set(_ text: String) {
        let board = NSPasteboard.general
        board.clearContents()
        board.setString(text, forType: .string)
        lastCount = board.changeCount
    }
}
