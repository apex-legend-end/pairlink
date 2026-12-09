import Foundation
import CryptoKit
import Security

/// Same scheme as the phone app (see PROTOCOL.md): the key comes from the pairing code plus two
/// fresh random numbers per connection, and every message is sealed with AES-256-GCM.
enum Crypto {
    static let phoneToMac = "p2m"
    static let macToPhone = "m2p"

    private static let alphabet = Array("ABCDEFGHIJKLMNOPQRSTUVWXYZ234567")

    static func randomBytes(_ count: Int) -> Data {
        var bytes = [UInt8](repeating: 0, count: count)
        let status = SecRandomCopyBytes(kSecRandomDefault, count, &bytes)
        if status != errSecSuccess {
            for i in 0..<count { bytes[i] = UInt8.random(in: 0...255) }
        }
        return Data(bytes)
    }

    /// 10 secret bytes -> "ABCD-EFGH-IJKL-MNOP"
    static func encodeCode(_ secret: Data) -> String {
        var out = ""
        var buffer = 0
        var bits = 0
        for byte in secret {
            buffer = (buffer << 8) | Int(byte)
            bits += 8
            while bits >= 5 {
                bits -= 5
                out.append(alphabet[(buffer >> bits) & 31])
                buffer &= (1 << bits) - 1
            }
        }
        var grouped = ""
        for (index, ch) in out.enumerated() {
            if index > 0 && index % 4 == 0 { grouped.append("-") }
            grouped.append(ch)
        }
        return grouped
    }

    /// "ABCD-EFGH-IJKL-MNOP" -> 10 secret bytes (nil if it is not a valid code)
    static func decodeCode(_ input: String) -> Data? {
        let clean = input.uppercased().filter { $0 != "-" && $0 != " " }
        if clean.count != 16 { return nil }
        var buffer = 0
        var bits = 0
        var out = [UInt8]()
        for ch in clean {
            guard let value = alphabet.firstIndex(of: ch) else { return nil }
            buffer = (buffer << 5) | value
            bits += 5
            if bits >= 8 {
                bits -= 8
                out.append(UInt8((buffer >> bits) & 0xFF))
                buffer &= (1 << bits) - 1
            }
        }
        return out.count == 10 ? Data(out) : nil
    }

    static func sessionKey(secret: Data, clientNonce: Data, serverNonce: Data) -> SymmetricKey {
        var salt = Data()
        salt.append(clientNonce)
        salt.append(serverNonce)
        return HKDF<SHA256>.deriveKey(
            inputKeyMaterial: SymmetricKey(data: secret),
            salt: salt,
            info: Data("pairlink-session".utf8),
            outputByteCount: 32
        )
    }

    /// Returns nonce (12 bytes) + encrypted data + 16-byte check value.
    static func seal(_ key: SymmetricKey, _ plain: Data, direction: String) -> Data? {
        guard let box = try? AES.GCM.seal(plain, using: key, authenticating: Data(direction.utf8)) else { return nil }
        return box.combined
    }

    /// Returns the original bytes, or nil if the data was changed or the key is wrong.
    static func open(_ key: SymmetricKey, _ frame: Data, direction: String) -> Data? {
        guard let box = try? AES.GCM.SealedBox(combined: frame) else { return nil }
        return try? AES.GCM.open(box, using: key, authenticating: Data(direction.utf8))
    }
}
