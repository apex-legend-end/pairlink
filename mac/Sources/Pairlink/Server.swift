import Foundation
import Network
import CryptoKit

/// One phone talking to the Mac. It checks the pairing code (by whether the very first
/// encrypted message opens) and then passes messages up to the Hub.
final class PhoneConnection {
    enum Stage { case awaitingHello, awaitingReady, active }

    private let conn: NWConnection
    private let secret: Data
    private var key: SymmetricKey?
    private(set) var stage: Stage = .awaitingHello
    private(set) var closed = false

    var onActive: ((PhoneConnection, [String: Any]) -> Void)?
    var onMessage: ((PhoneConnection, [String: Any]) -> Void)?
    var onBadCode: (() -> Void)?
    var onClosed: ((PhoneConnection) -> Void)?

    init(_ conn: NWConnection, secret: Data) {
        self.conn = conn
        self.secret = secret
    }

    var isActive: Bool { return stage == .active && !closed }

    func start() {
        conn.stateUpdateHandler = { [weak self] state in
            guard let self = self else { return }
            switch state {
            case .ready:
                self.receive()
            case .failed, .cancelled:
                self.close()
            default:
                break
            }
        }
        conn.start(queue: .main)
        // A real phone finishes the handshake within a second or two.
        DispatchQueue.main.asyncAfter(deadline: .now() + 10) { [weak self] in
            guard let self = self else { return }
            if self.stage != .active { self.close() }
        }
    }

    func close() {
        if closed { return }
        closed = true
        conn.stateUpdateHandler = nil
        conn.cancel()
        onClosed?(self)
    }

    // MARK: receiving

    private func receive() {
        conn.receiveMessage { [weak self] data, context, _, error in
            guard let self = self, !self.closed else { return }
            if error != nil {
                self.close()
                return
            }
            if let context = context,
               let meta = context.protocolMetadata(definition: NWProtocolWebSocket.definition) as? NWProtocolWebSocket.Metadata {
                switch meta.opcode {
                case .text:
                    if let data = data { self.handleText(data) }
                case .binary:
                    if let data = data { self.handleBinary(data) }
                case .close:
                    self.close()
                    return
                default:
                    break
                }
            }
            if !self.closed { self.receive() }
        }
    }

    private func parse(_ data: Data) -> [String: Any]? {
        return (try? JSONSerialization.jsonObject(with: data)) as? [String: Any]
    }

    private func handleText(_ data: Data) {
        guard stage == .awaitingHello,
              let obj = parse(data),
              obj["t"] as? String == "hello",
              let cnText = obj["cn"] as? String,
              let cn = Data(base64Encoded: cnText),
              cn.count == 16 else {
            close()
            return
        }
        let sn = Crypto.randomBytes(16)
        key = Crypto.sessionKey(secret: secret, clientNonce: cn, serverNonce: sn)
        stage = .awaitingReady
        sendPlain(["t": "hello", "v": 1, "sn": sn.base64EncodedString()])
    }

    private func handleBinary(_ data: Data) {
        guard let key = key,
              let plain = Crypto.open(key, data, direction: Crypto.phoneToMac),
              let obj = parse(plain) else {
            // The key did not match, which means the pairing code was different.
            onBadCode?()
            sendPlain(["t": "error", "reason": "bad_code"], then: { [weak self] in
                DispatchQueue.main.asyncAfter(deadline: .now() + 0.3) { self?.close() }
            })
            return
        }
        switch stage {
        case .awaitingReady:
            if obj["t"] as? String == "ready" {
                stage = .active
                send(["t": "ready_ack", "name": Host.current().localizedName ?? "Your Mac"])
                onActive?(self, obj)
            }
        case .active:
            onMessage?(self, obj)
        case .awaitingHello:
            break
        }
    }

    // MARK: sending

    private func sendPlain(_ object: [String: Any], then: (() -> Void)? = nil) {
        guard let data = try? JSONSerialization.data(withJSONObject: object) else { return }
        let meta = NWProtocolWebSocket.Metadata(opcode: .text)
        let context = NWConnection.ContentContext(identifier: "pairlink-text", metadata: [meta])
        conn.send(content: data, contentContext: context, isComplete: true, completion: .contentProcessed({ _ in
            then?()
        }))
    }

    /// Encrypts and sends one message. `done` runs once the network has taken it.
    func send(_ object: [String: Any], done: (() -> Void)? = nil) {
        guard !closed, let key = key,
              let json = try? JSONSerialization.data(withJSONObject: object),
              let frame = Crypto.seal(key, json, direction: Crypto.macToPhone) else {
            done?()
            return
        }
        let meta = NWProtocolWebSocket.Metadata(opcode: .binary)
        let context = NWConnection.ContentContext(identifier: "pairlink-binary", metadata: [meta])
        conn.send(content: frame, contentContext: context, isComplete: true, completion: .contentProcessed({ _ in
            done?()
        }))
    }
}

/// Listens on the home network and announces itself so the phone can find the Mac.
final class Server {
    static let port: UInt16 = 48620

    private var listener: NWListener?
    var onConnection: ((PhoneConnection) -> Void)?
    var onState: ((String) -> Void)?
    var secretProvider: () -> Data = { Secret.bytes() }

    func start() {
        stop()
        do {
            let tcp = NWProtocolTCP.Options()
            tcp.enableKeepalive = true
            tcp.keepaliveIdle = 20
            tcp.keepaliveInterval = 10
            tcp.keepaliveCount = 3
            tcp.noDelay = true
            let parameters = NWParameters(tls: nil, tcp: tcp)
            let websocket = NWProtocolWebSocket.Options()
            websocket.autoReplyPing = true
            websocket.maximumMessageSize = 8 * 1024 * 1024
            parameters.defaultProtocolStack.applicationProtocols.insert(websocket, at: 0)

            guard let port = NWEndpoint.Port(rawValue: Server.port) else { return }
            let listener = try NWListener(using: parameters, on: port)
            listener.service = NWListener.Service(type: "_pairlink._tcp")
            listener.newConnectionHandler = { [weak self] connection in
                guard let self = self else { return }
                let phone = PhoneConnection(connection, secret: self.secretProvider())
                self.onConnection?(phone)
                phone.start()
            }
            listener.stateUpdateHandler = { [weak self] state in
                switch state {
                case .ready:
                    self?.onState?("ready")
                case .failed(let error):
                    self?.onState?("failed: \(error)")
                default:
                    break
                }
            }
            listener.start(queue: .main)
            self.listener = listener
        } catch {
            onState?("failed: \(error)")
        }
    }

    func stop() {
        listener?.cancel()
        listener = nil
    }
}
