import Foundation
import AppKit
import Combine

struct SmsThread: Identifiable, Hashable {
    let id: String
    var addr: String
    var name: String
    var snippet: String
    var ts: Double
    var title: String { return name.isEmpty ? addr : name }
}

struct SmsMessage: Identifiable, Hashable {
    let id: String
    var body: String
    var ts: Double
    var out: Bool
}

private final class IncomingFile {
    let handle: FileHandle
    let url: URL
    init(handle: FileHandle, url: URL) {
        self.handle = handle
        self.url = url
    }
}

/// The brain of the Mac app: owns the connection to the phone and turns each message
/// into something on the Mac (a notification, clipboard text, a file, a text message...).
final class Hub: ObservableObject {
    static let shared = Hub()
    static let chunkSize = 192 * 1024

    @Published var connected = false
    @Published var statusLine = "Starting..."
    @Published var threads: [SmsThread] = []
    @Published var messages: [SmsMessage] = []
    @Published var openThreadID: String?
    @Published var openThreadTitle = ""
    @Published var smsNote = ""

    let clipboard = ClipboardSync()

    private let server = Server()
    private var connections: [PhoneConnection] = []
    private var phone: PhoneConnection?
    private var phoneName = ""
    private var battery = ""
    private var problem = ""
    private var openThreadAddr = ""
    private var incoming: [String: IncomingFile] = [:]

    var shareClipboard: Bool {
        get { return UserDefaults.standard.object(forKey: "shareClipboard") as? Bool ?? true }
        set { UserDefaults.standard.set(newValue, forKey: "shareClipboard") }
    }

    // MARK: start and status

    func start() {
        server.onConnection = { [weak self] connection in self?.adopt(connection) }
        server.onState = { [weak self] state in self?.serverState(state) }
        server.start()
        clipboard.onNewText = { [weak self] text in self?.macCopied(text) }
        clipboard.start()
        NSWorkspace.shared.notificationCenter.addObserver(
            forName: NSWorkspace.didWakeNotification, object: nil, queue: .main
        ) { [weak self] _ in
            // After sleep the network may have changed; listen again.
            DispatchQueue.main.asyncAfter(deadline: .now() + 3) { self?.server.start() }
        }
        refreshStatus()
    }

    private func serverState(_ state: String) {
        if state.hasPrefix("failed") {
            problem = "Could not start listening (is Pairlink already open?)"
        } else if problem.hasPrefix("Could not start") {
            problem = ""
        }
        refreshStatus()
    }

    func refreshStatus() {
        if connected {
            statusLine = "Connected to \(phoneName)" + (battery.isEmpty ? "" : " · \(battery)")
        } else if !problem.isEmpty {
            statusLine = problem
        } else {
            statusLine = "Waiting for your phone"
        }
    }

    func disconnectPhone() {
        phone?.close()
    }

    // MARK: connections

    private func adopt(_ connection: PhoneConnection) {
        connections.append(connection)
        connection.onBadCode = { [weak self] in
            self?.problem = "A phone tried to connect with a different pairing code"
            self?.refreshStatus()
        }
        connection.onActive = { [weak self] connection, hello in self?.activated(connection, hello: hello) }
        connection.onMessage = { [weak self] _, message in self?.handle(message) }
        connection.onClosed = { [weak self] connection in self?.lost(connection) }
    }

    private func activated(_ connection: PhoneConnection, hello: [String: Any]) {
        if let old = phone, old !== connection { old.close() }
        phone = connection
        phoneName = hello["device"] as? String ?? "your phone"
        battery = ""
        problem = ""
        connected = true
        refreshStatus()
    }

    private func lost(_ connection: PhoneConnection) {
        connections.removeAll { $0 === connection }
        if phone === connection {
            phone = nil
            connected = false
            battery = ""
            for (_, file) in incoming { try? file.handle.close() }
            incoming.removeAll()
            refreshStatus()
        }
    }

    @discardableResult
    func send(_ object: [String: Any]) -> Bool {
        guard let phone = phone, phone.isActive else { return false }
        phone.send(object)
        return true
    }

    // MARK: messages from the phone

    private func number(_ value: Any?) -> Double {
        return (value as? NSNumber)?.doubleValue ?? 0
    }

