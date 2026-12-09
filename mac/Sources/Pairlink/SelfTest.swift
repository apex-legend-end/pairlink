import Foundation
import CryptoKit

/// Run with: Pairlink --selftest
/// Checks the Mac's encryption against fixed test values that the phone app's code also produces,
/// so a mismatch between the two apps is caught when the app is built, not when you pair.
enum SelfTest {
    private static func hex(_ data: Data) -> String {
        return data.map { String(format: "%02x", $0) }.joined()
    }

    private static func unhex(_ text: String) -> Data {
        var out = Data()
        var index = text.startIndex
        while index < text.endIndex {
            let next = text.index(index, offsetBy: 2)
            out.append(UInt8(text[index..<next], radix: 16) ?? 0)
            index = next
        }
        return out
    }

    static func run() -> Bool {
        var ok = true
        func check(_ name: String, _ pass: Bool) {
            print((pass ? "PASS  " : "FAIL  ") + name)
            if !pass { ok = false }
        }

        guard let secret = Crypto.decodeCode("ABCD-EFGH-IJKL-MNOP") else {
            print("FAIL  pairing code does not decode")
            return false
        }
        check("pairing code decodes to the expected bytes", hex(secret) == "00443214c74254b635cf")
        check("pairing code encodes back", Crypto.encodeCode(secret) == "ABCD-EFGH-IJKL-MNOP")
        check("bad code is rejected", Crypto.decodeCode("ABCD-EFGH-IJKL") == nil)

        let clientNonce = Data((1...16).map { UInt8($0) })
        let serverNonce = Data((17...32).map { UInt8($0) })
        let key = Crypto.sessionKey(secret: secret, clientNonce: clientNonce, serverNonce: serverNonce)
        let keyHex = key.withUnsafeBytes { hex(Data($0)) }
        check("session key matches the phone's", keyHex == "b5cc4804c73894418254ff8abb422edd7c7707fff3079369729c5784504eeaec")

        let frame = unhex("6465666768696a6b6c6d6e6f4e6a6d72016295e03c95f936dc3e5b919eb35ea42b707f094254e366d0e3c2940f7e3c17b190ba243da05f0cc33be43d2d80")
        let opened = Crypto.open(key, frame, direction: Crypto.phoneToMac)
        let text = opened.flatMap { String(data: $0, encoding: .utf8) }
        check("opens a message made by the phone's format", text == "{\"t\":\"ready\",\"device\":\"SM-A716U1\"}")
        check("message for the other direction is refused", Crypto.open(key, frame, direction: Crypto.macToPhone) == nil)

        var damaged = frame
        damaged[damaged.count - 1] ^= 1
        check("a changed message is refused", Crypto.open(key, damaged, direction: Crypto.phoneToMac) == nil)

        if let sealed = Crypto.seal(key, Data("hello".utf8), direction: Crypto.macToPhone) {
            check("seal then open round trip", Crypto.open(key, sealed, direction: Crypto.macToPhone) == Data("hello".utf8))
            check("sealed layout is nonce + data + 16-byte tag", sealed.count == 12 + 5 + 16)
        } else {
            check("seal works", false)
        }
        return ok
    }
}