    private func handle(_ message: [String: Any]) {
        let type = message["t"] as? String ?? ""
        switch type {
        case "notif":
            guard let id = message["id"] as? String else { return }
            Notifier.shared.show(
                id: id,
                app: message["app"] as? String ?? "",
                title: message["title"] as? String ?? "",
                text: message["text"] as? String ?? "",
                canReply: message["reply"] as? Bool ?? false,
                quiet: message["initial"] as? Bool ?? false
            )
        case "notif_gone":
            if let id = message["id"] as? String { Notifier.shared.remove(id: id) }
        case "battery":
            let level = Int(number(message["level"]))
            let charging = message["charging"] as? Bool ?? false
            battery = "\(level)%" + (charging ? " charging" : "")
            refreshStatus()
        case "clip":
            if let text = message["text"] as? String, !text.isEmpty {
                clipboard.set(text)
                Notifier.shared.post(title: "Copied from your phone", body: String(text.prefix(120)))
            }
        case "link":
            if let text = message["url"] as? String, let url = Hub.webLink(text) {
                NSWorkspace.shared.open(url)
            }
        case "notice":
            if let text = message["text"] as? String { Notifier.shared.post(title: "Pairlink", body: text) }
        case "sms_threads":
            receiveThreads(message)
        case "sms_thread":
            receiveThread(message)
        case "sms_sent":
            if message["ok"] as? Bool == false {
                smsNote = message["error"] as? String ?? "The text could not be sent."
            }
        case "file_begin":
            fileBegin(message)
        case "file_chunk":
            fileChunk(message)
        case "file_end":
            fileEnd(message)
        default:
            break
        }
    }

    // MARK: notifications back to the phone

    func reply(id: String, text: String) {
        if !send(["t": "notif_reply", "id": id, "text": text]) {
            Notifier.shared.post(title: "Pairlink", body: "Your phone isn't connected, so the reply was not sent.")
        }
    }

    func dismissOnPhone(id: String) {
        send(["t": "notif_dismiss", "id": id])
        Notifier.shared.remove(id: id)
    }

    // MARK: texts (SMS)

    func loadThreads() {
        smsNote = connected ? "" : "Your phone isn't connected."
        send(["t": "sms_threads_req"])
    }

    func openThread(_ id: String?) {
        guard let id = id else { return }
        if let thread = threads.first(where: { $0.id == id }) {
            openThreadTitle = thread.title
            openThreadAddr = thread.addr
        }
        messages = []
        send(["t": "sms_thread_req", "id": id])
    }

    func sendSms(to: String, body: String) {
        let text = body.trimmingCharacters(in: .whitespacesAndNewlines)
        let number = to.trimmingCharacters(in: .whitespacesAndNewlines)
        if text.isEmpty || number.isEmpty { return }
        if !send(["t": "sms_send", "to": number, "body": text]) {
            smsNote = "Your phone isn't connected."
            return
        }
        smsNote = ""
        if number == openThreadAddr {
            messages.append(SmsMessage(id: UUID().uuidString, body: text, ts: Date().timeIntervalSince1970 * 1000, out: true))
        }
    }

    private func receiveThreads(_ message: [String: Any]) {
        if let error = message["error"] as? String {
            smsNote = error
            threads = []
            return
        }
        let list = message["threads"] as? [[String: Any]] ?? []
        var result: [SmsThread] = []
        for item in list {
            guard let id = item["id"] as? String else { continue }
            result.append(SmsThread(
                id: id,
                addr: item["addr"] as? String ?? "",
                name: item["name"] as? String ?? "",
                snippet: item["snippet"] as? String ?? "",
                ts: number(item["ts"])
            ))
        }
        threads = result
        smsNote = result.isEmpty
            ? "No plain text messages found. Chats that use RCS or apps like WhatsApp show up as notifications, which you can reply to."
            : ""
    }

    private func receiveThread(_ message: [String: Any]) {
        if let error = message["error"] as? String {
            smsNote = error
            return
        }
        guard message["id"] as? String == openThreadID else { return }
        let list = message["msgs"] as? [[String: Any]] ?? []
        var result: [SmsMessage] = []
        for item in list {
            result.append(SmsMessage(
                id: item["id"] as? String ?? UUID().uuidString,
                body: item["body"] as? String ?? "",
                ts: number(item["ts"]),
                out: item["out"] as? Bool ?? false
            ))
        }
        messages = result
        if let addr = message["addr"] as? String, !addr.isEmpty { openThreadAddr = addr }
    }

    // MARK: clipboard and links

    private func macCopied(_ text: String) {
        if shareClipboard { send(["t": "clip", "text": text]) }
    }

    func sendClipboardNow() {
        guard let text = NSPasteboard.general.string(forType: .string), !text.isEmpty else {
            Hub.alert("Nothing to send", "Copy some text on your Mac first.")
            return
        }
        if !send(["t": "clip", "text": text]) {
            Hub.alert("Phone not connected", "Pairlink can't reach your phone right now.")
        }
    }

    func sendLinkFromClipboard() {
        let text = NSPasteboard.general.string(forType: .string) ?? ""
        guard let url = Hub.webLink(text) else {
            Hub.alert("No link on the clipboard", "Copy a web address (starting with http:// or https://) first.")
            return
        }
        if !send(["t": "link", "url": url.absoluteString]) {
            Hub.alert("Phone not connected", "Pairlink can't reach your phone right now.")
        }
    }

    static func webLink(_ text: String) -> URL? {
        let trimmed = text.trimmingCharacters(in: .whitespacesAndNewlines)
        if trimmed.contains(" ") || trimmed.contains("\n") { return nil }
        guard let url = URL(string: trimmed), let scheme = url.scheme?.lowercased() else { return nil }
        return (scheme == "http" || scheme == "https") ? url : nil
    }

    // MARK: files

    static var inbox: URL {
        let downloads = FileManager.default.urls(for: .downloadsDirectory, in: .userDomainMask).first
            ?? URL(fileURLWithPath: NSHomeDirectory()).appendingPathComponent("Downloads")
        return downloads.appendingPathComponent("Pairlink", isDirectory: true)
    }

    private static func safeName(_ raw: String) -> String {
        var name = raw.replacingOccurrences(of: "/", with: "_").replacingOccurrences(of: ":", with: "_")
        name = String(name.unicodeScalars.filter { $0.value >= 32 })
        while name.hasPrefix(".") { name.removeFirst() }
        name = String(name.prefix(150)).trimmingCharacters(in: .whitespaces)
        return name.isEmpty ? "file" : name
    }

    private static func freeURL(in folder: URL, name: String) -> URL {
        var url = folder.appendingPathComponent(name)
        if !FileManager.default.fileExists(atPath: url.path) { return url }
        let base = (name as NSString).deletingPathExtension
        let ext = (name as NSString).pathExtension
        var n = 2
        while true {
            let candidate = ext.isEmpty ? "\(base) \(n)" : "\(base) \(n).\(ext)"
            url = folder.appendingPathComponent(candidate)
            if !FileManager.default.fileExists(atPath: url.path) { return url }
            n += 1
        }
    }

    private func fileBegin(_ message: [String: Any]) {
        guard let id = message["id"] as? String else { return }
        let folder = Hub.inbox
        try? FileManager.default.createDirectory(at: folder, withIntermediateDirectories: true)
        let url = Hub.freeURL(in: folder, name: Hub.safeName(message["name"] as? String ?? "file"))
        FileManager.default.createFile(atPath: url.path, contents: nil)
        guard let handle = try? FileHandle(forWritingTo: url) else { return }
        incoming[id] = IncomingFile(handle: handle, url: url)
    }

    private func fileChunk(_ message: [String: Any]) {
        guard let id = message["id"] as? String,
              let file = incoming[id],
              let text = message["data"] as? String,
              let data = Data(base64Encoded: text) else { return }
        try? file.handle.write(contentsOf: data)
    }

    private func fileEnd(_ message: [String: Any]) {
        guard let id = message["id"] as? String, let file = incoming.removeValue(forKey: id) else { return }
        try? file.handle.close()
        Notifier.shared.post(title: "File from your phone", body: file.url.lastPathComponent, path: file.url.path)
    }

    func sendFile(_ url: URL) {
        guard let phone = phone, phone.isActive else {
            Hub.alert("Phone not connected", "Pairlink can't reach your phone right now.")
            return
        }
        guard let handle = try? FileHandle(forReadingFrom: url) else {
            Hub.alert("Could not open the file", url.lastPathComponent)
            return
        }
        let id = UUID().uuidString
        let size = (try? url.resourceValues(forKeys: [.fileSizeKey]))?.fileSize ?? -1
        phone.send(["t": "file_begin", "id": id, "name": url.lastPathComponent, "size": size])
        var seq = 0
        func next() {
            guard phone.isActive else {
                try? handle.close()
                return
            }
            let data = (try? handle.read(upToCount: Hub.chunkSize)) ?? Data()
            if data.isEmpty {
                try? handle.close()
                phone.send(["t": "file_end", "id": id])
                Notifier.shared.post(title: "Sent to your phone", body: url.lastPathComponent)
                return
            }
            let chunk: [String: Any] = ["t": "file_chunk", "id": id, "seq": seq, "data": data.base64EncodedString()]
            seq += 1
            phone.send(chunk) {
                DispatchQueue.main.async { next() }
            }
        }
        next()
    }

    func chooseFilesToSend() {
        NSApp.activate(ignoringOtherApps: true)
        let panel = NSOpenPanel()
        panel.allowsMultipleSelection = true
        panel.canChooseDirectories = false
        panel.canChooseFiles = true
        panel.message = "Choose files to send to your phone"
        if panel.runModal() == .OK {
            for url in panel.urls { sendFile(url) }
        }
    }

    // MARK: small helpers

    static func alert(_ title: String, _ text: String) {
        NSApp.activate(ignoringOtherApps: true)
        let alert = NSAlert()
        alert.messageText = title
        alert.informativeText = text
        alert.addButton(withTitle: "OK")
        alert.runModal()
    }
}
